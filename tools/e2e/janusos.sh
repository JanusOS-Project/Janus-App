#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-only
# Copyright (c) 2026 Troy Mitchell <me@troy-y.org>
#
# The app against JanusOS itself in QEMU, from nothing but the two repositories: docs/testing.md, "Against JanusOS".
#
#   tools/e2e/janusos.sh [OPTIONS]              build both, and run tools/e2e/run.py in an emulator of its own
#   tools/e2e/janusos.sh firmware [OPTIONS]     only build JanusOS, into OUT/firmware.tar
#   tools/e2e/janusos.sh test [OPTIONS]         only the test, with what is built already
#
#   --janusos COMMIT   another JanusOS than that of janusos.commit, as a full commit
#   --software         the watch in software in place of JanusOS, in the same emulator
#   --packages DIR     where test finds app-debug.apk and app-debug-androidTest.apk, OUT/packages if not given
#   --out DIR          for what is built, and what a failed test showed, in OUT/failed: out/janusos if not given
#   --work DIR         for what is fetched, some 3 GB, and kept for the next time: build/janusos if not given
#   --port PORT        of the emulator, even, 5600 if not given. Its radio is at PORT + 1000, its adb at PORT + 2
#   --jobs N           how much is built at once, as many as there are processors if not given
#
# Needs ANDROID_HOME with what `tools/sdk.sh emulator` puts there, /dev/kvm, a JDK, and what JanusOS needs of the system
# (its docs/development/getting-started.md, and the headers of GLib, libslirp and zlib for QEMU). It installs none of
# that. $E2E_PYTHON is the Python with requirements.txt, or one is made.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
origin=https://github.com/JanusOS-Project/JanusOS.git

stop() {
    echo "janusos.sh: $*" >&2
    exit 1
}
usage() {
    sed -n '4,23s/^# \{0,1\}//p' "$0"
    exit 2
}
# However it ends: nothing of its own goes on, and a failure says which JanusOS it was with
about='' radio=''
finish() {
    local code=$?
    [ -z "$radio" ] || end_emulator
    [ "$code" = 0 ] || echo "janusos.sh: FAILED${about:+: $about}" >&2
}
trap finish EXIT
# A name for a directory by what a file says, so that another version of it gets another one
mark() { sha256sum "$1" | cut -c1-12; }

mode=all
case ${1:-} in
firmware | test) mode=$1; shift ;;
esac
commit=$(grep -v '^#' "$here/janusos.commit")
out=$root/out/janusos work=$root/build/janusos packages='' port=5600 jobs=$(nproc) software=''
while [ $# -gt 0 ]; do
    case $1 in
    --software) software=yes; shift; continue ;;
    --janusos | --packages | --out | --work | --port | --jobs) [ -n "${2:-}" ] || usage ;;
    *) usage ;;
    esac
    case $1 in
    --janusos) commit=$2 ;;
    --packages) packages=$2 ;;
    --out) out=$2 ;;
    --work) work=$2 ;;
    --port) port=$2 ;;
    --jobs) jobs=$2 ;;
    esac
    shift 2
done
# A branch or a short name may be another commit tomorrow
[[ $commit =~ ^[0-9a-f]{40}$ ]] || stop "'$commit' is no full commit of JanusOS"
mkdir -p "$out" "$work"
out=$(cd "$out" && pwd) work=$(cd "$work" && pwd)
packages=${packages:-$out/packages}

