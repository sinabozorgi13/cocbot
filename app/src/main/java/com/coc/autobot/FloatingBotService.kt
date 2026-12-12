package com.coc.autobot

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

class FloatingBotService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "coc_bot_channel"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var botJob: Job? = null
    private var isRunning = false

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var btnToggle: Button
    private lateinit var txtStatus: TextView

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1920
    private var screenH = 1080
    private var screenDpi = 320

    private val analyzer = AndroidVisionAnalyzer()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        setupFloatingBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (code == Activity.RESULT_OK && data != null && mediaProjection == null) {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("CoC AutoBot فعال است")
                .setContentText("دکمه شناور روی بازی قرار گرفت")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(101, notification)
            }

            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(code, data)
            setupVirtualDisplay()
        }
        return START_STICKY
    }

    private fun setupVirtualDisplay() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels
        screenDpi = metrics.densityDpi

        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CoCBotCapture",
            screenW,
            screenH,
            screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    private fun grabScreenBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val rawBmp = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            rawBmp.copyPixelsFromBuffer(buffer)
            Bitmap.createBitmap(rawBmp, 0, 0, image.width, image.height)
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun setupFloatingBubble() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)
        btnToggle = overlayView.findViewById(R.id.btnToggleBot)
        txtStatus = overlayView.findViewById(R.id.txtBubbleStatus)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 220
        }

        overlayView.setOnTouchListener(object : View.OnTouchListener {
            private var initX = 0
            private var initY = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = params.x
                        initY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initX + (event.rawX - touchX).toInt()
                        params.y = initY + (event.rawY - touchY).toInt()
                        windowManager.updateViewLayout(overlayView, params)
                        return true
                    }
                }
                return false
            }
        })

        btnToggle.setOnClickListener {
            if (isRunning) stopBotLoop() else startBotLoop()
        }

        windowManager.addView(overlayView, params)
    }

    private fun updateBubbleText(text: String) {
        scope.launch(Dispatchers.Main) {
            txtStatus.text = text
        }
    }

    private fun startBotLoop() {
        val touch = BotAccessibilityService.instance
        if (touch == null) {
            updateBubbleText("خطا: سرویس لمس خاموش است!")
            return
        }
        isRunning = true
        scope.launch(Dispatchers.Main) {
            btnToggle.text = "⏹ توقف"
            btnToggle.setBackgroundColor(0xFFC62828.toInt())
        }

        botJob = scope.launch {
            while (isActive && isRunning) {
                val cfg = BotConfig.load(this@FloatingBotService)
                val frame = grabScreenBitmap()
                if (frame == null) {
                    delay(800L)
                    continue
                }

                val (state, actionBtn) = analyzer.detectScreenState(frame)
                when (state) {
                    GameScreenState.HOME_VILLAGE -> {
                        updateBubbleText("دهکده -> Attack")
                        actionBtn?.let { touch.humanTap(it.x, it.y) }
                        delay(1600L)
                    }
                    GameScreenState.FIND_MATCH_WINDOW -> {
                        updateBubbleText("جستجوی حریف...")
                        actionBtn?.let { touch.humanTap(it.x, it.y) }
                        delay(4200L)
                    }
                    GameScreenState.ENEMY_SCOUT -> {
                        val loot = analyzer.readEnemyLoot(frame)
                        val collectors = analyzer.detectDeadBaseCollectors(frame)
                        val isDeadBase = collectors.size >= 5
                        updateBubbleText("G:${loot.gold / 1000}k E:${loot.elixir / 1000}k D:${loot.dark}")

                        val isRich = (loot.gold >= cfg.minGold && loot.elixir >= cfg.minElixir) ||
                            loot.dark >= cfg.minDark

                        if (isDeadBase && (loot.gold >= cfg.deadBaseMinLoot || loot.elixir >= cfg.deadBaseMinLoot)) {
                            updateBubbleText("حمله Dead Base!")
                            executeAttack(touch, frame, collectors, isDeadBase = true, strategy = cfg.strategy)
                            waitBattleFinish(touch)
                        } else if (isRich) {
                            updateBubbleText("حمله تاکتیکی!")
                            executeAttack(touch, frame, emptyList(), isDeadBase = false, strategy = cfg.strategy)
                            waitBattleFinish(touch)
                        } else {
                            updateBubbleText("لوت کم -> Next")
                            actionBtn?.let { touch.humanTap(it.x, it.y) }
                            delay(3800L)
                        }
                    }
                    GameScreenState.BATTLE_END -> {
                        updateBubbleText("بازگشت به دهکده")
                        actionBtn?.let { touch.humanTap(it.x, it.y) }
                        delay(2000L)
                    }
                    GameScreenState.UNKNOWN -> {
                        delay(1200L)
                    }
                }
            }
        }
    }

    private suspend fun executeAttack(
        touch: BotAccessibilityService,
        initialFrame: Bitmap,
        collectors: List<PointF>,
        isDeadBase: Boolean,
        strategy: Int
    ) {
        val w = initialFrame.width.toFloat()
        val h = initialFrame.height.toFloat()
        val cards = analyzer.scanDeploymentBar(initialFrame)
        val troops = cards.filter { it.role == CardRole.TROOP }.ifEmpty { listOf(cards.first()) }
        val heroes = cards.filter { it.role == CardRole.HERO }
        val spells = cards.filter { it.role == CardRole.SPELL }

        touch.humanSwipe(w * 0.5f, h * 0.45f, w * 0.5f, h * 0.65f, 260L)
        delay(350L)

        touch.humanTap(troops[0].center.x, troops[0].center.y, 4f)
        delay(280L)
        val redFrame = grabScreenBitmap() ?: initialFrame
        val deployPoints = analyzer.extractRedLinePoints(redFrame)

        if (isDeadBase && collectors.isNotEmpty()) {
            val targets = collectors.map { col ->
                deployPoints.minByOrNull { hypot(it.x - col.x, it.y - col.y) } ?: col
            }
            for (tCard in troops) {
                touch.humanTap(tCard.center.x, tCard.center.y, 4f)
                for (pt in targets) {
                    repeat(3) {
                        touch.humanTap(pt.x, pt.y, 7f)
                        delay(55L)
                    }
                }
            }
        } else {
            val flank = deployPoints.take(max(4, deployPoints.size / 2))
            if (strategy == 3) {
                for (tCard in troops) {
                    touch.humanTap(tCard.center.x, tCard.center.y, 4f)
                    for (pt in deployPoints) {
                        touch.humanTap(pt.x, pt.y, 7f)
                        delay(50L)
                    }
                }
            } else {
                for ((idx, tCard) in troops.withIndex()) {
                    touch.humanTap(tCard.center.x, tCard.center.y, 4f)
                    for (pt in flank) {
                        touch.humanTap(pt.x, pt.y, 6f)
                        delay(55L)
                    }
                    if (strategy == 2 && idx == 0) delay(1000L)
                }
            }

            val anchor = flank.getOrElse(flank.size / 2) { PointF(w * 0.35f, h * 0.30f) }
            for (hCard in heroes) {
                touch.humanTap(hCard.center.x, hCard.center.y, 4f)
                touch.humanTap(anchor.x, anchor.y, 10f)
            }

            if (spells.isNotEmpty()) {
                delay(3200L)
                for (sCard in spells) {
                    touch.humanTap(sCard.center.x, sCard.center.y, 4f)
                    touch.humanTap(w * 0.50f, h * 0.43f, 16f)
                    delay(350L)
                }
            }

            if (heroes.isNotEmpty()) {
                delay(4500L)
                for (hCard in heroes) {
                    touch.humanTap(hCard.center.x, hCard.center.y, 4f)
                }
            }
        }
    }

    private suspend fun waitBattleFinish(touch: BotAccessibilityService) {
        repeat(32) {
            if (!isRunning) return
            delay(5000L)
            val f = grabScreenBitmap() ?: return@repeat
            val (st, btn) = analyzer.detectScreenState(f)
            if (st == GameScreenState.BATTLE_END && btn != null) {
                touch.humanTap(btn.x, btn.y)
                updateBubbleText("نبرد تمام شد")
                delay(2000L)
                return
            }
        }
    }

    private fun stopBotLoop() {
        isRunning = false
        botJob?.cancel()
        scope.launch(Dispatchers.Main) {
            btnToggle.text = "▶ شروع"
            btnToggle.setBackgroundColor(0xFF2E7D32.toInt())
            txtStatus.text = "متوقف شد"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "CoC Bot Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        stopBotLoop()
        scope.cancel()
        virtualDisplay?.release()
        mediaProjection?.stop()
        if (::overlayView.isInitialized && overlayView.parent != null) {
            windowManager.removeView(overlayView)
        }
        super.onDestroy()
    }
}
