// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Made-up players. Each step says what the player writes at a second, and what the watch then shows. No
 * real player was looked at: these are the ways that people describe.
 */
class TitlesTest {
    private val titles = Titles()
    private var now = 0L
    private var last = Heard(null)
    private var reading = Reading(null, null, null, 0, null)

    /** The player says something [after] some seconds. What is not named is as before, and the position goes on. */
    private fun say(
        title: String? = last.title,
        after: Double = 4.0,
        artist: String? = last.artist,
        album: String? = last.album,
        id: String? = last.id,
        length: Long? = last.length,
        position: Double? = null,
        speed: Float = last.speed,
    ): Reading {
        pass(after)
        val at = position?.let { (it * 1000).toLong() } ?: last.position
        last = Heard(title, artist, album, id, length, at, speed)
        reading = titles.read(last, now)
        return reading
    }

    /** Nothing is said, and the timer of the last reading goes off when it is time. */
    private fun pass(seconds: Double) {
        val end = now + (seconds * 1000).toLong()
        while (true) {
            val review = reading.reviewAt?.takeIf { it <= end } ?: break
            go(review)
            reading = titles.read(last, now)
            assertTrue("a review leads to another at once", reading.reviewAt?.let { it > now } ?: true)
        }
        go(end)
    }

    private fun go(to: Long) {
        last = last.copy(position = last.position?.plus(((to - now) * last.speed).toLong()))
        now = to
    }

    /** What is shown some seconds later. */
    private fun later(seconds: Double): Reading = say(after = seconds)

    private fun shows(title: String?, artist: String?, line: String?, reading: Reading = this.reading) =
        assertEquals(Triple(title, artist, line), Triple(reading.title, reading.artist, reading.line))

    private fun song(title: String = "晴天", artist: String? = "周杰伦", length: Long? = 269_000) =
        say(title, after = 0.0, artist = artist, album = "叶惠美", length = length, position = 0.0)

    @Test
    fun `a player without lyrics shows the title, track after track`() {
        song()
        shows("晴天", "周杰伦", null)
        val first = reading.track
        later(200.0)
        shows("晴天", "周杰伦", null)
        assertNull(reading.reviewAt)
        say("以父之名", length = 342_000, position = 0.0)
        shows("以父之名", "周杰伦", null)
        assertNotEquals(first, reading.track)
        // Skipped one after the other, quicker than lines are sung
        for (number in 1..10) {
            say(
                "Track $number",
                after = 1.5,
                artist = "Artist $number",
                length = 200_000L + number * 1000,
                position = 0.0,
            )
            shows("Track $number", "Artist $number", null)
        }
    }

    @Test
    fun `lines in the title are lines, from the first one on`() {
        song()
        val track = reading.track
        say("故事的小黄花", after = 29.0)
        shows("晴天", "周杰伦", "故事的小黄花")
        say("从出生那年就飘着")
        shows("晴天", "周杰伦", "从出生那年就飘着")
        // Between two verses the title is back, or nothing is there
        say("晴天", after = 6.0)
        shows("晴天", "周杰伦", null)
        say("童年的荡秋千", after = 30.0)
        shows("晴天", "周杰伦", "童年的荡秋千")
        say("", after = 6.0)
        shows("晴天", "周杰伦", null)
        // A solo of two minutes over the last line does not make a title of it
        say("随记忆一直晃到现在", after = 5.0)
        later(120.0)
        shows("晴天", "周杰伦", "随记忆一直晃到现在")
        assertEquals(track, reading.track)
        // And the next song is one
        say("三年二班", length = 280_000, position = 0.0)
        shows("三年二班", "周杰伦", null)
        assertNotEquals(track, reading.track)
    }

