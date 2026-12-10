package com.screenanswer.island

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DynamicIslandService : Service() {

    companion object {
        const val ACTION_START = "com.screenanswer.island.START"
        const val ACTION_STOP = "com.screenanswer.island.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "screen_answer_island_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var tvAnswer: TextView? = null
    private var tvConcept: TextView? = null
    private var btnScan: TextView? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenWidth = 1080
    private var screenHeight = 1920
    private var screenDensity = 320

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isScanning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            setupMediaProjection(resultCode, resultData)
        }

        if (overlayView == null) {
            showOverlay()
        }

        return START_NOT_STICKY
    }

    private fun setupMediaProjection(resultCode: Int, resultData: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection?.stop()
        mediaProjection = mpm.getMediaProjection(resultCode, resultData)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        imageReader?.close()
        virtualDisplay?.release()

        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenAnswerCapture",
            screenWidth,
            screenHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            mainHandler
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_island, null)
        overlayView = view
        tvAnswer = view.findViewById(R.id.tvAnswer)
        tvConcept = view.findViewById(R.id.tvConcept)
        btnScan = view.findViewById(R.id.btnScan)
        val btnClose = view.findViewById<TextView>(R.id.btnClose)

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 36
        }

        // Drag to move Dynamic Island
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        btnScan?.setOnClickListener { triggerScan() }
        btnClose.setOnClickListener { stopSelf() }

        windowManager.addView(view, params)
    }

    private fun triggerScan() {
        if (isScanning) return
        val reader = imageReader ?: run {
            tvAnswer?.setTextColor(Color.parseColor("#F87171"))
            tvAnswer?.text = "Izin Layar Belum Aktif"
            tvConcept?.text = "Buka aplikasi utama & aktifkan ulang"
            return
        }

        isScanning = true
        btnScan?.isEnabled = false
        overlayView?.visibility = View.INVISIBLE

        // Wait 90ms so Dynamic Island is hidden from screenshot
        mainHandler.postDelayed({
            val bitmap = captureFrame(reader)
            overlayView?.visibility = View.VISIBLE
            tvAnswer?.setTextColor(Color.parseColor("#38BDF8"))
            tvAnswer?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            tvAnswer?.text = "Menganalisis..."
            tvConcept?.text = "Mengirim ke AI"

            if (bitmap == null) {
                isScanning = false
                btnScan?.isEnabled = true
                tvAnswer?.setTextColor(Color.parseColor("#F87171"))
                tvAnswer?.text = "Gagal Capture"
                tvConcept?.text = "Coba tap Scan lagi"
                return@postDelayed
            }

            val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            val apiKey = prefs.getString(MainActivity.KEY_API_KEY, "").orEmpty()
            val model = prefs.getString(MainActivity.KEY_MODEL, "claude-sonnet-5-5").orEmpty()
            val baseUrl = prefs.getString(MainActivity.KEY_BASE_URL, "https://ai.geraikita.com/v1/chat/completions").orEmpty()

            serviceScope.launch {
                val result = AiSolver(apiKey, model, baseUrl).solveBitmap(bitmap)
                bitmap.recycle()
                withContext(Dispatchers.Main) {
                    applyResponsiveAnswer(result)
                    isScanning = false
                    btnScan?.isEnabled = true
                }
            }
        }, 90)
    }

    private fun captureFrame(reader: ImageReader): Bitmap? {
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenWidth

            val fullBitmap = Bitmap.createBitmap(
                screenWidth + rowPadding / pixelStride,
                screenHeight,
                Bitmap.Config.ARGB_8888
            )
            fullBitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, screenWidth, screenHeight)
            fullBitmap.recycle()
            cropped
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun applyResponsiveAnswer(result: SolveResult) {
        val ans = result.answer
        val fontSize = when {
            ans.length <= 20 -> 14f
            ans.length <= 40 -> 12f
            ans.length <= 68 -> 11f
            else -> 10f
        }
        tvAnswer?.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSize)
        tvAnswer?.setTextColor(
            Color.parseColor(if (result.success) "#4ADE80" else "#F87171")
        )
        tvAnswer?.text = ans
        tvConcept?.text = result.coreConcept
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Screen Answer Dynamic Island",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen Answer AI Aktif")
            .setContentText("Dynamic Island siap digunakan")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        serviceScope.cancel()
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        super.onDestroy()
    }
}
