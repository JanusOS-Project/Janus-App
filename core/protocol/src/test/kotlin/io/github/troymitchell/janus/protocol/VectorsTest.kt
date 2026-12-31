// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.protocol

import com.squareup.moshi.Moshi
import com.squareup.wire.Message as Schema
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.WireJsonAdapterFactory
import janus.companion.v1.HelloRequest
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every vector of spec/vectors, read as spec/vectors/README.md says. */
class VectorsTest {
    private val moshi = Moshi.Builder().add(WireJsonAdapterFactory()).build()

    @Test
    fun `packets are received as the vectors say`() {
        val vectors = file("packets")["receive"].list()
        assertTrue(vectors.size > 20)
        vectors.forEach { vector ->
            val receiver = PacketReceiver(vector["next"].int()).apply {
                window = vector["window"].int()
                maxMessage = vector["max_message"].int()
            }
            val sender = PacketSender()
            val messages = mutableListOf<Pair<Int, String>>()
            val credits = mutableListOf<Pair<Int, String>>()
            var close: String? = null
            val packets = vector["packets"].strings()
            packets.forEachIndexed { index, packet ->
                assertEquals("${vector["name"]}: closed before its last packet", null, close)
                try {
                    when (val parsed = parsePacket(packet.unhex())) {
                        is Packet.Close -> close = "received ${parsed.reason}"

                        is Packet.Credit -> sender.credit(parsed)

                        is Packet.Data -> receiver.data(parsed)?.let {
                            messages += it.channel to it.message.hex()
                        }
                    }
                    receiver.credit()?.let { credits += index to it.hex() }
                } catch (e: Violation) {
                    close = e.reason.name
                }
            }
            val name = vector["name"].toString()
            assertEquals(name, vector["messages"].list().map { it["channel"].int() to it["hex"] }, messages)
            assertEquals(name, vector["credits"].list().map { it["after"].int() to it["hex"] }, credits)
            assertEquals(name, vector["close"], close)
        }
    }

    @Test
    fun `packets are sent as the vectors say`() {
        val vectors = file("packets")["send"].list()
        assertTrue(vectors.size > 5)
        vectors.forEach { vector ->
            val name = vector["name"].toString()
            val sender = PacketSender().apply {
                window = vector["window"].int()
                maxMessage = vector["max_message"].int()
            }
            vector["queue"].list().forEach { sender.queue(it["channel"].int(), it["hex"].toString().unhex()) }
            var close: String? = null
            vector["steps"].list().forEach { step ->
                try {
                    step["credit"]?.let { sender.credit(parsePacket(it.toString().unhex()) as Packet.Credit) }
                } catch (e: Violation) {
                    close = e.reason.name
                }
                val sent = generateSequence { sender.next(vector["packet_size"].int()) }
                    .takeIf { close == null }.orEmpty()
                assertEquals(name, step["packets"]?.strings().orEmpty(), sent.map { it.hex() }.toList())
            }
            assertEquals(name, vector["close"], close)
        }
    }

    @Test
    fun `messages have the header and the value the vectors say`() {
        val vectors = file("messages")["messages"].list()
        assertTrue(vectors.size > 20)
        vectors.forEach { vector ->
            val name = vector["name"].toString()
            val bytes = vector["hex"].toString().unhex()
            val message = checkNotNull(Message.decode(bytes)) { name }
            assertEquals(name, vector["kind"], message.kind.name)
            assertEquals(name, vector["status"], message.status.name)
            assertEquals(name, vector["service"].int(), message.service)
            assertEquals(name, vector["method"].int(), message.method)
            assertEquals(name, vector["id"].int(), message.id)
            assertArrayEquals(name, bytes, message.encode())
            val type = vector["type"] as String?
            if (type == null) {
                assertEquals(name, 0, message.payload.size)
            } else {
                val adapter = schema(type)
                val value = json(type, vector["payload"])
                assertEquals(name, value, adapter.decode(message.payload))
                assertEquals(name, value, adapter.decode(adapter.encode(value)))
            }
        }
    }

