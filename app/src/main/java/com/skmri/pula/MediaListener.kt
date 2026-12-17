package com.skmri.pula

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Jembatan untuk mengirim notifikasi chat/app masuk ke IslandService. */
object IncomingNotif {
    data class NotifData(val pkg: String, val title: String, val text: String)
    @Volatile var listener: ((NotifData) -> Unit)? = null
}

class MediaListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return

        val n = sbn.notification ?: return
        val isClock = pkg.contains("clock") || pkg.contains("timer")
        if (isClock) return

        // Abaikan notifikasi ongoing (download / media player), KECUALI Timer / Clock
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0 && !isClock) return

        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?: ""

        if (title.isEmpty() && text.isEmpty()) return

        IncomingNotif.listener?.invoke(IncomingNotif.NotifData(pkg, title, text))

        // Hapus notifikasi asli dari sistem (KECUALI Timer/Stopwatch agar tidak ikut berhenti)
        if (!isClock) {
            try {
                cancelNotification(sbn.key)
            } catch (_: Exception) {}
        }
    }
}