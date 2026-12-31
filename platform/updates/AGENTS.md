# The network

The only code of this app that uses the network, for its only request: the list of releases.
[Architecture](../../docs/architecture.md#updates) says what the list is for, and who asks for it.

| File | Owns |
| --- | --- |
| `HttpReleaseSource.kt` | The request, and what counts as an answer |
| `AndroidManifest.xml` | `INTERNET`. No other module may ask for it |
| `res/xml/network_security.xml` | For the whole app: no clear text, and certificates only for the one host |

The app promises its users what is here. Each of these is a promise:

- **One address**, the constant `ADDRESS`. No part of it is put together, and it has no query. Nothing else is ever
  asked: no picture, no package, no second list. A browser opens the pages, not the app.
- **No redirect is followed**, not to another host and not on the same one.
- **The request is the same on every phone.** The User-Agent is `Janus`, without a version. Android's own names the
  phone and its version, so never leave it out. No language, no cookie, no number, nothing of the watch.
- **Nothing is left behind**: no cache, no connection that is kept.
- **It looks only when somebody wants that**: the user each time, or one of the two switches, which are off until the
  user turns them on. With both on it is still one request a day. `core:updates` decides that, and nobody else calls
  `fetch`.

And these keep a bad network from doing harm:

- At most 512 KiB are read, whatever the length was said to be. An answer that is shorter than its length is none.
- 10 s to connect, 10 s for each read and 20 s for all of it. The caller is let go at once when it is cancelled. The
  thread behind it cannot be: it ends when its connection is closed, or with its limits.
- The certificates of Android count, and those that somebody has added to the phone do not. For every other host none
  counts at all, so a library that wants the network does not get it either.
- Nothing is thrown for what networks are like: `LookProblem` has three reasons. A new one needs something else that
  the user could do about it.
- The log gets the kind of the problem, never what came.

A second request, a second address or anything more in this one is a decision of the user: `app/permissions.txt`, the
page about privacy and the [README](../../README.md) say what it is.

## Verification

`./gradlew :platform:updates:testDebugUnitTest` asks a small server on this computer, which looks at each byte of the
request, cuts, lies and is slow. `NetworkSecurityTest` reads the rules with Android's own classes. The requests are
made by Java's `HttpURLConnection` there and by Android's on a phone. They differ in small things, such as how fast a
closed connection lets go. No test asks the real address.
