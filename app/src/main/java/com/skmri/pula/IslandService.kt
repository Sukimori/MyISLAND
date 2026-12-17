package com.skmri.pula

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sin

/**
 * Overlay Dynamic Island untuk punch hole kiri:
 *  1) pill hitam di punch hole — memanjang ke bawah menampilkan ikon musik/app aktif
 *  2) chatPill terpisah tepat di bawah pill — menampung banyak notifikasi (multi-notif)
 *  3) card pop-up di bawah status bar:
 *     - Efek Liquid Glass pekat (tidak tembus tulisan di belakang)
 *     - Tema warna dinamis mengikuti cover album (gaya One UI)
 *     - Progress bar dengan dots/thumb bulat & cahaya pendar (glow) saat digeser
 *     - Mode daftar notifikasi (bisa di-scroll dan di-tap per item saat chatPill diklik)
 *     - Swipe kiri/kanan untuk menutup dengan mulus
 */
class IslandService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var pill: LinearLayout
    private lateinit var pillLp: WindowManager.LayoutParams
    private lateinit var pillHoleSpace: View
    private lateinit var pillAppIcon: ImageView
    private var pillBaseW = 0
    private var pillBaseH = 0
    private var pillAnimator: ValueAnimator? = null

    private lateinit var chatPill: ImageView
    private lateinit var chatPillLp: WindowManager.LayoutParams
    private val notifList = ArrayList<IncomingNotif.NotifData>()
    private var lastChatPkg: String? = null
    private var lastChatTitle: String? = null
    private var lastChatText: String? = null

    private lateinit var card: LinearLayout
    private lateinit var cardWrapper: android.widget.FrameLayout
    private lateinit var cardLp: WindowManager.LayoutParams
    private lateinit var mainRow: LinearLayout
    private lateinit var art: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var timeBadge: TextView
    private lateinit var btnPlay: ImageView
    private lateinit var bar: ProgressView
    private lateinit var spectrum: SpectrumView
    private lateinit var controlsRow: LinearLayout
    private lateinit var notifScroll: ScrollView
    private lateinit var notifContainer: LinearLayout

    private var appMode = false
    private var listMode = false
    private var expanded = false
    private var isSeeking = false
    private var lastTitle: String? = null
    private var lastPlaying = false
    private var lastAppPkg: String? = null
    private var lastAppLabel: String? = null
    private var lastAppIcon: Drawable? = null

    private val io = Executors.newSingleThreadExecutor()
    private var artKey: String? = null

    private val ui = Handler(Looper.getMainLooper())
    private val autoCollapse = Runnable { setExpanded(false) }

    private val tick = object : Runnable {
        override fun run() {
            if (!isSeeking) updateProgress()
            ui.postDelayed(this, 500)
        }
    }

    private var controller: MediaController? = null

    private val controllerCb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val newTitle = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            render()
            if (!newTitle.isNullOrEmpty() && newTitle != lastTitle) {
                lastTitle = newTitle
                flash()
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val isPlaying = state?.state == PlaybackState.STATE_PLAYING
            render()
            if (isPlaying && !lastPlaying) {
                flash()
            }
            lastPlaying = isPlaying
        }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list.orEmpty()) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(1, buildNotification())

        val ctx: Context = try {
            if (Build.VERSION.SDK_INT >= 30) {
                val dm = getSystemService(DisplayManager::class.java)
                createDisplayContext(dm.getDisplay(Display.DEFAULT_DISPLAY))
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } else this
        } catch (_: Exception) { this }
        wm = ctx.getSystemService(WINDOW_SERVICE) as WindowManager

        val hole = findHole()
        buildPill(hole)
        buildChatPill(hole)
        buildCard(hole)
        listenMedia()
        ForegroundApp.listener = { pkg -> ui.post { onForegroundApp(pkg) } }
        IncomingNotif.listener = { data -> ui.post { onIncomingNotif(data) } }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        pillAnimator?.cancel()
        io.shutdownNow()
        ForegroundApp.listener = null
        IncomingNotif.listener = null
        controller?.unregisterCallback(controllerCb)
        try {
            (getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager)
                .removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Exception) {}
        if (::pill.isInitialized) try { wm.removeView(pill) } catch (_: Exception) {}
        if (::chatPill.isInitialized) try { wm.removeView(chatPill) } catch (_: Exception) {}
        if (::cardWrapper.isInitialized) try { wm.removeView(cardWrapper) } catch (_: Exception) {}
        super.onDestroy()
    }

    // ---------- util ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28)
    }

    private fun findHole(): Rect {
        var r: Rect? = null
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                r = wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects?.firstOrNull()
            }
        } catch (_: Exception) {}

        val raw = r?.let { Rect(it) } ?: Rect(dp(12), dp(6), dp(36), dp(30))
        val d = dp(24)
        val cx = if (raw.left <= 0) raw.left + (raw.width() / 2) else raw.centerX()
        val cy = statusBarHeight() / 2

        val base = Rect(cx - d / 2, cy - d / 2, cx + d / 2, cy + d / 2)
        val p = getSharedPreferences("island", MODE_PRIVATE)
        val dx = dp(p.getInt("dx", 0))
        val dy = dp(p.getInt("dy", 0))
        val ds = dp(p.getInt("ds", 0))
        return Rect(base.left + dx, base.top + dy, base.right + dx + ds, base.bottom + dy + ds)
    }

    private fun overlayParams(w: Int, h: Int, x: Int, y: Int, touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x; this.y = y
            if (Build.VERSION.SDK_INT >= 30)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }


    private fun appAccentColor(pkg: String): Int {
        return when {
            pkg.contains("clock") || pkg.contains("timer") -> Color.parseColor("#FF9F0A") // Oranye Timer
            pkg.contains("whatsapp") -> Color.parseColor("#25D366")
            pkg.contains("telegram") -> Color.parseColor("#2AABEE")
            pkg.contains("discord") -> Color.parseColor("#5865F2")
            pkg.contains("instagram") -> Color.parseColor("#E1306C")
            pkg.contains("tiktok") || pkg.contains("musically") -> Color.parseColor("#FF0050")
            pkg.contains("facebook") -> Color.parseColor("#1877F2")
            pkg.contains("twitter") || pkg == "com.twitter.android" -> Color.parseColor("#1DA1F2")
            pkg.contains("youtube") -> Color.parseColor("#FF0000")
            pkg.contains("spotify") -> Color.parseColor("#1DB954")
            pkg.contains("shopee") -> Color.parseColor("#EE4D2D")
            pkg.contains("gopay") || pkg.contains("gojek") -> Color.parseColor("#00AED6")
            pkg.contains("canva") -> Color.parseColor("#00C4CC")
            pkg.contains("dropbox") -> Color.parseColor("#0061FF")
            pkg.contains("game") -> Color.parseColor("#A855F7")
            else -> Color.parseColor("#FFFFFF")
        }
    }

    private fun appFriendlyName(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }


    private fun applyNotifGlassTheme(accent: Int) {
        val radius = dp(34).toFloat()
        val bgStart = Color.argb(
            250,
            (Color.red(accent) * 0.22f + 16).toInt().coerceAtMost(255),
            (Color.green(accent) * 0.22f + 16).toInt().coerceAtMost(255),
            (Color.blue(accent) * 0.22f + 20).toInt().coerceAtMost(255)
        )
        val bgEnd = Color.argb(255, 8, 8, 12)

        val baseGlass = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(bgStart, bgEnd)
        ).apply {
            cornerRadius = radius
            setStroke(dp(1), Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.argb(48, 255, 255, 255), Color.TRANSPARENT, Color.TRANSPARENT)
        ).apply { cornerRadius = radius }

        card.background = LayerDrawable(arrayOf(baseGlass, sheen))
    }

    // ---------- efek Liquid Glass pekat + warna dinamis per lagu ----------

    private fun applyLiquidGlassTheme(bmp: Bitmap?) {
        val radius = dp(34).toFloat()

        if (bmp == null || appMode || listMode) {
            val baseGlass = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(250, 22, 22, 26), Color.argb(255, 8, 8, 10))
            ).apply {
                cornerRadius = radius
                setStroke(dp(1), Color.argb(65, 255, 255, 255))
            }
            val sheen = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(40, 255, 255, 255), Color.TRANSPARENT, Color.TRANSPARENT)
            ).apply { cornerRadius = radius }

            card.background = LayerDrawable(arrayOf(baseGlass, sheen))
            if (::bar.isInitialized) bar.accentColor = Color.WHITE
            if (::spectrum.isInitialized) spectrum.accentColor = Color.WHITE
            return
        }

        val small = try { Bitmap.createScaledBitmap(bmp, 1, 1, true) } catch (_: Exception) { null }
        val dominant = small?.getPixel(0, 0) ?: Color.DKGRAY
        small?.recycle()

        val hsv = FloatArray(3)
        Color.colorToHSV(dominant, hsv)

        val bgStart = Color.HSVToColor(250, floatArrayOf(hsv[0], (hsv[1] * 0.70f).coerceIn(0.18f, 0.75f), 0.30f))
        val bgEnd = Color.HSVToColor(255, floatArrayOf(hsv[0], (hsv[1] * 0.45f).coerceIn(0.10f, 0.55f), 0.08f))
        val accent = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.80f).coerceIn(0.30f, 0.90f), 1.0f))

        val baseGlass = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(bgStart, bgEnd)
        ).apply {
            cornerRadius = radius
            setStroke(dp(1), Color.argb(100, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }

        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(55, 255, 255, 255),
                Color.argb(18, Color.red(accent), Color.green(accent), Color.blue(accent)),
                Color.TRANSPARENT
            )
        ).apply { cornerRadius = radius }

        card.background = LayerDrawable(arrayOf(baseGlass, sheen))

        if (::bar.isInitialized) {
            bar.accentColor = accent
        }
        if (::spectrum.isInitialized) {
            spectrum.accentColor = accent
        }
    }

    // ---------- pill hitam memanjang di punch hole ----------

    private fun buildPill(hole: Rect) {
        val m = dp(5)
        pillBaseW = hole.width() + 2 * m
        pillBaseH = hole.height() + 2 * m

        val posX = hole.centerX() - (pillBaseW / 2)
        val posY = hole.centerY() - (pillBaseH / 2)

        pillHoleSpace = View(this)

        pillAppIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            alpha = 0f
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }

        pill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(100).toFloat()
            }
            addView(pillHoleSpace, LinearLayout.LayoutParams(pillBaseW, pillBaseH))
            addView(pillAppIcon, LinearLayout.LayoutParams(pillBaseW, pillBaseW))
            setOnClickListener { onPillTap() }
            setOnLongClickListener { openPlayer(); true }
        }

        pillLp = overlayParams(pillBaseW, pillBaseH, posX, posY, true)
        wm.addView(pill, pillLp)
    }

    private fun buildChatPill(hole: Rect) {
        val size = pillBaseH
        val posX = pillLp.x + (pillBaseW - size) / 2
        val posY = pillLp.y + pillLp.height + dp(6)

        chatPill = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(100).toFloat()
            }
            visibility = View.GONE
            alpha = 0f
            scaleX = 0.3f
            scaleY = 0.3f
            setOnClickListener {
                if (notifList.isNotEmpty()) {
                    showNotifList()
                }
            }
        }

        chatPillLp = overlayParams(size, size, posX, posY, true)
        wm.addView(chatPill, chatPillLp)
    }

    /** Animasi smooth untuk memanjangkan/memendekkan pill hitam ke bawah. */
    private fun animatePillHeight(showIcon: Boolean) {
        val targetH = if (showIcon) pillBaseH + pillBaseW else pillBaseH
        val startH = pillLp.height
        if (startH == targetH) return

        pillAnimator?.cancel()
        if (showIcon) {
            pillAppIcon.visibility = View.VISIBLE
            pillAppIcon.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(260)
                .setInterpolator(OvershootInterpolator(0.8f))
                .start()
        } else {
            pillAppIcon.animate().alpha(0f).scaleX(0.5f).scaleY(0.5f)
                .setDuration(180)
                .withEndAction { pillAppIcon.visibility = View.GONE }
                .start()
        }

        pillAnimator = ValueAnimator.ofInt(startH, targetH).apply {
            duration = 320
            interpolator = if (showIcon) OvershootInterpolator(0.7f) else AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val newH = anim.animatedValue as Int
                pillLp.height = newH
                try { wm.updateViewLayout(pill, pillLp) } catch (_: Exception) {}
                if (::chatPillLp.isInitialized) {
                    chatPillLp.x = pillLp.x + (pillLp.width - chatPillLp.width) / 2
                    chatPillLp.y = pillLp.y + newH + dp(6)
                    try { wm.updateViewLayout(chatPill, chatPillLp) } catch (_: Exception) {}
                }
            }
            start()
        }
    }

    // ---------- kartu pop-up liquid glass di bawah status bar ----------

    private fun buildCard(hole: Rect) {
        val screenW = resources.displayMetrics.widthPixels
        val cardW = minOf(dp(288), screenW - dp(28))
        val cardH = dp(138)
        val cardX = (screenW - cardW) / 2
        val cardY = statusBarHeight() + dp(6)

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), 0)
            clipToOutline = true
            clipChildren = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(34).toFloat())
                }
            }
            visibility = View.INVISIBLE
            alpha = 0f
            setOnClickListener {
                if (appMode && !listMode && lastAppPkg != null) {
                    packageManager.getLaunchIntentForPackage(lastAppPkg!!)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                    setExpanded(false)
                }
            }
            setOnLongClickListener { openPlayer(); true }
        }
        applyLiquidGlassTheme(null)

        // Swipe kiri atau kanan untuk menutup kartu dengan mulus
        var startX = 0f
        card.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    v.translationX = dx * 0.85f
                    v.alpha = (1f - (abs(dx) / (v.width * 0.9f))).coerceIn(0.25f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = e.rawX - startX
                    if (abs(dx) > dp(75)) {
                        val targetX = if (dx < 0) -v.width.toFloat() else v.width.toFloat()
                        v.animate().translationX(targetX).alpha(0f)
                            .setDuration(200)
                            .setInterpolator(DecelerateInterpolator())
                            .withEndAction {
                                v.translationX = 0f
                                setExpanded(false)
                            }.start()
                    } else if (abs(dx) < dp(10)) {
                        v.translationX = 0f
                        v.alpha = 1f
                        v.performClick()
                    } else {
                        v.animate().translationX(0f).alpha(1f)
                            .setDuration(220)
                            .setInterpolator(OvershootInterpolator(0.9f))
                            .start()
                    }
                    true
                }
                else -> false
            }
        }

        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            text = "Tidak ada musik"
        }
        artist = TextView(this).apply {
            setTextColor(0xFFD0D0D8.toInt())
            textSize = 12f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title)
            addView(artist)
        }
        timeBadge = TextView(this).apply {
            setTextColor(Color.parseColor("#FF9F0A"))
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setSingleLine(true)
            setPadding(dp(8), 0, dp(2), 0)
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(art, LinearLayout.LayoutParams(dp(46), dp(46)))
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(12) })
            addView(timeBadge, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        mainRow = top

        fun ctrl(res: Int, action: () -> Unit) = ImageView(this).apply {
            setImageResource(res)
            setColorFilter(Color.WHITE)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { action() }
        }
        btnPlay = ctrl(android.R.drawable.ic_media_pause) { togglePlay() }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(ctrl(android.R.drawable.ic_media_previous) { controller?.transportControls?.skipToPrevious() },
                LinearLayout.LayoutParams(dp(48), dp(44)))
            addView(btnPlay, LinearLayout.LayoutParams(dp(56), dp(44)).apply { marginStart = dp(16); marginEnd = dp(16) })
            addView(ctrl(android.R.drawable.ic_media_next) { controller?.transportControls?.skipToNext() },
                LinearLayout.LayoutParams(dp(48), dp(44)))
        }

        // Progress bar dengan dots/thumb bulat + cahaya pendar (glow) saat digeser
        bar = ProgressView(this)
        bar.setOnTouchListener { v, e ->
            val dur = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    isSeeking = true
                    bar.isDragging = true
                    ui.removeCallbacks(autoCollapse)
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    if (dur > 0) {
                        bar.fraction = (e.x / v.width).coerceIn(0f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dur > 0) {
                        bar.fraction = (e.x / v.width).coerceIn(0f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dur > 0) {
                        val f = (e.x / v.width).coerceIn(0f, 1f)
                        controller?.transportControls?.seekTo((f * dur).toLong())
                        bar.fraction = f
                    }
                    isSeeking = false
                    bar.isDragging = false
                    ui.postDelayed(autoCollapse, 4500)
                    true
                }
                else -> false
            }
        }

        // Container daftar multi-notifikasi (muncul saat chatPill diklik)
        notifContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        notifScroll = ScrollView(this).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = false
            addView(notifContainer, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        spectrum = SpectrumView(this)
        card.addView(top, LinearLayout.LayoutParams(-1, dp(46)))
        card.addView(bar, LinearLayout.LayoutParams(-1, dp(22)).apply { topMargin = dp(2) })
        controlsRow = controls
        card.addView(controls, LinearLayout.LayoutParams(-1, dp(36)))
        card.addView(spectrum, LinearLayout.LayoutParams(-1, dp(16)))
        card.addView(notifScroll, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        val pad = dp(28)
        cardWrapper = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad, pad, pad)
            clipChildren = false
            clipToPadding = false
            addView(card, android.widget.FrameLayout.LayoutParams(cardW, cardH))
        }

        cardLp = overlayParams(cardW + pad * 2, cardH + pad * 2, cardX - pad, cardY - pad, false)
        wm.addView(cardWrapper, cardLp)

        card.pivotX = cardW / 2f
        card.pivotY = 0f
    }

    // ---------- daftar semua notifikasi ----------

    private fun showNotifList() {
        listMode = true
        appMode = true
        mainRow.visibility = View.GONE
        bar.visibility = View.GONE
        spectrum.visibility = View.GONE
        controlsRow.visibility = View.GONE
        notifScroll.visibility = View.VISIBLE
        card.setPadding(dp(14), dp(12), dp(14), dp(10))
        applyLiquidGlassTheme(null)

        notifContainer.removeAllViews()

        // Header kecil dengan jumlah & tombol hapus semua
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val headerTitle = TextView(this).apply {
            text = "Notifikasi (${notifList.size})"
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = TextView(this).apply {
            text = "Hapus semua"
            setTextColor(0xFFAAAAAA.toInt())
            textSize = 12f
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener {
                notifList.clear()
                lastChatPkg = null
                chatPill.visibility = View.GONE
                setExpanded(false)
            }
        }
        header.addView(headerTitle)
        header.addView(clearBtn)
        notifContainer.addView(header)

        // Baris tiap notifikasi (maks 4 item terlihat langsung, selebihnya bisa di-scroll)
        for (item in notifList) {
            val rowIcon = try {
                packageManager.getApplicationIcon(item.pkg)
            } catch (_: Exception) { null }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.argb(30, 255, 255, 255))
                    cornerRadius = dp(14).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    packageManager.getLaunchIntentForPackage(item.pkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                    setExpanded(false)
                }
            }

            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                if (rowIcon != null) setImageDrawable(rowIcon)
                else setImageResource(android.R.drawable.sym_def_app_icon)
            }
            val tvBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                }
            }
            val tView = TextView(this).apply {
                text = item.title.ifEmpty { item.pkg }
                setTextColor(Color.WHITE)
                textSize = 13f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            val appName = appFriendlyName(item.pkg)
            val mView = TextView(this).apply {
                text = "$appName • ${item.text.ifEmpty { "Ketuk untuk membuka" }}"
                setTextColor(0xFFD0D0D8.toInt())
                textSize = 11.5f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            tvBox.addView(tView)
            tvBox.addView(mView)

            row.addView(iv, LinearLayout.LayoutParams(dp(34), dp(34)))
            row.addView(tvBox)
            notifContainer.addView(row)
        }

        // Sesuaikan tinggi kartu secara otomatis (maks 260dp agar rapi)
        val desiredH = (dp(52) + notifList.size * dp(58)).coerceIn(dp(110), dp(260))
        val pad = dp(28)
        card.layoutParams = (card.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            height = desiredH
        }
        cardLp.height = desiredH + pad * 2
        try { wm.updateViewLayout(cardWrapper, cardLp) } catch (_: Exception) {}
        card.requestLayout()

        setExpanded(true)
        ui.removeCallbacks(autoCollapse)
        ui.postDelayed(autoCollapse, 7000)
    }

    // ---------- animasi kartu ----------

    private fun setExpanded(e: Boolean) {
        ui.removeCallbacks(autoCollapse)
        if (e == expanded) return
        expanded = e

        // Pilih dots tujuan: chatPill kalau mode daftar notifikasi, selain itu pill kamera
        val useChatPill = listMode && chatPill.visibility == View.VISIBLE
        val targetView = if (useChatPill) chatPill else pill
        val targetLp = if (useChatPill) chatPillLp else pillLp

        if (e) {
            cardLp.flags = cardLp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try { wm.updateViewLayout(cardWrapper, cardLp) } catch (_: Exception) {}
            IslandAnimation.expandFromPill(card, cardLp, targetView, targetLp)
            ui.postDelayed(autoCollapse, 4500)
            if (!appMode) {
                ui.removeCallbacks(tick)
                ui.post(tick)
            }
        } else {
            ui.removeCallbacks(tick)
            IslandAnimation.collapseToPill(card, cardLp, targetView, targetLp) {
                if (appMode || listMode) {
                    listMode = false
                    setAppMode(false)
                    render()
                }
                cardLp.flags = cardLp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                try { wm.updateViewLayout(cardWrapper, cardLp) } catch (_: Exception) {}
            }
        }
    }

    private fun flash() {
        if (appMode || listMode) {
            listMode = false
            setAppMode(false)
            render()
        }
        setExpanded(true)
        ui.removeCallbacks(autoCollapse)
        ui.postDelayed(autoCollapse, 4000)
    }

    // ---------- media ----------

    private fun listenMedia() {
        val sm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
        val cn = ComponentName(this, MediaListener::class.java)
        try {
            sm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            pick(sm.getActiveSessions(cn))
        } catch (e: SecurityException) {
            title.text = "Beri izin Notification access"
        }
    }

    private fun pick(list: List<MediaController>) {
        controller?.unregisterCallback(controllerCb)
        controller = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull()
        controller?.registerCallback(controllerCb)
        render()
    }

    private fun render() {
        if (appMode || listMode) return
        val c = controller ?: return
        val md = c.metadata
        if (::timeBadge.isInitialized) timeBadge.visibility = View.GONE
        title.text = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "-"
        artist.text = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (bmp != null) {
            art.setImageBitmap(bmp)
            applyLiquidGlassTheme(bmp)
            artKey = null
        } else {
            val uri = md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            if (uri.isNullOrEmpty()) {
                artKey = null
                art.setImageResource(android.R.drawable.ic_media_play)
                applyLiquidGlassTheme(null)
            } else if (uri != artKey) {
                artKey = uri
                art.setImageResource(android.R.drawable.ic_media_play)
                loadArt(uri)
            }
        }
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        btnPlay.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        if (::spectrum.isInitialized) spectrum.isPlaying = playing

        if (playing) {
            try {
                val mIcon = packageManager.getApplicationIcon(c.packageName)
                pillAppIcon.setImageDrawable(mIcon)
                animatePillHeight(true)
            } catch (_: Exception) {}
        }

        if (!isSeeking) updateProgress()
    }

    private fun togglePlay() {
        val c = controller ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
        else c.transportControls.play()
    }

    private fun openPlayer() {
        val pkg = controller?.packageName ?: return
        packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(it)
        }
    }

    // ---------- app aktif & interaksi tap ----------

    private fun onPillTap() {
        if (expanded) {
            setExpanded(false)
            return
        }
        val isMusicPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        if (isMusicPlaying) {
            listMode = false
            setAppMode(false)
            render()
            setExpanded(true)
        } else if (lastAppPkg != null && lastAppIcon != null) {
            listMode = false
            setAppMode(true)
            timeBadge.visibility = View.GONE
            title.text = lastAppLabel ?: lastAppPkg
            artist.text = "Aplikasi aktif • Ketuk untuk buka"
            art.setImageDrawable(lastAppIcon)
            setExpanded(true)
        } else {
            listMode = false
            setAppMode(false)
            render()
            setExpanded(true)
        }
    }

    private fun setAppMode(on: Boolean) {
        appMode = on
        if (!listMode) {
            card.setPadding(dp(14), dp(12), dp(14), if (on) dp(10) else 0)
            notifScroll.visibility = View.GONE
            mainRow.visibility = View.VISIBLE
            bar.visibility = if (on) View.GONE else View.VISIBLE
            spectrum.visibility = if (on) View.GONE else View.VISIBLE
            controlsRow.visibility = if (on) View.GONE else View.VISIBLE
            val newH = if (on) dp(78) else dp(138)
            val pad = dp(28)
            card.layoutParams = (card.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                height = newH
            }
            cardLp.height = newH + pad * 2
        }
        if (on) applyLiquidGlassTheme(null)
        try { wm.updateViewLayout(cardWrapper, cardLp) } catch (_: Exception) {}
        card.requestLayout()
        if (on) artKey = null
    }

    private fun onForegroundApp(pkg: String) {
        if (!getSharedPreferences("island", MODE_PRIVATE).getBoolean("app_info", true)) return
        val info = try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            Pair(packageManager.getApplicationLabel(ai).toString(), packageManager.getApplicationIcon(ai))
        } catch (_: Exception) { return }

        lastAppPkg = pkg
        lastAppLabel = info.first
        lastAppIcon = info.second

        val isMusicPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        if (!isMusicPlaying) {
            pillAppIcon.setImageDrawable(lastAppIcon)
            animatePillHeight(true)
        }

        if (expanded && (!appMode || listMode)) return
        if (expanded && appMode) {
            title.text = lastAppLabel
            art.setImageDrawable(lastAppIcon)
        }
    }

    private fun onIncomingNotif(data: IncomingNotif.NotifData) {
        // Abaikan notifikasi dari pemutar musik yang sedang aktif biar tidak double
        if (data.pkg == controller?.packageName) return

        val icon = try {
            packageManager.getApplicationIcon(data.pkg)
        } catch (_: Exception) { return }

        notifList.removeAll { it.pkg == data.pkg && it.title == data.title }
        notifList.add(0, data)
        if (notifList.size > 10) notifList.removeAt(notifList.lastIndex)

        lastChatPkg = data.pkg
        lastChatTitle = data.title.ifEmpty { "Notifikasi Baru" }
        lastChatText = data.text.ifEmpty { "Ketuk untuk membuka" }

        chatPillLp.x = pillLp.x + (pillLp.width - chatPillLp.width) / 2
        chatPillLp.y = pillLp.y + pillLp.height + dp(6)
        try { wm.updateViewLayout(chatPill, chatPillLp) } catch (_: Exception) {}
        chatPill.setImageDrawable(icon)
        chatPill.visibility = View.VISIBLE
        chatPill.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(280)
            .setInterpolator(OvershootInterpolator(0.8f))
            .start()

        if (expanded && (!appMode || listMode)) return
        listMode = false
        lastAppPkg = data.pkg
        setAppMode(true)
        applyNotifGlassTheme(appAccentColor(data.pkg))
        val label = appFriendlyName(data.pkg)
        val isClockApp = data.pkg.contains("clock") || data.pkg.contains("timer") ||
            lastChatTitle.orEmpty().contains("Timer", true) ||
            lastChatTitle.orEmpty().contains("Stopwatch", true)

        if (isClockApp && lastChatText.orEmpty().contains(":")) {
            title.text = lastChatTitle ?: label
            artist.text = label
            timeBadge.text = lastChatText
            timeBadge.visibility = View.VISIBLE
        } else {
            timeBadge.visibility = View.GONE
            title.text = if (notifList.size > 1) "(+${notifList.size - 1}) $lastChatTitle" else lastChatTitle
            artist.text = "$label • $lastChatText"
        }
        art.setImageDrawable(icon)
        setExpanded(true)

        ui.removeCallbacks(autoCollapse)
        ui.postDelayed(autoCollapse, 3500)
    }

    // ---------- cover dari link ----------

    private fun loadArt(uri: String) {
        io.execute {
            val bmp: Bitmap? = try {
                val bytes = if (uri.startsWith("http://") || uri.startsWith("https://")) {
                    val conn = URL(uri).openConnection() as HttpURLConnection
                    conn.connectTimeout = 5000; conn.readTimeout = 5000
                    conn.inputStream.use { it.readBytes() }
                } else {
                    contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
                }
                bytes?.let { decodeSmall(it) }
            } catch (_: Exception) { null }
            if (bmp != null) ui.post {
                if (uri == artKey && !appMode && !listMode) {
                    art.setImageBitmap(bmp)
                    applyLiquidGlassTheme(bmp)
                }
            }
        }
    }

    private fun decodeSmall(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 512) sample *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    // ---------- progress lagu ----------

    private fun updateProgress() {
        val c = controller
        val st = c?.playbackState
        val dur = c?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (st == null || dur <= 0) { bar.fraction = 0f; return }
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            val dt = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
            pos += (dt * st.playbackSpeed).toLong()
        }
        bar.fraction = pos.toFloat() / dur
    }

    // ---------- notifikasi foreground ----------

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("island", "Pula", NotificationManager.IMPORTANCE_MIN)
        )
        return Notification.Builder(this, "island")
            .setContentTitle("Pula aktif")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
    }
}

