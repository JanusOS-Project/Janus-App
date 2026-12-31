# Bluetooth

Everything Android knows of Bluetooth LE: looking for watches, pairing, and a
`PacketPipe` over GATT. Whoever holds the pipe cannot tell it from one in memory.

| File | Owns |
| --- | --- |
| `AndroidRadio.kt` | The state of the adapter, the scans, the way from an address to a link |
| `AndroidSerialRadio.kt` | The same for the serial service, by which JanusOS and the boot manager take programs |
| `GattPipe.kt` | A connection and its pipe: one GATT operation at a time, and why it ended |
| `GattLink.kt` | The order from contact to pipe for the companion, and refused keys |
| `SerialLink.kt` | The same for the serial service, which has no key |
| `Gatt.kt` | What a pipe needs of the system, as interfaces without its types |
| `AndroidGatt.kt`, `AndroidBond.kt` | The system's calls and broadcasts behind them, without decisions |
| `PipeService.kt` | The identifiers of the two services, and what `Info` says |
| `Scanner.kt` | One scan, from its start until it is no longer wanted |
| `ScanStarts.kt` | How many scans the app has begun, and whether there is room for one more |
| `Nearby.kt` | The list for the pairing screen: names, order, who has gone |

- Decisions live in `GattLink`, `SerialLink` and `Nearby`, behind interfaces that a test can play.
  `AndroidGatt` and `AndroidBond` only pass on what the system says: they run
  on a device alone.
- Android forgets a second GATT operation without a word. All of them go through
  `operation()`.
- An operation that fails is often the first word of a connection that ends, and only the
  end knows the reason. Give up with `fail()`, which waits a moment for it.
- The system refuses a scan in silence when an app has begun too many: five in half a minute.
  `ScanStarts.take()` comes before every scan, and there is one `ScanStarts` for both radios. It knows
  nothing of the process before this one, so `Scanner.results()` asks again until it knows that the
  scan runs. Start none without the two.
- To change how hard a scan looks is to begin another. `awaitNearby` lets the one before go on until
  there is room, so that a watch is never missed meanwhile.
- Connect to nothing that has not advertised the wanted service since the
  start of the process. The boot manager of the watch has the same address and no companion
  service, and the serial service only counts with one of our two names: the firmware of the maker has it too.
- The two radios know nothing of each other. Who may use which is decided by the loan in
  [`core:watch`](../../core/watch/AGENTS.md).
- Read what the watch is before a dialog appears on two screens.
- Ask for permissions in `app`. A permission that is taken back is a state here, not
  a crash.
- An address and a name go into no log.

## The key

The watch may have lost its key, and the systems differ in what they do then:

- Up to Android 15 the system drops its own key when the watch refuses it. An app has no
  other way to be rid of it.
- From Android 16 on it keeps the key, hangs up and says so in a broadcast. An app may
  remove it only for a watch that is associated with it in the companion device
  manager. That is one more dialog, so `AndroidBond` asks for it when there is
  a key to replace, and not at the first pairing. The association stays until the
  user unpairs.

A system with a key for an address encrypts by itself a moment after it has connected, for the serial service too, and
Android 16 hangs up if that is refused. It cannot be kept from it.

A watch that says in `Info` that it knows no phone may run somebody else's program from its RAM, at the address of
the installed one, and know this phone again after its next restart. `GattLink` does not try the key on it unless the
user pairs.

The watch refuses a new pairing for a while after the last one, and the system keeps the
connection of one that failed for a moment, without its services. `PairingRest` waits for both
before it connects, so that a user who taps again at once does not fail.

## Verification

`./gradlew :platform:bluetooth:testDebugUnitTest` plays the system and the watch in
virtual time, with every answer missing once. What the system really does is seen
only on a device: run [the end-to-end test](../../docs/testing.md#end-to-end) after any
change here.
