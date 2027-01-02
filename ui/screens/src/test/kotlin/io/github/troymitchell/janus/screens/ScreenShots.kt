// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.screens

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.troymitchell.janus.fakes.InMemoryAppSettings
import io.github.troymitchell.janus.fakes.PlayFirmware
import io.github.troymitchell.janus.fakes.PlayUpdates
import io.github.troymitchell.janus.glass.PHONE
import io.github.troymitchell.janus.glass.material.GlassQuality
import io.github.troymitchell.janus.glass.picture
import io.github.troymitchell.janus.glass.theme.JanusTheme
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.SyncState
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import io.github.troymitchell.janus.model.WatchSnapshot
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What is different between two pictures of the same screen. */
internal data class Look(
    val name: String,
    val dark: Boolean = false,
    val language: String = "en",
    val font: Float = 1f,
    val size: String = "w411dp-h914dp",
    val quality: GlassQuality = GlassQuality.LENS,
    val rtl: Boolean = false,
)

private val Light = Look("light")
private val Dark = Look("dark", dark = true)
private val Chinese = Look("zh", language = "zh-rCN")
private val Large = Look("large", font = 2f)
private val Small = Look("small", size = "w360dp-h640dp")
private val Solid = Look("solid", quality = GlassQuality.SOLID)
private val SolidDark = Look("solid-dark", dark = true, quality = GlassQuality.SOLID)
private val FrostDark = Look("frost-dark", dark = true, quality = GlassQuality.FROST)
private val Rtl = Look("rtl", rtl = true)

/** With a JanusOS that says which boot manager is beside it. */
private val Versions = Connected.copy(identity = Identity.copy(firmware = "0.0.2", bootManager = "0.0.2"))

