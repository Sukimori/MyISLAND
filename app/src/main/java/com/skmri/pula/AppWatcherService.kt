package com.skmri.pula

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager

/** Jembatan sederhana antara AppWatcherService dan IslandService. */
object ForegroundApp {
    @Volatile var listener: ((String) -> Unit)? = null
}

/**
 * Hanya mendengar event "jendela berganti" untuk tahu package app yang sedang di depan.
 * canRetrieveWindowContent=false, jadi isi layar TIDAK bisa dibaca.
 */
class AppWatcherService : AccessibilityService() {

    private var last: String? = null
    private val homePkgs = HashSet<String>()
    private val skipPkgs = HashSet<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        skipPkgs += setOf(packageName, "android", "com.android.systemui")

        // launcher: dipakai untuk mereset "app terakhir" supaya buka app yang sama lagi tetap terdeteksi
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.queryIntentActivities(home, 0).forEach { homePkgs += it.activityInfo.packageName }

        // keyboard: jangan dianggap sebagai app yang dibuka
        try {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .enabledInputMethodList.forEach { skipPkgs += it.packageName }
        } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg in homePkgs) { last = null; return }
        if (pkg in skipPkgs || pkg == last) return
        last = pkg
        ForegroundApp.listener?.invoke(pkg)
    }

    override fun onInterrupt() {}
}
