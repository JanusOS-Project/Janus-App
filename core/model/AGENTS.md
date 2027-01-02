# The model

What a watch is and does, and the interfaces between all other modules. Types and promises, no behavior: a
function with a body does not belong here. [Architecture](../../docs/architecture.md#the-interfaces) says who
implements what.

| File | Has |
| --- | --- |
| `Watch.kt` | The watch and what it tells: identity, battery, today, settings, `Ability` |
| `Link.kt` | The states of radio, link, sync and pairing, `Problem` and `Outcome` |
| `WatchCenter.kt` | What the interface may see and want |
| `Driver.kt` | `WatchDriver` and `WatchSession`: what a protocol can do |
| `Radio.kt` | Finding a watch, the pipe to it, and `LinkException` |
| `WatchLoan.kt`, `SerialRadio.kt` | The watch's one connection, lent to somebody who needs it for its serial service, and that service |
| `BrowserLoan.kt` | The same loan for a browser on this phone |
| `Firmware.kt` | A program for the RAM of a watch: the file, the watches it can go to, how far it is and how it ended |
| `AppSettings.kt` | What the user has decided about this app |
| `Updates.kt` | Whether there are newer versions, why nobody can tell, and the list and the store behind it |
| `History.kt` | The steps and the heart rate, the position in each, and the stores that outlive the process |
| `PhoneClock.kt`, `PhoneLanguage.kt` | The time a watch is set by, and the language it shall speak |
| `PhoneMedia.kt` | What the phone plays, its cover, and what one can have the player do |

- All modules but `core:protocol` and `ui:glass` see this. A name, a type or a promise that changes is a
  decision for all of them: write it into [`docs/`](../../docs/README.md) first.
- `WatchSnapshot.abilities` is null as long as the watch has not said what it can do, and a set, also an empty
  one, once it has. The store keeps it with the known watch.
- `Ability.HEART` is in that set only once the watch has given its heart rate. A session has it as soon as the
  watch can be asked, as no watch says in its greeting whether it has the sensor.
- Null is "this watch does not have it" or "not heard yet". There is no 0, no empty text and no example in its
  place, as a screen could not tell them apart.
- Say nothing about how. No number of a service, no Bluetooth address, no Android type: a `WatchId` is read only
  by the radio that made it.
- Below `WatchCenter` a watch that is away or refuses is a `LinkException` with a `Problem`. `WatchCenter`
  itself does not throw for it: it is an `Outcome` or a state.
- A new `Problem` is one more thing for a user to understand. Add it only if there is something else to do about
  it than about those that exist. `Problem.words` in `ui:screens` then needs its words.
- `WatchSession.events` has all the watch says in the order it said it, also what a function has returned. Who
  keeps the last one has the truth. An implementation that gives an answer only to its caller breaks that.
- KDoc is part of the interface: unit, limit, what null means, which thread, and who gives up when.

## Verification

There is nothing to run here, and no test. What is promised is tested where it is kept:
`./gradlew :core:watch:test :testing:fakes:test`, and `testDebugUnitTest` of the modules in `platform`.
A changed type is built with `./gradlew assembleDebug`, which has all modules.
