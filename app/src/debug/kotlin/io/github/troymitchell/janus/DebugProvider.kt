// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.github.troymitchell.janus.model.Ability
import io.github.troymitchell.janus.model.DayPeriod
import io.github.troymitchell.janus.model.FirmwareEnd
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.FirmwareRun
import io.github.troymitchell.janus.model.FirmwareStep
import io.github.troymitchell.janus.model.FirmwareTarget
import io.github.troymitchell.janus.model.FoundWatch
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.LookState
import io.github.troymitchell.janus.model.Outcome
import io.github.troymitchell.janus.model.PairingStep
import io.github.troymitchell.janus.model.SettingsChange
import io.github.troymitchell.janus.model.Standing
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.UpdateState
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchSnapshot
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The watch center for a script on the other end of adb:
 * `content call --uri content://io.github.troymitchell.janus.debug --method state`, where the authority is the
 * id of the debug build. A call begins the work and returns at once. What came of it is in the next answer to
 * `state`.
 */
internal class DebugProvider : ContentProvider() {
    private val graph get() = requireNotNull(context).janus.graph
    private val scope: CoroutineScope get() = requireNotNull(context).janus.scope

    private var looking: Job? = null
    private var pairing: Job? = null

    @Volatile
    private var found: List<FoundWatch> = emptyList()

    private var seeking: Job? = null

    @Volatile
    private var around: List<FirmwareTarget> = emptyList()

    @Volatile
    private var file: FirmwareFile? = null

    @Volatile
    private var step: PairingStep? = null

    @Volatile
    private var outcome: String? = null

