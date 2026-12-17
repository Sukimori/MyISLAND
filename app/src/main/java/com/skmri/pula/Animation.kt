package com.skmri.pula

import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Pengatur animasi keluar-masuk kartu Dynamic Island yang mulus
 * ke arah dots yang sesuai (pill kamera untuk musik/app, atau chatPill untuk notifikasi).
 */
object IslandAnimation {

    // --- Pengaturan yang gampang kamu utak-atik ---
    var expandDuration = 280L
    var collapseDuration = 200L
    var expandOvershoot = 0.5f
    var pulsePeakScale = 1.15f
    var pulseUpDuration = 100L
    var pulseDownDuration = 220L
    var pulseOvershoot = 1.3f

    /** Hitung jarak offset halus dari pusat dots target ke pusat kartu. */
    private fun offsetFromTarget(
        card: View,
        cardLp: WindowManager.LayoutParams,
        targetLp: WindowManager.LayoutParams
    ): Pair<Float, Float> {
        val targetCx = targetLp.x + targetLp.width / 2f
        val targetCy = targetLp.y + targetLp.height / 2f
        val cardCx = cardLp.x + card.width / 2f
        val cardCy = cardLp.y + card.height / 2f
        // Gunakan 18% jaraknya saja biar geser halus & tidak terlihat kotak-kotak
        val dx = (targetCx - cardCx) * 0.18f
        val dy = (targetCy - cardCy) * 0.18f
        return dx to dy
    }

    /** Animasi kartu MUNCUL dari arah dots target (pill atau chatPill). */
    fun expandFromPill(
        card: View,
        cardLp: WindowManager.LayoutParams,
        targetView: View,
        targetLp: WindowManager.LayoutParams
    ) {
        val (dx, dy) = offsetFromTarget(card, cardLp, targetLp)
        card.animate().cancel()
        card.pivotX = card.width / 2f
        card.pivotY = 0f
        card.visibility = View.VISIBLE
        card.translationX = dx
        card.translationY = dy
        card.scaleX = 0.80f
        card.scaleY = 0.80f
        card.alpha = 0f

        card.animate()
            .translationX(0f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(expandDuration)
            .setInterpolator(OvershootInterpolator(expandOvershoot))
            .start()

        pulsePill(targetView, peak = 1.10f)
    }

    /** Animasi kartu MENUTUP kembali ke arah dots target + dots mengelembung. */
    fun collapseToPill(
        card: View,
        cardLp: WindowManager.LayoutParams,
        targetView: View,
        targetLp: WindowManager.LayoutParams,
        onDone: () -> Unit
    ) {
        val (dx, dy) = offsetFromTarget(card, cardLp, targetLp)
        card.animate().cancel()
        card.pivotX = card.width / 2f
        card.pivotY = 0f

        card.animate()
            .translationX(dx)
            .translationY(dy)
            .scaleX(0.78f)
            .scaleY(0.78f)
            .alpha(0f)
            .setDuration(collapseDuration)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction {
                card.visibility = View.INVISIBLE
                card.translationX = 0f
                card.translationY = 0f
                card.scaleX = 1f
                card.scaleY = 1f
                pulsePill(targetView, peak = pulsePeakScale)
                onDone()
            }
            .start()
    }

    /** Efek membal (press) ke dalam lalu kembali normal agar tidak terpotong batas window. */
    fun pulsePill(targetView: View, peak: Float = 0.88f) {
        targetView.animate().cancel()
        targetView.pivotX = targetView.width / 2f
        targetView.pivotY = targetView.height / 2f
        targetView.animate()
            .scaleX(0.88f)
            .scaleY(0.92f)
            .setDuration(pulseUpDuration)
            .withEndAction {
                targetView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(pulseDownDuration)
                    .setInterpolator(OvershootInterpolator(pulseOvershoot))
                    .start()
            }
            .start()
    }
}