class ProgressView(ctx: Context) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    var accentColor = Color.WHITE
        set(v) {
            field = v
            fg.color = v
            dot.color = v
            invalidate()
        }

    var isDragging = false
        set(v) { field = v; invalidate() }

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3DFFFFFF }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val pad = 10f * d
        val trackW = (width - 2 * pad).coerceAtLeast(1f)
        val t = 4.5f * d
        val cy = height / 2f
        val top = cy - t / 2f
        val r = t / 2f

        c.drawRoundRect(pad, top, pad + trackW, top + t, r, r, bg)

        val activeX = pad + trackW * fraction
        if (fraction > 0f) {
            c.drawRoundRect(pad, top, activeX, top + t, r, r, fg)
        }

        val glowR = if (isDragging) 14f * d else 9.5f * d
        val glowAlpha = if (isDragging) 160 else 80
        glow.shader = RadialGradient(
            activeX, cy, glowR,
            intArrayOf(
                Color.argb(glowAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        c.drawCircle(activeX, cy, glowR, glow)

        val dotR = if (isDragging) 7.2f * d else 5.2f * d
        c.drawCircle(activeX, cy, dotR, dot)
    }
}


class SpectrumView(ctx: Context) : View(ctx) {
    var accentColor = Color.WHITE
        set(v) {
            field = v
            paint.color = v
            invalidate()
        }

    var isPlaying = false
        set(v) {
            if (field == v) return
            field = v
            if (v) animator.start() else animator.cancel()
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val barCount = 16
    private var phase = 0f

    private val animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
        duration = 1400
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val pad = 28f * d
        val usableW = (width - 2 * pad).coerceAtLeast(1f)
        val gap = usableW / barCount
        val barW = (gap * 0.42f).coerceAtLeast(2.2f * d)
        val maxH = height * 1.35f
        val minH = 5f * d
        val bottom = height.toFloat() + (3f * d) // Terlihat setengah dan rapi di dalam batas kartu

        for (i in 0 until barCount) {
            val wave = if (isPlaying) {
                val a = sin(phase + i * 0.7f).toFloat()
                val b = sin(phase * 1.6f + i * 1.1f).toFloat()
                ((a * 0.55f + b * 0.45f) + 1f) / 2f
            } else {
                0.18f
            }
            val h = minH + (maxH - minH) * wave
            val x = pad + i * gap + (gap - barW) / 2f
            paint.alpha = if (isPlaying) (140 + (wave * 105).toInt()).coerceIn(0, 255) else 70
            c.drawRoundRect(x, bottom - h, x + barW, bottom, barW / 2f, barW / 2f, paint)
        }
    }
}