    @Test
    fun `a new track is one, whatever of it tells so`() {
        fun sung() {
            titles.leave()
            song(length = 200_000 + now % 60_000)
            say("line one", after = 20.0)
            say("line two")
            shows("晴天", "周杰伦", "line two")
        }
        sung()
        shows("Next", "周杰伦", null, say("Next", length = 300_000))
        sung()
        shows("Next", "Somebody", null, say("Next", artist = "Somebody", position = 0.0))
        sung()
        shows("Next", "周杰伦", null, say("Next", album = "Other", position = 0.0))
        sung()
        say("line", id = "a", position = last.position!! / 1000.0)
        shows("Next", "周杰伦", null, say("Next", id = "b", position = 0.0))
        sung()
        // Only the position: a length to the second is that of many songs
        titles.leave()
        shows("Next", "周杰伦", null, say("Next", length = null, position = 0.0))
    }

    @Test
    fun `a skip soon after the beginning is one, also between two of the same length`() {
        song("Rain", artist = "Sounds", length = 180_000)
        shows("Wind", "Sounds", null, say("Wind", after = 12.0, position = 0.0))
        shows("Sea", "Sounds", null, say("Sea", after = 7.0, position = 0.0))
    }

    @Test
    fun `whatever else changes with each line, a song that goes on is that song`() {
        song()
        val track = reading.track
        say("故事的小黄花", after = 29.0, id = "1", album = "故事的小黄花")
        shows("晴天", "周杰伦", "故事的小黄花")
        say("从出生那年就飘着", id = "2", album = "从出生那年就飘着")
        shows("晴天", "周杰伦", "从出生那年就飘着")
        assertEquals(track, reading.track)
    }

    @Test
    fun `title and artist in the artist, and a line in the title`() {
        song("Love Story", "Taylor")
        say("We were both young", after = 16.0, artist = "Love Story - Taylor")
        shows("Love Story", "Taylor", "We were both young")
        say("when I first saw you")
        shows("Love Story", "Taylor", "when I first saw you")
        // By now it is known what this player does: the next one may begin with a line
        say("♪", artist = "Blank - Space - Taylor", length = 231_000, position = 0.0)
        shows("Blank - Space", "Taylor", "♪")
        say("Style", artist = "Style - Taylor", length = 232_000, position = 0.0)
        shows("Style", "Taylor", null)
        // And one without lyrics
        say("Clean", artist = "Taylor", length = 233_000, position = 0.0)
        shows("Clean", "Taylor", null)
    }

    @Test
    fun `other dashes, the other order, and names with a dash of their own`() {
        song("晴天", "周杰伦")
        say("故事的小黄花", after = 29.0, artist = "晴天-周杰伦")
        shows("晴天", "周杰伦", "故事的小黄花")
        say("第一句", artist = "三年二班-周杰伦", length = 280_000, position = 0.0)
        shows("三年二班", "周杰伦", "第一句")

        val other = TitlesTest()
        other.song("Take On Me", "a-ha")
        other.say("We're talking away", after = 20.0, artist = "a-ha - Take On Me")
        other.shows("Take On Me", "a-ha", "We're talking away")
        other.say("Dum dum", artist = "a-ha - Cry Wolf", length = 280_000, position = 0.0)
        other.shows("Cry Wolf", "a-ha", "Dum dum")

        val plain = TitlesTest()
        plain.song("Song", "Simon - Garfunkel")
        plain.shows("Song", "Simon - Garfunkel", null)
        plain.say("Hello darkness", after = 5.0)
        plain.shows("Song", "Simon - Garfunkel", "Hello darkness")
    }

    @Test
    fun `lyrics begin with who has made them`() {
        song()
        say("晴天 - 周杰伦", after = 1.0)
        shows("晴天", "周杰伦", null)
        say("作词：周杰伦", after = 2.0)
        shows("晴天", "周杰伦", "作词：周杰伦")
        say("作曲：周杰伦", after = 2.0)
        shows("晴天", "周杰伦", "作曲：周杰伦")
        // Without the title before it nobody knows it, but this is none
        say("词：方文山", artist = "周杰伦", length = 300_000, position = 0.0)
        shows(null, "周杰伦", "词：方文山")
        say("一句")
        shows(null, "周杰伦", "一句")
    }

