# The copy of the web page's library

The page that updates a watch, janus-webota, has a library that talks to JanusOS and to the boot manager over their
serial service. The app runs the same files in [`core:firmware`](../core/firmware/AGENTS.md). All of it but this file is
a copy, and nobody edits it here: a fault would then be repaired in one of two places.

| Path | Is |
| --- | --- |
| `lib/` | The library, without the two files that know the radio of a browser |
| `page/texts/`, `page/troubles.js` | What the page says in each language, and of which reasons. For the tests alone, which hold the app's words against it |
| `test/rec/` | What went over the radio in each case that janus-webota tests, byte by byte |
| `test/*.mjs` | Those cases, the watch they are played with, and its clock |
| `SHA256SUMS` | The checksum of each file, and the commit of janus-webota they came from |

## Bring a new version

1. Change the library in janus-webota, with its recordings, and commit it there. The commit is recorded here, so
   `pull` refuses a tree with open changes in those files.
2. `tools/webota.py pull <janus-webota>` replaces `lib`, `page` and `test`, and writes `SHA256SUMS`.
3. If `SHA256SUMS` says that a file has gone or come, look whether `NOT_OURS` in the tool is still right.
4. Run the tests of `core:firmware`. What `lib/host.js` asks for and says is in janus-webota's `docs/library.md`. A
   reason that is new there gets its place in `Passage.kt`.
5. Run `WebWordsTest` of `ui:screens`. It has the words that the app and the page share, and fails where the page has
   changed one. Change the app's with it, in both languages.

## Verification

`tools/webota.py check` compares every file with its checksum, and is part of `./gradlew check`. Then
`./gradlew :core:firmware:test` plays every recording in the app's own engine. Neither
sees that janus-webota has gone on since the copy.
