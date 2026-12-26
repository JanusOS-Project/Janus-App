// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.media

import android.service.notification.NotificationListenerService

/**
 * Holds the user's access, and does nothing with it. Android shows the media sessions of other apps only
 * to one whose user lets it read notifications, and has no smaller permission.
 *
 * This reads, keeps and passes on none. It leaves as soon as Android has connected it, so that no
 * notification ever comes here, and the manifest says that it wants no kind of them. The access counts
 * all the same. Nothing may ever be added here that looks at one.
 */
class MediaAccessService : NotificationListenerService() {
    override fun onListenerConnected() = requestUnbind()
}
