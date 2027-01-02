# End to end

The app in the Android emulator against a watch on the emulator's virtual radio. How to run
it: [testing](../../docs/testing.md#end-to-end).

- `run.py` drives the phone and has the steps, one method each, in the order they
  are written in. A step begins where the one before has ended.
- It touches the app through `DebugProvider` and system dialogs through what is on the
  screen, so that the app may look as it likes. Only `step_pair_by_hand` goes through the
  app's own screens, by their English texts.
- A step that gives the phone another language, zone or state puts it back, also when it fails. The texts that are
  looked for are in English.
- `watch.py` says what a step may ask of a watch. A step that needs more extends the class
  `Watch` there, and then each of its kinds:
  - `FakeWatch` in `run.py` runs `fakewatch.py`: Bumble with the specification's rules.
  - `QemuWatch` in `qemuwatch.py` runs JanusOS in QEMU, and reads its console.
  - `QemuChain` there runs Janus Boot Manager and JanusOS one after the other, on one flash, as a watch does.
- `janusos.sh` runs the app against JanusOS from the two repositories alone. It calls JanusOS's own scripts for the
  compiler, for QEMU and for its workspace, and repeats none of them. Only the options of the build are here as
  well: they are those of `.github/ci.sh phone whole` there.
- `janusos.commit` is the JanusOS that the app is held to, as a full commit. Change it when the specification is
  copied again (`tools/spec.py pull`), when a JanusOS is released, to the commit of its tag, and when a step needs
  something newer. Run `janusos.sh` with it first, and commit it alone or with what needs it. A commit that is
  merged stays good when its branch goes. One that was rewritten is gone, and the script then says so.
- `newest.py` chooses the JanusOS of the nightly workflow. `newest_test.py`, a part of `./gradlew check`, sees it choose.
- A step does not ask which watch it has. The one exception is what a watch cannot do at
  all, which is a property of `Watch`, like `restarts`, or `screen`: JanusOS has one, and a finger and the crown
  that go by the names in the markup of its pages and by its English texts.
- A step that asks something outside of this computer does so only with `--live`, as the one for the list of versions.
- A step with a program for the RAM does nothing with a watch that takes none (`memory`).
- `--player` is the package of `app/src/androidTest` with `TestPlayer`, another app that plays music. Steps
  with music go by `has_music`: without the player, or with a watch that takes no music, they do nothing.
- The radio is shared by everyone on the machine. Know your watch by its address, and
  never by its name. That of `FakeWatch` is new in each run. JanusOS in QEMU always has
  the same one, so only one of them can be on the radio, and the phone may have a
  key from the run before (`known`).
- `jcp.py` is a copy of `tools/companion/jcp.py` in JanusOS. Copy it again when the
  specification changes, and do not edit it.
- Wait for a state, not for a time. A sleep is right only where nothing shall happen.
