// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import kotlin.math.abs

/** What a player says of its track at one moment. Null is what it does not say. Times are in ms. */
internal data class Heard(
    val title: String?,
    val artist: String? = null,
    val album: String? = null,
    val id: String? = null,
    val length: Long? = null,
    /** Where the track is now. */
    val position: Long? = null,
    /** How fast it goes on, 0 while it stands still. */
    val speed: Float = 1f,
)

/** What is made of it. */
internal data class Reading(
    /** Null if nobody has said it yet. */
    val title: String?,
    val artist: String?,
    /** What is sung now. */
    val line: String?,
    /** Another track has another number. */
    val track: Int,
    /** Read again at this moment, also if the player says nothing: a guess is confirmed by time alone. */
    val reviewAt: Long?,
)

/**
 * Tells the line that is sung from the title of the track, for one player that writes both into the
 * title. Why, and what it goes by, is in docs/architecture.md, "Music". Not verified with real players.
 *
 * [read] wants every word of the player in order, and [leave] when nobody listens any more. The clock
 * is the caller's.
 */
internal class Titles {
    private enum class Singing {
        /** The title is the title. */
        NO,

        /** One change that looks like a line. Time or the next one will tell. */
        MAYBE,
        YES,
    }

    private var last: Heard? = null
    private var lastAt = 0L
    private var away = true

    private var track = 0
    private var singing = Singing.NO

    /** The title of the track. Only if [sure] it is more than the first thing that was heard. */
    private var known: String? = null
    private var sure = false

    /** The beginning of the track was heard. */
    private var witnessed = false

    /** The artist while nothing was sung. */
    private var plainArtist: String? = null

    /** What looked like a line has stayed. This track has to do more to be believed again. */
    private var doubted = false

    /** For how long the title has been there, not counting pauses. */
    private var stayed = 0L
    private var changes = 0

    /** Changes that each came soon after the one before. */
    private var quick = 0

    /** This player has written title and artist into the artist, in this form. So it will with the next track. */
    private var form: Form? = null

    private class Form(val dash: String, val titleFirst: Boolean)

    /** What the player says meanwhile is missed. */
    fun leave() {
        away = true
    }

    fun read(heard: Heard, now: Long): Reading {
        val before = last
        if (before == null) {
            begin(heard)
        } else {
            val passed = ((now - lastAt) * before.speed).toLong()
            val expected = before.position?.plus(passed)
            val steady = if (expected == null || heard.position == null) {
                null
            } else {
                abs(heard.position - expected) < STEADY
            }
            // Of what was missed only the position can say that it was played
            if (before.speed > 0 && (!away || steady == true)) stayed += now - lastAt
            val again = heard.position != null && heard.position < BEGINNING &&
                (expected == null || expected - heard.position > STEADY)
            when {
                isAnother(before, heard, steady, again) -> begin(heard)
                !same(before.title, heard.title) -> change(before, heard, steady)
            }
        }
        last = heard
        lastAt = now
        away = false
        review(heard)
        return reading(heard, now)
    }

    private fun isAnother(before: Heard, heard: Heard, steady: Boolean?, again: Boolean): Boolean {
        val exact = before.length != null && before.length == heard.length
        val differs = differ(before.id, heard.id) || differ(before.album, heard.album) ||
            !related(before.artist, heard.artist)
        return when {
            // To the millisecond, and it goes on: whatever else the player writes, it is this one
            exact && steady == true -> false

            before.length != null && heard.length != null && !exact ->
                // Some correct themselves once they have read all of the file
                steady != true || abs(before.length - heard.length) > CORRECTION || differs ||
                    !same(before.title, heard.title)

            differs -> true

            // The same words from the beginning are a repetition. But some tell the new title first and the new
            // position after it
            same(before.title, heard.title) ->
                again && changes > 0 && stayed < LATE && !same(heard.title, known) && !(exact && singing == Singing.YES)

            again -> !(exact && singing == Singing.YES)

            away -> !exact

            else -> false
        }
    }

    private fun begin(heard: Heard) {
        track++
        witnessed = !away || (heard.position != null && heard.position < BEGINNING)
        singing = Singing.NO
        doubted = false
        stayed = 0
        changes = 0
        quick = 0
        plainArtist = null
        name(heard)
        val both = form?.let { split(heard.artist.orEmpty(), it) }
        when {
            both != null -> {
                known = both.first
                sure = true
                singing = Singing.YES
            }

            // No track has such a title. The player has begun with the lyrics
            isCredit(heard.title) -> {
                known = null
                sure = false
                singing = Singing.YES
            }
        }
    }

    /** What is there now is the title, as far as one can know. */
    private fun name(heard: Heard) {
        known = heard.title?.trim()?.ifEmpty { null }
        sure = witnessed && known != null
    }

    private fun change(before: Heard, heard: Heard, steady: Boolean?) {
        val first = changes == 0 && singing == Singing.NO
        // A name for the file first, and the right one once it was read
        val arrives = first && (before.title.isNullOrBlank() || (stayed < LATE && isDraft(before, heard)))
        val sung = isCredit(heard.title) || isTitleOf(heard.title.orEmpty(), known, heard.artist)
        if (arrives && !sung) {
            name(heard)
            stayed = 0
            return
        }
        when (singing) {
            Singing.NO -> {
                val song = isSong(heard)
                if (stayed >= TITLE && (!sure || !song) && !before.title.isNullOrBlank()) {
                    known = before.title.trim()
                    sure = true
                }
                val exact = before.length == heard.length
                if (song && exact && steady == true && !doubted) {
                    singing = Singing.MAYBE
                } else {
                    quick = if (changes > 0 && stayed < SOON) quick + 1 else 0
                    if (quick >= 2) singing = Singing.YES
                }
            }

            Singing.MAYBE -> singing = Singing.YES

            Singing.YES -> Unit
        }
        changes++
        stayed = 0
    }

