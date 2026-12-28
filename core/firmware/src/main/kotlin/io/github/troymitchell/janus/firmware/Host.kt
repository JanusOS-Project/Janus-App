// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.ObjectBindingScope
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.binding.toJsObject
import io.github.troymitchell.janus.model.FirmwareFile
import io.github.troymitchell.janus.model.SerialKey
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the library gets from outside, for one task: the object `phone` that start.js makes its host of. All that
 * happens comes to the script as one event after the other, and the last one is [end]: the engine does not come back
 * before every call that the script has made has its answer.
 *
 * Timers run in [scope].
 */
internal class Host(
    private val scope: CoroutineScope,
    time: TimeSource,
    private val file: ByteArray,
    private val key: SerialKey? = null,
    private val say: (Said) -> Unit,
) {
    /** The way to the watch. A file alone is read without one. */
    interface Link {
        /** Returns once the packet is on its way. */
        suspend fun send(packet: ByteArray)

        /** End the connection, or the search for one. */
        fun disconnect()

        /** Look for the watch in this program of its, `janus` or `jbm`, and connect. */
        fun reconnect(program: String)
    }

    var link: Link? = null

    private val events = Channel<Any>(Channel.UNLIMITED)
    private val timers = mutableMapOf<Int, Job>()
    private val vault = Vault()
    private val started = time.markNow()

    fun up(name: String, packetSize: Int) = happened("up", "name" to name, "mtu" to packetSize)

    fun came(packet: ByteArray) {
        events.trySend(packet)
    }

    fun gone() = happened("gone")

    fun stop() = happened("stop")

    fun end() = happened("end")

    private fun happened(what: String, vararg more: Pair<String, Any>) {
        events.trySend(mapOf("t" to what, *more))
    }

    fun install(js: QuickJs) = js.define("phone") {
        function("file") { file.asUByteArray() }
        function("key") {
            key?.let { mapOf("id" to vault.importSecret(it.bytes), "seconds" to it.validSeconds).toJsObject() }
        }
        function("now") { started.elapsedNow().inWholeMilliseconds }
        function("inflate") { (packed) -> inflate(packed.bytes()).asUByteArray() }
        defineEvents()
        defineRadio()
        defineCryptography()
    }

    private fun ObjectBindingScope.defineEvents() {
        asyncFunction("next") {
            when (val event = events.receive()) {
                is ByteArray -> event.asUByteArray()

                else -> {
                    @Suppress("UNCHECKED_CAST")
                    (event as Map<String, Any?>).toJsObject()
                }
            }
        }
        function("timer") { (id, ms) ->
            timers[id.int()] = scope.launch {
                delay((ms as Number).toLong().milliseconds)
                happened("timer", "id" to id.int())
            }
        }
        function("clear") { (id) -> timers.remove(id.int())?.cancel() }
        function("say") { (event) -> say(Said(event as Map<*, *>)) }
    }

    private fun ObjectBindingScope.defineRadio() {
        asyncFunction("send") { (packet) -> checkNotNull(link).send(packet.bytes()) }
        function("disconnect") { link?.disconnect() }
        function("reconnect") { (program) -> link?.reconnect(program as String) }
    }

    private fun ObjectBindingScope.defineCryptography() {
        function("random") { (size) -> vault.random(size.int()).asUByteArray() }
        function("sha256") { (data) -> vault.sha256(data.bytes()).asUByteArray() }
        function("newPair") { vault.newPair() }
        function("publicOf") { (id) -> vault.publicOf(id.int()).asUByteArray() }
        function("importPublic") { (data) -> vault.importPublic(data.bytes()) }
        function("importSecret") { (data) -> vault.importSecret(data.bytes()) }
        function("agree") { (mine, theirs) -> vault.agree(mine.int(), theirs.int()).asUByteArray() }
        function("derive") { (id, salt, info) -> vault.derive(id.int(), salt.bytes(), info.bytes()) }
        function("sign") { (id, data) -> vault.sign(id.int(), data.bytes()).asUByteArray() }
        function("seal") { (id, nonce, data) -> vault.seal(id.int(), nonce.bytes(), data.bytes()).asUByteArray() }
        function("open") { (id, nonce, data) -> vault.open(id.int(), nonce.bytes(), data.bytes()).asUByteArray() }
    }
}

/** An event that the script has said, or a part of one, by the library's names. */
internal class Said(private val event: Map<*, *>) {
    val what get() = text("t").orEmpty()

    fun text(name: String) = event[name] as? String

    fun number(name: String) = (event[name] as? Number)?.toInt()

    fun flag(name: String) = event[name] as? Boolean

    fun part(name: String) = (event[name] as? Map<*, *>)?.let(::Said)
}

private fun Any?.bytes() = (this as UByteArray).asByteArray()

private fun Any?.int() = (this as Number).toInt()

/** Undo a raw deflate. Throws for one that is broken, or that would become more than any watch has room for. */
internal fun inflate(packed: ByteArray): ByteArray {
    val inflater = Inflater(true)
    try {
        inflater.setInput(packed)
        val out = ByteArrayOutputStream(packed.size * 2)
        val part = ByteArray(64 * 1024)
        while (!inflater.finished()) {
            val size = inflater.inflate(part)
            if (size == 0 ||
                out.size() + size > FirmwareFile.MOST_BYTES
            ) {
                throw DataFormatException("cut short, or too large")
            }
            out.write(part, 0, size)
        }
        return out.toByteArray()
    } finally {
        inflater.end()
    }
}
