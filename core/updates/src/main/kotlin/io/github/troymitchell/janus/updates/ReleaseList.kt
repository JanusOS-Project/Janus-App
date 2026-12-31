// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

import io.github.troymitchell.janus.model.Changes
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.Release
import java.time.DateTimeException
import java.time.LocalDate

/**
 * What was released, as the install page lists it in its `firmware/index.json`: the format is described at the top of
 * lib/manifest.js of Janus-WebOTA, and is [FORMAT].
 */
internal class ReleaseList private constructor(
    /** What a watch calls itself, by the name that the list has for its model. */
    private val watches: Map<String, String>,
    private val releases: Map<Program, List<Listed>>,
    /** Null: the list says nothing of this app. */
    val app: Release?,
    /** Where a browser finds [app]. */
    val appPage: String?,
) {
    private class Listed(
        val version: Version,
        val release: Release,
        val pre: Boolean,
        val models: Map<String, Set<String>>,
    )

    /** The list's name for the model that a watch says it is. Null: it has none. */
    fun modelOf(watch: String): String? = watches.entries.firstOrNull { it.value == watch }?.key

    /** The newest release of a program for a watch of [model] that is no pre-release. */
    fun newest(program: Program, model: String): Release? = releases[program].orEmpty()
        .filter { !it.pre && KINDS[program] in it.models[model].orEmpty() }.maxByOrNull(Listed::version)?.release

    internal companion object {
        /** That this reader knows. A later one may have more in it without a new number, which is passed over. */
        const val FORMAT = 2

        /** The package that brings a watch up to date. A boot manager also has one for a watch without any. */
        private val KINDS = mapOf(Program.BOOT_MANAGER to "jbm", Program.JANUS_OS to "janus")
        private val NAMES = mapOf(Program.BOOT_MANAGER to "jbm", Program.JANUS_OS to "janusos")

        /**
         * All that is used is looked at before any of it counts: half a list would say that something is the newest
         * that is not.
         */
        fun read(text: String): Reading = try {
            val list = readJson(text).members("the list")
            val format = list["format"] as? Long ?: throw NoListException("format")
            when {
                format > FORMAT -> Reading.TooNew(format.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                format < FORMAT -> throw NoListException("format $format")
                else -> Reading.Read(releasesOf(list))
            }
        } catch (e: NoJsonException) {
            Reading.Broken(e.message.orEmpty())
        } catch (e: NoListException) {
            Reading.Broken(e.message.orEmpty())
        }

        private fun releasesOf(list: Map<String, Any?>): ReleaseList {
            val programs = list["programs"].members("programs")
            val releases = NAMES.mapValues { (_, name) -> programs[name].elements(name).map { listed(it, name) } }
            if (releases.values.all { it.isEmpty() }) throw NoListException("no release")
            val app = list["app"]?.members("app")
            return ReleaseList(
                watches = list["watches"].members("watches").mapValues { (model, watch) ->
                    watch.members(model)["name"].text("name of $model")
                },
                releases = releases,
                app = app?.let { Release(it["version"].version("app").first, it["date"].date("app"), changes = null) },
                appPage = app?.let { it["url"].text("url") },
            )
        }

        private fun listed(entry: Any?, program: String): Listed {
            val release = entry.members(program)
            val (name, version) = release["version"].version(program)
            val what = "$program $name"
            val changes = release["changes"].members("changes of $what")
            fun lines(language: String) = changes[language].elements("changes of $what").map { it.text(what) }
            return Listed(
                version = version,
                release = Release(name, release["date"].date(what), Changes(lines("en"), lines("zh"))),
                pre = release["pre"] as? Boolean ?: throw NoListException("pre of $what"),
                models = release["models"].members("models of $what").mapValues { (model, kinds) ->
                    kinds.members("$model of $what").keys
                },
            )
        }

        private fun Any?.members(what: String): Map<String, Any?> {
            if (this !is Map<*, *>) throw NoListException(what)
            // The reader of JSON makes no other
            @Suppress("UNCHECKED_CAST")
            return this as Map<String, Any?>
        }

        private fun Any?.elements(what: String): List<*> = this as? List<*> ?: throw NoListException(what)

        private fun Any?.text(what: String): String = this as? String ?: throw NoListException(what)

        private fun Any?.version(what: String): Pair<String, Version> {
            val text = text("version of $what")
            return text to (Version.read(text) ?: throw NoListException("version of $what"))
        }

        private fun Any?.date(what: String): LocalDate = try {
            LocalDate.parse(text("date of $what"))
        } catch (_: DateTimeException) {
            throw NoListException("date of $what")
        }
    }
}

internal sealed interface Reading {
    class Read(val list: ReleaseList) : Reading

    /** Of a format that only a newer version of this app can read. That is no mistake. */
    class TooNew(val format: Int) : Reading

    /** [what] is not as it should be. */
    class Broken(val what: String) : Reading
}

/** [what] is not as the format has it. */
private class NoListException(what: String) : Exception(what)
