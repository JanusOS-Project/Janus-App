# How the app uses the protocol

What is on the radio is in the [specification](../spec/protocol.md), a copy from JanusOS. This page says what
the app makes of it: when it sends which message, what it does with the answer, and what a user sees when a
watch cannot do something.

| Part | Does |
| --- | --- |
| [`platform:bluetooth`](../platform/bluetooth/AGENTS.md) | Finds the watch, pairs, makes a pipe for packets of its characteristics |
| [`core:protocol`](../core/protocol/AGENTS.md) | Packets, messages, the session, a typed method for each line of the specification's tables |
| [`core:watch`](../core/watch/AGENTS.md) | Decides what is asked and when, and turns the answers into the model |

In `core:watch`, `JanusDriver` and `JanusSession` are the only places that name a method, and `Attendance` the
only one that knows their order. Neither a screen nor a store sees any of them.

## Messages

All of them are requests of the phone, but for the events and what the watch asks.

| Message | When | What for |
| --- | --- | --- |
| [`core.Hello`](../spec/protocol.md#hello) | First, once in a session | Versions, limits, what the watch is and which services it has |
| [`core.Subscribe`](../spec/protocol.md#subscribe) | After the first exchange, and when the user opens or leaves the app | How often the watch tells of changes |
| [`core.Forget`](../spec/protocol.md#core-0x0000) | The user unpairs and the watch is connected | The watch drops its key as well |
| [`device.GetBattery`](../spec/protocol.md#device-0x0001) | After Hello, and with each sync | The battery in the capsule and on the watch's page |
| `device.Locate` | *Find* and *Stop* on the watch's page | The watch vibrates and lights up |
| `device.BatteryChanged` | Event | The same battery |
| `device.LocateChanged` | Event | Whether the button says *Find* or *Stop* |
| [`time.Set`](../spec/protocol.md#time-0x0002) | [Below](#time) | The clock and the zone |
| [`activity.GetToday`](../spec/protocol.md#activity-0x0003) | After Hello, and with each sync | Today, as the watch counts it |
| `activity.ReadHistory` | [Below](#steps-and-history) | The steps by the quarter of an hour |
| `activity.ReadHeartHistory` | [Below](#heart-rate) | The heart rate by the quarter of an hour, and the resting rate by the day |
| `activity.TodayChanged` | Event | Today, and that there is something new to copy |
| [`settings.Get`](../spec/protocol.md#settings-0x0004) | After Hello, and with each sync | The settings the watch has, with its languages |
| `settings.Set` | The user changes one, or [the phone's language](#language) is another than the watch's | Only that one |
| `settings.Changed` | Event | A change made on either side |
| [`phone.Ring`](../spec/protocol.md#phone-0x0005) | The watch asks | The phone rings, or is silent again |
| [`media.SetState`](../spec/protocol.md#media-0x0011) | [Below](#now-playing) | What the phone plays |
| `media.Command` | The watch asks | Play, pause, next, previous, volume |
| `media.Follow` | The watch asks | Somebody looks, or no longer |
| `media.ReadCover` | The watch asks | The cover, piece by piece |
| [`update.Begin`](../spec/protocol.md#update-0x0021) | A developer loads [a program into the watch's RAM](architecture.md#a-program-in-ram) | The key by which the watch's serial service knows this phone |

The app does not use `core.Ping`, as an answer that does not come tells the same, and not `time.Get`. Nothing tells
whether a watch lists `update`. The [planned services](../spec/protocol.md#planned-services) are not compiled into it.

## Connection

1. **Look.** The app waits for an advertisement with the companion service, and compares the address only then.
   It connects to nothing it has not seen so since the start of the process: the watch's boot manager has the
   same address.
2. **Connect.** It asks for the largest MTU and takes whatever it gets. It finds the services and reads
   [Info](../spec/protocol.md#service). A watch that speaks only an older major version is refused here, before
   anybody has to compare a number.
3. **Key.** [Pairing](#pairing), if there is none.
4. **Subscribe** to Outbox. With that the session begins.
5. **Hello.** The app speaks major version 1. It takes messages of 4096 bytes, a window of 32 packets and four
   requests at once, and says that it serves `phone` and `media`. A watch that answers with another major
   version ends it. A watch that has just started may take 3 s for its answer. The app waits 10 s, as for any other.
6. **The first exchange**, one after the other: `time.Set`, `GetBattery`, `GetToday`, `settings.Get`. After it
   the pairing says "Ready". Then `Subscribe`, and the history last, as it takes longest. What plays is told
   beside all this, from Hello on.

One request that is refused does not stop the others. One without an answer for 10 s ends the session: nothing
gets lost on the way, so a watch that is silent is stuck.

How long the app waits before it tries again is in
[the life of a connection](architecture.md#the-life-of-a-connection). Why a session ended decides what happens
next:

| The end | The app |
| --- | --- |
| The connection is lost, or the watch closes with `DONE`, `RESTART` or `OVERLOAD` | Looks for the watch again |
| `PROTOCOL`, `SEQUENCE`, `TOO_LONG`, `NO_HELLO`: a rule was broken | The same, and the log has the reason |
| `FORGOTTEN`, `SECURITY`, or the system says that the key was refused | Stops and offers to pair again |
| `VERSION`, or another major version in Hello | Stops and says which side needs the update |

When the user turns *Stay connected* off, the app closes with `DONE` and does not come back by itself.

### How often the watch speaks

| The app is | `device` and `activity` | `settings` |
| --- | --- | --- |
| On the screen | Once a second at most | At once |
| In the background | Once in 15 minutes at most | At once |

Settings change rarely. Whoever turns on *Set time automatically* at the wrist waits for the time, and whoever
goes back to the phone's language there waits for that.

## Pairing

- The numbers are compared in a dialog of the system and on the watch. The app never sees them: it only knows
  that they are being compared, and how that ended.
- A pairing that is refused on either side, or that nobody answers, may be tried again at once. The watch
  refuses the next one for 3 s after the last; the app waits that out before it connects.
- With the answer to the first Hello the watch is the known one. Before that, leaving the page gives up, after
  it, it does not.
- When a key is lost on one side is in [pairing and the key](architecture.md#pairing-and-the-key), as the
  versions of Android differ in it.
- To unpair, the app sends `Forget` and waits up to 5 s for the end. Then it forgets the watch itself in any
  case, also when the watch is away.

## Time

The app sends `time.Set` with the time, the name of the zone and its offset:

- after each Hello, and with a sync by hand;
- when Android says that the clock or the zone was changed;
- a day after the last time, and when the zone goes to or from summer time, as the watch may not know its rules;
- when the watch says that its switch for this went on.

A phone that sleeps through one of these moments does it at the next word of the watch.

**The switch.** `Settings.time.automatic` belongs to the watch and can be turned on either side.

| The watch says | The app |
| --- | --- |
| Nothing yet in this session | Sends the time. The watch may refuse with `DENIED`, and that is all right |
| On | Sends the time as above |
| Off | Sends none, also not with a sync by hand |
| On again, after it was off or has refused | Sends the time at once, and once |
| It has no such setting | Sends the time as above, and shows no switch |

## Language

`Settings.locale.automatic` says whether the watch speaks the phone's language or the one its user has chosen. It
belongs to the watch and can be changed on either side.

| `settings.Set` with | When |
| --- | --- |
| `language` alone | The phone's language, by itself. A watch whose user has chosen one refuses it with `DENIED`, and that is all right |
| `automatic = true` alone | The user chooses *Same as phone*. The phone's language follows when the watch has confirmed |
| `language` and `automatic = false` | The user chooses this one, also if the watch speaks it already |
| `language` alone, to a watch without `automatic` | The user chooses this one |

The first of them is sent if the watch says that `automatic` is on and speaks another language:

- once the settings are read after a Hello, and with a sync by hand;
- when Android says that the phone's languages were changed;
- when the watch says that `automatic` is on again.

**Which one.** The phone's first language is a tag such as `zh-Hant-TW`. The app takes the `code` of `languages`
that is language and script in small letters, `zh-hant`, else the one that is the language alone, `zh`, else `en`, which
every watch has. Only for Chinese a tag without a script gets one from its region: `Hant` for TW, HK and MO, `Hans`
for all others.

**Once.** In one session the watch is asked for the same language of the phone once, whatever it answers and
whatever it shows after that. The phone's language has to change, or `automatic` to go on anew, before it is asked again.

A watch without `automatic` or without a list of languages is left alone.

## Steps and history

`GetToday` and `TodayChanged` have the number on the watch's own face, for the ring. The history is separate:
buckets of 15 minutes, which the phone keeps for good.

- The phone has one number of state for each watch, the `next` of the last page. `ReadHistory` goes on from
  there on channel 1 until `more` is false. How a page is stored is in [the sync](architecture.md#the-sync).
- It is read after the first exchange, with a sync by hand, and when `TodayChanged` comes and the copy is older
  than a minute, or 15 minutes in the background.
- Another `history_id` means that the watch has lost its history: the app reads from 0 and keeps what it has. A
  `next` before the position means that the watch's clock went back: what lies after it is dropped.
- A page that does not go on, or a history that changes three times while it is read, ends the copy as failed.
  It begins again with the next occasion.

A value the watch leaves out of `Today` stays absent up to the screen. So do a heart rate of 0 and a day that is
no date.

## Heart rate

`Today.heart` is the last one measured, with its time. The history of it is a second copy beside that of the steps,
read right after it and at the same occasions, by the same rules and with a position of its own. No reading ever goes
into the log.

- No watch says in its Hello whether it has the sensor. The app asks, and only what comes back decides: a page, also
  an empty one, is a watch that measures it, `NOT_FOUND` is one that does not. After that it is not asked again in
  this session. Any other failure says nothing of the sensor, and the watch is taken for what it was.
- A watch that lists `activity` in version 1 does not know the request and is not sent it. It has no heart rate for
  the app, whatever its `Today` says.
- The last page has the resting rates of up to seven days. Each replaces that of the same day, as the one of today
  moves until the day is over. A day that is not there is left as it is. The app does not work one out.
- With a `next` before the position the resting rates of the days after it go too.
- That one of the two histories cannot be read does not hold up the other. The sync has failed then, as some of it is
  missing.

## Settings

The watch owns them. The app shows what the answer to `Get` and `Changed` say, and offers only what is in there.

- `Set` has the one value the user has changed. A language has a second one, that it is
  [the user's](#language). The answer and the event both have all of them; whichever comes last counts.
- One `Set` at a time: while a watch is at one it may answer `BUSY` to the next. The user's changes go out in the order
  they were made. The phone's language waits until all of them are answered, and is compared again only then.
- Until the answer is there the change is marked as open: a switch stands in the middle, a row has the new value
  with a sign that it waits. If the watch says no, the old value is there again, and the capsule says for five
  seconds that it did not work.
- The languages come with `Get` alone, and do not change in a session.
- The two moments of a period, of *Do Not Disturb* or the reminder to get up, always go out together. One
  alone would be checked against the other one as the watch has it by now, which the user may not have seen
  yet. Two that are the same are never sent: the app says so in the sheet, and its button does nothing.
- The interval of the reminder is offered as 30, 45, 60, 90 or 120 minutes. One that somebody else has set,
  such as 50, is shown as it is and stands among them.
- A minute of the day beyond 1439 is no time. The app takes it for one that is not there.
- A new setting of the watch: [adding a setting](guides/adding-a-setting.md).

## Find

**The watch.** `Locate` asks for 30 s, the longest there is. Whether the watch still draws attention is only
what `LocateChanged` says: it ends when the time is up, when somebody touches the watch, or with `Locate` 0.

**The phone.** `Ring` has it ring as an alarm does, for as long as the watch asks and at most 60 s. If the
volume of alarms is 0 or *do not disturb* lets none through, the app answers `DENIED`, and the watch says so.
The app changes neither. A 0 from the watch stops it, and so does "Found it" on the phone.

## Now playing

`MediaRemote` sends `SetState` to a watch that lists `media`: after Hello, and then as the
[specification](../spec/protocol.md#media-0x0011) says. How the app knows what plays is in
[the architecture](architecture.md#music).

- **One at a time.** While a state waits for its answer, later ones replace each other. Only the latest goes
  out next.
- **The position** is worked out right before a state is sent. A state that differs from the last one only in
  the position goes out if it is more than 1 s from where the watch counts by now, and only while the watch
  follows.
- **Refused.** If the watch says no, the app tries again after 2 s with what plays by then, three times in
  all. After that it waits for the next change.
- **Texts** are cut to what the schema allows, between characters. A line break or a tab in them becomes a
  space. A track without a known title has the name of its player there.
- **Follow** ends with the session. While it is on the app makes covers, with the longest edge and the most
  bytes that the watch has named. A new track waits up to 0.4 s for its cover, so that the watch does not have
  to draw twice. When it goes off, the cover that is there stays, and the next track has none.
- **ReadCover** gives as many bytes as were asked for, up to 4000 and up to what the watch takes in one message.
- **Command**

| The phone | Answers |
| --- | --- |
| Has done it. Whether the player obeyed is in the next state | `OK` |
| May not see what plays | `DENIED` |
| Has no track. For `PLAY` it presses the play button as a headset would: Android then starts the last player | `NOT_FOUND`, for `PLAY` `OK` |
| Knows no such action, or the volume is above 100 | `INVALID` |
| Has a volume that cannot be set, or that Android has left as it was | `FAILED` |

## When a watch cannot do something

What a watch has is in the `services` of its Hello, and for single values in what they leave out. A request for
a service that is not listed is refused on the phone, without a word on the radio.

| Missing | Then |
| --- | --- |
| Feature bit 0 of `device` | No *Find* beside the bar. `Ability.LOCATE` |
| `settings` | No row *Settings* on the watch's page. `Ability.SETTINGS` |
| One setting | No row for it |
| `media` | The app does not listen to players, and says nothing of music on any page, nor on Android's page for access to notifications. `Ability.MEDIA` |
| `activity` | Today's ring stays empty, and Activity shows what the phone has from before. A sync is over at once. `Ability.HISTORY` |
| Distance or energy in `Today` | No tile for it |
| `activity` in version 2, or the sensor: [Heart rate](#heart-rate) | No heart rate on any page: no card, no page of its own, no switch. `Ability.HEART` |
| `boot_manager` in [`DeviceInfo`](../spec/protocol.md#deviceinfo) | Its version is not known: `WatchIdentity.bootManager` is null. What it was before does not count |
| `time` | The clock is not set. Nothing says so |

Only the watch's own word decides, and never the version of its firmware. What it said last is kept with the
known watch, so that the pages are the same while it is away and after a new start of the app. A watch that the
app knows from before it kept this has said nothing yet: until its next Hello the row *Settings* is there and
cannot be opened, as every watch so far has some, and what only some watches have is not mentioned. One
function decides for the pages, `feature` in `Condition.kt` of `ui:screens`. A watch of today, without
distance, energy, heart rate and music, is the usual case, not an exception.

The other way round a watch decides by the `services` of the app's Hello what of the phone it offers: the
[table of features](../spec/protocol.md#features). The app lists `phone` and `media`.

What the other side adds later does no harm: an unknown service, event, field or status is passed over.

## Change the protocol

It is not ours. A change starts in JanusOS, and `tools/spec.py pull` brings it here:
[`spec`](../spec/AGENTS.md).
