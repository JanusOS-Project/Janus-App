# Storage

What outlives the process: the steps and the heart rate of every watch this phone ever had (Room), the one watch it
knows now, and what the user has chosen for the app itself (DataStore).

| File | Owns |
| --- | --- |
| `Storage.kt` | Opens them, and hands them out as the stores of `core:model` |
| `HistoryDatabase.kt`, `RoomHistoryStore.kt` | The steps, the heart rate and the resting rates of all watches, and where each copy stands |
| `PreferencesKnownWatchStore.kt` | The known watch, and what it said last |
| `PreferencesAppSettings.kt` | The settings of the app, which stay with every watch |
| `PreferencesUpdateStore.kt` | The last list of releases, when somebody looked, and what the user was told and has seen |

- Everything is `internal` but `Storage`, which `app` opens once.
- A page and the cursor behind it are one transaction. A cursor that goes back
  within the same history takes the later buckets along: the watch's clock was
  set back, and the watch has dropped them too.
- The steps and the heart rate have a cursor each, in tables of their own: a heart rate that is new to a phone is read
  from its start, without a word about the steps.
- A resting rate is the watch's last word on that day. A later one replaces it, and nothing but a clock that went back
  deletes it.
- Keep all of it for good: unpairing and another watch delete nothing.
- A day and an hour are those of the watch at that moment. They are computed when
  a bucket is stored, and asked for by index.
- What the watch can do is kept by the names of `Ability`: do not rename one. A file without it, as 0.0.1 wrote it, is
  a watch that has not said it yet, which is not the same as one that can do nothing.
- What the watch says of itself is replaced as a whole. A watch that no longer names its boot manager, as after it went
  back to 0.0.1, has none here either.
- What was told and seen is kept by the names of `Program`, as what a watch can do is by those of `Ability`.
- To look for updates is off in a file that does not say it, as 0.0.1 and 0.0.2 leave it. 0.0.3 had one switch for the
  app and the watch. What it says counts for each of the two that nobody has turned since, so never drop its key.
- A file that cannot be read is a watch that is not known, and no crash.
- All files stay out of backups: `app/src/main/res/xml/data_extraction.xml`.

## Change the schema

Raise `HistoryDatabase.VERSION`, write the migration, build once and add the new file in
`schemas/`. For new tables and columns Room makes the migration itself from the two files:
`autoMigrations`. `MigrationTest` opens a database of every version in there and finds its
steps again.

## Verification

`./gradlew :platform:storage:testDebugUnitTest`. The answers are compared with the
rule in a few lines, `InMemoryHistoryStore`. Change both together.
