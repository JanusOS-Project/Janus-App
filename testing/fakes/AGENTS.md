# Watches that are not there

For tests, for previews and for the demo mode of a debug build. No release contains it.

| Class | Is |
| --- | --- |
| `FakeWatch` | A watch in memory that speaks the real protocol, with a `script` of what goes wrong. It can be one without a heart rate sensor (`heartSensor`), or from before the heart rate (`activityVersion`) |
| `FakeRadio`, `FakeLink` | The way to it, which can be lost at any packet |
| `FakeSerialWatch`, `FakeSerialRadio` | The serial service of a watch, with JanusOS and the boot manager behind it and a `script` of what goes wrong. With a `FakeWatch` it is one watch with both services |
| `MadeProgram` | A program that is none, in the file it would come in |
| `FakePhoneClock` | A clock that goes with virtual time, and a phone that sleeps |
| `FakePhoneLanguage` | What the phone speaks, and a change of it that nobody tells of |
| `FakePhoneMedia` | A player on the phone, and whether the app may see it |
| `FakeReleaseSource` | The network behind the list of releases: what it answers, and how often it was asked |
| `InMemoryHistoryStore`, `InMemoryKnownWatchStore`, `InMemoryAppSettings`, `InMemoryUpdateStore` | Stores, and the rule the real ones are compared with |
| `PlayWatchCenter` | A `WatchCenter` that plays a scene for screens, without any protocol, and the `BrowserLoan` of its watch |
| `PlayFirmware` | A `FirmwareRunner` whose steps are set by whoever shows them, with those worth a picture by name |
| `PlayUpdates` | An `Updates` that shows a state, with one of each kind by name |
| `PlayScene` | The scenes by name: `PlayScene.named` |

- `FakeWatch` does what the [specification](../../spec/protocol.md) says, also where that is a
  nuisance to the app. When the specification changes, change it first and watch the
  tests of `core:watch` fail.
- Nothing here knows a test framework. Time and scope come from outside.
- What it plays is made up: no data of a real person.
- A new state of a screen gets a scene, so that the pictures, the demo and the tests on
  a device all have it.

## Verification

`./gradlew :testing:fakes:test` runs the play watch. The rest is tested by those that use it.
