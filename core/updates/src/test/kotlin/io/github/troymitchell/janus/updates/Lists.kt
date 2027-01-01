// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.updates

/** The made-up watch of these tests, as it calls itself and as the list calls it. */
internal const val WATCH = "Fake Watch"
internal const val MODEL = "fakewatch"

/** A release of the boot manager or of JanusOS as the list has it. */
internal fun entry(
    version: String,
    pre: Boolean = false,
    kinds: List<String> = listOf("stock", "jbm", "janus"),
    model: String = MODEL,
    models: List<String> = listOf(model),
    changes: String = """{"en": ["New in $version"], "zh": ["$version 的新内容"]}""",
): String {
    val packages = kinds.joinToString { """"$it": {"file": "$it.zip", "size": 1, "sha256": "00"}""" }
    return """{"version": "$version", "date": "2026-12-20", "pre": $pre, "changes": $changes, "dir": "$version",
        "models": {${models.joinToString { """"$it": {$packages}""" }}}}"""
}

internal fun app(version: String, page: String = "$APP_PAGE/tag/v$version") =
    """{"version": "$version", "date": "2026-12-21", "url": "$page"}"""

/** The list with these releases in it. */
internal fun list(
    jbm: List<String> = listOf(entry("0.0.1")),
    janusos: List<String> = listOf(entry("0.0.1")),
    app: String? = app("0.0.2"),
    format: String = "2",
    watches: Map<String, String> = mapOf("other" to "Other Watch", MODEL to WATCH),
) = """
    {"format": $format,
     "watches": {${watches.entries.joinToString { (model, name) -> """"$model": {"name": "$name"}""" }}},
     "programs": {"jbm": [${jbm.joinToString()}], "janusos": [${janusos.joinToString()}]}
     ${app?.let { """, "app": $it""" }.orEmpty()}}
"""

/** With the newest release of all three. */
internal fun releases(jbm: String, janusos: String, app: String) =
    list(listOf(entry(jbm)), listOf(entry(janusos)), app(app))
