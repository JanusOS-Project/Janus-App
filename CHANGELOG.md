# Changelog

What is new for those who use the app. The part of a version is also the text of its release on GitHub, whose page
breaks a line where this file does: each point is one line.

## 0.0.4

### New

- **Heart rate**, for a watch that measures it: on Today a card with the latest one, how long ago it was, and the lowest and the highest of the day. A tap opens the page with each day of a week or a month, each hour of a day, and the resting rate of the days. It comes with JanusOS 0.0.3: with an older one the app shows none of it.
- **Measure heart rate all day** is a switch among the settings of such a watch.
- **Watch updates** and **App updates** are two pages now, each with its own mark and its own notification. JanusOS and the boot manager are on the first, among the rows of your watch. Janus itself is on the second, among those of the app.
- **Look once a day** can be turned on for the watch and for the app alone. If you had it on, both are on. Janus still looks no more than once a day for the two together.

### Better

- Janus finds your watch faster while its screen is dark: as long as the app is open it listens all the time for the first minute. In the background it saves the battery as before.
- When you open the app, it looks for your watch at once, also if some attempts before have failed.
- The setup helper is called the boot manager now, as on the watch. It is the same small program: it starts JanusOS, and also installs, updates and repairs it.
- About this watch shows facts only. What is newer is on Watch updates.
- Developer options: a program that is made for the HK10 ULTRA3 is shown with the name of that watch, and is not loaded into another model. If the watch's screen stays dark while its boot manager asks for the number, the page says which two keys to hold instead.

## 0.0.3

### New

- **Updates**, a page that says whether there is a newer version of Janus, of JanusOS or of the setup helper on your watch, and what is new in it. Its buttons lead to the web page where you get it. The app installs nothing by itself.
- **Look once a day**, off by default. With it Janus tells you once, without a sound, when something newer is there.
- **Chrome on this phone can reach your watch.** On the way to the setup web page Janus lets go of the watch. It connects again with a tap on "Connect again", or by itself after half an hour, later if the phone is asleep.
- **About this watch** also shows the version of the setup helper, the small program that installs and repairs JanusOS. The watch says it from JanusOS 0.0.2 on.

### Better

- Janus can now use the network, which it could not before, and does so only to look for newer versions: when you tap "Look now", and once a day if you turn that on. It reads one public list on GitHub and sends nothing of you, your phone or your watch. The page about privacy says the same.

## 0.0.2

### New

- **Shorter pages.** Each says one thing. The reasons and the help are in rows that open with a tap.
- **The page of your watch knows more while the watch is away.** The app remembers what the watch can do, also after the app was closed.
- **About this app** can be opened from the first page, before there is a watch.
- **Developer options**, off by default, for people who work on the watch's system. With them the app loads JanusOS or Janus Boot Manager from a file into the RAM of the watch, over Bluetooth. It is not installed, and gone after a restart. A JanusOS that is made to be installed can still change the settings and the system on the watch: the app warns you before it loads one.

### Better

- If the watch runs a program that does not know your phone, the pairing is kept. The app connects again by itself once the installed JanusOS is back.
- The page about privacy says exactly where your data is: on your phone and on your watch.

### For watches to come

The app can already control music from the watch, and change vibration, the hours of Do Not Disturb and the reminder to get up. JanusOS 0.0.1 has none of these yet, and with it the app does not show them.

## 0.0.1

The first release: pairing, the watch's clock, the steps of each day, the watch's settings, and finding the watch or the phone.
