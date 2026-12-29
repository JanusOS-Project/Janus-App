// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.firmware

import io.github.troymitchell.janus.model.FoundProgram
import io.github.troymitchell.janus.model.WatchId
import io.github.troymitchell.janus.model.WatchProgram
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull

/**
 * Which of the programs around is that of our watch. JanusOS and the boot manager may have two addresses, and
 * a watch that restarts into the other one is another Bluetooth device then. What was sent is another one at each of
 * its starts. What is found by its name alone is a guess: the library has the watch prove who it is.
 */
internal class Finder(first: WatchId, program: WatchProgram) {
    /** Where each program of this watch answers, as far as that is known. */
    private val places = mutableMapOf(program to first)

    /** Those that were there beside ours at first. */
    private val others = mutableSetOf<WatchId>()

    /** From here on ours may be at a place that is new: JanusOS in RAM was not where the installed one is. */
    private var reached = false

    /** From here on no place says anything. */
    private var sent = false

    /** The last one that was not it, or not to be had. */
    private var tried: WatchId? = null

    fun knows(program: WatchProgram, id: WatchId) {
        places[program] = id
    }

    /** This one is ours, for all that is known of it. */
    fun reached(found: FoundProgram) {
        knows(found.program, found.id)
        reached = true
    }

    fun sent() {
        sent = true
    }

    /** It is [id]'s turn: the next one that is looked for is another, if there is one. */
    fun tries(id: WatchId) {
        tried = id
    }

    /** Wait for our watch, in [wanted] if it comes back so, and in another program of its if it does not. */
    suspend fun find(around: Flow<List<FoundProgram>>, wanted: WatchProgram): FoundProgram {
        val late = flow {
            emit(false)
            delay(PATIENCE)
            emit(true)
        }
        return combine(around, late) { all, late ->
            if (!reached) others += all.map { it.id } - places.values.toSet()
            if (sent) pickAny(all, wanted, late) else pick(all, wanted, late)
        }.mapNotNull { it }.first()
    }

    private fun pick(all: List<FoundProgram>, wanted: WatchProgram, late: Boolean): FoundProgram? {
        val right = all.filter { it.program == wanted }
        return right.firstOrNull { it.id == places[wanted] }
            ?: right.firstOrNull { it.id in places.values }
            ?: right.filter {
                it.id !in others
            }.minByOrNull { it.id == tried }.takeIf { places[wanted] == null || late }
            ?: all.firstOrNull { it.id in places.values }.takeIf { late }
    }

    private fun pickAny(all: List<FoundProgram>, wanted: WatchProgram, late: Boolean): FoundProgram? {
        val new = all.filter { it.id !in others }
        return new.firstOrNull { it.program == wanted && it.id != tried }
            ?: new.minByOrNull { it.id == tried }.takeIf { late }
    }

    private companion object {
        /** How long to wait for the watch where it should be before another place is as good. */
        val PATIENCE = 12.seconds
    }
}