    @Test
    fun `odd payloads are taken for what the vectors say`() {
        val vectors = file("messages")["odd_payloads"].list()
        assertTrue(vectors.size > 3)
        vectors.forEach { vector ->
            val name = vector["name"].toString()
            val type = vector["type"].toString()
            // As Connection takes a request: what does not decode or breaks a limit is INVALID
            val taken = accepted(type, vector["hex"].toString().unhex())
            assertEquals(name, vector["payload"]?.let { json(type, it) }, taken)
        }
    }

    @Test
    fun `each request in the vectors is within its method's limits`() {
        val requests = file("messages")["messages"].list().filter { it["kind"] == "REQUEST" }
        requests.filter { it["type"] != null }.forEach { vector ->
            val payload = vector["hex"].toString().unhex().drop(Message.HEADER).toByteArray()
            assertTrue(vector["name"].toString(), accepted(vector["type"].toString(), payload) != null)
        }
    }

    /** What a watch can have a phone do: [bits] of a [service] from a [version] on. */
    private data class Feature(val name: String, val service: Int, val version: Int, val bits: Int) {
        fun isIn(hello: HelloRequest) = hello.services.any {
            it.id == service && it.version.toUInt() >= version.toUInt() && it.features and bits == bits
        }
    }

    @Test
    fun `a phone's Hello stands for the features the vectors say`() {
        val table = file("features")["features"].list().map {
            Feature(it["name"].toString(), it["service"].int(), it["version"].int(), it["features"]?.int() ?: 0)
        }
        // This app has them all: ConnectedTest in core:watch looks into its own Hello. A new one is added there too
        val known = listOf(
            Feature("ring", PhoneService.ID, version = 1, bits = 0),
            Feature("media", MediaService.ID, version = 1, bits = 0),
        )
        assertEquals(known, table)
        val vectors = file("features")["hellos"].list()
        assertTrue(vectors.size >= 15)
        vectors.forEach { vector ->
            val name = vector["name"].toString()
            val message = checkNotNull(Message.decode(vector["hex"].toString().unhex())) { name }
            assertEquals(name, Kind.REQUEST, message.kind)
            assertEquals(name, CoreService.ID to CoreService.HELLO.number, message.service to message.method)
            val hello = accepted(CoreService.HELLO, message.payload)
            assertEquals(name, json("HelloRequest", vector["payload"]), hello)
            assertEquals(name, vector["features"], table.filter { it.isIn(hello as HelloRequest) }.map(Feature::name))
        }
    }

    private val requests = listOf<Method<*, *>>(
        CoreService.HELLO,
        CoreService.SUBSCRIBE,
        CoreService.PING,
        DeviceService.LOCATE,
        TimeService.SET,
        ActivityService.READ_HISTORY,
        SettingsService.SET,
        PhoneService.RING,
        MediaService.SET_STATE,
        MediaService.COMMAND,
        MediaService.FOLLOW,
        MediaService.READ_COVER,
    )

    private fun accepted(type: String, payload: ByteArray): Any? {
        val method = requests.firstOrNull { it.request === schema(type) } ?: return schema(type)
            .decodeOrNull(payload)?.let(schema(type)::redact)
        return accepted(method, payload)
    }

    private fun <Q : Any, A : Any> accepted(method: Method<Q, A>, payload: ByteArray): Any? =
        method.take(payload)?.let(method.request::redact)

    /** The adapter of a schema by its name, as the vectors have it. */
    @Suppress("UNCHECKED_CAST")
    private fun schema(type: String): ProtoAdapter<Any> =
        Class.forName("janus.companion.v1.$type").getField("ADAPTER").get(null) as ProtoAdapter<Any>

    private fun json(type: String, value: Any?): Any {
        val schema = Class.forName("janus.companion.v1.$type").asSubclass(Schema::class.java)
        return checkNotNull(moshi.adapter(schema).fromJsonValue(value))
    }

    private fun file(name: String): Any? =
        moshi.adapter(Any::class.java).fromJson(File(System.getProperty("vectors"), "$name.json").readText())

    @Suppress("UNCHECKED_CAST")
    private operator fun Any?.get(key: String): Any? = (this as Map<String, Any?>)[key]

    private fun Any?.list(): List<*> = this as List<*>

    private fun Any?.strings(): List<String> = list().map { it as String }

    private fun Any?.int(): Int = (this as Double).toInt()
}

@OptIn(ExperimentalStdlibApi::class)
internal fun String.unhex() = hexToByteArray()

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.hex() = toHexString()