    @Volatile
    private var days: JSONArray? = null

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val center = graph.center
        when (method) {
            "state" -> Unit

            "look" -> {
                looking?.cancel()
                found = emptyList()
                looking = if (arg == "off") null else scope.launch { center.nearby().collect { found = it } }
            }

            "pair" -> {
                pairing?.cancel()
                step = null
                pairing = scope.launch { center.pair(WatchId(requireNotNull(arg))).collect { step = it } }
            }

            "give-up" -> pairing?.cancel()

            "sync" -> tell { center.sync() }

            "locate" -> tell { center.locate(arg != "off") }

            "brightness" -> tell { center.change(SettingsChange(brightness = requireNotNull(arg).toInt())) }

            "automatic-time" -> tell { center.change(SettingsChange(automaticTime = arg != "off")) }

            "vibration" -> tell { center.change(SettingsChange(vibration = arg != "off")) }

            "quiet" -> tell { center.change(SettingsChange(quietDaily = arg != "off")) }

            "quiet-hours" -> tell { center.change(SettingsChange(quietHours = period(arg))) }

            "sit" -> tell { center.change(SettingsChange(sitReminder = arg != "off")) }

            "sit-interval" -> tell { center.change(SettingsChange(sitInterval = requireNotNull(arg).toInt())) }

            "sit-hours" -> tell { center.change(SettingsChange(sitHours = period(arg))) }

            "heart-daily" -> tell { center.change(SettingsChange(automaticHeartRate = arg != "off")) }

            // As the sheet does: "phone" for the phone's, or the code of the one that the user wants
            "language" -> tell {
                val chosen = requireNotNull(arg)
                center.change(
                    if (chosen == "phone") {
                        SettingsChange(automaticLanguage = true)
                    } else {
                        SettingsChange(language = chosen, automaticLanguage = false)
                    },
                )
            }

            "keep" -> center.keepConnected(arg != "off")

            "forget" -> tell { center.forget() }

            "stop-ringing" -> center.stopRinging()

            // What the page of the developer options does. The file is one in the app's own directory
            "programs" -> {
                seeking?.cancel()
                around = emptyList()
                seeking = if (arg == "off") null else scope.launch { graph.firmware.targets().collect { around = it } }
            }

            "firmware" -> {
                val (target, name) = requireNotNull(arg).split(' ')
                val from = around.first { it.id.value == target }
                scope.launch {
                    file = graph.firmware.read(File(requireNotNull(context).filesDir, name).readBytes())
                    (file as? FirmwareFile.Program)?.let { graph.firmware.start(it, from) }
                }
            }

            "firmware-stop" -> graph.firmware.stop()

            "history" -> scope.launch { days = read() }

            // What the pages about newer versions do. "updates" is their button, and "updates-daily" the switch of both
            "updates" -> graph.updates.look()

            "updates-daily" -> scope.launch {
                UpdateGroup.entries.forEach { graph.settings.setLooksForUpdates(it, arg != "off") }
            }

            "lend" -> graph.browser.lend()

            "take-back" -> graph.browser.takeBack()

            else -> throw IllegalArgumentException("no method $method")
        }
        return Bundle().apply { putString("json", state().toString()) }
    }

    /** "22:00-07:00". */
    private fun period(text: String?): DayPeriod =
        requireNotNull(text).split('-').map(LocalTime::parse).let { (from, to) -> DayPeriod(from, to) }

    private fun tell(work: suspend () -> Outcome) {
        outcome = null
        scope.launch {
            outcome = when (val it = work()) {
                is Outcome.Failed -> it.problem.name
                Outcome.Done -> "DONE"
            }
        }
    }

    private suspend fun read() = JSONArray().apply {
        val first = LocalDate.now().minusDays(400)
        val last = LocalDate.now().plusDays(1)
        val hearts = graph.history.heartDays(first, last).first().associateBy { it.day }
        graph.history.days(first, last).first().forEach {
            val heart = hearts[it.day]
            put(
                JSONObject().put("day", it.day.toString()).put("steps", it.steps)
                    .put("low", heart?.range?.low).put("high", heart?.range?.high).put("resting", heart?.resting),
            )
        }
    }

    private fun state() = JSONObject()
        .put("radio", graph.center.radio.value.name)
        .put("watch", graph.center.watch.value?.let(::json))
        .put("musicAllowed", graph.musicAllowed.value)
        .put("ringing", graph.center.ringUntil.value != null)
        .put("pairing", step?.let { (it as? PairingStep.Failed)?.problem?.name ?: it.title })
        .put("outcome", outcome)
        .put("days", days)
        .put("file", (file as? FirmwareFile.Refused)?.why?.name)
        .put("run", graph.firmware.run.value?.let(::json))
        .put("updates", json(graph.updates.state.value))
        .put(
            "programs",
            JSONArray().apply {
                around.forEach {
                    put(JSONObject().put("id", it.id.value).put("program", it.program?.name).put("known", it.known))
                }
            },
        )
        .put(
            "nearby",
            JSONArray().apply {
                found.forEach { put(JSONObject().put("id", it.id.value).put("name", it.name).put("paired", it.paired)) }
            },
        )

    /** simpleName is another one in an optimised build. */
    private val Any.title get() = javaClass.name.substringAfterLast('$')

    private fun json(run: FirmwareRun) = JSONObject().put("step", run.step.title).apply {
        when (val step = run.step) {
            is FirmwareStep.Comparing -> put("number", step.number)

            is FirmwareStep.Sending -> put("percent", step.percent)

            is FirmwareStep.Ended -> when (val end = step.end) {
                is FirmwareEnd.Runs -> put("runs", "${end.program} ${end.version}").put("sent", end.sent)

                is FirmwareEnd.Failed -> put(
                    "problem",
                    end.problem.name,
                ).put("detail", end.detail).put("watch", end.watch.name)

                FirmwareEnd.Silent -> put("problem", "SILENT")
            }

            else -> Unit
        }
    }

    private fun json(updates: UpdateState) = JSONObject()
        .put("look", updates.look.title)
        .put("problem", (updates.look as? LookState.Failed)?.problem?.name)
        .put("read", updates.readAt?.toString())
        .put(
            "programs",
            JSONObject().apply {
                updates.programs.forEach { (program, it) ->
                    val why = (it.standing as? Standing.NotKnown)?.why?.name
                    put(program.name, JSONObject().put("standing", why ?: it.standing.title).put("page", it.page))
                }
            },
        )

    private fun json(watch: WatchSnapshot) = JSONObject()
        .put("id", watch.identity.id.value)
        .put("name", watch.identity.name)
        .put("firmware", watch.identity.firmware)
        .put("bootManager", watch.identity.bootManager)
        .put("link", watch.link.title)
        .put("problem", (watch.link as? LinkState.Blocked)?.reason?.name)
        .put("battery", watch.battery?.percent)
        .put("steps", watch.today?.steps)
        .put("hasHeart", Ability.HEART in watch.abilities.orEmpty())
        .put("heart", watch.today?.heart?.bpm)
        .put("heartDaily", watch.settings?.automaticHeartRate)
        .put("brightness", watch.settings?.brightness)
        .put("automaticTime", watch.settings?.automaticTime)
        .put("language", watch.settings?.language)
        .put("automaticLanguage", watch.settings?.automaticLanguage)
        .put("vibration", watch.settings?.vibration)
        .put("quiet", watch.settings?.quietDaily)
        .put("quietHours", watch.settings?.quietHours?.run { "$from-$to" })
        .put("sit", watch.settings?.sitReminder)
        .put("sitInterval", watch.settings?.sitInterval)
        .put("sitHours", watch.settings?.sitHours?.run { "$from-$to" })
        .put("locating", watch.locating)
        .put("synced", watch.syncedAt?.toString())
        .put("sync", watch.sync.title)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