    @Test
    fun `who comes in the middle of a song does not take a line for its title`() {
        say("故事的小黄花", after = 0.0, artist = "周杰伦", length = 269_000, position = 60.0)
        shows("故事的小黄花", "周杰伦", null)
        say("从出生那年就飘着")
        shows(null, "周杰伦", "从出生那年就飘着")
        say("童年的荡秋千")
        shows(null, "周杰伦", "童年的荡秋千")
        // The next one is heard from its beginning
        say("三年二班", length = 280_000, position = 0.0)
        shows("三年二班", "周杰伦", null)
        say("line", after = 20.0)
        shows("三年二班", "周杰伦", "line")
    }

    @Test
    fun `who comes in the middle and hears the title for long knows it`() {
        say("晴天", after = 0.0, artist = "周杰伦", length = 269_000, position = 20.0)
        // Now a Bluetooth loudspeaker is connected, and this player begins to write lines
        say("从出生那年就飘着", after = 60.0)
        shows("晴天", "周杰伦", "从出生那年就飘着")
    }

    @Test
    fun `a connection that comes back in the same song still knows its title`() {
        song()
        say("line one", after = 20.0)
        say("line two")
        titles.leave()
        // 90 s later, half of them paused
        say("line nine", after = 90.0, position = 70.0)
        shows("晴天", "周杰伦", "line nine")
        titles.leave()
        // Another song by now, in the middle of it
        say("line three", after = 600.0, length = 300_000, position = 100.0)
        shows("line three", "周杰伦", null)
        say("line four")
        shows(null, "周杰伦", "line four")
    }

    @Test
    fun `chapters of a short podcast are titles, a little late at worst`() {
        say("Welcome", after = 0.0, artist = "The Show", length = 900_000, position = 0.0)
        say("The news", after = 120.0)
        // This may be a line, for as long as a line may stay
        shows("Welcome", "The Show", "The news")
        later(39.0)
        shows("Welcome", "The Show", "The news")
        later(2.0)
        shows("The news", "The Show", null)
        // Not taken in twice
        say("The weather", after = 100.0)
        shows("The weather", "The Show", null)
        later(60.0)
        shows("The weather", "The Show", null)
        assertEquals("all of it is one track", 1, reading.track)
    }

    @Test
    fun `a station and a mix change their titles for good reason`() {
        for (length in listOf(null, 3_600_000L)) {
            val radio = TitlesTest()
            radio.say("Station", after = 0.0, artist = "Radio One", length = length, position = 0.0)
            for (number in 1..8) {
                radio.say("Artist $number - Song $number", after = 170.0 + number)
                radio.shows("Artist $number - Song $number", "Radio One", null)
            }
            // A jingle and an advertisement between two songs
            radio.say("Radio One!", after = 180.0)
            radio.shows("Radio One!", "Radio One", null)
            radio.say("Buy this", after = 8.0)
            radio.shows("Buy this", "Radio One", null)
            radio.say("Artist 9 - Song 9", after = 30.0)
            radio.shows("Artist 9 - Song 9", "Radio One", null)
        }
    }

    @Test
    fun `lines without a length need three to be believed, and a wrong belief ends`() {
        song(length = null)
        say("one", after = 25.0)
        shows("one", "周杰伦", null)
        say("two")
        shows("two", "周杰伦", null)
        say("three")
        shows("晴天", "周杰伦", "three")
        later(80.0)
        shows("晴天", "周杰伦", "three")
        // By then it is not sung any more: a station that had much to say
        later(11.0)
        shows("three", "周杰伦", null)
        assertNull(reading.reviewAt)
    }

