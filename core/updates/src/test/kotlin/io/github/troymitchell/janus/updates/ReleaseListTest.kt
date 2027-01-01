// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.model.Changes
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.Release
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseListTest {
    private fun read(text: String): ReleaseList = when (val reading = ReleaseList.read(text)) {
        is Reading.Read -> reading.list
        is Reading.TooNew -> throw AssertionError("too new: ${reading.format}")
        is Reading.Broken -> throw AssertionError(reading.what)
    }

    private fun ReleaseList.newest(program: Program) = newest(program, MODEL)?.version

    @Test
    fun `the list as it was on the day it began`() {
        val list = read(checkNotNull(javaClass.getResource("/index-2026-12-30.json")).readText())
        val model = checkNotNull(list.modelOf("HK10 Pro Max+"))
        val first = Release(
            "0.0.1",
            LocalDate.of(2026, 12, 30),
            Changes(
                english = listOf(
                    "The first release of JanusOS",
                    "Watch faces, steps, raise to wake and Low Power Mode",
                    "Works with the Android app Janus",
                ),
                chinese = listOf("JanusOS 的第一个版本", "表盘、计步、抬腕亮屏、低电量模式", "可以配合安卓应用 Janus 使用"),
            ),
        )
        assertEquals(first, list.newest(Program.JANUS_OS, model))
        assertEquals(first, list.newest(Program.BOOT_MANAGER, model))
        assertEquals(Release("0.0.2", LocalDate.of(2026, 12, 29), null), list.app)
        assertEquals("$APP_PAGE/tag/v0.0.2", list.appPage)
        assertNull(list.modelOf("HK10 Pro Max"))
        assertNull(list.modelOf("HK10 ULTRA3"))
    }

    /** As the page's tools make it: `watches` has those that anything is released for, each release those it is for. */
    @Test
    fun `a watch that comes later has its own releases, and the others keep theirs`() {
        val (plus, ultra) = "hk10promaxplus" to "hk10ultra3"
        val watches = mapOf(plus to "HK10 Pro Max+", ultra to "HK10 ULTRA3")
        val older = listOf(entry("0.0.2", model = plus), entry("0.0.1", model = plus))
        val both = read(
            list(
                jbm = listOf(entry("0.0.4", model = plus), entry("0.0.3", models = listOf(plus, ultra))) + older,
                janusos = listOf(entry("0.0.3", models = listOf(plus, ultra))) + older,
                watches = watches,
            ),
        )
        assertEquals(listOf(plus, ultra), watches.values.map(both::modelOf))
        assertEquals("0.0.4", both.newest(Program.BOOT_MANAGER, plus)?.version)
        assertEquals("one for the others is none for it", "0.0.3", both.newest(Program.BOOT_MANAGER, ultra)?.version)
        assertEquals(listOf("0.0.3", "0.0.3"), listOf(plus, ultra).map { both.newest(Program.JANUS_OS, it)?.version })
        // Its boot manager comes first, and JanusOS after it
        val first = read(
            list(
                jbm = listOf(entry("0.0.3", models = listOf(plus, ultra))),
                janusos = older,
                watches = watches,
            ),
        )
        assertEquals("0.0.3", first.newest(Program.BOOT_MANAGER, ultra)?.version)
        assertNull(first.newest(Program.JANUS_OS, ultra))
    }

    @Test
    fun `the newest is the one with the highest number, wherever it stands`() {
        val list = read(list(jbm = listOf("0.0.9", "0.0.10", "0.0.2").map(::entry)))
        assertEquals("0.0.10", list.newest(Program.BOOT_MANAGER))
    }

    @Test
    fun `a pre-release is not offered, also if there is no other`() {
        val list =
            read(
                list(
                    jbm = listOf(entry("0.0.3", pre = true), entry("0.0.2")),
                    janusos = listOf(entry("0.0.3", pre = true)),
                ),
            )
        assertEquals("0.0.2", list.newest(Program.BOOT_MANAGER))
        assertNull(list.newest(Program.JANUS_OS))
    }

    @Test
    fun `a release counts for the watches it has the right package for`() {
        val list = read(
            list(
                // One that only takes a watch over, one for another watch, and one without any
                jbm = listOf(entry("0.0.4", kinds = listOf("stock")), entry("0.0.3", model = "other"), entry("0.0.2")),
                janusos = listOf(entry("0.0.3", kinds = emptyList()), entry("0.0.2", kinds = listOf("janus"))),
            ),
        )
        assertEquals("0.0.2", list.newest(Program.BOOT_MANAGER))
        assertEquals("0.0.2", list.newest(Program.JANUS_OS))
        assertEquals("0.0.3", list.newest(Program.BOOT_MANAGER, "other")?.version)
    }

    @Test
    fun `one program may have no release, and the list need not know the app`() {
        val list = read(list(jbm = emptyList(), app = null))
        assertNull(list.newest(Program.BOOT_MANAGER))
        assertEquals("0.0.1", list.newest(Program.JANUS_OS))
        assertNull(list.app)
        assertNull(read(list(app = "null")).app)
    }

    @Test
    fun `what a later list has more is passed over`() {
        val more = list().replaceFirst("{", """{"mirrors": ["a", {"b": 1}], """)
            .replace(""""programs": {""", """"programs": {"bootloader": 7, """)
            .replace(""""pre": false""", """"pre": false, "signed": {"by": null}""")
        assertEquals("0.0.1", read(more).newest(Program.JANUS_OS))
    }

    @Test
    fun `a higher format is that and no mistake, whatever else is in it`() {
        for (text in listOf(list(format = "3"), """{"format": 3}""", """{"format": 3, "programs": 1}""")) {
            assertEquals(3, (ReleaseList.read(text) as Reading.TooNew).format)
        }
        assertEquals(Int.MAX_VALUE, (ReleaseList.read("""{"format": 99999999999}""") as Reading.TooNew).format)
    }

    @Test
    fun `half a list, another file and one that is wrong anywhere are no list`() {
        val whole = list(app = app("0.0.2")).trim()
        val changes = """"changes": {"en": ["New in 0.0.1"], "zh": ["0.0.1 的新内容"]}"""
        val wrong = listOf(
            "", "<!DOCTYPE html><html><body>Log in</body></html>", "[]", "2", "null", "{}",
            whole.take(whole.length / 2), whole.dropLast(1),
            // The format before this one, and what is no number
            list(format = "1"), list(format = "\"2\""), list(format = "2.5"), list(format = "null"),
            list(jbm = emptyList(), janusos = emptyList()),
            whole.replace("\"programs\"", "\"program\""),
            whole.replace("\"watches\"", "\"watch\""),
            whole.replace("\"janusos\": [", "\"janusos\": [1, "),
            whole.replace("\"jbm\": [", "\"jbms\": ["),
            whole.replace("\"name\": \"$WATCH\"", "\"name\": 1"),
            whole.replace("\"pre\": false", "\"pre\": \"false\""),
            whole.replace("\"pre\": false, ", ""),
            whole.replace("2026-12-20", "2026-02-30"),
            whole.replace("\"0.0.1\", \"date\"", "\"0.0\", \"date\""),
            whole.replace(changes, "\"changes\": []"),
            whole.replace(changes, "\"changes\": {\"en\": [\"a\"]}"),
            whole.replace(changes, "\"changes\": {\"en\": [1], \"zh\": [1]}"),
            whole.replace("\"models\": {", "\"models\": {\"a\": 1, "),
            whole.replace("\"models\"", "\"model\""),
            list(app = "{}"), list(app = "[]"), list(app = app("next")),
            list(app = """{"version": "0.0.3", "date": "2026-12-21"}"""),
        )
        read(whole)
        for (text in wrong) {
            assertTrue(text, text != whole && ReleaseList.read(text) is Reading.Broken)
        }
    }
}
