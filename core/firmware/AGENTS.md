# Firmware for a watch

Reads a file with a program, and sends it into the RAM of a watch: [a program in
RAM](../../docs/architecture.md#a-program-in-ram). What is said to the watch is decided by the library of the web page
in [`webota`](../../webota/AGENTS.md), which runs here in a script engine. This module gives it all that a script
does not have.

| File | Owns |
| --- | --- |
| `RamRunner.kt` | `FirmwareRunner`: what a file is, which watches there are, the one task at a time |
| `Passage.kt` | One program on its way to one watch: connecting, connecting again, and what the script says in the words of the model |
| `Finder.kt` | Which of the programs around may be that of our watch after a restart |
| `Host.kt` | The object `phone` of the script: events, timers, the radio, the file |
| `Vault.kt` | The cryptography. A key is a number to the script |
| `Engine.kt` | The engine, its limits, its thread, and where scripts are found |
| `firmware/start.js` | Makes the host that `webota/lib/host.js` wants of `phone`, and is the only script that knows both |
| `firmware/crypto.js` | The part of Web Crypto that the library calls, over the vault |

- What is in a frame, what follows on what, and what a watch may refuse is the library's. Never decide it in Kotlin,
  and never repair the library here: [change it where it belongs](../../webota/AGENTS.md#bring-a-new-version).
- What a script does comes to it as one event after the other, and all of it, in Kotlin too, runs on the thread of the
  engine. The last event is `end`. A task that ends without it hangs, as the engine waits for the open call.
- One engine for one task, with a limit to its memory and its stack. The file comes from the user and may be anything.
- The library is told neither which watch the user has nor which ones have a release. Both are for what is installed, and
  a program for the RAM must not wait for a list from the network.
- Once all of it is sent an address means nothing, as what comes up has a new one: by its name alone it is a guess, and
  the key that passes over the restart is the proof. Without the proof the end is `Silent`.
- What is said at the end about the watch has to be true. `WatchAfter.UNKNOWN` is an answer, a guess is none.
- A stop is asked for and not done: the script brings the watch back first. Only once nothing can be stopped any more
  does it end at once.
- No key, no address and no file name in a log. The library's words for a reason may be there.

## Verification

`./gradlew :core:firmware:test` runs in virtual time. `RecordingsTest` plays all recordings of the library, also the
whole way of a program with the app's own cryptography, and compares each byte, `RunnerTest` is a watch in memory with what can go wrong on the way, and loses the connection
at every frame, `WatchesTest` asks the library about each kind of watch, `PairedTest` has the companion's connection beside it. The tests use the engine for a computer. On a
device the same version of it runs [end to end](../../docs/testing.md#end-to-end).
