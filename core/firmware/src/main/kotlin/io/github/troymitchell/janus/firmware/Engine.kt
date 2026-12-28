// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.evaluate
import com.dokar.quickjs.moduleLoader
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Run [use] with a new script engine, which lives as long as it. Its modules are the resources of this one:
 * the library under `webota/lib`, ours under `firmware`.
 *
 * The engine runs a script on whatever thread calls it, whatever it was told as it was made. So all of [use] is
 * on [thread], which has to be one thread, and the same one, with some room on its stack. [made] are modules that
 * are no resources, by their names.
 */
internal suspend fun <T> withEngine(
    thread: CoroutineDispatcher,
    made: Map<String, String> = emptyMap(),
    use: suspend (QuickJs) -> T,
): T =
    withContext(thread) {
        QuickJs.create(thread, modules(made)).use { js ->
            js.maxStackSize = STACK
            js.memoryLimit = MEMORY
            use(js)
        }
    }

/** Evaluate [code] as a module, and wait until nothing of it is under way any more. */
internal suspend fun QuickJs.run(code: String) {
    evaluate<Any?>(code, "main.js", asModule = true)
}

/** One for one task. To be closed after it. */
internal fun scriptThread(): ExecutorCoroutineDispatcher =
    Executors.newSingleThreadExecutor { Thread(null, it, "janus-script", THREAD_STACK) }.asCoroutineDispatcher()

private fun modules(made: Map<String, String>) = moduleLoader {
    normalize { base, name -> if (name.startsWith(".")) beside(base, name) else name }
    load { name, _ -> ModuleContent.Source(made[name] ?: resource(name).decodeToString()) }
}

internal fun resource(name: String): ByteArray =
    checkNotNull(Vault::class.java.getResourceAsStream("/$name")) { "no $name" }.use { it.readBytes() }

/** `../lib/a.js` from `test/b.mjs` is `lib/a.js`. */
private fun beside(base: String, name: String): String {
    val path = base.split('/').dropLast(1).toMutableList()
    for (part in name.split('/')) {
        when (part) {
            "." -> Unit
            ".." -> path.removeLast()
            else -> path += part
        }
    }
    return path.joinToString("/")
}

/** The engine's own. A script that calls itself for ever fails with it instead of taking the process along. */
private const val STACK = 256 * 1024L
private const val THREAD_STACK = 1024 * 1024L

/** A program is some megabytes, and is there a few times over. */
private const val MEMORY = 64 * 1024 * 1024L
