// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import io.github.troymitchell.janus.model.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Tells of newer versions in one notification, and of each only once. What is on the page needs none. */
internal class NewVersions(private val context: Context) {
    private val notifications = NotificationManagerCompat.from(context)

    /** While the app is [visible], the sign in it leads there. */
    fun attend(graph: Graph, visible: Flow<Boolean>, scope: CoroutineScope) {
        val updates = graph.updates
        scope.launch {
            // Before that nothing seems to be new, and what the process before this one has shown would go away
            graph.awaitReady()
            launch {
                updates.unseen.collect { if (it.isEmpty()) notifications.cancel(Notifications.NEW_VERSION) }
            }
            updates.untold.combine(visible) { untold, visible -> untold.takeUnless { visible }.orEmpty() }.collect {
                // As long as it may not, they stay untold: the user may allow it later
                if (it.isNotEmpty() && maySay()) say(updates)
            }
        }
    }

    /** One that is not seen yet stays in it, beside the new one. */
    private suspend fun say(updates: Updates) {
        val all = updates.unseen.first()
        // First, as this process may end at any time: better not at all than twice
        updates.told(all)
        post(context, Notifications.NEW_VERSION, newVersionNotification(context, all))
    }

    private fun maySay() = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannelCompat(Notifications.NEW_VERSION_CHANNEL)?.importance !=
        NotificationManagerCompat.IMPORTANCE_NONE
}
