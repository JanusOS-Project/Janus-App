// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.troymitchell.janus.model.FirmwareRun
import io.github.troymitchell.janus.model.LinkState
import io.github.troymitchell.janus.model.NewVersion
import io.github.troymitchell.janus.model.Program
import io.github.troymitchell.janus.model.RadioState
import io.github.troymitchell.janus.model.UpdateGroup
import io.github.troymitchell.janus.model.WatchSnapshot
import io.github.troymitchell.janus.screens.R as Marks
import java.text.NumberFormat

internal object Notifications {
    const val STATUS = 1
    const val RING = 2
    const val NEW_APP_VERSION = 3
    const val NEW_WATCH_VERSION = 4
    const val STATUS_CHANNEL = "connection"
    const val RING_CHANNEL = "ring"
    const val NEW_VERSION_CHANNEL = "versions"
}

/** What the status notification says. Nothing about health: it shows on a locked phone. */
internal data class Status(
    val watch: String?,
    @param:StringRes val text: Int,
    val battery: Int? = null,
    val button: Button = Button.DISCONNECT,
) {
    enum class Button {
        DISCONNECT,

        /** A program is on its way to a watch. This is what it stops then, and not the connection. */
        STOP_SENDING,

        /** The user has sent the watch to a browser, and is back. */
        TAKE_BACK,
    }

    companion object {
        fun of(watch: WatchSnapshot?, radio: RadioState, run: FirmwareRun?): Status {
            if (run.underWay && radio == RadioState.READY) {
                val name = watch?.identity?.name.takeIf { run?.target?.known == true }
                return Status(name, R.string.status_lent, button = Button.STOP_SENDING)
            }
            val text = when {
                radio != RadioState.READY -> R.string.status_bluetooth_off

                else -> when (watch?.link) {
                    is LinkState.Connected -> R.string.status_connected
                    LinkState.Connecting -> R.string.status_connecting
                    LinkState.Lent -> R.string.status_lent
                    LinkState.WithBrowser -> R.string.status_with_browser
                    is LinkState.Blocked -> R.string.status_blocked
                    is LinkState.Searching, LinkState.Off, null -> R.string.status_searching
                }
            }
            val battery = watch?.battery?.percent?.takeIf { text == R.string.status_connected }
            val button = if (text == R.string.status_with_browser) Button.TAKE_BACK else Button.DISCONNECT
            return Status(watch?.identity?.name, text, battery, button)
        }
    }
}

internal fun createChannels(context: Context) {
    fun channel(id: String, importance: Int, @StringRes name: Int, @StringRes about: Int) =
        NotificationChannelCompat.Builder(id, importance)
            .setName(context.getString(name))
            .setDescription(context.getString(about))
            .setShowBadge(false)
            // The ringing makes its own sound, as an alarm. The others never make any
            .setSound(null, null)
            .setVibrationEnabled(false)
            .build()
    NotificationManagerCompat.from(context).createNotificationChannelsCompat(
        listOf(
            channel(
                Notifications.STATUS_CHANNEL,
                NotificationManagerCompat.IMPORTANCE_LOW,
                R.string.status_channel,
                R.string.status_channel_about,
            ),
            // High: it comes up over whatever is open
            channel(
                Notifications.RING_CHANNEL,
                NotificationManagerCompat.IMPORTANCE_HIGH,
                R.string.phone_ring_channel,
                R.string.phone_ring_channel_about,
            ),
            channel(
                Notifications.NEW_VERSION_CHANNEL,
                NotificationManagerCompat.IMPORTANCE_LOW,
                R.string.new_version_channel,
                R.string.new_version_channel_about,
            ),
        ),
    )
}

internal fun statusNotification(context: Context, status: Status): Notification {
    val said = context.getString(status.text)
    val locale = context.resources.configuration.locales[0]
    val text = status.battery?.let {
        context.getString(R.string.status_battery, said, NumberFormat.getPercentInstance(locale).format(it / 100.0))
    } ?: said
    val (label, action) = when (status.button) {
        Status.Button.DISCONNECT -> R.string.status_disconnect to ButtonReceiver.disconnect(context)
        Status.Button.STOP_SENDING -> R.string.status_stop to ButtonReceiver.stopSending(context)
        Status.Button.TAKE_BACK -> R.string.status_take_back to ButtonReceiver.takeBack(context)
    }
    return NotificationCompat.Builder(context, Notifications.STATUS_CHANNEL)
        .setSmallIcon(Marks.drawable.janus_mark)
        .setContentTitle(status.watch ?: context.getString(R.string.app_name))
        .setContentText(text)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setContentIntent(openApp(context))
        .addAction(0, context.getString(label), button(context, action))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .build()
}

/** To swipe it away also says that the phone is found. */
internal fun ringNotification(context: Context, watch: String?): Notification {
    val stop = button(context, ButtonReceiver.stopRinging(context))
    return NotificationCompat.Builder(context, Notifications.RING_CHANNEL)
        .setSmallIcon(Marks.drawable.janus_mark)
        .setContentTitle(context.getString(R.string.phone_ring_title))
        .setContentText(context.getString(R.string.phone_ring_text, watch ?: context.getString(R.string.app_name)))
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(openApp(context))
        .addAction(0, context.getString(R.string.phone_ring_stop), stop)
        .setDeleteIntent(stop)
        .setShowWhen(false)
        .build()
}

/** Which notification tells of newer versions of what is in a group. */
internal val UpdateGroup.notification: Int
    get() = when (this) {
        UpdateGroup.APP -> Notifications.NEW_APP_VERSION
        UpdateGroup.WATCH -> Notifications.NEW_WATCH_VERSION
    }

/** In the order of the page. */
private val Names = listOf(
    Program.APP to R.string.app_name,
    Program.JANUS_OS to Marks.string.about_firmware,
    Program.BOOT_MANAGER to Marks.string.about_helper_short,
)

/** [versions] are all of [group] that the user has not seen. It leads to the page that has more about them. */
internal fun newVersionNotification(context: Context, group: UpdateGroup, versions: Set<NewVersion>): Notification {
    val names = Names.flatMap { (program, name) ->
        versions.filter { it.program == program }.map { "${context.getString(name)} ${it.version}" }
    }
    val text = ListFormatter.getInstance(context.resources.configuration.locales[0]).format(names)
    val title = when (group) {
        UpdateGroup.APP -> context.getString(R.string.new_version_app)
        UpdateGroup.WATCH -> context.resources.getQuantityString(R.plurals.new_version_watch, names.size)
    }
    return NotificationCompat.Builder(context, Notifications.NEW_VERSION_CHANNEL)
        .setSmallIcon(Marks.drawable.janus_mark)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(
            PendingIntent.getActivity(context, 0, MainActivity.updates(context, group), PendingIntent.FLAG_IMMUTABLE),
        )
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .build()
}

/** Not at all if the user does not want notifications. Everything else works without them. */
@SuppressLint("InlinedApi") // Before Android 13 ContextCompat looks at the switch in the settings instead
internal fun post(context: Context, id: Int, notification: Notification) {
    val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    if (allowed == PackageManager.PERMISSION_GRANTED) NotificationManagerCompat.from(context).notify(id, notification)
}

private fun openApp(context: Context) = PendingIntent.getActivity(
    context,
    0,
    // As the launcher does it: the app comes back as it was left
    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setClass(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    PendingIntent.FLAG_IMMUTABLE,
)

private fun button(context: Context, action: String) = PendingIntent.getBroadcast(
    context,
    0,
    Intent(action).setClass(context, ButtonReceiver::class.java),
    PendingIntent.FLAG_IMMUTABLE,
)
