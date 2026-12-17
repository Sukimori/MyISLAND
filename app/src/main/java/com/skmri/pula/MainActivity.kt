package com.skmri.pula

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.SeekBar
import android.widget.Toast
import android.widget.TextView

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("island", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        fun button(text: String, action: () -> Unit) {
            root.addView(Button(this).apply { this.text = text; setOnClickListener { action() } })
        }

        fun slider(label: String, key: String) {
            // progress 0..100 -> offset -50..+50 dp
            val tv = TextView(this)
            val sb = SeekBar(this).apply { max = 100; progress = prefs.getInt(key, 0) + 50 }
            tv.text = "$label: ${sb.progress - 50} dp"
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    tv.text = "$label: ${p - 50} dp"
                    prefs.edit().putInt(key, p - 50).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { restartService() }
            })
            root.addView(tv); root.addView(sb)
        }

        root.addView(TextView(this).apply { text = "1) Beri izin dulu"; textSize = 18f })
        button("Izin: Tampil di atas app lain") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("Izin: Akses notifikasi (untuk musik)") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        button("Izin: Abaikan optimasi baterai") {
            val pm = getSystemService(PowerManager::class.java)
            try {
                if (pm.isIgnoringBatteryOptimizations(packageName))
                    Toast.makeText(this, "Sudah diizinkan", Toast.LENGTH_SHORT).show()
                else
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                // cadangan: buka daftar optimasi baterai biasa
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        button("Izin: Aksesibilitas (deteksi app aktif)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(Switch(this).apply {
            text = "Tampilkan app yang sedang dibuka"
            isChecked = prefs.getBoolean("app_info", true)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("app_info", c).apply() }
        })

        root.addView(TextView(this).apply { text = "\n2) Jalankan"; textSize = 18f })
        button("Mulai") { startIsland() }
        button("Berhenti") { stopService(Intent(this, IslandService::class.java)) }

        root.addView(TextView(this).apply { text = "\n3) Kalibrasi posisi pill ke lubang kamera"; textSize = 18f })
        root.addView(TextView(this).apply {
            textSize = 13f
            text = try {
                val r = if (Build.VERSION.SDK_INT >= 30)
                    windowManager.currentWindowMetrics.windowInsets.displayCutout?.boundingRects?.firstOrNull()
                else null
                val d = resources.displayMetrics.density
                if (r == null) "Cutout tidak terdeteksi (pakai tebakan)"
                else "Terdeteksi: x=${(r.left / d).toInt()} y=${(r.top / d).toInt()} " +
                    "lebar=${(r.width() / d).toInt()} tinggi=${(r.height() / d).toInt()} dp"
            } catch (e: Exception) { "Gagal membaca cutout" }
        })
        slider("Geser X", "dx")
        slider("Geser Y", "dy")
        slider("Ukuran", "ds")

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun startIsland() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Beri izin 'Tampil di atas app lain' dulu", Toast.LENGTH_LONG).show()
            return
        }
        val i = Intent(this, IslandService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }

    private fun restartService() {
        stopService(Intent(this, IslandService::class.java))
        startIsland()
    }
}
