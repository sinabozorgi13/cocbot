package com.coc.autobot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var txtStatus: TextView
    private lateinit var edtMinGold: EditText
    private lateinit var edtMinElixir: EditText
    private lateinit var edtMinDark: EditText
    private lateinit var radioStrategy: RadioGroup

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, FloatingBotService::class.java).apply {
                putExtra(FloatingBotService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(FloatingBotService.EXTRA_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svcIntent)
            } else {
                startService(svcIntent)
            }
            Toast.makeText(this, "دکمه شناور ربات فعال شد! حالا وارد کلش اف کلنز شوید.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "مجوز ضبط صفحه برای تشخیص لوت و مپ الزامی است.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtStatus = findViewById(R.id.txtStatus)
        edtMinGold = findViewById(R.id.edtMinGold)
        edtMinElixir = findViewById(R.id.edtMinElixir)
        edtMinDark = findViewById(R.id.edtMinDark)
        radioStrategy = findViewById(R.id.radioStrategy)

        val saved = BotConfig.load(this)
        edtMinGold.setText(saved.minGold.toString())
        edtMinElixir.setText(saved.minElixir.toString())
        edtMinDark.setText(saved.minDark.toString())
        when (saved.strategy) {
            2 -> radioStrategy.check(R.id.rbTankSupport)
            3 -> radioStrategy.check(R.id.rbSurround)
            else -> radioStrategy.check(R.id.rbLinear)
        }

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnAccessPerm).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnLaunchOverlay).setOnClickListener {
            saveCurrentSettings()
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "ابتدا مجوز نمایش روی برنامه‌ها (مرحله ۱) را فعال کنید.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (BotAccessibilityService.instance == null) {
                Toast.makeText(this, "ابتدا سرویس لمس Accessibility (مرحله ۲) را فعال کنید.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    override fun onResume() {
        super.onResume()
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccess = BotAccessibilityService.instance != null
        txtStatus.text = buildString {
            appendLine("۱. مجوز دکمه شناور (Overlay): ${if (hasOverlay) "✅ فعال" else "❌ غیرفعال"}")
            append("۲. سرویس لمس خودکار (Accessibility): ${if (hasAccess) "✅ فعال" else "❌ غیرفعال"}")
        }
    }

    private fun saveCurrentSettings() {
        val gold = edtMinGold.text.toString().toIntOrNull() ?: 450000
        val elixir = edtMinElixir.text.toString().toIntOrNull() ?: 450000
        val dark = edtMinDark.text.toString().toIntOrNull() ?: 3500
        val strategy = when (radioStrategy.checkedRadioButtonId) {
            R.id.rbTankSupport -> 2
            R.id.rbSurround -> 3
            else -> 1
        }
        BotConfig.save(this, BotSettings(gold, elixir, dark, 300000, strategy))
    }
}
