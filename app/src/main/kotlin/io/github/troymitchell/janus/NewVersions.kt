// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Tells of newer versions, those of the app in one notification and those of the watch in another, and of each only
 * once. What is on its page needs none.
 */
internal class NewVersions(private val context: Context) {
    private val notifications = NotificationManagerCompat.from(context)

    /** While the app is [visible], the sign in it leads there. */
    fun attend(graph: Graph, visible: Flow<Boolean>, scope: CoroutineScope) {
        val updates = graph.updates
        scope.launch {
            // Before that nothing seems to be new, and what the process before this one has shown would go away
            graph.awaitReady()
            launch {
                updates.unseen.collect { unseen ->
                    (UpdateGroup.entries - unseen.groups()).forEach { notifications.cancel(it.notification) }
                }
            }
            updates.untold.combine(visible) { untold, visible -> untold.takeUnless { visible }.orEmpty() }.collect {
                // As long as it may not, they stay untold: the user may allow it later
                if (it.isNotEmpty() && maySay()) say(updates, it.groups())
            }
        }
    }

    /** One that is not seen yet stays in it, beside the new one. A group with nothing new is left alone. */
    private suspend fun say(updates: Updates, groups: Set<UpdateGroup>) {
        val all = updates.unseen.first().filter { it.program.group in groups }.toSet()
        // First, as this process may end at any time: better not at all than twice. And all of them at once, or one
        // would seem to be new while the other is told
        updates.told(all)
        for ((group, versions) in all.groupBy { it.program.group }) {
            post(context, group.notification, newVersionNotification(context, group, versions.toSet()))
        }
    }

    private fun Set<NewVersion>.groups() = map { it.program.group }.toSet()

    private fun maySay() = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannelCompat(Notifications.NEW_VERSION_CHANNEL)?.importance !=
        NotificationManagerCompat.IMPORTANCE_NONE
}
