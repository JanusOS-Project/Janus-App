# Testing

| Level | Where | Needs |
| --- | --- | --- |
| Links between documents, an `AGENTS.md` for each module, the copies of the specification and of the web page's library | `tools/docs.py`, `tools/spec.py`, `tools/webota.py` | Python |
| Which JanusOS is the newest | `tools/e2e/newest_test.py` | Python, git |
| What signs, reads and publishes a release | `tools/release/test_release.py` | Python, a JDK, the SDK's build tools |
| Protocol against the conformance vectors | `core:protocol` | JVM |
| Connection, sync and adapter against a watch in memory, with virtual time | `core:watch` | JVM |
| A program in RAM: the web page's library byte by byte in the app's engine, and a watch in memory that is lost at every frame | `core:firmware` | JVM |
| Newer versions: the list of releases, which one is newer, when to look and what to tell, with virtual time | `core:updates` | JVM |
| Bluetooth against a system and a watch that are played | `platform:bluetooth` | JVM with Robolectric |
| Database and preferences | `platform:storage` | JVM with Robolectric |
| The one request to the network, against a server on this computer that cuts, lies and is slow | `platform:updates` | JVM with Robolectric |
| Controls and pages used by a finger, a keyboard and TalkBack | `ui:glass`, `ui:screens` | JVM with Robolectric |
| No page, sheet or closed row tells of what the watch does not have | `HiddenTest` in `ui:screens` | JVM with Robolectric |
| Components and screens, as screenshots | `ui:glass`, `ui:screens` | JVM with Robolectric |
| The tables of the [design](design.md) against the theme, contrast, nothing drawn at rest | `ui:glass` | JVM with Robolectric |
| The service, permissions and ringing | `app`, `test` | JVM with Robolectric |
| Players, titles that turn into lyrics, covers | `platform:media` | JVM with Robolectric |
| The app on a device with a play watch, and the media sessions of a real Android | `app`, `androidTest` | Emulator |
| The app against a watch, over Bluetooth | [End to end](#end-to-end) | Emulator, Bumble or QEMU |
| The release, signed and shrunk, used by its screens | [`trial.py`](../tools/release/trial.py) | Emulator, Bumble |

`./gradlew check` runs all but the last three, lint, the style, the two copies, the links in the
documents, the tests of the release scripts, and whether the licences page has every library of the
release. It needs no device. While you work, run only what you need: a module (`./gradlew :core:watch:test`,
`:ui:glass:check`), or a class with `--tests '*DesignTest*'` after `test` or `testDebugUnitTest`.

`./gradlew ktlintFormat` repairs the style.

## Pictures

Each picture is compared with the one in the repository:

| Made by | Is in | Shows |
| --- | --- | --- |
| `ComponentShots`, `SkyShots` in `ui:glass` | `src/test/screenshots` of the module | The material in its three forms, the backgrounds |
| `ControlShots` in `ui:glass` | The same | Each control in all its states, for the [design](design.md#controls) |
| `ScreenShots`, `IconShots` in `ui:screens` | `src/test/screenshots` of the module | Every screen in light, dark, Chinese, large text, and the icon |
| `ReadmeShots` in `ui:screens` | [`docs/images`](images/) | The pictures of the [README](../README.md), larger than the others |

After an intended change, record them with `./gradlew recordRoborazziDebug` and look at each one
before the commit. One that has changed without a reason you know is a fault. Those of the tests are
small, one pixel to a dp; `-Pjanus.shots.large` records them in full size to look at, not to commit.
What differs after a failure is in `build/outputs/roborazzi` of the module. On a computer without
fontconfig the test of a changed picture still fails, but with `Fontconfig head is null`: the comparison
could not be drawn.

What is played in them is made up, with no data of a person. The pictures of the README also show only what a
watch of today measures.

The glass is drawn by the same code and the same shaders in these tests as on a phone.
What moves is best seen in the gallery, the screens with a played watch and without
Bluetooth, on an emulator with Android 13 or newer:

```sh
./gradlew :ui:screens:installDebugAndroidTest
adb shell am start -n io.github.troymitchell.janus.screens.test/io.github.troymitchell.janus.screens.GalleryActivity --es scene welcome
```

The scenes are `home`, `welcome`, `off`, `blocked` and `ring`.

## Tools

`tools/sdk.sh build` puts the parts of the Android SDK that the build needs into
`ANDROID_HOME`, and `tools/sdk.sh emulator` also those for a device. It has its own version of Google's
installer, beside any other that is there, so that it does the same on every machine.
`tools/emulator.sh start [port]` starts an emulator without a window and waits until it is
up. `tools/emulator.sh stop [port]` ends it. It needs `/dev/kvm`.

## Demo mode

A debug build shows every state of the interface without a watch:

```sh
adb shell am start -n io.github.troymitchell.janus.debug/io.github.troymitchell.janus.MainActivity \
    --ez demo true --es state syncing
```

The id of a debug build ends in `.debug`, the names of its classes do not. It is called Janus Debug
and can be on a phone beside the release.

The names of the states are in `PlayScene.named` in `testing:fakes`: `connected`, which is the one without `--es state`,
`no-watch`, `bluetooth-off`, `not-allowed`, `no-bluetooth`, `off`, `searching`, `connecting`, `lent`, `with-browser`,
`syncing`, `low-battery`, `empty-history`, `full-year`, `ringing`, and `blocked-` with a name of `Problem`, as in
`blocked-key-refused`. The played watch has everything that the app knows. `plain` and `plain-searching` have nothing of
what only some watches have: no music, heart rate, quiet hours, choice of vibration or reminder to get up. `not-heard`
is known, but has not said yet what it has. `boot-manager` has a JanusOS that says which boot manager is beside it,
`boot-manager-unknown` one that cannot tell. All others have one from before 0.0.2, which says nothing of it.

`--es updates behind` is what the pages *App updates* and *Watch updates* have to say. The names are in
`PlayUpdates.named`. With `-a io.github.troymitchell.janus.debug.UPDATES` the app opens on the first, as by its
notification, and with `-a io.github.troymitchell.janus.debug.WATCH_UPDATES` on the second.

`--es firmware sending` adds the developer options, with a [program for the watch's
RAM](architecture.md#a-program-in-ram) in that step of its way. The names of the steps are in
`PlayFirmware.named`.

`./gradlew :app:connectedDebugAndroidTest` opens the app this way on a device, and answers the
system's questions for permissions and for Bluetooth. It installs the app afresh and
removes it at the end. With more than one device online it runs on all of them, also those that
somebody else is using. `ANDROID_SERIAL` picks one:

```sh
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
```

A test of the questions is skipped where the app is installed and allowed already.

`MediaTest` there gives the app the access to notifications and has another app play: `TestPlayer`, a media
session without a sound in the package of the tests. By hand, with both packages installed and once the app has
been connected to a watch that takes music, as [end to end](#end-to-end) has one:

```sh
adb shell cmd notification allow_listener \
    io.github.troymitchell.janus.debug/io.github.troymitchell.janus.media.MediaAccessService
adb shell am start-foreground-service \
    -n io.github.troymitchell.janus.debug.test/io.github.troymitchell.janus.player.TestPlayer --es line "'sung now'"
```

## End to end

[`tools/e2e/`](../tools/e2e/) runs the app in the Android emulator against a watch on the
emulator's virtual radio. Every line of the app and of Android's Bluetooth is in use, and
only the air is missing:

```mermaid
flowchart LR
    A["Janus in the Android emulator"] --- N["netsim, the virtual radio"]
    N ---|"HCI over TCP"| B["fakewatch.py on Bumble"]
    N ---|"HCI over TCP"| Q["JanusOS in QEMU"]
```

There are two watches to choose from, and the steps are the same:

| Watch | Good for | Needs |
| --- | --- | --- |
| `fakewatch.py`, a real Bluetooth stack in software with the rules of the [specification](../spec/protocol.md) | Every change here, and continuous integration | Python |
| JanusOS itself in QEMU, with its own Bluetooth host, services and storage | That the app and the firmware understand each other: before a release, and after a change of the protocol on either side | A build of the firmware |

### Against the watch in software

```sh
python3 -m venv ~/e2e && ~/e2e/bin/pip install -r tools/e2e/requirements.txt
tools/emulator.sh start
./gradlew assembleDebug :app:assembleDebugAndroidTest
~/e2e/bin/python tools/e2e/run.py --apk app/build/outputs/apk/debug/app-debug.apk \
    --player app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

It takes about seven minutes. It pairs, refuses and pairs again at once, copies the time and the history,
travels to another time zone, leaves the clock to the watch's user for a while, speaks another language,
has a heart rate measured, changes settings, plays music and steers it from the watch, finds the watch and the phone, loses the
connection in every way, lets go of the watch for a browser and takes it back, looks for newer versions without a
network, restarts and updates the app, replaces a key, and unpairs. Without `--player` nothing plays, and the steps
with music do nothing. `--live` also reads the real list of versions, with the one request the app has, so the emulator
needs the network then. `--reboot` also restarts the phone. `--serial` names another emulator than the one on port
5554. The screen has half its resolution meanwhile, as an emulator without a graphics card needs a second for a whole
one.

The step for the language changes that of the whole phone, to Chinese, to French and back to English. Android has
no command for it. The debug build has a small program, `SystemLanguage`, that the shell of adb runs out of the
installed package, with the shell's own permission: the app has none for it and never runs it. The change is there
at once, as from the page of the system's settings, and the phone does not restart. The step ends in English
also when it fails, as others look for English texts. To do it by hand:

```sh
adb shell 'CLASSPATH=$(pm path io.github.troymitchell.janus.debug | cut -d: -f2) \
    app_process / io.github.troymitchell.janus.SystemLanguage zh-CN'
```

### Against JanusOS

[`janusos.sh`](../tools/e2e/janusos.sh) does it all, here and in continuous integration alike: it fetches JanusOS
with its compiler and QEMU, builds it with a radio and the companion, builds the app, starts an emulator with a
radio of its own, and runs the steps:

```sh
tools/e2e/janusos.sh
```

It goes by the commit in [`janusos.commit`](../tools/e2e/janusos.commit), so that the same app has the same result
tomorrow. `--janusos` names another one, and `--software` takes the watch in software instead, in the same emulator.
What is fetched is some 3 GB in `build/janusos`, and is kept for the next time. The top of the script has the other
options and what it needs of the system, as it installs nothing there. It stops if somebody uses its ports, and
leaves alone every emulator, radio and adb that is there already.

The test starts the simulator with a flash of its own, answers on the watch as its user would, and also has the watch
restart in the middle. It takes about nine minutes. This watch has a screen, so a finger and the crown also go over its
own page of the player. Between the firmware and its controller sits a small relay, which can take the watch
out of range: the emulator's radio has no way to do that from outside.

With a JanusOS that you build yourself, as the firmware's `docs/development/testing.md` says under "A phone for QEMU",
where the build is called `phone`, name that directory. `qemu-system-arm` has to be in the `PATH`, in the version
that JanusOS's own `.github/actions/setup/qemu.sh` builds:

```sh
~/e2e/bin/python tools/e2e/run.py --apk app/build/outputs/apk/debug/app-debug.apk \
    --player app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk --janusos ~/janus/build/phone
```

### A program in RAM

For [a program in RAM](architecture.md#a-program-in-ram) the watch also needs its boot manager. `--jbm` and
`--program` give it one: after each reset the boot manager runs first, starts the JanusOS that is installed or
shows its menu, and gives way to what it takes into the RAM. QEMU cannot run a program out of its own memory,
so the test compares what came in with the build it is of, and starts that. It runs on the flash of the watch, and
has to leave that as it was, to the last byte. The boot manager is on that flash as well, as it is after it has taken
a watch over: so JanusOS says which one is beside it, and the app has to know the same.

The steps at the end then load the program from the installed JanusOS of the paired watch, from the menu of the
boot manager, while another one runs, and on a watch that has the boot manager alone. They also restart the watch,
stop a program on its way, and lose the connection. Each time the program has to be at an address that nobody has
seen before, and the boot manager at one of its own while a phone is paired. Whenever the installed JanusOS runs
again, the phone has to find it by itself, with the key it had. All that takes another eleven minutes.

Build the three in the firmware's repository. The program is a RAM image, `docs/development/ram-image.md` there,
whose version ends in `+ram`. [`log_ram.overlay`](../tools/e2e/log_ram.overlay) is for the key that passes from one
program to the next, and the log level for the checksum of what came in. `keys.py` fetches SiFli's public example
keys, without which there is no package:

```sh
radio=main/boards/mps2_radio
kept="$PWD/$radio.overlay;$PWD/jbm/boards/mps2_chain.overlay;$HOME/janus-app/tools/e2e/log_ram.overlay"
janusos=(-DEXTRA_CONF_FILE="$PWD/$radio.conf;$PWD/main/companion.conf" -DCONFIG_JANUS_LOGRAM=y)
manager=(-DEXTRA_CONF_FILE="$PWD/jbm/boards/mps2_radio.conf" -DCONFIG_JANUS_LOGRAM=y -DCONFIG_JBM_RAM_LOG_LEVEL=4
         -DCONFIG_JANUS_LINK_TEST_ANSWER=y -DCONFIG_BT_PERIPHERAL_PREFER_L2CAP_CPUP=y)
board=mps2/an521/cpu0/janus
west build -b $board -d build/phone main -- "${janusos[@]}" -DEXTRA_DTC_OVERLAY_FILE="$kept"
west build -b $board -d build/jbm jbm -- "${manager[@]}" -DEXTRA_DTC_OVERLAY_FILE="$kept"
west build -b $board -d build/ram main -- "${janusos[@]}" -DEXTRA_DTC_OVERLAY_FILE="$kept" \
    -DJANUS_RAM_IMAGE=ON -DCONFIG_JANUS_VERSION='"0.9.0"'
python3 -I tools/release/keys.py build/keys
node tools/webota/mkpkg.mjs --ram build/ram/zephyr/zephyr.bin --keys build/keys -o program.zip
```

Then add `--jbm ~/janus/build/jbm --program ~/janus/build/ram ~/janus/program.zip` to the line above.

### Good to know

netsim is one process for all emulators of a user, with one port (6402) where each
connection is another controller. Everything on it hears everything else, so a test knows
its watch by the address. JanusOS in QEMU always has the same address: run one of them at
a time, or give your emulator a radio of its own. An emulator looks for a running one in `TMPDIR` if that is
set, else in `XDG_RUNTIME_DIR`, and starts one if there is none:

```sh
mkdir -p ~/e2e-radio
XDG_RUNTIME_DIR=~/e2e-radio TMPDIR=~/e2e-radio ANDROID_AVD_HOME=~/e2e-radio NETSIM_HCI_PORT=6502 \
    tools/emulator.sh start 5600
~/e2e/bin/python tools/e2e/run.py --serial emulator-5600 --hci tcp-client:127.0.0.1:6502 ...
```

To look by hand, ask the app for its state or for work:

```sh
adb shell content call --uri content://io.github.troymitchell.janus.debug --method state
```

What this cannot show: range, interference, battery life, the pairing dialogs of phone makers, what the
players that people use write into a title, and how the glass feels in the hand. The emulator runs Android 16.
What older versions do with a refused key is only played in the unit tests.

## With a phone and a watch

What no emulator shows of [a program in RAM](architecture.md#a-program-in-ram), in the order to do it. Nothing here
writes to the flash of the watch. It takes a watch with JanusOS and the Janus Boot Manager of a release, and from the
same release `janus-<model>-<version>-ram.zip`, or a RAM image of your own: `docs/development/ram-image.md` in the
firmware's repository. Its version ends in `+ram`. Best is a phone with Android 16 and one with 12 to 15, each through
all of it.

| | Do | Look for |
| --- | --- | --- |
| 1 | Pair the watch. Turn on the developer options, open *Load a program into RAM* and choose the package, once from the downloads and once out of another app for files | Its version, the model by its name, and your watch as the one it goes to |
| 2 | *Load*, and keep the phone in the hand | No number on either side. The percent goes on evenly, and the phone's screen stays on. Write down how long it takes. At the end the app and the watch say the same version |
| 3 | Open Android's page for Bluetooth, then the app's first page | The watch is there once, and still paired. The app looks for it, and does not ask to pair again |
| 4 | Restart the watch by its own menu | The installed JanusOS is back. The phone connects by itself, without a question, also with Android 12 to 15: that is where a good key may be lost |
| 5 | Load it again. In the middle lock the phone for a while, then press *Stop* in the notification | It goes on behind the lock. After the stop JanusOS runs again on the watch, and the app says so |
| 6 | Load it again. In the middle carry the watch out of range, and come back after half a minute | The app says that the connection was lost, and how the watch is. The watch shows the same |
| 7 | Have the watch forget the phone, in its own settings, and leave the pairing in Android. Load the package | Android 16: the app says that Android still has a pairing, and what to do. Android 12 to 15: the next attempt gets through, with a number that is the same on both sides |
| 8 | Pair again, and have the watch forget the phone again. Put the watch into its boot manager with the web page on a computer, then load to *Janus Boot Manager* in the list | Android asks a program for a key that has no code for keys. Either the connection holds and there is a number, or the app says the same as in 7. Nothing hangs |
| 9 | Unpair the watch on both sides, and load the package by *About this app*. Refuse the number on the watch, then try again and allow it. Once it runs, load it again to that *JanusOS* and stop in the middle, then a third time to the end. Pair the phone with what runs, and restart the watch | After the refusal the app does not ask again by itself. After the stop it finds the installed JanusOS and says that it runs. What runs from RAM pairs as a new watch, and is gone with the restart. Once it is unpaired, the installed JanusOS pairs as ever |
| 10 | Take a watch of a model that nobody knows, with the boot manager alone, and load a program made for it | The model as the package has it. A number, and the program runs. After a restart the watch is in its boot manager again |

What no emulator shows of [the search](architecture.md#the-life-of-a-connection) for a watch that saves power. It takes
a paired watch with a dark screen:

| | Do | Look for |
| --- | --- | --- |
| 1 | Turn Bluetooth of the phone off for a minute and on again, with the app open and the watch dark | Connected within a few seconds. Note how long, ten times |
| 2 | The same with the app closed | Connected too, but it may take half a minute |
| 3 | Take the watch away until it is lost, and wait for ten minutes with the app closed. Bring it back, dark, and open the app | Connected within a few seconds of opening it |
| 4 | With the watch away open and leave the app ten times in half a minute, then bring the watch back with the app open | Connected within a few seconds. `adb logcat` has no word of the system that Janus scans too frequently |

What no emulator shows of the two pages about [updates](architecture.md#updates). Here the watch is written to, by the
web page and not by the app. It takes a phone with Chrome, on battery and with a screen that goes off as always, a watch
with a release that is older than the newest one, and the app with that watch paired:

| | Do | Look for |
| --- | --- | --- |
| 1 | On the page of the watch open *Watch updates*, and *App updates* in the app's group. *Look now* on one of them | The first has the two versions of the watch and the second that of the app. The newer ones are those of the install page. Both pages have the time of the one look, and the mark of a row goes once its own page was open |
| 2 | *Watch updates*, *Update the watch*, read the steps, *Open the page* | Chrome opens, also if another browser is the phone's own. The watch says that no phone is connected |
| 3 | On the page *Update or repair*, and choose the watch | The page finds it at once, on the first try |
| 4 | Let it install to the end, with the screen going off once. Then back to Janus, and *Connect again* | The card says that the watch is with the browser. The watch is connected within a few seconds, without a new pairing, and *Watch updates* has its new version |
| 5 | Go to the page once more, and take the watch back by *Connect again* in the notification | The same |
| 6 | The same way again, but do not come back. Leave the phone alone for 40 minutes | The watch is connected again by itself after half an hour, or later if the phone slept: the timer stands still while its processor does. Note how much later |
| 7 | The same way again. *Force stop* Janus on its page in Android's settings, and open it | The watch is connected again without a word |
| 8 | Turn off *Stay connected*, go to the page and come back | The page finds the watch. The app does not connect by itself afterwards, and shows no card |
| 9 | Turn off Chrome in Android's settings, and go to the page | Another browser opens, or the app says that none did and has the address to share. In the second case the watch stays connected |
| 10 | *Share the address* | It arrives as text, in whatever app you choose |
| 11 | With a fresh installation turn on *Look once a day* on one of the pages | Android asks for notifications only now. With *No* the switch stays on, and the pages and the dot still work. The switch of the other page is still off |
| 12 | With both switches on and something newer of both that you have not seen: close the app, and let the watch connect a day later | Two notifications, without a sound, one for Janus and one for the watch. Each opens its own page and leaves the other one there, and neither is there again tomorrow |
| 13 | Install 0.0.3, turn on *Look once a day*, and update to this version | The switch is on on both pages, and each can be turned off alone |

## In continuous integration

[`ci.yml`](../.github/workflows/ci.yml) runs for each push to `main` and to a branch `dev/...`, for each pull
request, by hand, and as a part of a [release](release.md):

| Job | What it runs |
| --- | --- |
| Check and build | `./gradlew check`, then both packages, once |
| Tests on a device | With these packages, in an emulator: `app/src/androidTest` by `tools/device-tests.sh`, then `tools/e2e/run.py` |
| JanusOS, two jobs | [`janusos.yml`](../.github/workflows/janusos.yml): `tools/e2e/janusos.sh firmware` builds JanusOS, and `janusos.sh test` runs the app [against it](#against-janusos), with these packages |

The jobs with JanusOS are not in the run of a release, and so cannot stop one.

[`release.yml`](../.github/workflows/release.yml) goes on with the same packages:
[what each of its jobs stops](release.md#what-each-job-stops). The packages, the release unsigned, are kept
for 14 days in the artifact `packages`, the reports of a failed check in `failed-check`, and the screen and
the log of a device that failed in `failed-device`, or `failed-janusos` against JanusOS. What JanusOS is built with is kept
from one run to the next, by the commit of it. JanusOS itself is compiled each time.

Actions are pinned by commit. The checksum of the Gradle wrapper is checked before it runs, and the
wrapper checks that of the Gradle it fetches.

### Each night

[`nightly.yml`](../.github/workflows/nightly.yml) builds the app of `main` and runs it against the newest JanusOS in
development: the branch `dev/v*` with the highest version, or `main` once that has all of it
([`newest.py`](../tools/e2e/newest.py)). It is how this side hears of a change over there before the commit in
`janusos.commit` is changed. Nothing waits for it, and a failure may also be a page of the watch that has other words
by now. The names of its jobs have the commit, and `tools/e2e/janusos.sh --janusos <commit>` repeats it. GitHub may start it
hours late. By hand it takes any commit, such as one that is about to be merged in JanusOS.

### On your own machine

[act](https://nektosact.com) runs the workflows in containers like GitHub's, with docker, `/dev/kvm` and the
image `ghcr.io/catthehacker/ubuntu:act-24.04`. [`act.sh`](../.github/act.sh) gives it the options they need.
Nothing is published, whatever the workflow:

```sh
docker pull ghcr.io/catthehacker/ubuntu:act-24.04
.github/act.sh ci                       # as a push to main
.github/act.sh ci --job check           # only the first job
.github/act.sh nightly                  # against the newest JanusOS
.github/act.sh release                  # a rehearsal, as started by hand
```

A release needs a clone with the tag in it. The tag never comes into your repository that way, and `act.sh` makes
a key for the run:

```sh
git clone -b main . ../janus-rehearsal
git -C ../janus-rehearsal tag v0.0.1
.github/act.sh -C ../janus-rehearsal -w build/act release v0.0.1
```

act takes the tree as it is, with changes that are not committed. `prepare.py` stops at those, so commit them
in the clone. A job with an emulator fetches 6 GB, which are gone with its container. `SDK` and `LIBRARIES` in the
environment save that and the libraries, as the top of `act.sh` says.

What differs from GitHub:

- GitHub's machines have an SDK already, with an installer of another version, and in act there is none. `SDK` can name
  one like theirs, with such an installer in `cmdline-tools/latest`: no script may use it.
- act 0.2.99 cannot keep artifacts: its server allows an upload and then refuses it. The files go through a
  directory outside the containers instead, `handover` in act's work directory, where they can be
  looked at after the run ([`handover`](../.github/actions/handover/action.yml)).
- The last job of a release lists the files and the text it would publish. The certificate is `***` there: act
  hides every line of the throw-away key's file.
- The environment `release`, the rules for branches and tags, and the permissions of the token are GitHub's.
  Only a run there proves them.
