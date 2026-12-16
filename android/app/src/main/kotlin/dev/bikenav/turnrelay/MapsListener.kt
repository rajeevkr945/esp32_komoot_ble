package dev.bikenav.turnrelay

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Receives every notification once the user grants "Notification access", and passes the
 * Google Maps navigation one to Relay. Callbacks run on the main thread.
 */
class MapsListener : NotificationListenerService() {

    override fun onListenerConnected() {
        Relay.init(this)
        Relay.listenerConnected = true
        Relay.log("Notification access active")
        activeNotifications?.firstOrNull(::isMapsNavigation)?.let(::handle)
    }

    override fun onListenerDisconnected() {
        Relay.listenerConnected = false
        Relay.log("Notification listener disconnected, asking to rebind")
        requestRebind(ComponentName(this, MapsListener::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (isMapsNavigation(sbn)) handle(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (isMapsNavigation(sbn)) Relay.onMapsRemoved()
    }

    private fun isMapsNavigation(sbn: StatusBarNotification): Boolean =
        sbn.packageName == MAPS_PACKAGE &&
            (sbn.notification.category == Notification.CATEGORY_NAVIGATION || (sbn.id == 1 && sbn.isOngoing))

    private fun handle(sbn: StatusBarNotification) {
        Relay.init(this)
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        // The turn arrow is the large icon (113 px on Maps 26.49). Without one ("Starting
        // navigation", "Rerouting...") the small icon is a generic chevron, not a maneuver.
        val arrow = n.getLargeIcon()?.let(::toBitmap)
        Relay.onMaps(title, text, subText, arrow)
    }

    private fun toBitmap(icon: Icon): Bitmap? = runCatching {
        val d = icon.loadDrawable(this) ?: return null
        if (d is BitmapDrawable && d.bitmap != null) {
            val b = d.bitmap
            if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        } else {
            val w = d.intrinsicWidth.takeIf { it > 0 } ?: 96
            val h = d.intrinsicHeight.takeIf { it > 0 } ?: 96
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                d.setBounds(0, 0, w, h)
                d.draw(Canvas(bmp))
            }
        }
    }.getOrNull()

    companion object {
        const val MAPS_PACKAGE = "com.google.android.apps.maps"
    }
}