/** Each screen as a user finds it, by the way a user takes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class ScreenShots {
    @get:Rule
    val rule = createComposeRule()

    private val access = PlayAccess()
    private val settings = InMemoryAppSettings()
    private var firmware = PlayFirmware()
    private var updates = PlayUpdates()

    private fun shot(
        name: String,
        look: Look,
        center: PlayCenter,
        history: PlayHistory = PlayHistory(),
        now: ZonedDateTime = Now,
        act: () -> Unit = {
        },
    ) {
        RuntimeEnvironment.setQualifiers("+${look.language}-${look.size}")
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).versionName = "1.0.0"
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides PlayPicker(),
                LocalDensity provides Density(density.density, look.font),
                LocalLayoutDirection provides if (look.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                JanusTheme(look.dark, look.quality, motion = true) {
                    JanusContent(center, history, settings, firmware, updates, center, access) { now }
                }
            }
        }
        rule.waitForIdle()
        act()
        rule.waitForIdle()
        rule.onRoot().picture("$name-${look.name}")
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    /** From today to the watch, and there on to the page behind [row]. */
    private fun open(look: Look, row: Int) {
        tap(if (look.language == "en") "Watch" else "手表")
        rule.reach(hasText(text(row))).performClick()
        rule.waitForIdle()
    }

    /** The pages of the app, by the first page: there is no watch. */
    private fun openApp(vararg rows: Int) {
        for (row in intArrayOf(R.string.about_app, *rows)) {
            rule.onNode(hasText(text(row)) and hasClickAction()).performClick()
            rule.waitForIdle()
        }
    }

    private fun unfold(vararg rows: Int) = rows.forEach {
        rule.reach(hasText(text(it))).performClick()
        rule.waitForIdle()
    }

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun today(look: Look) = shot("today", look, PlayCenter(Connected))

    @Test fun todayLight() = today(Light)

    @Test fun todayDark() = today(Dark)

    @Test fun todayChinese() = today(Chinese)

    @Test fun todayLarge() = today(Large)

    @Test fun todaySmall() = today(Small)

    @Test fun todaySolid() = today(Solid)

    @Test fun todayRtl() = today(Rtl)

    private fun activity(
        look: Look,
        name: String = if (look.language == "en") "Activity" else "活动",
    ) = shot("activity", look, PlayCenter(Connected)) { tap(name) }

    @Test fun activityLight() = activity(Light)

    @Test fun activityDark() = activity(Dark)

    @Test fun activityChinese() = activity(Chinese)

    @Test fun activityLarge() = activity(Large)

    @Test fun activitySmall() = activity(Small)

    @Test fun activityMonth() = shot("month", Dark, PlayCenter(Connected)) {
        tap("Activity")
        tap("Month")
    }

    private fun heart(look: Look) = shot("heart", look, PlayCenter(Connected)) {
        rule.reach(hasText(text(R.string.heart))).performClick()
    }

    @Test fun heartLight() = heart(Light)

    @Test fun heartDark() = heart(Dark)

    @Test fun heartChinese() = heart(Chinese)

    @Test fun heartLarge() = heart(Large)

    @Test fun heartSmall() = heart(Small)

    @Test fun heartRtl() = heart(Rtl)

    /** The end of the page: the resting rate, and what Janus is not. */
    private fun heartEnd(look: Look) = shot("heart-end", look, PlayCenter(Connected)) {
        rule.reach(hasText(text(R.string.heart))).performClick()
        rule.waitForIdle()
        rule.reach(hasText(text(R.string.heart_not_medical)))
    }

    @Test fun heartEndLight() = heartEnd(Light)

    @Test fun heartEndDark() = heartEnd(Dark)

    @Test fun heartEndChinese() = heartEnd(Chinese)

    @Test fun heartEndLarge() = heartEnd(Large)

    @Test fun heartEndSmall() = heartEnd(Small)

    @Test fun heartMonth() = shot("heart-month", Dark, PlayCenter(Connected)) {
        rule.reach(hasText("Heart rate")).performClick()
        rule.waitForIdle()
        tap("Month")
    }

    /** The watch has one, and has given nothing of it yet but the last. */
    @Test fun heartEmpty() = shot("heart-empty", Light, PlayCenter(Connected), PlayHistory(firstHeart = null)) {
        rule.reach(hasText("Heart rate")).performClick()
    }

    /** Today down to its card of the heart rate, with a chart that is still short in the morning. */
    private fun heartCard(look: Look) = shot("today-heart", look, PlayCenter(Connected)) {
        rule.reach(hasText(text(R.string.heart)))
    }

    @Test fun heartCardLight() = heartCard(Light)

    @Test fun heartCardDark() = heartCard(Dark)

    @Test fun heartCardChinese() = heartCard(Chinese)

    @Test fun heartCardLarge() = heartCard(Large)

    @Test fun heartCardSmall() = heartCard(Small)

    /** The first watches have none, and nothing is missing on the page. */
    @Test fun todayPlainLight() = shot("today-plain", Light, PlayCenter(Plain), PlayHistory(firstHeart = null))

    private fun watch(look: Look) = shot("watch", look, PlayCenter(Connected)) {
        tap(
            if (look.language == "en") "Watch" else "手表",
        )
    }

    @Test fun watchLight() = watch(Light)

    @Test fun watchDark() = watch(Dark)

    @Test fun watchChinese() = watch(Chinese)

    @Test fun watchLarge() = watch(Large)

    @Test fun watchSmall() = watch(Small)

    /** The end of the watch's page. The first watches have no music: then nothing speaks of it. */
    private fun groups(look: Look, watch: WatchSnapshot = Connected, name: String = "watch-groups") = shot(
        name,
        look,
        PlayCenter(watch),
    ) {
        tap(if (look.language == "en") "Watch" else "手表")
        rule.reach(hasText(text(R.string.watch_unpair)))
    }

    @Test fun groupsLight() = groups(Light)

    @Test fun groupsDark() = groups(Dark)

    @Test fun groupsChinese() = groups(Chinese)

    @Test fun groupsLarge() = groups(Large)

    @Test fun groupsSmall() = groups(Small)

    @Test fun plainGroupsLight() = groups(Light, Plain, "watch-groups-plain")

    @Test fun plainGroupsDark() = groups(Dark, Plain, "watch-groups-plain")

    @Test fun plainGroupsChinese() = groups(Chinese, Plain, "watch-groups-plain")

    @Test fun plainGroupsLarge() = groups(Large, Plain, "watch-groups-plain")

    private val searching = LinkState.Searching(Now.minusMinutes(20).toInstant())

    /** After a restart of the app, before the watch is connected and has ever said what it can do. */
    private fun away(
        look: Look,
        watch: WatchSnapshot = Plain.copy(abilities = null),
        name: String = "watch-away",
        end: Int = R.string.this_app_licences,
    ) = shot(name, look, PlayCenter(watch.copy(link = searching, settings = null))) {
        tap(if (look.language == "en") "Watch" else "手表")
        rule.reach(hasText(text(end)))
    }

    @Test fun awayLight() = away(Light)

    @Test fun awayDark() = away(Dark)

    @Test fun awayChinese() = away(Chinese)

    @Test fun awayLarge() = away(Large)

    @Test fun awayMusicLight() = away(Light, Connected, "watch-away-music")

    @Test fun awayMusicChinese() = away(Chinese, Connected, "watch-away-music")

    @Test fun awayMusicLarge() = away(Large, Connected, "watch-away-music", R.string.music)

    /** A watch that goes by the phone, and has its language. */
    private fun likePhone(look: Look) =
        Connected.copy(settings = Settings.copy(language = if (look.language == "en") "en" else "zh"))

    private fun settings(look: Look) = shot("settings", look, PlayCenter(likePhone(look))) {
        open(look, R.string.watch_settings)
    }

    @Test fun settingsLight() = settings(Light)

    @Test fun settingsDark() = settings(Dark)

    @Test fun settingsChinese() = settings(Chinese)

    @Test fun settingsLarge() = settings(Large)

    /** The first watches let one change this much, and the page ends with it. */
    private fun plainSettings(look: Look) = shot(
        "settings-plain",
        look,
        PlayCenter(likePhone(look).let { it.copy(abilities = Plain.abilities, settings = plain(it.settings!!)) }),
    ) { open(look, R.string.watch_settings) }

    @Test fun plainSettingsLight() = plainSettings(Light)

    @Test fun plainSettingsDark() = plainSettings(Dark)

    @Test fun plainSettingsChinese() = plainSettings(Chinese)

    @Test fun plainSettingsLarge() = plainSettings(Large)

    /** Further down: when the watch leaves its user alone, and when it does not. */
    private fun calm(look: Look) = shot("settings-calm", look, PlayCenter(likePhone(look))) {
        open(look, R.string.watch_settings)
        rule.reach(hasText(text(R.string.settings_name)))
    }

    @Test fun calmLight() = calm(Light)

    @Test fun calmDark() = calm(Dark)

    @Test fun calmChinese() = calm(Chinese)

    @Test fun calmLarge() = calm(Large)

    @Test fun calmSmall() = calm(Small)

    /** The two moments of a period. In Chinese they are the same, which cannot be. */
    private fun period(look: Look) {
        val hours = DayPeriod(LocalTime.of(22, 45), LocalTime.of(if (look == Chinese) 23 else 7, 0))
        val watch = likePhone(look).let { it.copy(settings = it.settings?.copy(quietHours = hours)) }
        shot("period", look, PlayCenter(watch)) {
            open(look, R.string.watch_settings)
            rule.reach(hasText(text(R.string.settings_quiet_hours))).performClick()
            rule.waitForIdle()
            if (look == Chinese) rule.onNodeWithContentDescription("增加").performClick()
        }
    }

    @Test fun periodLight() = period(Light)

    @Test fun periodDark() = period(Dark)

    @Test fun periodChinese() = period(Chinese)

    @Test fun periodLarge() = period(Large)

    @Test fun periodSmall() = period(Small)

    @Test fun interval() = shot("interval", Dark, PlayCenter(Connected)) {
        open(Dark, R.string.watch_settings)
        rule.reach(hasText(text(R.string.settings_sit_interval))).performClick()
    }

    /** What the watch does with music, before the user has allowed it. */
    private fun music(look: Look) = shot("music", look, PlayCenter(Connected)) { open(look, R.string.music) }

    @Test fun musicLight() = music(Light)

    @Test fun musicDark() = music(Dark)

    @Test fun musicChinese() = music(Chinese)

    @Test fun musicLarge() = music(Large)

    @Test fun musicSmall() = music(Small)

    /** The end of that page, with both rows open: what to do if Android does not let them. */
    private fun locked(look: Look) = shot("music-locked", look, PlayCenter(Connected)) {
        open(look, R.string.music)
        unfold(R.string.music_why, R.string.music_locked)
        rule.reach(hasText(text(R.string.music_locked_open)))
    }

    @Test fun lockedLight() = locked(Light)

    @Test fun lockedChinese() = locked(Chinese)

    @Test fun lockedLarge() = locked(Large)

    @Test fun musicAllowed() = shot("music-allowed", Light, PlayCenter(Connected)) {
        access.music.allowed.value = true
        open(Light, R.string.music)
    }

    /** The user sets the watch's clock on the watch. */
    @Test fun ownTime() = shot(
        "settings-own-time",
        Dark,
        PlayCenter(Connected.copy(settings = Settings.copy(automaticTime = false))),
    ) { open(Dark, R.string.watch_settings) }

    /** The question for the language, while the watch speaks the phone's. */
    private fun language(look: Look) = shot("language", look, PlayCenter(likePhone(look))) {
        open(look, R.string.watch_settings)
        rule.reach(hasText(text(R.string.settings_language))).performClick()
    }

    @Test fun languageLight() = language(Light)

    @Test fun languageDark() = language(Dark)

    @Test fun languageChinese() = language(Chinese)

    @Test fun languageLarge() = language(Large)

    @Test fun goal() = shot("goal", Light, PlayCenter(Connected)) {
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Daily goal")).performClick()
    }

    @Test fun goalDark() = shot("goal", Dark, PlayCenter(Connected)) {
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Daily goal")).performClick()
    }

    @Test fun name() = shot("name", Light, PlayCenter(Connected)) {
        tap("Watch")
        tap("Settings")
        rule.reach(hasText("Name")).performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    @Test fun offline() {
        val center = PlayCenter(likePhone(Chinese))
        shot("offline", Chinese, center) {
            open(Chinese, R.string.watch_settings)
            center.radio.value = RadioState.OFF
        }
    }

    @Test fun timeout() = shot("timeout", Dark, PlayCenter(Connected)) {
        tap("Watch")
        tap("Settings")
        tap("Turns off after")
    }

    private fun about(look: Look) = shot("about", look, PlayCenter(Connected)) {
        open(look, R.string.watch_about)
    }

    @Test fun aboutLight() = about(Light)

    @Test fun aboutDark() = about(Dark)

    @Test fun aboutChinese() = about(Chinese)

    @Test fun aboutLarge() = about(Large)

    @Test fun aboutSmall() = about(Small)

    private fun privacy(look: Look) = shot("privacy", look, PlayCenter(Connected)) {
        open(look, R.string.this_app_privacy)
    }

    @Test fun privacyLight() = privacy(Light)

    @Test fun privacyDark() = privacy(Dark)

    @Test fun privacyChinese() = privacy(Chinese)

    @Test fun privacyLarge() = privacy(Large)

    @Test fun privacySmall() = privacy(Small)

    /** All of it open, as long as the page is: for a watch that has everything, and for one without music and heart rate. */
    private fun promises(look: Look, watch: WatchSnapshot = Connected, name: String = "privacy-open") = shot(
        name,
        look,
        PlayCenter(watch),
        if (watch == Plain) PlayHistory(firstHeart = null) else PlayHistory(),
    ) {
        open(look, R.string.this_app_privacy)
        val rows = Promise.entries - setOfNotNull(Promise.MUSIC.takeIf { watch == Plain })
        unfold(*rows.map(Promise::title).toIntArray())
    }

    @Test fun promisesLight() = promises(Light)

    @Test fun promisesChinese() = promises(Chinese)

    @Test fun promisesLarge() = promises(Large)

    @Test fun promisesSmall() = promises(Small)

    @Test fun plainPromisesDark() = promises(Dark, Plain, "privacy-plain")

    @Test fun plainPromisesChinese() = promises(Chinese, Plain, "privacy-plain")

    /**
     * Whether there is something newer on the watch: the page in [state] of [PlayUpdates.named], from its head or at
     * its end.
     */
    private fun updates(look: Look, state: String, end: Boolean = false, watch: WatchSnapshot = Versions) {
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue(state))
        shot("updates-$state" + if (end) "-end" else "", look, PlayCenter(watch)) {
            open(look, R.string.updates_watch)
            if (end) rule.reach(hasText(text(R.string.updates_daily)))
        }
    }

    /** The same of this app, which is a page of its own. */
    private fun appUpdates(look: Look, state: String) {
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue(state))
        shot("app-updates-$state", look, PlayCenter(Versions)) { open(look, R.string.updates_app) }
    }

    @Test fun appUpdatesLight() = appUpdates(Light, "behind")

    @Test fun appUpdatesDark() = appUpdates(Dark, "behind")

    @Test fun appUpdatesChinese() = appUpdates(Chinese, "behind")

    @Test fun appUpdatesLarge() = appUpdates(Large, "behind")

    @Test fun appUpdatesSmall() = appUpdates(Small, "behind")

    @Test fun appUpdatesNewestLight() = appUpdates(Light, "newest")

    @Test fun appUpdatesNewestDark() = appUpdates(Dark, "newest")

    @Test fun appUpdatesNewestChinese() = appUpdates(Chinese, "newest")

    @Test fun appUpdatesOldLight() = appUpdates(Light, "app-too-old")

    @Test fun appUpdatesOldDark() = appUpdates(Dark, "app-too-old")

    @Test fun appUpdatesOldChinese() = appUpdates(Chinese, "app-too-old")

    @Test fun appUpdatesOldLarge() = appUpdates(Large, "app-too-old")

    @Test fun appUpdatesNoNetworkLight() = appUpdates(Light, "no-network")

    @Test fun appUpdatesNoNetworkChinese() = appUpdates(Chinese, "no-network")

    @Test fun updatesLight() = updates(Light, "behind")

    @Test fun updatesDark() = updates(Dark, "behind")

    @Test fun updatesChinese() = updates(Chinese, "behind")

    @Test fun updatesLarge() = updates(Large, "behind")

    @Test fun updatesSmall() = updates(Small, "behind")

    @Test fun updatesEndLight() = updates(Light, "behind", end = true)

    @Test fun updatesEndDark() = updates(Dark, "behind", end = true)

    @Test fun updatesEndChinese() = updates(Chinese, "behind", end = true)

    @Test fun updatesEndLarge() = updates(Large, "behind", end = true)

    @Test fun updatesNewestLight() = updates(Light, "newest")

    @Test fun updatesNewestDark() = updates(Dark, "newest")

    @Test fun updatesNewestChinese() = updates(Chinese, "newest")

    @Test fun updatesNewestLarge() = updates(Large, "newest")

    @Test fun updatesNotLookedLight() = updates(Light, "not-looked")

    @Test fun updatesNotLookedDark() = updates(Dark, "not-looked")

    @Test fun updatesNotLookedChinese() = updates(Chinese, "not-looked")

    @Test fun updatesNotLookedLarge() = updates(Large, "not-looked")

    @Test fun updatesLookingLight() = updates(Light, "looking", end = true)

    @Test fun updatesLookingAgainDark() = updates(Dark, "looking-again", end = true)

    @Test fun updatesLookingAgainChinese() = updates(Chinese, "looking-again", end = true)

    @Test fun updatesNotSaidLight() = updates(Light, "not-said", watch = Connected)

    @Test fun updatesNotSaidDark() = updates(Dark, "not-said", watch = Connected)

    @Test fun updatesNotSaidChinese() = updates(Chinese, "not-said", watch = Connected)

    @Test fun updatesNotSaidLarge() = updates(Large, "not-said", watch = Connected)

    @Test fun updatesNotReadableLight() = updates(Light, "not-readable")

    @Test fun updatesNotReadableChinese() = updates(Chinese, "not-readable")

    @Test fun updatesNotListedLight() = updates(Light, "watch-not-listed")

    @Test fun updatesNotListedChinese() = updates(Chinese, "watch-not-listed")

    @Test fun updatesNoReleaseLight() = updates(Light, "no-release")

    @Test fun updatesNoReleaseChinese() = updates(Chinese, "no-release")

    @Test fun updatesAppOldLight() = updates(Light, "app-too-old")

    @Test fun updatesAppOldDark() = updates(Dark, "app-too-old")

    @Test fun updatesAppOldChinese() = updates(Chinese, "app-too-old")

    @Test fun updatesAppOldLarge() = updates(Large, "app-too-old")

    @Test fun updatesNoNetworkLight() = updates(Light, "no-network", end = true)

    @Test fun updatesNoNetworkDark() = updates(Dark, "no-network", end = true)

    @Test fun updatesNoNetworkChinese() = updates(Chinese, "no-network", end = true)

    @Test fun updatesNoNetworkLarge() = updates(Large, "no-network", end = true)

    @Test fun updatesNoNetworkAtFirstLight() = updates(Light, "no-network-at-first")

    @Test fun updatesNoNetworkAtFirstChinese() = updates(Chinese, "no-network-at-first")

    @Test fun updatesNoListLight() = updates(Light, "no-list")

    @Test fun updatesNoListChinese() = updates(Chinese, "no-list")

    @Test fun updatesFailedLight() = updates(Light, "failed")

    @Test fun updatesFailedChinese() = updates(Chinese, "failed")

    /** What is new in JanusOS, open. */
    private fun changes(look: Look) {
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue("behind"))
        shot("updates-changes", look, PlayCenter(Versions)) {
            open(look, R.string.updates_watch)
            rule.onAllNodesWithText(text(R.string.updates_changes))[0].performScrollTo().performClick()
        }
    }

    @Test fun changesLight() = changes(Light)

    @Test fun changesDark() = changes(Dark)

    @Test fun changesChinese() = changes(Chinese)

    @Test fun changesLarge() = changes(Large)

    /** The way to the install page: what will happen, and what if no browser here opens it. */
    private fun going(look: Look, browser: Boolean = true, link: LinkState = Connected.link) {
        access.browser = browser
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue("behind"))
        val name = if (!browser) {
            "-closed"
        } else if (link == LinkState.Off) {
            "-off"
        } else {
            ""
        }
        shot("updates-go$name", look, PlayCenter(Versions.copy(link = link))) {
            open(look, R.string.updates_watch)
            rule.onAllNodesWithText(text(R.string.updates_install))[0].performScrollTo().performClick()
            rule.waitForIdle()
            if (!browser) rule.onNodeWithText(text(R.string.updates_go_open)).performClick()
        }
    }

    @Test fun goingLight() = going(Light)

    @Test fun goingDark() = going(Dark)

    @Test fun goingChinese() = going(Chinese)

    @Test fun goingLarge() = going(Large)

    @Test fun goingSmall() = going(Small)

    @Test fun goingOffLight() = going(Light, link = LinkState.Off)

    @Test fun goingClosedLight() = going(Light, browser = false)

    @Test fun goingClosedDark() = going(Dark, browser = false)

    @Test fun goingClosedChinese() = going(Chinese, browser = false)

    /** The same for the page of this app, which nothing has to be said of before. */
    private fun closed(look: Look) {
        access.browser = false
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue("behind"))
        shot("app-updates-closed", look, PlayCenter(Versions)) {
            open(look, R.string.updates_app)
            rule.onNodeWithText(text(R.string.updates_download)).performClick()
        }
    }

    @Test fun closedLight() = closed(Light)

    @Test fun closedChinese() = closed(Chinese)

    /** The user is back from the browser, on Today and on the page they had left. */
    private val withBrowser = Versions.copy(link = LinkState.WithBrowser)

    private fun lent(look: Look) = shot("with-browser", look, PlayCenter(withBrowser))

    @Test fun lentLight() = lent(Light)

    @Test fun lentDark() = lent(Dark)

    @Test fun lentChinese() = lent(Chinese)

    @Test fun lentLarge() = lent(Large)

    private fun lentUpdates(look: Look) {
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue("behind"))
        shot("updates-with-browser", look, PlayCenter(withBrowser)) { open(look, R.string.updates_watch) }
    }

    @Test fun lentUpdatesLight() = lentUpdates(Light)

    @Test fun lentUpdatesDark() = lentUpdates(Dark)

    @Test fun lentUpdatesChinese() = lentUpdates(Chinese)

    /** Something is newer, and nobody has looked at it: the dot in the bar, and the rows that it leads to. */
    private fun news(look: Look, end: Boolean) {
        updates = PlayUpdates(PlayUpdates.named(Now.toInstant()).getValue("behind"))
        shot(if (end) "news-groups" else "news", look, PlayCenter(Versions)) {
            if (end) {
                tap(text(R.string.place_watch))
                rule.reach(hasText(text(R.string.watch_unpair)))
            }
        }
    }

    @Test fun newsLight() = news(Light, end = false)

    @Test fun newsDark() = news(Dark, end = false)

    @Test fun newsGroupsLight() = news(Light, end = true)

    @Test fun newsGroupsDark() = news(Dark, end = true)

    @Test fun newsGroupsChinese() = news(Chinese, end = true)

    @Test fun newsGroupsLarge() = news(Large, end = true)

    /** A watch that says which boot manager it has. [about] is one that does not. */
    private fun versions(look: Look) = shot("about-helper", look, PlayCenter(Versions)) {
        open(look, R.string.watch_about)
    }

    @Test fun versionsLight() = versions(Light)

    @Test fun versionsDark() = versions(Dark)

    @Test fun versionsChinese() = versions(Chinese)

    @Test fun versionsLarge() = versions(Large)

    private fun licences(look: Look) = shot("licences", look, PlayCenter(Connected)) {
        open(look, R.string.this_app_licences)
    }

    @Test fun licencesLight() = licences(Light)

    @Test fun licencesDark() = licences(Dark)

    @Test fun licencesChinese() = licences(Chinese)

    @Test fun licencesLarge() = licences(Large)

    @Test fun licencesSmall() = licences(Small)

    /** One of them in full, with what its authors ask to be named for. */
    private fun licence(look: Look, work: String = "Kotlin") = shot(
        if (work == "Kotlin") "licence" else "licence-own",
        look,
        PlayCenter(Connected),
    ) {
        open(look, R.string.this_app_licences)
        rule.reach(hasText(work) and hasClickAction()).performClick()
    }

    @Test fun licenceLight() = licence(Light)

    @Test fun licenceDark() = licence(Dark)

    @Test fun licenceChinese() = licence(Chinese)

    @Test fun licenceLarge() = licence(Large)

    @Test fun licenceSmall() = licence(Small)

    @Test fun licenceOwn() = licence(Chinese, "Janus")

    @Test fun unpair() = shot("unpair", Light, PlayCenter(Connected)) {
        open(Light, R.string.watch_unpair)
    }

    private fun welcome(look: Look) = shot("welcome", look, PlayCenter(radio = RadioState.NOT_ALLOWED))

    @Test fun welcomeLight() = welcome(Light)

    @Test fun welcomeDark() = welcome(Dark)

    @Test fun welcomeChinese() = welcome(Chinese)

    @Test fun welcomeLarge() = welcome(Large)

    @Test fun welcomeSmall() = welcome(Small)

    @Test fun welcomeSolid() = welcome(SolidDark)

    @Test fun welcomeFrost() = welcome(FrostDark)

    private fun find(look: Look) = shot(
        "find",
        look,
        PlayCenter().apply {
            found.value = listOf(
                FoundWatch(WatchId("1"), "Ada's watch", -48, false),
                FoundWatch(WatchId("2"), "HK10 Pro Max+", -66, false),
                FoundWatch(WatchId("3"), "Janus 4F2A", -79, true),
            )
        },
    ) {
        tap(
            if (look.language == "en") "Find my watch" else "查找我的手表",
        )
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(2200)
    }

    @Test fun findLight() = find(Light)

    @Test fun findDark() = find(Dark)

    @Test fun findChinese() = find(Chinese)

    @Test fun findLarge() = find(Large)

    @Test fun findSmall() = find(Small)

    @Test fun findRtl() = find(Rtl)

    @Test fun lookingAround() = shot("find-empty", Dark, PlayCenter()) {
        tap("Find my watch")
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(2200)
    }

    private fun pairing(name: String, step: PairingStep, look: Look) = shot(
        name,
        look,
        PlayCenter().apply {
            found.value = listOf(FoundWatch(WatchId("1"), "Ada's watch", -48, false))
            steps = flow {
                emit(step)
                awaitCancellation()
            }
        },
    ) {
        tap(if (look.language == "en") "Find my watch" else "查找我的手表")
        // It may never come to rest
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Ada's watch").performClick()
        rule.mainClock.advanceTimeBy(1_700)
    }

    private fun comparing(look: Look) = pairing("compare", PairingStep.Comparing, look)

    @Test fun comparingLight() = comparing(Light)

    @Test fun comparingDark() = comparing(Dark)

    @Test fun comparingChinese() = comparing(Chinese)

    @Test fun comparingLarge() = comparing(Large)

    @Test fun comparingSmall() = comparing(Small)

    private fun settingUp(look: Look) = pairing("setting-up", PairingStep.SettingUp, look)

    @Test fun settingUpLight() = settingUp(Light)

    @Test fun settingUpDark() = settingUp(Dark)

    private fun paired(look: Look) = pairing("paired", PairingStep.Paired(Identity), look)

    @Test fun pairedLight() = paired(Light)

    @Test fun pairedDark() = paired(Dark)

    @Test fun pairedChinese() = paired(Chinese)

    private fun failed(look: Look) = pairing("failed", PairingStep.Failed(Problem.PAIRING_REFUSED), look)

    @Test fun failedLight() = failed(Light)

    @Test fun failedDark() = failed(Dark)

    @Test fun failedLarge() = failed(Large)

    @Test fun failedSmall() = failed(Small)

    @Test fun syncing() = shot("syncing", Dark, PlayCenter(Connected.copy(sync = SyncState.Running))) {
        rule.mainClock.autoAdvance = false
    }

    @Test fun reached() = shot(
        "reached",
        Light,
        PlayCenter(Connected.copy(today = Connected.today!!.copy(steps = 10480))),
    )

    @Test fun off() = shot(
        "off",
        Light,
        PlayCenter(Connected.copy(link = LinkState.Off, heardAt = Now.minusHours(3).toInstant())),
    )

    @Test fun searching() = shot(
        "searching",
        Dark,
        PlayCenter(
            Connected.copy(
                link = LinkState.Searching(Now.minusMinutes(20).toInstant()),
                heardAt = Now.minusMinutes(20).toInstant(),
            ),
        ),
    )

    @Test fun blocked() = shot(
        "blocked",
        Light,
        PlayCenter(
            Connected.copy(link = LinkState.Blocked(Problem.KEY_REFUSED), heardAt = Now.minusDays(1).toInstant()),
        ),
    )

    /** The two do not understand each other, which one of them has to change. */
    private fun old(name: String, problem: Problem, look: Look) =
        shot(name, look, PlayCenter(Connected.copy(link = LinkState.Blocked(problem))))

    @Test fun watchOldLight() = old("watch-old", Problem.WATCH_TOO_OLD, Light)

    @Test fun watchOldDark() = old("watch-old", Problem.WATCH_TOO_OLD, Dark)

    @Test fun watchOldChinese() = old("watch-old", Problem.WATCH_TOO_OLD, Chinese)

    @Test fun watchOldLarge() = old("watch-old", Problem.WATCH_TOO_OLD, Large)

    @Test fun appOldLight() = old("app-old", Problem.APP_TOO_OLD, Light)

    @Test fun appOldChinese() = old("app-old", Problem.APP_TOO_OLD, Chinese)

    @Test fun bluetoothOff() = shot("bluetooth-off", Chinese, PlayCenter(Connected, RadioState.OFF))

    @Test fun activityEmpty() = shot("activity-empty", Dark, PlayCenter(Connected), PlayHistory(first = null)) {
        tap("Activity")
    }

    @Test fun empty() = shot("empty", Light, PlayCenter(Connected.copy(today = null)), PlayHistory(first = null))

    @Test fun ringing() = shot(
        "ring",
        Dark,
        PlayCenter(Connected).apply { ringUntil.value = Now.plusSeconds(30).toInstant() },
    ) { rule.mainClock.autoAdvance = false }

    private fun app(look: Look) = shot("app", look, PlayCenter()) { openApp() }

    @Test fun appLight() = app(Light)

    @Test fun appDark() = app(Dark)

    @Test fun appChinese() = app(Chinese)

    @Test fun appLarge() = app(Large)

    @Test fun appSmall() = app(Small)

    /** As everybody finds it, and as it is for who has turned it on. */
    private fun developer(look: Look, on: Boolean) = shot(
        if (on) "developer" else "developer-off",
        look,
        PlayCenter(Connected),
    ) {
        open(look, R.string.developer)
        if (on) rule.onNodeWithText(text(R.string.developer_use)).performClick()
    }

    @Test fun developerOffLight() = developer(Light, on = false)

    @Test fun developerOffDark() = developer(Dark, on = false)

    @Test fun developerOffChinese() = developer(Chinese, on = false)

    @Test fun developerOffLarge() = developer(Large, on = false)

    @Test fun developerLight() = developer(Light, on = true)

    @Test fun developerDark() = developer(Dark, on = true)

    @Test fun developerChinese() = developer(Chinese, on = true)

    @Test fun developerLarge() = developer(Large, on = true)

    @Test fun developerSmall() = developer(Small, on = true)

    /** The page for a file, with a [watch] or without one, in the step that [firmware] is in. */
    private fun firmware(name: String, look: Look, watch: WatchSnapshot? = Connected, act: () -> Unit = {}) {
        runBlocking { settings.setDeveloper(true) }
        shot("firmware$name", look, PlayCenter(watch)) {
            if (watch == null) openApp(R.string.developer) else open(look, R.string.developer)
            rule.onNodeWithText(text(R.string.firmware)).performClick()
            rule.waitForIdle()
            act()
        }
    }

    private fun pick(there: Int) {
        rule.onNodeWithText(text(R.string.firmware_pick)).performClick()
        rule.waitUntil { rule.onAllNodes(hasText(text(there))).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun firmwareNone(look: Look) = firmware("", look)

    @Test fun firmwareLight() = firmwareNone(Light)

    @Test fun firmwareDark() = firmwareNone(Dark)

    @Test fun firmwareChinese() = firmwareNone(Chinese)

    @Test fun firmwareLarge() = firmwareNone(Large)

    @Test fun firmwareSmall() = firmwareNone(Small)

    private fun firmwareFile(look: Look) = firmware("-file", look) { pick(R.string.firmware_run) }

    @Test fun firmwareFileLight() = firmwareFile(Light)

    @Test fun firmwareFileDark() = firmwareFile(Dark)

    @Test fun firmwareFileChinese() = firmwareFile(Chinese)

    @Test fun firmwareFileLarge() = firmwareFile(Large)

    @Test fun firmwareFileSmall() = firmwareFile(Small)

    /** A phone without a watch of its own, and one near by that has nothing but its boot manager. Or none at all. */
    private fun firmwareNear(look: Look, watches: List<FirmwareTarget>, name: String) {
        firmware.around.value = watches
        firmware(name, look, watch = null) { pick(R.string.firmware_run) }
    }

    @Test fun firmwareNearDark() = firmwareNear(Dark, listOf(PlayFirmware.NEAR), "-near")

    @Test fun firmwareNearChinese() = firmwareNear(Chinese, listOf(PlayFirmware.NEAR), "-near")

    @Test fun firmwareLookingLight() = firmwareNear(Light, emptyList(), "-looking")

    @Test fun firmwareLookingChinese() = firmwareNear(Chinese, emptyList(), "-looking")

    @Test fun firmwareLookingLarge() = firmwareNear(Large, emptyList(), "-looking")

    private fun firmwareWhich(look: Look) {
        val other = FirmwareTarget(WatchId("C6:11:22:33:4F:2A"), WatchProgram.JANUS_OS, known = false)
        firmware.around.value = listOf(PlayFirmware.KNOWN, PlayFirmware.NEAR, other)
        firmware("-which", look) {
            pick(R.string.firmware_run)
            rule.reach(hasText("Ada's watch") and hasClickAction()).performClick()
        }
    }

    @Test fun firmwareWhichLight() = firmwareWhich(Light)

    @Test fun firmwareWhichChinese() = firmwareWhich(Chinese)

    private fun firmwareNot(look: Look) {
        firmware.file = FirmwareFile.Refused(FirmwareFile.Why.TO_INSTALL)
        firmware("-not", look) { pick(R.string.firmware_no) }
    }

    @Test fun firmwareNotLight() = firmwareNot(Light)

    @Test fun firmwareNotChinese() = firmwareNot(Chinese)

    @Test fun firmwareNotLarge() = firmwareNot(Large)

    private fun firmwareAsk(look: Look) = firmware("-ask", look) {
        pick(R.string.firmware_run)
        rule.reach(hasText(text(R.string.firmware_run)) and hasClickAction()).performClick()
    }

    @Test fun firmwareAskLight() = firmwareAsk(Light)

    @Test fun firmwareAskDark() = firmwareAsk(Dark)

    @Test fun firmwareAskChinese() = firmwareAsk(Chinese)

    @Test fun firmwareAskLarge() = firmwareAsk(Large)

    @Test fun firmwareAskSmall() = firmwareAsk(Small)

    /** A JanusOS that is made to be installed: the file, and the question. */
    private fun firmwareChanges(look: Look) {
        firmware.file = PlayFirmware.CHANGES
        firmware("-changes", look) { pick(R.string.firmware_run) }
    }

    @Test fun firmwareChangesLight() = firmwareChanges(Light)

    @Test fun firmwareChangesDark() = firmwareChanges(Dark)

    @Test fun firmwareChangesChinese() = firmwareChanges(Chinese)

    @Test fun firmwareChangesLarge() = firmwareChanges(Large)

    @Test fun firmwareChangesSmall() = firmwareChanges(Small)

    private fun firmwareChangesAsk(look: Look) {
        firmware.file = PlayFirmware.CHANGES
        firmware("-changes-ask", look) {
            pick(R.string.firmware_run)
            rule.reach(hasText(text(R.string.firmware_run)) and hasClickAction()).performClick()
        }
    }

    @Test fun firmwareChangesAskLight() = firmwareChangesAsk(Light)

    @Test fun firmwareChangesAskDark() = firmwareChangesAsk(Dark)

    @Test fun firmwareChangesAskChinese() = firmwareChangesAsk(Chinese)

    @Test fun firmwareChangesAskLarge() = firmwareChangesAsk(Large)

    @Test fun firmwareChangesAskSmall() = firmwareChangesAsk(Small)

    private fun firmwareStep(look: Look, step: String) {
        firmware = PlayFirmware(step = PlayFirmware.named(Now.toInstant()).getValue(step))
        firmware("-$step", look)
    }

    @Test fun firmwareComparingLight() = firmwareStep(Light, "comparing")

    @Test fun firmwareComparingDark() = firmwareStep(Dark, "comparing")

    @Test fun firmwareComparingChinese() = firmwareStep(Chinese, "comparing")

    @Test fun firmwareComparingLarge() = firmwareStep(Large, "comparing")

    @Test fun firmwareComparingSmall() = firmwareStep(Small, "comparing")

    @Test fun firmwareComparingBootLight() = firmwareStep(Light, "comparing-boot")

    @Test fun firmwareComparingBootDark() = firmwareStep(Dark, "comparing-boot")

    @Test fun firmwareComparingBootChinese() = firmwareStep(Chinese, "comparing-boot")

    @Test fun firmwareComparingBootLarge() = firmwareStep(Large, "comparing-boot")

    @Test fun firmwareComparingBootSmall() = firmwareStep(Small, "comparing-boot")

    @Test fun firmwareWaitingLight() = firmwareStep(Light, "waiting")

    @Test fun firmwareWaitingChinese() = firmwareStep(Chinese, "waiting")

    @Test fun firmwareRestartingChinese() = firmwareStep(Chinese, "restarting")

    @Test fun firmwareSendingLight() = firmwareStep(Light, "sending")

    @Test fun firmwareSendingDark() = firmwareStep(Dark, "sending")

    @Test fun firmwareSendingChinese() = firmwareStep(Chinese, "sending")

    @Test fun firmwareSendingLarge() = firmwareStep(Large, "sending")

    @Test fun firmwareSendingSmall() = firmwareStep(Small, "sending")

    @Test fun firmwareRunsLight() = firmwareStep(Light, "runs")

    @Test fun firmwareRunsDark() = firmwareStep(Dark, "runs")

    @Test fun firmwareRunsChinese() = firmwareStep(Chinese, "runs")

    @Test fun firmwareRunsLarge() = firmwareStep(Large, "runs")

    @Test fun firmwareRunsSmall() = firmwareStep(Small, "runs")

    @Test fun firmwareFailedLight() = firmwareStep(Light, "not-taken")

    @Test fun firmwareFailedDark() = firmwareStep(Dark, "not-taken")

    @Test fun firmwareFailedChinese() = firmwareStep(Chinese, "not-taken")

    @Test fun firmwareFailedLarge() = firmwareStep(Large, "not-taken")

    @Test fun firmwareFailedSmall() = firmwareStep(Small, "not-taken")

    @Test fun firmwareSilentLight() = firmwareStep(Light, "silent")

    @Test fun firmwareSilentChinese() = firmwareStep(Chinese, "silent")

    @Test fun firmwareBusyLight() = firmwareStep(Light, "busy")

    @Test fun firmwareBusyChinese() = firmwareStep(Chinese, "busy")

    @Test fun firmwareOldHelperLight() = firmwareStep(Light, "old-helper")

    @Test fun firmwareOldHelperDark() = firmwareStep(Dark, "old-helper")

    @Test fun firmwareOldHelperChinese() = firmwareStep(Chinese, "old-helper")

    @Test fun firmwareOldHelperLarge() = firmwareStep(Large, "old-helper")

    @Test fun firmwareOldHelperSmall() = firmwareStep(Small, "old-helper")

    @Test fun firmwareOtherHelperLight() = firmwareStep(Light, "other-helper")

    @Test fun firmwareOtherHelperDark() = firmwareStep(Dark, "other-helper")

    @Test fun firmwareOtherHelperChinese() = firmwareStep(Chinese, "other-helper")

    @Test fun firmwareOtherHelperLarge() = firmwareStep(Large, "other-helper")

    @Test fun firmwareOtherHelperSmall() = firmwareStep(Small, "other-helper")

    @Test fun firmwareInRamLight() = firmwareStep(Light, "in-ram")

    @Test fun firmwareInRamDark() = firmwareStep(Dark, "in-ram")

    @Test fun firmwareInRamChinese() = firmwareStep(Chinese, "in-ram")

    @Test fun firmwareInRamLarge() = firmwareStep(Large, "in-ram")

    @Test fun firmwareInRamSmall() = firmwareStep(Small, "in-ram")

    @Test fun firmwareBatteryLowLight() = firmwareStep(Light, "battery-low")

    @Test fun firmwareBatteryLowChinese() = firmwareStep(Chinese, "battery-low")

    @Test fun firmwareStaysOnLight() = firmwareStep(Light, "stays-on")

    @Test fun firmwareStaysOnChinese() = firmwareStep(Chinese, "stays-on")

    @Test fun firmwareOldKeyLight() = firmwareStep(Light, "old-key")

    @Test fun firmwareOldKeyChinese() = firmwareStep(Chinese, "old-key")
}
