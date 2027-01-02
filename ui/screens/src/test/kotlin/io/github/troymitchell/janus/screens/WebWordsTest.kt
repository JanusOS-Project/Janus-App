// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.glass.control.LocalSheetHost
import io.github.troymitchell.janus.glass.control.SheetHost
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareProblem
import io.github.troymitchell.janus.model.WatchAfter
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the app and the web page for updates say in the same words, held against the copy of the page's texts in
 * `webota/page`. Most of what the page says is not here on purpose: it installs, and has a title and a remedy for each
 * trouble of that. The app only loads a program into the RAM, and says in its own words what else can go wrong, with
 * how the watch is afterwards as another sentence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-420dpi")
class WebWordsTest {
    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the boot manager and what loads a program are described in the page's words`() {
        for (language in LANGUAGES) {
            val page = page(language)
            val here = app.createConfigurationContext(
                Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
            )
            for ((name, text) in SAME) assertEquals("$language $name", page.getValue(name), here.getString(text))
            // The page goes on with one more sentence, on what is so while it installs
            val what = here.getString(R.string.about_helper_what)
            val whole = page.getValue("helper.what.more")
            assertEquals("$language helper.what.more", whole.take(what.length), what)
            assertEquals("$language: more than that", 1, whole.drop(what.length).count { it in ".。" })
        }
    }

    @Test
    fun `a trouble that both have is told in the page's words`() = told("en")

    @Test
    @Config(qualifiers = "+zh")
    fun `and in Chinese`() = told("zh")

    private fun told(language: String) {
        assertEquals(language, app.resources.configuration.locales[0].language)
        val page = page(language)
        var problem by mutableStateOf(TROUBLES.keys.first())
        val sheets = SheetHost()
        rule.setContent {
            JanusTheme(false, GlassQuality.SOLID, motion = true) {
                CompositionLocalProvider(LocalSheetHost provides sheets) {
                    FirmwareScreen(
                        FirmwareView.Over(
                            FirmwareEnd.Failed(problem, "its-name", WatchAfter.IN_MENU),
                            PlayFirmware.PROGRAM,
                        ),
                        "Ada's watch",
                        rememberFormats(Zone),
                        FirmwareActions({}, {}, {}, {}, {}, {}),
                        notice = null,
                    )
                }
            }
        }
        val after = app.getString(R.string.sentence_gap) + app.getString(R.string.firmware_after_menu)
        for ((next, name) in TROUBLES) {
            rule.runOnIdle { problem = next }
            rule.onNodeWithText(page.getValue("trouble.$name.title")).assertExists()
            rule.onNodeWithText(page.getValue("trouble.$name.lead") + after).assertExists()
        }
    }

    /** The page's texts of a language by their names. A line that is not understood is an error, not a text less. */
    private fun page(language: String): Map<String, String> {
        val lines = File(TEXTS, "$language.js").readLines().dropWhile { it != "export default {" }.drop(1)
        assertEquals("the end of $language.js", "};", lines.last { it.isNotBlank() })
        val texts = lines.takeWhile { it != "};" }.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("//") }
            .associate { line ->
                val (name, text) = checkNotNull(TEXT.matchEntire(line)) { "$language.js: $line" }.destructured
                name to text.replace(ESCAPED) { if (it.value == "\\n") "\n" else it.value.drop(1) }
            }
        assertTrue("$language: ${texts.size}", texts.size > 300)
        return texts
    }

    private companion object {
        const val TEXTS = "../../webota/page/texts"
        val LANGUAGES = listOf("en", "zh")

        val TEXT = Regex("""'([^']+)': '((?:[^'\\]|\\.)*)',""")
        val ESCAPED = Regex("""\\.""")

        val SAME = mapOf(
            "start.ram" to R.string.firmware,
            "ram-file.lead" to R.string.firmware_what,
            "ram-file.other" to R.string.firmware_pick_other,
            "ram-file.changes" to R.string.firmware_changes,
        )

        /** `WatchWordsTest` in `core:firmware` has the reasons for each. */
        val TROUBLES = mapOf(
            FirmwareProblem.BATTERY_LOW to "battery",
            FirmwareProblem.BOOT_MANAGER_IN_RAM to "inram",
            FirmwareProblem.NOT_POWERED_OFF to "power",
        )
    }
}
