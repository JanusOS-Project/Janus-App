# Architecture

Janus follows the same idea as the system on the watch: a few parts with one
responsibility each, one route for data, and no part that knows more than it
needs. What it says to the watch is in [how the app uses the protocol](protocol.md), and how to
add to it in the [guides](README.md#guides). If you know JanusOS, this is the map:

| On the watch | In the app | Common idea |
| --- | --- | --- |
| `link/` | `platform:bluetooth` | Moves packets, does not read them |
| `companion/janus/` | `core:protocol` | The wire format and nothing else |
| `companion/feature/` | `WatchDriver` in `core:model` | What can be said, independent of how |
| Data center | `WatchCenter` in `core:model` | One place to observe state and ask for a change |
| Services | `core:watch`, `platform:storage`, `platform:media` | Work without a visible screen |
| `wm/`, `gui/` | `ui:screens`, `ui:glass` | Show state, send wishes, own no state of the watch |

```mermaid
flowchart TB
    app["app: process, service, permissions"]
    screens["ui:screens"]
    glass["ui:glass"]
    model["core:model: types and interfaces"]
    watch["core:watch: connection, sync, adapter"]
    firmware["core:firmware: programs for the RAM"]
    updates["core:updates: newer versions"]
    protocol["core:protocol: wire format"]
    ble["platform:bluetooth"]
    store["platform:storage"]
    media["platform:media"]
    net["platform:updates: the network"]
    app --> screens & watch & firmware & updates & ble & store & media & net
    screens --> glass & model
    watch --> model & protocol
    firmware --> model
    updates --> model
    ble --> model
    store --> model
    media --> model
    net --> model
```

Arrows are dependencies at compile time. `app` builds the objects by hand in one
class, `Graph.kt`. There is no dependency injection framework: the graph has about ten
objects. A debug build also sees `testing:fakes`, for the demo mode. A release does not.

## The interfaces

All are in [`core:model`](../core/model/src/main/kotlin/io/github/troymitchell/janus/model/).

| Interface | Says | Implemented by |
| --- | --- | --- |
| `WatchCenter` | What the interface may see and want | `core:watch`; a play watch in `testing:fakes` |
| `WatchLoan` | The watch's one connection, for somebody else for a while | `core:watch` |
| `BrowserLoan` | The same for a browser on this phone, until the user is back | `core:updates`; a play watch in `testing:fakes` |
| `WatchDriver`, `WatchSession` | What a protocol can do with an open pipe | `JanusDriver` in `core:watch` |
| `Radio`, `PacketPipe` | Find a watch, get an encrypted pipe to it | `platform:bluetooth`; a pipe in memory |
| `FirmwareRunner` | A program into the RAM of a watch | `core:firmware`; a played one in `testing:fakes` |
| `SerialRadio` | Which programs answer near by, and a pipe over their serial service | `platform:bluetooth`; one in memory |
| `Updates` | Whether there are newer versions, and a look for them | `core:updates`; a played one in `testing:fakes` |
| `ReleaseSource` | The list of all releases, from the network | `platform:updates`; one in memory |
| `HistoryStore`, `KnownWatchStore`, `AppSettings`, `UpdateStore` | What outlives the process | `platform:storage`; maps in memory |
| `PhoneClock` | The time and the zone the watch is set by, and when they were changed | `app`; a clock in virtual time |
| `PhoneLanguage` | The first language of the phone, and when it was changed | `app`; one that a test changes |
| `PhoneMedia` | What the phone plays, and its buttons | `platform:media`; a player in memory |

The others are where they are needed, as they need the open activity or lead to a page of the system.
`app` implements them. `SystemDialogs` in `platform:bluetooth` shows a dialog that the system has prepared.
`BluetoothAccess` and `MusicAccess` in `ui:screens` ask the user, or open the page where the user decides.

## Data flow

State flows up as `StateFlow`s of immutable values, wishes flow down as
`suspend` functions with an `Outcome`. A screen shows what the watch has said. What it has only
asked for is never shown as done: a switch moves over when the watch confirms, and a row with a new
value says that it waits for it.

```mermaid
sequenceDiagram
    participant S as Screen
    participant C as WatchCenter
    participant D as WatchSession
    participant W as Watch
    S->>C: change(brightness = 60)
    C->>D: change
    D->>W: settings.Set
    W->>D: Settings
    D->>C: WatchSettings
    C->>S: watch.settings
```

## The life of a connection

```mermaid
stateDiagram-v2
    [*] --> Off
    Off --> Searching: keepConnected(true)
    Searching --> Connecting: the watch advertises
    Connecting --> Connected: Hello answered
    Connecting --> Searching: failed, wait longer
    Connected --> Searching: lost
    Connected --> Lent: somebody borrows it
    Lent --> Searching: given back
    Connected --> WithBrowser: the user goes to the install page
    WithBrowser --> Searching: the user is back, or half an hour
    Connecting --> Blocked: key refused, versions
    Connected --> Blocked: forgotten by the watch
    Blocked --> Connecting: the user pairs again
    Blocked --> Searching: the user tries again
```

*Stay connected* off leads from everywhere to *Off*. *Lent* and *WithBrowser* can begin anywhere but in *Off*: [one
owner of the radio](#one-owner-of-the-radio), [a browser on this phone](#a-browser-on-this-phone).

- One coroutine owns this machine. Nothing else opens or closes a pipe.
- *Searching* waits for an advertisement that has the companion service. It never
  connects by address alone: the same address may be the watch's boot manager.
- A watch with a dark screen advertises about once a second, and a phone that listens now and then hears few of these.
  So the phone listens all the time while the app is open, for a minute at most, and then in the balanced mode of
  Android. In the background it is the one with low power. A watch that is near is found by one of the next things it
  says, and whoever has left it at home pays for that minute alone.
- Another mode is another scan, and Android takes five of an app in half a minute. The app begins four at most,
  whichever part of it wants them. The fourth is kept for a scan that somebody waits for. If there is no room for
  another mode, the scan that runs goes on until there is: for half a minute after some quick changes between
  apps the phone may listen harder than it needs to, but it never stops.
- A failure waits 1 s, then twice as long each time up to 5 min, and starts over
  after a session of a minute, when Bluetooth comes back, when the user asks, and when
  they open the app.
- *Blocked* waits for the user alone. A refused key and a version that does not fit do
  not get better by trying. After [a program in RAM](#how-it-ends) a key does, with the next restart.
- After Hello the order is: time, battery, today, settings, events, the steps, the heart rate.
  What a user looks at comes before what takes long, and the watch gives no
  history before it knows the time. [Messages](protocol.md#messages) has them all.
- A watch that does not answer within 10 s is stuck. The session is closed, and only
  a new one helps.

## Pairing and the key

A pairing connects, reads the versions, and only then lets both systems show the
number. Once the watch has answered the first Hello it is the known one, and to leave the
screen changes nothing any more.

- **At once again.** The watch refuses a pairing for 3 s after the last one ended. The
  app remembers that end and waits, so that a second try does not fail.
- **The watch has lost the key.** Up to Android 15 the system then drops its own key, and
  pairing again just works. From Android 16 on it keeps the key, and an app may
  remove it only for a device that is associated with it in the system's companion
  device manager. So when there is a key to replace, and only then, the user is
  asked in one more dialog to let Janus manage the watch.
- **Unpairing.** The app asks the watch to forget the phone and waits a few seconds for
  its answer or the end of the session, whichever comes first. Then it drops its own key,
  in any case: a watch that is away or stuck does not keep the user from it. On
  Android 15 and older an app may not drop a key. There it stays in the system's
  settings until the watch refuses it.

The history stays on the phone in all of this.

## The time

The watch gets the phone's time and zone after each Hello, when the user or the network
changes the phone's, once a day, and at the moment when summer time begins or ends:
the watch may not know the zone or have older rules for it, and Android does not call
that a change. A phone that sleeps at that moment does it at the first word of the watch
after it.

The user decides whether the phone does this, with a switch among the watch's settings that can be
turned on either side. The watch owns it, and refuses the time while it is off. After a Hello the
phone asks before it has read the settings, as the time comes first, and a refusal is an answer
like any other. Once it has heard that the switch is off it does not ask, and when it hears that it is
on again the watch gets the time at once. The answer to a change and the event about it both say so.
The phone takes them in the watch's order, where only the first is news.

## The language

Before it is paired the watch speaks a language of its own, English. Then it speaks the phone's, and
follows when that is changed. The watch cannot know what a phone speaks, so the phone sees to it:
it compares the two and sends its own, if the watch has it, and English if not. The user can choose a language by
hand on either side. From then on the phone sends nothing, until the user goes back to *Same as phone*.
Whose language it is belongs to the watch, as all of its settings do, and it refuses the phone's
language while its user's counts.

- **The phone's language is the system's**, the first one of its list. This app can have another one of its own from
  Android 13 on, which says how to read the app and nothing about the watch.
- **It is compared** when the settings have been read after a Hello, when the system says that the phone's
  languages were changed, when the watch says that the setting is on again, and with a sync by hand. Nothing
  else begins it, and nothing polls: a language that somebody else has set is left alone.
- **The watch is asked once.** One that refuses, or shows another language again right after, is not asked for
  the same one again in that session, unless the phone's language was changed or the setting has gone on anew. So
  two who both want to set it never take turns.

What the watch calls its languages, and which of them a phone's tag means, is in
[how the app uses the protocol](protocol.md#language).

## The sync

The watch keeps a history of a few days in buckets of 15 minutes. The phone keeps
it for good. The phone remembers one position per watch and asks for everything
from there. A page and the position it leads to are stored in one transaction, so a
connection lost at any point repeats at most one page, and repeating changes
nothing. Days and hours are computed from the buckets with the offset the watch
had then, not with that of the phone now.

Two things can go wrong with the position:

- **The watch has lost its history**, which it says by another `history_id`. The phone reads
  from the start and keeps what it has.
- **The watch's clock went back**, so the next position lies before the one the phone asked
  from. The watch has dropped the buckets that would then lie in the future. The phone does
  the same in the transaction that moves the position, and reads on from there.

While the user looks, steps that arrive bring a new copy at most once a minute, and
once in 15 minutes otherwise.

The heart rate is a second copy of the same kind, after the steps: in tables of its own, with
a position of its own. It adds a resting rate for each day, which the watch works out and may
say again. The last word counts.

## Music

The watch is a remote control for what the phone plays: [now playing](protocol.md#now-playing) has the
messages. Two parts share the work.

```mermaid
flowchart LR
    P["Players on the phone"] -->|media sessions| M["platform:media"]
    M -->|PhoneMedia| R["MediaRemote in core:watch"]
    R <-->|media| W["Watch"]
```

- `platform:media` knows Android and no watch. It says what plays, does what is asked, and makes a cover of the
  size it is told.
- `MediaRemote` knows the protocol and no Android. It decides what a watch has to hear and when, one state at
  a time. Each session has its own.

`Attendance` and `LiveWatchCenter` know nothing of either: what plays is no state of the watch.

**The access.** Android shows the sessions of other players only to an app that its user lets read
notifications. There is no smaller permission. So Janus has a listener for notifications,
`MediaAccessService`, that exists for this alone. As soon as Android connects it, it has itself disconnected,
and stays so until the phone starts again. The access counts all the same. It declares that it wants none of
the kinds of notifications there are, so Android would give it none meanwhile. It has no code that receives
one, and nothing in the app reads, keeps or passes on any. Without the access the watch hears "not allowed",
and everything else works. The user decides on Android's page, which names all that a listener could do. The
page *Music on your watch* says why before that, leads there, and says how to get past the lock that Android
13 and newer put on it for an app that did not come from a store.

The listener is turned off in the manifest, and on once a watch says that it takes music. Android has a page
with every app that asks for this access, and nobody shall find Janus there whose watch has no use for it.

**Which player.** The one that plays. It stays the one until it stops, also if a second one begins. If none
plays, the one that did last and still has its track, else the first that Android names. A player that has
stopped or has no track does not count.

**Volume.** That of the phone's media, or the session's own when it plays on another device. If neither can be
set there is no volume. Android may also leave it as it is without a word, so the app looks at it again before
it says that it was done. [Android 17](https://developer.android.com/about/versions/17/changes/bg-audio) and
newer do so for an app that nobody sees and that has no service in the foreground. This one has its service
whenever a watch is connected. An app that is made for Android 17 needs a service that began while its user
looked, and one that began after a restart of the phone has not: look at this again before `targetSdk` goes
beyond 36.

**Covers** are made only while somebody looks at the watch's page of the player, off the main thread, from the
picture the player has given or from a `content:` address that it lets the app read. Never from the network: a
player that only has a web address has no cover. The same picture is not made twice. Its number comes from its
bytes, so that another picture has another one, also after a restart.

**The line being sung.** Many players in China write the line that is sung into the title, because that is all
a car radio shows. `Titles` tells such a title from a new track:

| It looks at | A line | Another track |
| --- | --- | --- |
| The position | Goes on | Begins again |
| Length, identity, album | Stay | One of them is another |
| The artist | Stays, or becomes "title - artist" | Is another |
| How long a title stays | Seconds | Minutes |

- The title at the beginning of a track is its title. What replaces it while the track goes on is a line, at
  once if the track is as long as a song. If it stays for 40 s with nothing after it, it was a title after
  all, and is shown as one.
- Where the length is unknown or longer than 20 minutes, as with a radio station or a mix, titles change
  without lyrics as well. There it takes three changes, each within 20 s of the last one.
- If the app comes when a song is being sung and has never seen its title, it knows none. The watch then
  shows the name of the player in its place and never keeps a line there.
- A wrong guess ends in the title alone.

This depends on the player, and on whether it does so at all: some have a switch for it, some only do it while
a Bluetooth loudspeaker is connected. The rules were made from descriptions and are tested with made-up
players, one of them in an app of its own on a real Android. They are **not verified with any player that
people use**. There are no lyrics from the network.

**Power.** Nothing polls. The app listens to players only while a watch that takes the state is connected, and
is called when one of them changes something. The position is not sent as it goes on: the watch counts by
itself. Lines, volume and jumps are sent only while somebody looks.

## In the background

A foreground service of the type `connectedDevice` holds the connection while the
user wants one. Its notification shows the state and a button to disconnect. It
starts with the app, after a restart of the phone and after an update. In the
background the app asks the watch for rare events (`Attention.RESTING`).

The service does nothing but keep the process alive. The connection belongs to the
process and goes on when the service starts again. It runs for the same reason while
[a program is sent](#a-program-in-ram), also without a known watch. The notification then says that, and its button
stops it.

When the watch looks for the phone, it rings as an alarm does. The open app shows a page for it with one
large button to stop, and the back gesture does the same. Otherwise the button is in a notification. A phone
that is set to let no alarms through makes no sound, and the watch is told so.

Disconnecting matters to more than the battery: the watch talks to one client at a
time, and its web tools cannot reach it while the app does.

## A program in RAM

For people who develop the watch's system. With the developer options on, the app loads a program into the RAM
of a watch, and the watch runs it until its next restart. The Janus Boot Manager, JBM, takes it, over the serial
service that the web page for updates uses as well. What is said there belongs to JanusOS and to the page's
library. None of it is written a second time in Kotlin.

```mermaid
flowchart LR
    screens["ui:screens: developer pages"] -->|FirmwareRunner| firmware
    subgraph firmware["core:firmware"]
        host["Host: events, clock, crypto"] <--> engine["QuickJS: the page's library"]
    end
    firmware -->|WatchLoan| watch["core:watch"]
    firmware -->|SerialRadio| ble["platform:bluetooth"]
    screens -->|AppSettings| store["platform:storage"]
```

| Part | Does | Knows nothing of |
| --- | --- | --- |
| `core:firmware` | Reads the file, runs the library in its engine, goes from the watch chosen to the end. Implements `FirmwareRunner` | Android, screens, the companion protocol |
| `platform:bluetooth` | `SerialRadio`: which programs are near by, and a `PacketPipe` over the serial service, without a key | What is in a frame |
| `core:watch` | `WatchLoan`: gives the radio away, and takes it back | What it was needed for |
| `platform:storage` | `AppSettings`: whether the developer options are on | |
| `ui:screens` | The pages, Android's page to pick a file, and the words for each reason | The library |
| `app` | The service while a program is sent, with a button to stop | |
| `testing:fakes` | A watch with JBM and JanusOS on the serial service, with a script of what goes wrong | |

The new interfaces are in `core:model`. `core:firmware` is plain Kotlin like the rest of `core`: the engine exists
for a computer and for Android under one name, and Gradle takes the right one. So the library itself runs in
`./gradlew check`. The module is called after all of its subject, as an update of the watch would need the same parts.

### The library

`webota/` holds a copy of the library, file by file as it is there, with the commit it came from and a checksum of
each. `tools/webota.py` pulls and checks it as `spec.py` does the specification. What goes over the radio
is recorded beside the library, and the recordings are copied too: a test plays all of them in the app's engine and
compares each byte.

- **Everything comes from outside.** The library uses the language and nothing else. The host gives it the time,
  timers, inflating, random bytes and the cryptography. A key is a number to the script and stays in Kotlin, but for
  what the library itself makes for one connection.
- **One queue.** The script asks for the next event: connected, bytes, gone, a timer, stop, end. The order is certain,
  and a test runs in virtual time. The engine does not return before each call it has made to Kotlin has, so the
  last event has to be `end`.
- **One thread.** The engine has a thread of its own, and every call into it begins there: it runs a script on
  whatever thread calls it, not on the one it was made with. Its stack is limited to 256 KB and its memory to 64 MB.
  A script that never ends is ended from outside. Its own time limit stays off, as it counts the waiting for the radio.
- **One engine for one task.** Reading a file is one, running it another. Nothing is left over.
- **What runs is ours to say.** The library's `host.js` goes from the first connection to the end, and `start.js` hands
  it the phone. To the screens the library's reasons are a `FirmwareProblem`, with its own words behind it as the detail.
- **The page's words.** What the app and the web page say alike is the page's word for word, in both languages.
  `webota/page` has the page's texts for that, in no app, and `WebWordsTest` compares them. All else the app says in its
  own words: the page installs, and the app does not.
- **Which model.** The library refuses a package for another model than the watch says it is. If either does not say,
  as with a new one, somebody has to know: the question before the start says that it has to be made for this watch.
  The page shows the model by the library's name for it, and one that it does not know as the package has it. The app
  has no list of its own.
- **What it does to the flash.** JBM writes nothing there, but a program can. The library reads it from the version: a
  JanusOS with `+ram` or `+record` leaves the flash alone, any other one saves settings and may confirm a slot, and of
  every other program nothing is known. It comes with the rest of the file, as `leavesFlash`, and the page warns if it
  is false.
- **Which flash.** The library writes nothing to a watch whose boot loader goes by a table that no watch can have, and
  installs no JanusOS through a boot manager from before 0.0.1 (`jbm-behind`). That one is updated first, once, on the
  setup web page. The app does not do it, and says so. The RAM is open on any watch, whatever its table and its boot
  manager: none of this comes in the way of what the app does today.
- **Which boot manager.** There are two, for watches with different screens, and the library installs none on a watch that
  it is not for. One that is there all the same stays dark, does not know the watch and installs nothing (`jbm-foreign`).
  The setup web page puts the watch's own firmware back then, and brings the right one. The app does not do it, and has
  the words for it. A program for the RAM goes through either.
- **Which watches have a release** is a thing the library can be told (`released` in its rules). It decides whether a
  watch may get a boot manager that is not made for it. The app installs none and so does not tell, and a program for the
  RAM never waits for [the list](#updates).

### One owner of the radio

A watch has one connection. `LiveWatchCenter` owns it, and nobody opens a second one behind its back. Whoever needs the
radio borrows it: a loan is one more kind of work for the coroutine that owns the life of a connection.

```mermaid
sequenceDiagram
    participant F as core:firmware
    participant C as LiveWatchCenter
    participant W as Watch
    F->>C: borrow
    C->>W: update.Begin, if connected and there
    W->>C: key, address of JBM
    C->>W: end of the session, disconnect
    C->>F: the radio, and the key
    F->>W: serial service, known by the key
    F->>W: restart into JBM
    F->>W: found again, known by the key: the program
    W->>F: what runs now
    F->>C: given back
    C->>W: looks for the watch again
```

- While it is lent the link is `LinkState.Lent`. Nobody looks for the known watch, waits for it or connects to it,
  whichever watch the program is for: the companion never meets JBM, and the phone's radio has one thing to do. The
  foreground service goes on. If the user had disconnected, the link stays *Off*, and is so afterwards.
- The watch is asked for the key while it is still connected, for 5 s at most. Whatever comes of that, the loan is
  given. Without a key the watch asks its user.
- Any wish of the user to `WatchCenter` meanwhile, such as to disconnect, to unpair or to pair, ends the loan first as
  *Stop* does, and is done then. A borrower that has not come to an end after 45 s is cut off.
- The loan ends however the task ends, also if it fails or is cancelled. Without a known watch there is nothing to end or
  to look for, and the loan is only the promise that nobody else begins.
- The task belongs to the process and not to a page. To leave the page changes nothing.

### Which watch, and who may

The known watch, if it is connected. Else those that advertise the serial service under the name of JanusOS or of
the Janus Boot Manager, to choose from. A watch without JanusOS is the case this is made for: it has no
companion service, no key and perhaps a model that nobody knows yet, and none of that stands in the way.

| The watch | Is allowed by |
| --- | --- |
| The known one, which gives the app a key | The number that was compared as it was paired. It asks nothing |
| Any other, or if there is no key to be had | The number on both screens. After a refusal only the user begins again |

**A dark screen.** The boot manager may be on a watch whose screen it does not know, and then nobody can compare the
number there. It takes the crown and the lower key, held together for a second, for a yes. So the app says that as
well wherever it is the boot manager that asks, on any watch: the library asks which one it is only after the yes.

After each restart the watch is another device to Android, or may be. JBM is looked for at the address that came with
the key, else at the watch's own, and after 12 s by its name alone, but never at a place where another watch was before
the restart. The key is in memory only, for one task, and in no log. So a second load right after a first may find the
watch busy: for two minutes after a restart it lets in only whoever has the key it kept, and the app no longer does.

**What was sent has an address of its own.** JanusOS built for RAM answers at one that is new at each of its starts,
and JBM after it at its second. So from the moment all of the program is there, no address says anything. The app
looks for the serial service and the two names, leaves out what was there before, and asks each one it finds for the
key. The watch hands the key on over this restart, and nobody else has it: who does not know it is another watch, and
the next one is asked. No number is shown for this. Who has proven to be the watch then says what it runs. On the way
back from RAM it is the same: the installed JanusOS is not where that one was, and is found by its name and the key.

**A key that the watch does not know.** If the phone has a key for an address, Android encrypts by itself about a tenth
of a second after it has connected, whatever the connection is for, and hangs up when the watch refuses the key. An app
cannot keep it from that, and may not remove the key without its user. So what does not know the phone cannot be
reached at an address that the phone has a key for. This is why a program in RAM has a new one each time. It is
left with JanusOS from before 0.0.1 and with programs of others, which may run at the address of the installed one, and
with a JBM that answers where the phone was once paired. After three such refusals the app says so, `OLD_KEY`, and that
the user has to remove the watch in Android's Bluetooth settings.

**A known risk: what Android remembers of an address.** If JBM ever answers at the address of the
paired JanusOS, as it does when its record does not tell of a paired phone, Android keeps JBM's services for that
address, and after the restart the app finds no companion service there. Nothing in the app clears what Android keeps,
and no text of the app explains it.

This was seen in the emulator, with Android 16 and JBM and JanusOS in QEMU. Only
[a phone and a watch](testing.md#with-a-phone-and-a-watch) can show

- whether Android 12 to 15 encrypts by itself as well. It drops a key that is refused. The next attempt then goes well,
  and a key that would be good again after the restart is lost,
- what the watch's own radio does when JBM is asked for a key: JBM has no code for keys, so its radio has to refuse by
  itself. The emulator's asks on, gets no answer, and the connection just goes on.

### How it ends

The app says what runs and not what it has asked for: once the program is in, it waits until something answers on
the serial service that has the key, and asks it what it is.

| End | The watch | The app then |
| --- | --- | --- |
| It runs | Runs the program from the file until its next restart | Says name and version, and gives the radio back |
| Stopped, refused by JBM, or a bad package | In JBM's menu. Nothing has begun | Has JanusOS started again if it had been running, and says so |
| The connection lost while sending | In JBM's menu, the half program thrown away | Connects once more to say how the watch is, and starts JanusOS as above |
| All of it sent, then stopped | Starts the program. That cannot be stopped any more | Says so, and gives the radio back |
| Sent, and nothing that has the key answers within 90 s | Not known. A restart brings back what is installed | Says just that, and that the watch itself shows it |
| It takes no program into its RAM, or the package is for another model | As before, or JanusOS again | Says so |
| Not allowed on the watch | As before | Says so, and does not ask again by itself |
| The phone has a key that the watch does not know | As before, or after the restart in JBM's menu | Says so, with the way out |

**The key of the companion.** The loan never touches the bond with the installed JanusOS:

- JanusOS built for RAM keeps its settings and its keys in a storage of its own that ends with the restart. It
  knows no phone, also on a watch with JanusOS installed, and forgets one that pairs with it. At its new address it is
  another watch to the phone. The known one is just away, is looked for as ever, and is there again after the restart.
- One that is made to be installed uses the storage on the flash, and with it the address and the keys of the installed
  JanusOS. To this phone it is the known watch, and the connection comes back by itself.
- An older one, or a program of somebody else, may answer at the address of the installed JanusOS and know no phone.
  `Info` says that without a key. If this phone has a key then, the app does not try it: Android up to 15 throws away
  one that is refused, and this one is good again after the next restart. Android 16 keeps it, and hangs up. Until the
  restart the app looks again every 5 minutes and whenever it is opened, without a word on the screen, and after it
  the old key works. It does so only after a loan. A key that is refused without one is for the user to replace.
- The app knows one watch. Who wants to pair it with the program in RAM has to unpair the known one first. So the
  page says at the end that the installed JanusOS has to be paired again then. It does not say so of one that is made to
  be installed: that is the known watch.

## Updates

The app can say that there is a newer version of itself, of JanusOS and of the boot manager. It only looks. A browser
opens the page where the new version is, and the user installs it there.

```mermaid
flowchart LR
    N["one address"] -->|the list| P["platform:updates"]
    P -->|ReleaseSource| U["core:updates"]
    U <-->|UpdateStore| S["platform:storage"]
    W["the known watch"] -->|its two versions| U
    U -->|Updates| screens["ui:screens"]
    U -->|Updates| told["the notification in app"]
```

| Part | Does | Knows nothing of |
| --- | --- | --- |
| `platform:updates` | One request to one address, with limits. The only network code of the app | What is in the answer |
| `core:updates` | Reads the list, compares, decides when to look and what is still to be told and to be seen | Android, the network |
| `platform:storage` | Keeps the last list that could be read, when somebody looked, what was told and seen, and the switches | |
| `app` | Says when the user opens the app, and when a watch is connected. Shows the notification, and opens the browser | |
| `ui:screens` | The pages [Watch updates and App updates](design.md#screens), the sign that leads to each, and the two switches | When it looks by itself |

**The list** is the one that the install page goes by, `firmware/index.json` of Janus-WebOTA: every release of JanusOS
and of the boot manager, for which watches it has a package, and the newest release of this app. The watch is found in
it by the name it says itself. Pre-releases are passed over.

**Two groups.** The app and the watch are brought up to date in different ways, so `UpdateGroup` keeps them apart
wherever the user is: `APP` is this app, `WATCH` is JanusOS and its boot manager. Each has a page, a sign that leads
there, a notification and a switch, both off until the user turns them on. Below that all is one: one list, one look,
one day.

**When it looks.** When the user asks for it, always. By itself only with one of the switches on: at the moment when it
is turned on, when the app is opened and when the watch is connected, each time if more than 24 hours have passed since
the last look, whatever that one brought and whoever wanted it. So nothing polls and nothing wakes the phone, and who
neither opens the app nor connects a watch hears of nothing. The day goes by the clock on the wall. If that was put
back, the last look lies ahead of it. Up to a day ahead it is waited for, and further ahead it does not count. There is
one look at a time. Version 0.0.3 had one switch for both: whoever had it on has the two on.

**What stays.** The last list that could be read is kept, so that the app still knows it without a network, together
with the time it is from. No answer, half an answer or another page never replaces it. The versions of the watch are the
last it has said, also while it is away. A watch that goes back to JanusOS 0.0.1 no longer says which boot manager it
has, and then the app does not know it any more either.

**Newer** is what the install page takes for newer: by the three numbers, and a build that is no release, `0.0.2-1a2b3c4`
or `0.0.2+debug`, is older than the release of its number.

**Not known is an answer of its own**, with a reason, and never "the newest version":

| `Unknown` | Because | What helps |
| --- | --- | --- |
| `NOT_LOOKED` | Nobody has looked yet | To look |
| `LOOK_FAILED` | No look has ever brought a list | To look again later |
| `APP_TOO_OLD` | The list has a format that a later app reads. That holds for all three | A newer app. The watch's page leads to the app's, and that one to the download |
| `NO_WATCH` | No watch is known | To pair one |
| `NOT_SAID` | JanusOS from before 0.0.2 does not say its boot manager | The install page, which asks the watch |
| `NOT_READABLE` | What the watch or the app says is no version | The install page |
| `WATCH_NOT_LISTED` | The list has no watch of that name: it names those that something is released for | |
| `NO_RELEASE` | There is none yet, or none for this watch | |

**What is told and what is seen** are two things. `Updates.untold` has each new version of each program until somebody
calls `told`, and nothing of a group whose switch is off. Whoever shows a notification calls `told` first: rather none
than two of the same. `Updates.unseen` has them until the user had them on their page, whatever the switch says and also
if they were told: a notification can be wiped away unread, and the sign in the app stays. What was seen need not be
told any more.

**The notifications**, `NewVersions` in `app`, are one for each group with all that the user has not seen of it, on one
channel of their own that makes no sound. One comes only with the switch of its group on and while the app is not open,
as the sign is there then. Where notifications or this channel are not allowed it does not call `told`, so that nothing
is lost if the user allows them later. Android's question for them comes with the first pairing, and with a switch as
long as they are not allowed, but never by a page alone. Each goes away once the page of its group was open, and leads
to that page: `MainActivity` hears of it by an action for each group and hands it on once, not again when the phone is
turned or the app comes back from the list of recent apps. There is one `MainActivity`, however it was opened: who goes
to the browser from there and comes back by the icon is on the same page. If the watch was unpaired meanwhile, there is
no page for it, and the app opens where it always does.

### A browser on this phone

The page that installs a new version finds the watch over Bluetooth, as this app does. A watch has one connection, and
does not advertise while the app has it: on this phone the page would find nothing. So the app lets go of the watch when
the user goes to the page, and takes it back afterwards. `BrowserLoan` does that, with a [loan](#one-owner-of-the-radio)
of which the borrower does nothing.

- **It is not *Stay connected*.** That is what the user has decided, and it is kept. A loan is kept nowhere: an app that
  is ended in the middle looks for the watch as soon as it starts again. If the user had switched the connection off,
  there is nothing to let go of, and it stays off afterwards.
- **The watch is asked for nothing**, unlike for a program from this app: after it has given its key it would let nobody
  else in for two minutes.
- **The link says `WithBrowser`**, on every place and in the notification, with one button that takes the watch back.
- **It ends by itself after half an hour.** To install JanusOS for the first time takes ten minutes, and the page waits
  ten more for somebody to choose the watch again. Half an hour is enough for both and for a second try. Whoever does
  not come back is without the watch no longer than that. To go to the page again begins the time anew.
- **The time is over by the clock on the wall or by that of the process**, whichever comes first. The second stands
  still while the phone sleeps, and the first can be put back.
- **First the browser, then the loan.** The page of the app says what will happen, and lets go of the watch only once a
  browser has opened the other page. Without a browser nothing happens to the watch. On a phone only few browsers can
  use Bluetooth, so Chrome is asked first, and then whatever the user has for web pages. Whoever sends the address to a
  computer needs the watch there, and it is let go of too.
- **What the user wants meanwhile counts**, such as to disconnect or to unpair, and so does a program from the developer
  options. The other way round nothing is lent while such a program is on its way: it would be cut off.

## Privacy

The history stays on the phone, out of cloud backups. The link is encrypted by Bluetooth with a key that both users
confirmed.

**The network.** The app has the permission for one request to one address: the list of releases that the install page
has as well, `https://janusos-project.github.io/Janus-WebOTA/firmware/index.json`. It only looks, and downloads and
installs nothing. Until the user turns one of the two switches on it asks only when the user taps for it, and then once
a day at most, for both together. The request is the same on every phone: no name, no number, no version, nothing of the
phone, the watch or the user. GitHub, which has the page, sees the address of the phone's connection as any web server
does. The [rules](../platform/updates/AGENTS.md) are held by tests, by the app's rules for the network, which trust no
other host, and by the list of permissions.

What plays goes to the watch and nowhere else, and only if the user has allowed it. The app keeps none of it:
not in the history, not in a file, not in the log. It never reads a notification, although the
[access](#music) that it needs for this would let it.

## Decisions

| Decision | Instead of | Because |
| --- | --- | --- |
| Native Kotlin and Compose | A cross-platform toolkit | The connection lives in an Android service, and the material needs the platform's shaders |
| minSdk 31 | Older phones | Bluetooth permissions without location, and blur in the render pipeline |
| Protobuf with Wire | Hand-written codecs | One schema for watch and phone, small idiomatic Kotlin |
| Our own scan and pairing screen | The system's companion device chooser | One quiet path from the first start to a paired watch |
| Associate with the watch when its key must be replaced | At the first pairing | Most users never need that dialog |
| A heads-up notification to stop the ringing | A full-screen intent | That permission is for calls and alarm clocks |
| A listener for notifications that disconnects itself | Leaving out music, or a listener that stays | Android ties the media sessions to that access. The access counts without a listener that runs |
| Telling lyrics by how a title behaves | A list of players, or lyrics from the network | Players change, and nobody else shall know what somebody listens to |
| A number of a cover from its bytes | Counting | A watch never takes one for another after the app was started again |
| A release that is shrunk, not obfuscated | Both | The source is public, and a stack trace stays readable |
| The web page's library in a script engine | A second sender in Kotlin, or a hidden web view | One protocol, one place for its faults. A web view cannot be tested without a device, and dies when the system updates it |
| `quickjs-kt` as the engine | Other wrappers, or our own around QuickJS | Modules and calls that wait work as the library needs them, and the same version runs on a computer. Our own would need a compiler for C in every build |
| Cryptography, SHA-256 and inflating in Kotlin | In the script | The library takes them from outside anyway, and the system's are many times faster |
| The list of releases of the install page | A question to a server that knows the answer | One list for page and app, and nobody has to be told what a phone or a watch has |
| A reader of JSON of our own, 150 lines | A library, or Android's | `core` is plain Kotlin, where there is none, and nothing else needs one. This one refuses whatever is in doubt |
| The permission for the network, for one request | None, as up to 0.0.2, or a link to the page alone | Who does not know of a new version stays with the faults of the old one. It is off until somebody wants it |
| No certificate for any host but one | Those of the system for all | The app asks one address. So a library cannot ask another |
| A loan of the radio | A second connection beside the companion's | The watch has one, and somebody has to know who begins |
| No injection framework | Hilt, Koin | Ten objects |
