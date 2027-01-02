<p align="center">
  <img src="docs/images/icon.png" width="108" alt="">
</p>

# Janus

The Android companion of watches that run JanusOS. It pairs with the watch, keeps its
clock right, copies the steps to the phone and changes the watch's settings. All data
stays on your phone and your watch: no account, no uploads. The app uses the network for one thing, to
read which versions there are, and only when you ask it to.

| Today | At night | A week |
| --- | --- | --- |
| ![Steps of the day in a ring, and by the hour](docs/images/today-light.png) | ![The same in dark](docs/images/today-dark.png) | ![A week of steps as bars](docs/images/week.png) |

| The first start | Finding the watch | The watch's settings |
| --- | --- | --- |
| ![The welcome, with a watch and a phone of glass before the Milky Way](docs/images/welcome.png) | ![Three watches nearby as drops of glass, the nearest one at the thumb](docs/images/pairing.png) | ![Brightness, time, language and the daily goal of the watch](docs/images/settings.png) |

## What it does

- **Pairs** with a comparison of six digits, and reconnects by itself from then on.
- **Sets the watch's clock** and zone, also after a journey and when summer time begins, unless
  you would rather do it yourself.
- **Has the watch speak the phone's language**, and follow when that is changed, unless you choose
  another one for it.
- **Copies the steps**, in quarters of an hour, whenever the two meet, and keeps them for good:
  today, by the hour, by week and month. The heart rate as well, if the watch measures it.
- **Shows** the battery, and the distance if the watch measures it.
- **Changes settings** of the watch: brightness, raise to wake, when the screen turns off, who sets the
  time, 24-hour clock, language, goal, name.
- **Finds** the watch from the phone, and the phone from the watch.
- **Looks for newer versions** of itself and of what runs on the watch: when you tap for it, or once a day if you
  turn that on. It reads one public list and sends nothing of you, your phone or your watch. To install something it
  opens the web page for that in your browser.

It is in English and Chinese. It speaks the [Janus Companion Protocol](spec/protocol.md).

Status: it works with a real watch.

## Install

Android 12 or newer runs the app. Take `janus-v<version>.apk` from the releases on GitHub. The file
with `-debug` is for work on the app. [Releases](docs/release.md) says what is in them.

## Build

JDK 21 and the Android SDK are needed. `tools/sdk.sh build` fetches the parts of the SDK into
`ANDROID_HOME`, and the checks also use Python 3. Then:

```sh
./gradlew assembleDebug      # app/build/outputs/apk/debug/
./gradlew check
```

The full glass material needs Android 13.

## Read

- [Documents](docs/README.md): what to read first for what, and the guides
- [Architecture](docs/architecture.md): the modules, the life of a connection, the sync
- [Design](docs/design.md): principles, material, color, type, motion, controls, screens, the icon
- [Protocol](docs/protocol.md): what the app says to the watch, and when
- [Testing](docs/testing.md): what runs where, end to end with a simulated watch
- [Releases](docs/release.md): which file, the version, the key, step by step
- [AGENTS.md](AGENTS.md): the rules for changes

## License

[GPL-3.0-only](LICENSE).
