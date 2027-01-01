// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.fakes

import io.github.troymitchell.janus.model.FoundProgram
import io.github.troymitchell.janus.model.LinkException
import io.github.troymitchell.janus.model.PacketPipe
import io.github.troymitchell.janus.model.Problem
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * A watch on its serial service, in the boot manager as in JanusOS: who may connect, the menu, and a program that
 * comes into its RAM. It does what docs/architecture of JanusOS says, with [script] for what goes wrong. All
 * of it runs in [scope].
 *
 * [companion] is the same watch as a paired phone sees it, and [near] brings and takes it, as it is there only
 * while JanusOS runs.
 */
class FakeSerialWatch(
    private val scope: CoroutineScope,
    val id: WatchId = WatchId("serial"),
    /** Where the boot manager answers. */
    private val bootId: WatchId = id,
    /** Null: JanusOS is not installed. */
    val installed: String? = "0.0.1",
    private val companion: FakeWatch? = null,
    private val near: FakeRadio? = null,
) {
    class Script {
        /** What its user does with the number. */
        var answer = FakeRadio.Answer.YES
        var comparing = 3.seconds

        /** How often it says that it cannot ask now, before it does. */
        var busy = 0

        /** What it says it is. By itself a new one, that nobody knows yet. */
        var model = "unknown"

        /**
         * The name that the watch's own firmware has for it, as the boot manager has read it there. With one that is
         * known and [model] unknown the boot manager is one for other watches. Null: it has read none.
         */
        var ownName: String? = null

        /** The table that its boot loader goes by, as [tableOf] makes one. Empty: it has none to say. */
        var table = ByteArray(0)

        /** The boot manager takes a program for the RAM. */
        var takesPrograms = true

        /** It does, but not this one. */
        var refusesPackage = false

        /** The connection goes once, this many frames from now, both ways counted and over restarts. Null after it. */
        var loseAfter: Int? = null

        /** What was sent does not answer: it hangs, or has no radio. */
        var silent = false

        /** What was sent restarts the watch at once. */
        var crashes = false

        /** What was sent answers where the installed JanusOS does, as one from before 0.0.1 or somebody else's. */
        var samePlace = false

        /** A restart takes the key with it, as one without the log does. */
        var losesKey = false

        /**
         * The phone has a key for where this program answers, and the program does not know it: the next this many
         * connections end at once. Android 16 goes on so for ever, one that drops the key fails once.
         */
        val oldKeys = mutableMapOf<WatchProgram, Int>()

        /** It does not come back from a restart that was asked for. */
        var staysAway = false

        /** The time for a packet in the RAM. */
        var pace = 1.milliseconds
    }

    val script = Script()

    /** What has happened, in words of this class: a test looks at the order. */
    val log = mutableListOf<String>()

    /** What runs, and its version. Null while it restarts, or is off. */
    var running: Pair<WatchProgram, String>? = null
        private set

    /** The program that came into the RAM whole, the last one. */
    var received: ByteArray? = null
        private set

    /** The numbers that it has shown. */
    val numbers = mutableListOf<String>()

    private val advertised = MutableStateFlow<FoundProgram?>(null)

    /** What is on the air: nothing while anybody is connected, by whichever service. */
    internal val seen: Flow<FoundProgram?> =
        combine(advertised, companion?.busy ?: flowOf(false)) { found, busy -> found.takeUnless { busy } }
    private var key: ByteArray? = null
    private var connection: Connection? = null
    private var knewPhone = false
    private var inRam = false
    private var loaded = 0
    val connected get() = connection != null

    /** Where it answers in the program that is installed. */
    fun idIn(program: WatchProgram) = if (program == WatchProgram.BOOT_MANAGER) bootId else id

    /** Where it answers now. JanusOS from RAM has a new place each time. */
    private fun place(program: WatchProgram) =
        if (inRam && program == WatchProgram.JANUS_OS && !script.samePlace) WatchId("ram-$loaded") else idIn(program)

    private fun versionOf(program: WatchProgram) =
        if (program == WatchProgram.BOOT_MANAGER) BOOT_VERSION else checkNotNull(installed) { "not installed" }

    /** Switch it on, in the program. */
    fun start(program: WatchProgram = WatchProgram.JANUS_OS, version: String = versionOf(program)) {
        running = program to version
        log += "runs $program $version"
        advertise()
        if (companionHere) companion?.let { near?.bring(it) }
    }

    /** Whether the phone finds its paired watch: the companion of a program at a place of its own is another one. */
    private val companionHere get() =
        running?.first == WatchProgram.JANUS_OS && (!inRam || script.samePlace)

    /** Its user restarts it: what is installed runs again. */
    fun restart() {
        goDown()
        come(if (installed == null) WatchProgram.BOOT_MANAGER else WatchProgram.JANUS_OS)
    }

    private fun goDown() {
        connection?.lose()
        advertised.value = null
        companion?.let { near?.take(it) }
        running = null
        if (inRam) companion?.knowsPhone = knewPhone
        inRam = false
    }

    private fun come(program: WatchProgram, version: String = versionOf(program)) = scope.launch {
        delay(RESTART)
        start(program, version)
    }

    private fun advertise() {
        val (program, _) = running ?: return
        advertised.value = FoundProgram(place(program), program, signal = -50)
    }

    /** What update.Begin of the companion's service gives, a new one each time. */
    fun newKey(): ByteArray = Random.nextBytes(32).also { key = it }

    fun forgetKey() {
        key = null
    }

    /** Null: it is not to be had there now. */
    internal fun connect(at: WatchId): PacketPipe? {
        val program = advertised.value?.takeIf { it.id == at && companion?.connected != true }?.program ?: return null
        script.oldKeys[program]?.takeIf { it > 0 }?.let {
            script.oldKeys[program] = it - 1
            throw LinkException(Problem.KEY_REFUSED, "disconnected, status 5")
        }
        advertised.value = null
        companion?.let { near?.take(it) }
        return Connection().also { connection = it }.link.phone
    }

    /** Out of range, or the phone has gone. */
    fun lose() = connection?.lose()

    private inner class Connection {
        val link = FakeLink(FRAME)
        private val frames = Frames()
        private var trusted = false
        private var toWatch: ByteArray? = null
        private var toPhone: ByteArray? = null
        private var lastTaken = 0L
        private var lastSent = 0L
        private var pair = ByteArray(0)
        private var mine: KeyPair? = null
        private var nonce = ByteArray(0)
        private var screen = MENU
        private var percent = 0
        private var views = 1L
        private var image: ByteArrayOutputStream? = null
        private var every = 0
        private var count = 0

        private val work: Job = scope.launch {
            try {
                link.watch.incoming.collect { frame ->
                    frames.push(frame)?.let { (sealed, bytes) -> take(sealed, bytes) }
                }
            } catch (_: LinkException) {
                // The end of it is all there is to it
            } finally {
                if (connection === this@Connection) {
                    over()
                    if (image != null) log += "threw a part of a program away"
                    advertise()
                    if (companionHere) companion?.let { near?.bring(it) }
                }
            }
        }

        init {
            script.loseAfter?.let(link::loseAfter)
        }

        fun lose() {
            link.lose()
            over()
            work.cancel()
        }

        private fun over() {
            connection = null
            script.loseAfter = script.loseAfter?.let { it - link.packets.get() }?.takeIf { it > 0 }
        }

        private suspend fun say(id: Int, body: ByteArray, sealed: Boolean = trusted) {
            var message = le(2, id.toLong()) + le(2, body.size.toLong()) + body
            if (sealed) {
                val number = le(8, ++lastSent)
                message = number + SerialCrypto.seal(checkNotNull(toPhone), number, message)
            }
            for (frame in cut(message, if (sealed) SEALED else PLAIN)) link.watch.send(frame)
        }

        private suspend fun take(sealed: Boolean, raw: ByteArray) {
            var message = raw
            if (sealed) {
                val number = raw.u32(0)
                if (number <= lastTaken) return
                message = SerialCrypto.open(toWatch ?: return, raw.copyOf(8), raw.copyOfRange(8, raw.size)) ?: return
                lastTaken = number
                trusted = true
            } else if (trusted) {
                return
            }
            val body = message.copyOfRange(4, 4 + message.u16(2))
            when (val id = message.u16(0)) {
                DEVICE_INFO -> say(DEVICE_INFO + 1, deviceInfo())
                PAIR -> pair(body)
                PAIR_NONCE -> compare(body)
                RESUME -> resume(body)
                else -> if (trusted) serve(id, body) else log += "refused $id"
            }
        }

        private suspend fun pair(body: ByteArray) {
            if (script.busy > 0) {
                script.busy--
                return say(PAIR + 1, le(2, NOT_READY) + le(2, 1) + le(2, BUSY_S))
            }
            pair = body
            nonce = Random.nextBytes(16)
            val new = SerialCrypto.newPair().also { mine = it }
            val point = SerialCrypto.point(new.public)
            say(
                PAIR + 1,
                byteArrayOf(0, 0, 1, 0, 0, 0) + point + SerialCrypto.sha256(ascii("commit"), body, point, nonce),
            )
        }

        private suspend fun compare(theirs: ByteArray) {
            val pairKey = checkNotNull(mine)
            val point = SerialCrypto.point(pairKey.public)
            say(PAIR_NONCE + 1, le(2, 0) + le(2, ASKS.inWholeSeconds) + nonce)
            val transcript = SerialCrypto.sha256(ascii("janus link 1"), pair, point, theirs, nonce)
            numbers += "%06d".format(SerialCrypto.sha256(ascii("number"), transcript).u32(0) % 1_000_000)
            log += "asks"
            val new = SerialCrypto.hkdf(
                SerialCrypto.agree(pairKey, pair.copyOfRange(2, 67)),
                transcript,
                ascii("janus link 1 key"),
            )
            directions(new, theirs)
            val code = when (script.answer) {
                FakeRadio.Answer.YES -> 0
                FakeRadio.Answer.NO -> USER_REJECT
                FakeRadio.Answer.NOTHING -> NOBODY
            }
            // Not in the middle of reading: the phone may go while the user looks
            scope.launch {
                delay(if (script.answer == FakeRadio.Answer.NOTHING) ASKS else script.comparing)
                if (connection !== this@Connection) return@launch
                if (code == 0) key = new
                try {
                    say(SESSION, le(2, code.toLong()) + le(2, if (code == 0) KEPT_S else 0), sealed = true)
                } catch (_: LinkException) {
                    return@launch
                }
                log += if (code == 0) "allowed" else "not allowed"
                if (code != 0) lose().also { advertise() }
            }
        }

        private suspend fun resume(body: ByteArray) {
            val known = key
            if (known == null ||
                !SerialCrypto.hmac(known, ascii("id")).copyOf(8).contentEquals(body.copyOfRange(1, 9))
            ) {
                return say(RESUME + 1, le(2, NOT_TRUSTED) + le(2, 1))
            }
            val theirs = body.copyOfRange(9, 25)
            nonce = Random.nextBytes(16)
            directions(known, theirs)
            log += "known"
            say(RESUME + 1, le(2, 0) + le(2, 1) + nonce + SerialCrypto.hmac(known, ascii("proof"), theirs, nonce))
        }

        private fun directions(key: ByteArray, theirs: ByteArray) {
            toWatch = SerialCrypto.hmac(key, ascii("to watch"), theirs, nonce)
            toPhone = SerialCrypto.hmac(key, ascii("to client"), theirs, nonce)
        }

        /** Version 6 of it: dfu/info.c. */
        private fun deviceInfo(): ByteArray {
            val (program, number) = checkNotNull(running)
            val version = "${program.advertised} $number"
            return ByteArray(962).also {
                le(2, 6).copyInto(it, 2)
                ascii(script.model).copyInto(it, 4)
                ascii(version.take(31)).copyInto(it, 28)
                ascii(version).copyInto(it, 349)
                it[69] = if (program == WatchProgram.JANUS_OS) 1 else 0
                le(2, script.table.size.toLong()).copyInto(it, 70)
                script.table.copyInto(it, 72)
                if (program == WatchProgram.BOOT_MANAGER) script.ownName?.let { name -> ascii(name).copyInto(it, 397) }
                val takes = if (program == WatchProgram.BOOT_MANAGER && script.takesPrograms) 1 else 0
                it[348] = (takes or 4 or if (place(WatchProgram.JANUS_OS) == bootId) 0 else 8).toByte()
            }
        }

        private suspend fun view(next: Int = screen, percent: Int = 0) {
            screen = next
            this.percent = percent
            say(
                VIEW,
                ByteArray(80).also {
                    le(2, 2).copyInto(it, 2)
                    le(4, views++).copyInto(it, 4)
                    it[8] = screen.toByte()
                    it[9] = 80
                    // On its charger, and JanusOS can be started if there is one
                    it[10] = (1 or if (installed == null) 0 else 2 or 8).toByte()
                    it[11] = percent.toByte()
                },
            )
        }

        private suspend fun serve(id: Int, body: ByteArray) {
            val boot = running?.first == WatchProgram.BOOT_MANAGER
            when (id) {
                VIEW - 1 -> if (boot) view()

                ANSWER -> {
                    say(ANSWER + 1, le(2, 0))
                    when (body[0].toInt()) {
                        TO_MENU -> {
                            if (image != null) log += "stopped"
                            image = null
                            view(MENU)
                        }

                        BOOT -> leave(WatchProgram.JANUS_OS)
                    }
                }

                REBOOT -> {
                    say(REBOOT + 1, le(2, 0))
                    leave(if (body[0].toInt() == 1) WatchProgram.BOOT_MANAGER else WatchProgram.JANUS_OS)
                }

                FILE_INIT -> say(FILE_INIT + 1, ByteArray(12))

                INIT_EXT -> say(
                    INIT_EXT + 1,
                    ByteArray(12).also {
                        if (!boot || !script.takesPrograms || script.refusesPackage) it[0] = NOT_VALID
                    },
                )

                IMAGE_START -> {
                    image = ByteArrayOutputStream()
                    count = body.u32(4).toInt()
                    every = body[8].toInt()
                    log += "receives image ${body[9]}"
                    view(RECEIVING)
                    say(IMAGE_START + 1, ByteArray(4))
                }

                IMAGE_PACKET -> receive(body.u16(2), body.copyOfRange(6, body.size))

                IMAGE_END -> say(IMAGE_END + 1, le(2, 0))

                TRANSMISSION_END -> {
                    say(TRANSMISSION_END + 1, byteArrayOf(0))
                    received = checkNotNull(image).toByteArray()
                    image = null
                    runFromRam(checkNotNull(received))
                }
            }
        }

        private suspend fun receive(index: Int, packet: ByteArray) {
            delay(script.pace)
            val whole = image ?: return say(IMAGE_PACKET + 1, le(2, UNEXPECTED))
            check(SerialCrypto.sha256(packet.copyOfRange(32, packet.size)).contentEquals(packet.copyOf(32))) {
                "packet $index is not whole"
            }
            check(packet.u32(32) == whole.size().toLong()) { "packet $index is out of its order" }
            whole.write(packet, 36, packet.size - 36)
            (index * 100 / count).let { if (it != percent) view(RECEIVING, it) }
            if (index == count || (every != 0 && index % every == 0)) say(IMAGE_PACKET + 1, le(2, 0))
        }

        private fun leave(program: WatchProgram) {
            log += "restarts into $program"
            scope.launch {
                delay(LAST_WORD)
                goDown()
                if (script.losesKey) key = null
                if (!script.staysAway) come(program)
            }
        }

        private fun runFromRam(image: ByteArray) {
            val (program, version) = named(image)
            log += "starts $program $version from RAM"
            scope.launch {
                delay(LAST_WORD)
                goDown()
                if (script.losesKey) key = null
                when {
                    script.crashes -> restart()

                    script.silent -> Unit

                    else -> {
                        // It has a storage of its own, in which there is no phone
                        inRam = true
                        loaded++
                        knewPhone = companion?.knowsPhone == true
                        companion?.knowsPhone = false
                        come(program, version)
                    }
                }
            }
        }
    }

    /** Frames of a connection put back together: sealed or not, and the message. */
    private class Frames {
        private var open: ByteArrayOutputStream? = null
        private var length = 0

        fun push(frame: ByteArray): Pair<Boolean, ByteArray>? {
            val sealed = frame[0] == SEALED
            when (frame[1].toInt()) {
                0 -> return sealed to frame.copyOfRange(4, 4 + frame.u16(2))

                1 -> {
                    length = frame.u16(2)
                    open = ByteArrayOutputStream(length).apply { write(frame, 4, frame.size - 4) }
                }

                else -> {
                    val message = open?.apply { write(frame, 2, frame.size - 2) } ?: return null
                    if (frame[1].toInt() != 3) return null
                    open = null
                    if (message.size() == length) return sealed to message.toByteArray()
                }
            }
            return null
        }
    }

    companion object {
        const val BOOT_VERSION = "0.0.1"

        /** A table with the boot manager's two programs at these places of the flash, each as long as [size]. */
        fun tableOf(first: Long, second: Long, size: Long = 0x200000) = ByteArray(4 + 16 * 16).also {
            le(4, 0x53454346).copyInto(it, 0)
            for ((entry, place) in mapOf(4 to first, 8 to second)) {
                le(4, FLASH + place).copyInto(it, 4 + 16 * entry)
                le(4, size).copyInto(it, 8 + 16 * entry)
            }
        }

        /** Where the flash begins for whoever reads the table. */
        private const val FLASH = 0x62000000L

        /** The longest frame, as a phone with an MTU of 247 has it. */
        private const val FRAME = 244
        private const val PLAIN: Byte = 1
        private const val SEALED: Byte = 2

        // Messages: dfu/dfu_internal.h of JanusOS. An answer has the next number
        private const val IMAGE_START = 6
        private const val IMAGE_END = 8
        private const val IMAGE_PACKET = 10
        private const val TRANSMISSION_END = 12
        private const val FILE_INIT = 21
        private const val INIT_EXT = 32
        private const val DEVICE_INFO = 0x88
        private const val VIEW = 0x8b
        private const val ANSWER = 0x8c
        private const val REBOOT = 0x8e
        private const val PAIR = 0x99
        private const val PAIR_NONCE = 0x9b
        private const val SESSION = 0x9d
        private const val RESUME = 0x9e

        // Results
        private const val NOT_VALID: Byte = 8
        private const val USER_REJECT = 11
        private const val UNEXPECTED = 12L
        private const val NOT_READY = 4L

        /** How long it takes until it is worth to ask again. */
        private const val BUSY_S = 5L
        private const val NOT_TRUSTED = 0x80L
        private const val NOBODY = 0x81

        // Screens and buttons of the boot manager
        private const val RECEIVING = 7
        private const val MENU = 11
        private const val BOOT = 6
        private const val TO_MENU = 11

        private const val KEPT_S = 600L
        private val ASKS = 29.seconds
        private val LAST_WORD = 100.milliseconds
        private val RESTART: Duration = 1500.milliseconds

        private fun le(size: Int, value: Long) = ByteArray(size) { (value shr (8 * it)).toByte() }

        private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xff) or ((this[at + 1].toInt() and 0xff) shl 8)

        private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

        private fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

        private fun cut(message: ByteArray, kind: Byte): List<ByteArray> {
            val length = le(2, message.size.toLong())
            if (message.size + 4 <= FRAME) return listOf(byteArrayOf(kind, 0) + length + message)
            val first = byteArrayOf(kind, 1) + length + message.copyOf(FRAME - 4)
            val rest = message.drop(FRAME - 4).chunked(FRAME - 2)
            return listOf(first) + rest.mapIndexed { i, part ->
                byteArrayOf(kind, if (i == rest.lastIndex) 3 else 2) + part.toByteArray()
            }
        }

        /** Which program the bytes are, and its version, as both carry them. */
        private fun named(image: ByteArray): Pair<WatchProgram, String> {
            val text = String(image, Charsets.ISO_8859_1)
            val found =
                checkNotNull(Regex("(Janus Boot Manager|JanusOS) (\\d[ -~]*)\u0000").find(text)) { "no program" }
            val (name, version) = found.destructured
            return (if (name == "JanusOS") WatchProgram.JANUS_OS else WatchProgram.BOOT_MANAGER) to version
        }
    }
}
