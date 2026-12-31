# What the phone plays

The media sessions of Android as a `PhoneMedia`: what plays, its cover, and the buttons for it. Knows no watch
and no protocol. [Architecture](../../docs/architecture.md#music) says how a player, a title and a volume are
chosen, and why the app has access to notifications.

| File | Owns |
| --- | --- |
| `AndroidPhoneMedia.kt` | The one public class: whether the user allows it, and one `NowPlaying` for the process |
| `MediaAccessService.kt` | The component that the access is given to. It does nothing |
| `NowPlaying.kt` | Puts it together: the player, its title and line, its cover, and when to say something |
| `Player.kt` | What it needs of the system, as interfaces without its types |
| `AndroidPlayers.kt` | The system's sessions, callbacks and volume behind them, without decisions |
| `Choice.kt` | Which of several players |
| `Titles.kt` | Tells the line that is sung from the title of the track |
| `Covers.kt` | A picture as a JPEG that fits, and its number |

- **`MediaAccessService` never looks at a notification.** No method that receives one, no list of the active ones,
  no kind in the manifest, and it leaves once it is connected. The page *Music on your watch* and the privacy page
  promise that, and so does every text about it. A feature that needs notifications gets a component and a
  question of its own.
- It is turned off in the manifest. `AndroidPhoneMedia.offer` turns it on when a watch says that it takes music, or
  Android would name Janus to somebody whose watch does not.
- Decisions live in `NowPlaying`, `Choice`, `Titles` and `Covers`, which a test can play. `AndroidPlayers` only
  passes on what the system says.
- Nothing polls, and nothing listens unless somebody collects `playing`. The one timer is for a guess of `Titles`
  that time has to confirm (`reviewAt`), and ends with it.
- A callback of Android runs on the main thread, and reads there no more than values. A picture is compared, read
  and made on the worker, and only while the caller has set limits.
- Never fetch anything for a web address. The app asks the network for [one thing](../updates/AGENTS.md), and what plays
  is none of its business.
- Titles, artists and names of players never go into a log.
- `Titles` has thresholds, each with its reason at the end of the file. It was made without a real player. If
  one behaves otherwise, add what it does as a table to `TitlesTest`, with made-up words, before you change a number.
  When in doubt it shows the title alone: a line in the place of a title is the worse mistake.
- Android tells an app the name of another one only if the manifest asks for its kind: `<queries>`.

## Verification

`./gradlew :platform:media:testDebugUnitTest` plays the players in virtual time, and draws the covers with
Robolectric. What the system really does is in `MediaTest` of [`app`](../../app/AGENTS.md), with a small player in the
package of the tests, and [end to end](../../docs/testing.md#end-to-end).

To see the lock that Android puts on the switch for an app from outside a store, on an emulator:

```sh
adb shell cmd appops set io.github.troymitchell.janus.debug ACCESS_RESTRICTED_SETTINGS deny
```