    @Test
    fun `a pause proves nothing`() {
        song()
        say("a line", after = 20.0)
        say(after = 3.0, speed = 0f)
        assertNull("no timer while nothing plays", reading.reviewAt)
        later(3_600.0)
        shows("晴天", "周杰伦", "a line")
        say(after = 0.0, speed = 1f)
        shows("晴天", "周杰伦", "a line")
        assertEquals(now + 37_000, reading.reviewAt)
    }

    @Test
    fun `twice as fast is as steady`() {
        song()
        say(after = 0.0, speed = 2f)
        say("a line", after = 10.0)
        assertEquals(20_000L, last.position)
        shows("晴天", "周杰伦", "a line")
        say("another", after = 2.0)
        shows("晴天", "周杰伦", "another")
    }

    @Test
    fun `a jump within a song that is sung stays in it, also to its beginning`() {
        song()
        say("line one", after = 20.0)
        say("line two")
        val track = reading.track
        say("line nine", position = 150.0)
        shows("晴天", "周杰伦", "line nine")
        // On repeat it begins again with its title or with a line
        say("晴天", position = 0.0)
        shows("晴天", "周杰伦", null)
        say("line one", after = 20.0)
        say("line two", position = 0.5)
        shows("晴天", "周杰伦", "line two")
        assertEquals(track, reading.track)
    }

    @Test
    fun `the name of a file gives way to the title as soon as the player has read it`() {
        for (draft in listOf("track01.mp3", "<unknown>", "", "Sunny")) {
            val player = TitlesTest()
            player.say(draft, after = 0.0, artist = null, length = 269_000, position = 0.0)
            player.say("Sunny Day", after = 0.6)
            player.shows("Sunny Day", null, null)
            player.say("a line", after = 20.0)
            player.shows("Sunny Day", null, "a line")
        }
        // The length comes with it
        say("whatever", after = 0.0, length = null, position = 0.0)
        say("晴天", after = 0.6, length = 269_000)
        shows("晴天", null, null)
    }

    @Test
    fun `a title that comes before its position is a new track all the same`() {
        song(length = 200_000)
        later(100.0)
        // The next one is as long to the millisecond, and its position comes half a second late
        say("Next")
        shows("晴天", "周杰伦", "Next")
        say(after = 0.5, position = 0.4)
        shows("Next", "周杰伦", null)
        later(60.0)
        shows("Next", "周杰伦", null)
    }

    @Test
    fun `a player that does not tell where it is needs more of it`() {
        val length = 269_000L
        titles.read(Heard("A", length = length), 0)
        assertEquals("B", titles.read(Heard("B", length = length), 100_000).title)
        assertEquals("C", titles.read(Heard("C", length = length), 104_000).title)
        val third = titles.read(Heard("D", length = length), 108_000)
        assertEquals("A" to "D", third.title to third.line)
    }

    @Test
    fun `a line is not the title of a track for long, whatever a player does`() {
        // Songs with lyrics, begun anywhere, with pauses, jumps and solos, by a player that keeps its lengths
        for (seed in 1..3000) {
            val random = Random(seed)
            val player = TitlesTest()
            var wrong = 0.0
            repeat(6) { number ->
                val length = 180_000L + random.nextLong(100_000)
                val start = if (number == 0) random.nextDouble(0.0, 100.0) else 0.0
                val sung = number > 0 || start > 12
                val title = "Song $number"
                fun check(seconds: Double) {
                    val shown = player.reading.title
                    if (shown != null && shown != title) wrong += seconds else wrong = 0.0
                    assertTrue("$seed: $shown for $title for $wrong s", wrong <= 45)
                }
                player.say(if (sung && number == 0) "line x" else title, 0.1, "Somebody", null, null, length, start)
                repeat(random.nextInt(20)) { count ->
                    val pause = random.nextInt(12) == 0
                    val after = if (pause) random.nextDouble(20.0, 39.0) else random.nextDouble(1.0, 9.0)
                    check(after)
                    player.say(if (random.nextInt(9) == 0) title else "line $number $count", after)
                }
                check(0.0)
            }
        }
    }
}