    /** What time alone tells. */
    private fun review(heard: Heard) {
        if (heard.title.isNullOrBlank() || same(heard.title, known)) return
        val song = isSong(heard)
        val over = when (singing) {
            Singing.NO -> return
            Singing.MAYBE -> stayed >= TITLE
            Singing.YES -> !song && stayed >= SILENCE
        }
        if (!over) return
        singing = Singing.NO
        doubted = true
        quick = 0
        if (!sure || !song) {
            known = heard.title.trim()
            sure = true
        }
    }

    private fun reading(heard: Heard, now: Long): Reading {
        val said = heard.title?.trim()?.ifEmpty { null }
        if (singing == Singing.NO) {
            plainArtist = heard.artist ?: plainArtist
            return Reading(said ?: known, heard.artist, null, track, null)
        }
        val (title, artist) = apart(heard.artist)
        val isTitle = said == null || same(said, title) || isTitleOf(said, title, artist)
        val wait = when {
            isTitle || heard.speed <= 0 -> null
            singing == Singing.MAYBE -> TITLE - stayed
            isSong(heard) -> null
            else -> SILENCE - stayed
        }
        return Reading(title, artist, said.takeUnless { isTitle }, track, wait?.let { now + it.coerceAtLeast(0) })
    }

    /** Title and artist, out of an artist that may have both while something is sung. */
    private fun apart(artist: String?): Pair<String?, String?> {
        val title = known.takeIf { sure }
        if (artist == null) return title to plainArtist
        if (title == null) {
            val usual = form ?: DASHES.map { Form(it, titleFirst = true) }.firstOrNull { split(artist, it) != null }
            val both = usual?.let { split(artist, it) } ?: return null to artist
            if (same(both.second, plainArtist)) form = usual
            return both
        }
        // Beside a title that is known any dash will do, and either order
        for (dash in DASHES + DASHES.map(String::trim)) {
            val first = artist.startsWith(title + dash)
            if (!first && !artist.endsWith(dash + title)) continue
            val rest = (if (first) artist.removePrefix(title + dash) else artist.removeSuffix(dash + title)).trim()
            if (rest.isEmpty()) continue
            form = Form(dash, first)
            return title to rest
        }
        return title to artist
    }

    /** Title and artist. A title has a dash of its own more often than a name. */
    private fun split(text: String, form: Form): Pair<String, String>? {
        val at = if (form.titleFirst) text.lastIndexOf(form.dash) else text.indexOf(form.dash)
        if (at <= 0) return null
        val first = text.substring(0, at).trim()
        val second = text.substring(at + form.dash.length).trim()
        if (first.isEmpty() || second.isEmpty()) return null
        return if (form.titleFirst) first to second else second to first
    }

    /** Lyrics often begin with both. */
    private fun isTitleOf(line: String, title: String?, artist: String?) =
        title != null && artist != null && line.length <= title.length + artist.length + 5 &&
            line.contains(title, ignoreCase = true) && line.contains(artist, ignoreCase = true)

    private fun related(one: String?, other: String?): Boolean {
        if (one.isNullOrBlank() || other.isNullOrBlank()) return true
        return one.contains(other, ignoreCase = true) || other.contains(one, ignoreCase = true)
    }

    private fun isDraft(before: Heard, heard: Heard): Boolean {
        val draft = before.title.orEmpty().trim()
        return (before.length == null && heard.length != null) || related(draft, heard.title) ||
            DRAFT.matches(draft)
    }

    private fun isSong(heard: Heard) = heard.length != null && heard.length <= LONGEST_SONG

    private fun isCredit(title: String?) = title != null && CREDIT.containsMatchIn(title)

    private fun differ(one: String?, other: String?) =
        !one.isNullOrBlank() && !other.isNullOrBlank() && !same(one, other)

    private fun same(one: String?, other: String?) =
        one.orEmpty().trim().equals(other.orEmpty().trim(), ignoreCase = true)

    private companion object {
        /** A track that has not gone further than this is at its beginning. Hardly a song sings by then. */
        const val BEGINNING = 5_000L

        /** How far a position may be from where it should be: players round, and a word takes its time. */
        const val STEADY = 2_000L

        /** A player says all that belongs together within this time. */
        const val LATE = 3_000L

        /** A length that differs by no more is the same one, read again. */
        const val CORRECTION = 1_500L

        /** No line stays for so long, and hardly a title for less. */
        const val TITLE = 40_000L

        /** One line follows another within this. */
        const val SOON = 20_000L

        /** A song may go on without a word for a while. */
        const val SILENCE = 90_000L

        /** What is longer is a mix, a play or a station, where titles change for good reason. */
        const val LONGEST_SONG = 20 * 60_000L

        val DASHES = listOf(" - ", " – ", " — ")

        /** Who has made it: the first lines of many lyrics, as "written by: ...". */
        val CREDIT = Regex(
            """^\s*(作\s?词|作\s?曲|编\s?曲|填\s?词|制作人|演唱|原唱|监制|混音|母带|词|曲|""" +
                """lyrics( by)?|written by|composed by|composer|lyricist|produced by|producer)\s*[:：]""",
            RegexOption.IGNORE_CASE,
        )

        /** What stands there until the player has read the file. */
        val DRAFT = Regex("""<?unknown>?.*|未知.*|.*\.(mp3|flac|m4a|ogg|opus|wav|aac)""", RegexOption.IGNORE_CASE)
    }
}
