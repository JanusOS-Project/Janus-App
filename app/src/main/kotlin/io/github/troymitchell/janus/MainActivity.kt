// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.screens.JanusApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class MainActivity : ComponentActivity() {
    /** The play watch of the demo mode shall live as long as the screens that show it. */
    internal class Held : ViewModel() {
        var graph: Graph? = null
    }

    private val held by viewModels<Held>()

    /** What this activity shows: the watch of this app, or a played one. */
    val shown: Graph get() = held.graph ?: (demo(intent) ?: janus.graph).also { held.graph = it }

    lateinit var questions: BluetoothQuestions
        private set

    /** Somebody has come for the page about newer versions of this, and it is not open yet. */
    var updatesWanted by mutableStateOf<UpdateGroup?>(null)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = shown
        // Android gives the same intent again after a turn, and to who comes back from the list of recent apps
        val old = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !old) updatesWanted = intent.wantsUpdates
        questions = BluetoothQuestions(this, graph.musicAllowed, graph::onReturn)
        janus.dialogs.attach(this)
        lifecycleScope.launch {
            graph.awaitReady()
            // Asked once the first watch is paired: then it is plain what it is for
            graph.center.watch.map { it != null }.distinctUntilChanged().drop(1).filter { it }
                .collect { questions.allowNotifications() }
        }
        setContent {
            // Null only means "no watch" once the store was read
            val ready by produceState(false) {
                graph.awaitReady()
                value = true
            }
            if (!ready) return@setContent
            JanusApp(
                graph.center,
                graph.history,
                graph.settings,
                graph.firmware,
                graph.updates,
                graph.browser,
                questions,
                updatesWanted = updatesWanted,
                onUpdatesOpened = { updatesWanted = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.wantsUpdates?.let { updatesWanted = it }
    }

    private val Intent.wantsUpdates
        get() = UpdateGroup.entries.find { action == updates(this@MainActivity, it).action }

    companion object {
        /** The app, as it was left, with the page about newer versions of what is in [group] open. */
        fun updates(context: Context, group: UpdateGroup): Intent {
            // Another action for each: Android takes two pending intents that differ in nothing else for one
            val action = when (group) {
                UpdateGroup.APP -> "UPDATES"
                UpdateGroup.WATCH -> "WATCH_UPDATES"
            }
            return Intent("${context.packageName}.$action")
                .setClass(context, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
        }
    }
}