# JanusOS with a radio and the companion, as `.github/ci.sh phone whole` there builds it
firmware() {
    local tree=$work/$commit pause
    about="building JanusOS $commit"
    echo "== $about"
    if [ "$(git -C "$tree" rev-parse --verify --quiet HEAD 2>/dev/null)" != "$commit" ]; then
        git init --quiet "$tree"
        git -C "$tree" fetch --quiet --depth=1 "$origin" "$commit" ||
            stop "no JanusOS $commit from $origin. If the network is well, its branch was rewritten or deleted"
        git -C "$tree" checkout --quiet --detach "$commit"
    fi
    local setup=$tree/.github/actions/setup
    local gcc qemu
    gcc=$work/gcc-$(mark "$setup/toolchain.sh")
    qemu=$work/qemu-$(mark "$setup/qemu.sh")
    "$setup/toolchain.sh" "$gcc"
    JOBS=$jobs "$setup/qemu.sh" "$qemu"
    (
        cd "$tree"
        if [ ! -e .venv/whole ]; then
            # It goes on from where a failed download stopped it
            for pause in 10 30 60 0; do
                WEST_UPDATE_OPTIONS='--narrow -o=--depth=1' tools/setup.sh && break
                [ "$pause" != 0 ] || stop 'the workspace of JanusOS is not whole'
                sleep "$pause"
            done
            touch .venv/whole
        fi
        # shellcheck source=/dev/null # made by setup.sh
        . .venv/bin/activate
        export ZEPHYR_BASE=$tree/third_party/zephyr ZEPHYR_TOOLCHAIN_VARIANT=gnuarmemb GNUARMEMB_TOOLCHAIN_PATH=$gcc
        rm -rf build
        west build -o=-j"$jobs" -b mps2/an521/cpu0/janus -d build/e2e main -- \
            "-DEXTRA_CONF_FILE=$tree/main/boards/mps2_radio.conf;$tree/main/companion.conf" -DCONFIG_JANUS_LOGRAM=y \
            "-DEXTRA_DTC_OVERLAY_FILE=$tree/main/boards/mps2_radio.overlay;$tree/tests/support/log_ram.overlay"
    ) </dev/null
    # All that the simulator needs of a build, where it looks for it. In one file, as a workflow's artifact forgets what
    # can be run
    cp "$qemu/bin/qemu-system-arm" "$tree/build/e2e"
    echo "$commit" >"$tree/build/e2e/commit"
    tar -C "$tree/build/e2e" -cf "$out/firmware.tar" \
        bridge/janus_bridge zephyr/zephyr.elf sys.img qemu-system-arm commit
    # What stays in WORK is only what was fetched, and QEMU: a workflow keeps it for the next run
    rm -rf "$tree/build"
}

app() {
    about='building the app'
    (cd "$root" && ./gradlew --max-workers="$jobs" assembleDebug :app:assembleDebugAndroidTest </dev/null)
    mkdir -p "$packages"
    cp "$root/app/build/outputs/apk/debug/app-debug.apk" \
        "$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$packages"
}

busy() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }

# An emulator, a radio and an adb that nobody else has: JanusOS in QEMU always has the same address
own_emulator() {
    local one
    for one in "$port" $((port + 1)) $((port + 2)) $((port + 1000)); do
        ! busy "$one" || stop "somebody uses port $one. Give another --port"
    done
    radio=$(mktemp -d /tmp/janus-e2e.XXXXXX)
    export XDG_RUNTIME_DIR=$radio TMPDIR=$radio NETSIM_HCI_PORT=$((port + 1000))
    # adb would also take the emulators of others, whose ports it knows
    export ANDROID_ADB_SERVER_PORT=$((port + 2)) ADB_LOCAL_TRANSPORT_MAX_PORT=5554
    # As it is on its first day, each time
    export ANDROID_AVD_HOME=$work/avd-$port
    rm -rf "$ANDROID_AVD_HOME"
    "$root/tools/emulator.sh" start "$port"
}

end_emulator() {
    "$root/tools/emulator.sh" stop "$port" || true
    for _ in $(seq 30); do
        busy "$port" || break
        sleep 1
    done
    adb kill-server || true
    rm -rf "${radio:?}" "${ANDROID_AVD_HOME:?}"
}

run() {
    local against firmware python=${E2E_PYTHON:-}
    : "${ANDROID_HOME:?says where the SDK is}"
    export PATH=$ANDROID_HOME/platform-tools:$PATH
    if [ -n "$software" ]; then
        against=()
        about="the app against the watch in software"
    else
        firmware=$work/firmware-$port
        rm -rf "$firmware"
        mkdir "$firmware"
        tar -C "$firmware" -xf "$out/firmware.tar"
        commit=$(cat "$firmware/commit")
        against=(--janusos "$firmware")
        export PATH=$firmware:$PATH
        about="the app against JanusOS $commit"
    fi
    echo "== $about"
    if [ -z "$python" ]; then
        python=$work/python-$(mark "$here/requirements.txt")
        [ -e "$python/whole" ] || {
            python3 -m venv --clear "$python"
            "$python/bin/pip" install --quiet --disable-pip-version-check --requirement "$here/requirements.txt"
            touch "$python/whole"
        }
        python=$python/bin/python
    fi
    own_emulator
    rm -rf "$out/failed"
    "$python" "$here/run.py" --serial "emulator-$port" --hci "tcp-client:127.0.0.1:$NETSIM_HCI_PORT" \
        --apk "$packages/app-debug.apk" --player "$packages/app-debug-androidTest.apk" "${against[@]}" || {
        "$root/tools/emulator.sh" look "$out/failed" "$port" || true
        exit 1
    }
}

case $mode in
all)
    [ -n "$software" ] || firmware
    app
    run
    ;;
firmware) firmware ;;
test) run ;;
esac
