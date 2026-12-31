# Newer versions

Whether there is a newer version of this app, of JanusOS and of the boot manager. Reads the list of all releases,
compares, and decides when to look. [Architecture](../../docs/architecture.md#updates) says how the parts work
together and what each reason means.

| File | Owns |
| --- | --- |
| `LiveUpdates.kt` | `Updates`: when to look, what is kept, what is still to be told and to be seen |
| `LiveBrowserLoan.kt` | `BrowserLoan`: the watch for a browser on this phone, and when it comes back |
| `Standings.kt` | How one program stands, and the page for it |
| `ReleaseList.kt` | `firmware/index.json` in format 2 |
| `Version.kt` | Which of two versions is the older one |
| `Json.kt` | Reads JSON, strictly and with a limit to its depth |

- **Not known is never the newest.** `standing` says *newest* in its last line alone, once there is a release and a
  version that both read. A new reason is one more `Unknown`, and the screens need its words.
- **A list counts as a whole or not at all.** All that is used of it is looked at before any of it replaces what was
  read before. A key that this app does not know is passed over.
- A higher format is no mistake: `APP_TOO_OLD` for all three. To read a new format, change `ReleaseList` and `FORMAT`.
  The number of the one that could not be read is kept, so that the next version of the app is not held by it.
- `Version` and the install page have to say the same of a watch: `compareVersions` in `lib/manifest.js` of
  Janus-WebOTA. Change both or none.
- Only `look()` of the user looks whatever the switches say. All else goes through `lookNowAndThen`: one of the
  switches, and a day by the clock on the wall. There is one list, one look and one day for all of `UpdateGroup`: a
  second switch never brings a second look. That a look has begun is kept before the request, or an app that ends in
  the middle would ask at each start.
- `told` is for a notification and `seen` for the page. What was seen is told too, and never the other way round.
- Nothing polls and nothing wakes the phone. There is no timer here, and there shall be none.
- The address of a page comes from here. The list may only choose among the releases of this app, as the user opens it.
- The watch goes to a browser through `WatchLoan` and never through `keepConnected`, which is the user's own setting.
  Each way out of it has a test in `LiveBrowserLoanTest`, with the real owner of the connection: a new one needs one
  too.
- The log says what came of a look, and nothing of the watch.

## Verification

`./gradlew :core:updates:test` runs it in virtual time against stores in memory.
`src/test/resources/index-2026-12-30.json` is the list as it was public on that day: never change it, and put a new
one beside it if the format gets a new number.
