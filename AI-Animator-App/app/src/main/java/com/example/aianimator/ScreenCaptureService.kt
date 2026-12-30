package com.example.aianimator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var frameThread: HandlerThread? = null
    private var frameHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var frameCount = 0L
    private var lastFrameAtMillis = 0L
    private var lastStatusAtMillis = 0L
    private var capturedWidth = 0
    private var capturedHeight = 0
    private var capturedRotation = 0
    private var displayListenerRegistered = false
    private var visualRecognizer: OnDeviceTextScreenRecognizer? = null
    @Volatile private var isStopping = false
    private val displayManager by lazy { getSystemService(DisplayManager::class.java) }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || isStopping) return
            val metrics = DisplayMetrics()
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            if (metrics.widthPixels != capturedWidth ||
                metrics.heightPixels != capturedHeight ||
                display.rotation != capturedRotation
            ) {
                endCapture(
                    "Screen layout changed during capture. Capture stopped; approve a new session after checking the display.",
                    true,
                    STATE_ERROR
                )
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            endCapture("Android stopped screen capture.", stopProjection = false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            endCapture("Screen capture stopped by the user.", stopProjection = true)
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) return START_NOT_STICKY
        if (projection != null && !isStopping) {
            ScreenCaptureStateStore.update(
                this,
                STATE_WAITING_FOR_ROBLOX,
                "A screen-capture session is already running. Stop it before starting another."
            )
            return START_NOT_STICKY
        }
        if (isStopping) {
            ScreenCaptureStateStore.update(
                this,
                STATE_ERROR,
                "The previous capture session is still closing. Wait briefly, then start again."
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            startCaptureForeground()
        } catch (error: SecurityException) {
            ScreenCaptureStateStore.update(
                this,
                STATE_ERROR,
                "Android did not allow the media-projection foreground service: ${error.message ?: "permission was denied."}"
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
        val resultData = intent.parcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != RESULT_OK || resultData == null) {
            endCapture("Screen-capture consent data was missing. Start again and approve Android's prompt.", true)
            return START_NOT_STICKY
        }
        beginProjection(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun beginProjection(resultCode: Int, resultData: Intent) {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val activeProjection = manager.getMediaProjection(resultCode, resultData)
                ?: throw IllegalStateException("Android did not provide a screen-capture session.")
            projection = activeProjection

            frameThread = HandlerThread("ai-animator-screen-frames").also { it.start() }
            frameHandler = Handler(requireNotNull(frameThread).looper)

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            require(width > 0 && height > 0) { "Android reported an invalid display size." }
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                ?: throw IllegalStateException("Android's default display is unavailable.")
            capturedWidth = width
            capturedHeight = height
            capturedRotation = display.rotation
            displayManager.registerDisplayListener(displayListener, mainHandler)
            displayListenerRegistered = true

            val reader = ImageReader.newInstance(width, height, PIXEL_FORMAT_RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener(::onImageAvailable, frameHandler)

            activeProjection.registerCallback(projectionCallback, frameHandler)
            virtualDisplay = activeProjection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                frameHandler
            ) ?: throw IllegalStateException("Android could not create the screen-capture display.")

            ScreenCaptureStateStore.update(
                this,
                STATE_WAITING_FOR_ROBLOX,
                "Capture is authorized and active. On-device text recognition runs only while Roblox is observed in the foreground. Frames are not saved."
            )
            lastStatusAtMillis = System.currentTimeMillis()
        } catch (error: SecurityException) {
            endCapture(
                "Android denied screen capture: ${error.message ?: "permission was unavailable."}",
                true,
                STATE_ERROR
            )
        } catch (error: IllegalStateException) {
            endCapture(
                "Screen capture could not start: ${error.message ?: "Android reported an invalid state."}",
                true,
                STATE_ERROR
            )
        } catch (error: IllegalArgumentException) {
            endCapture(
                "Screen capture could not start: ${error.message ?: "Android rejected the display configuration."}",
                true,
                STATE_ERROR
            )
        }
    }

    private fun onImageAvailable(reader: ImageReader) {
        if (isStopping) return
        val accessibility = AccessibilityMonitor.snapshot(this)
        if (!accessibility.serviceEnabled || !accessibility.serviceConnected) {
            mainHandler.post {
                endCapture(
                    "Screen capture stopped because the accessibility helper is unavailable.",
                    true,
                    STATE_ERROR
                )
            }
            return
        }
        if (!AccessibilityMonitor.isRobloxForegroundFresh(this)) {
            updateWaitingStatus()
            return
        }
        val image = try {
            reader.acquireLatestImage()
        } catch (error: IllegalStateException) {
            mainHandler.post {
                endCapture(
                    "Android could not provide the next screen frame: ${error.message ?: "capture state was invalid."}",
                    true,
                    STATE_ERROR
                )
            }
            null
        } ?: return

        var frameForClearing: ScreenFrame? = null
        try {
            val robloxForegroundFresh = AccessibilityMonitor.isRobloxForegroundFresh(this)
            if (!robloxForegroundFresh) {
                updateWaitingStatus()
                return
            }

            val now = System.currentTimeMillis()
            if (now - lastFrameAtMillis < FRAME_INTERVAL_MS) return
            val currentRotation =
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: -1
            val layoutMatches = ScreenRecognitionPolicy.layoutMatches(
                image.width,
                image.height,
                currentRotation,
                capturedWidth,
                capturedHeight,
                capturedRotation
            )
            if (!layoutMatches) {
                throw IllegalStateException("The captured frame no longer matches the approved display layout.")
            }
            if (!ScreenRecognitionPolicy.mayProcessFrame(
                    projectionActive = projection != null && !isStopping,
                    robloxForegroundFresh = robloxForegroundFresh,
                    layoutMatches = layoutMatches
                )
            ) {
                updateWaitingStatus()
                return
            }
            val frame = image.toScreenFrame(now)
            frameForClearing = frame
            lastFrameAtMillis = now
            val recognizer = visualRecognizer ?: OnDeviceTextScreenRecognizer().also {
                visualRecognizer = it
            }
            val evidence = recognizer.recognize(frame)
            val recognizedTargets = evidence.filter { it.visible && it.unique }
                .mapTo(mutableSetOf()) { it.target.name }
            frameCount++
            ScreenCaptureStateStore.update(
                this,
                STATE_ACTIVE_RECOGNITION,
                if (recognizedTargets.isEmpty()) {
                    "On-device text recognition found no unambiguous supported labels. No screen control is actionable."
                } else {
                    "Text labels recognized: ${recognizedTargets.sorted().joinToString()}. These are not verified controls; screen gestures remain disabled."
                },
                frameCount,
                recognizedTargets,
                evidence
            )
            lastStatusAtMillis = now
        } catch (error: RuntimeException) {
            mainHandler.post {
                endCapture(
                    "Screen frame processing failed: ${error.message ?: error.javaClass.simpleName}",
                    true,
                    STATE_ERROR
                )
            }
        } finally {
            // Pixel data is transient and explicitly cleared after local processing.
            frameForClearing?.rgbaPixels?.fill(0)
            image.close()
        }
    }

    private fun updateWaitingStatus() {
        val now = System.currentTimeMillis()
        if (now - lastStatusAtMillis < STATUS_UPDATE_INTERVAL_MS) return
        ScreenCaptureStateStore.update(
            this,
            STATE_WAITING_FOR_ROBLOX,
            "Waiting for Roblox to be confirmed in the foreground by the accessibility helper.",
            frameCount
        )
        lastStatusAtMillis = now
    }

    private fun startCaptureForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL,
                    "AI Animator screen recognition",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIFICATION_CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("AI Animator screen recognition")
            .setContentText("Screen sharing is active. Stop it from AI Animator or Android.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "Stop capture",
                    PendingIntent.getService(
                        this,
                        STOP_PENDING_INTENT_REQUEST,
                        Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Synchronized
    private fun endCapture(
        message: String,
        stopProjection: Boolean,
        terminalState: String = STATE_STOPPED
    ) {
        if (isStopping) return
        isStopping = true
        imageReader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        if (displayListenerRegistered) {
            displayManager.unregisterDisplayListener(displayListener)
            displayListenerRegistered = false
        }
        val activeRecognizer = visualRecognizer
        visualRecognizer = null
        if (activeRecognizer != null && frameHandler?.post { activeRecognizer.close() } != true) {
            activeRecognizer.close()
        }
        projection?.unregisterCallback(projectionCallback)
        val activeProjection = projection
        projection = null
        if (stopProjection) activeProjection?.stop()
        frameThread?.quitSafely()
        frameThread = null
        frameHandler = null
        ScreenCaptureStateStore.update(this, terminalState, message, frameCount)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (!isStopping) endCapture("Screen capture service ended.", stopProjection = true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun Image.toScreenFrame(timestamp: Long): ScreenFrame {
        val plane = planes.firstOrNull()
            ?: throw IllegalStateException("Android did not provide an image plane.")
        val width = this.width
        val height = this.height
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_FRAME_PIXELS) {
            throw IllegalStateException("The captured frame dimensions were invalid or too large.")
        }
        val pixelStride = plane.pixelStride
        if (pixelStride < RGBA_BYTES_PER_PIXEL) {
            throw IllegalStateException("Android returned an unsupported pixel layout.")
        }
        val rowStride = plane.rowStride
        val source = plane.buffer
        val output = ByteArray(width * height * RGBA_BYTES_PER_PIXEL)
        var target = 0
        for (row in 0 until height) {
            val rowStart = row * rowStride
            for (column in 0 until width) {
                val sourceIndex = rowStart + column * pixelStride
                if (sourceIndex + RGBA_BYTES_PER_PIXEL > source.limit()) {
                    throw IllegalStateException("The captured frame buffer was truncated.")
                }
                for (channel in 0 until RGBA_BYTES_PER_PIXEL) {
                    output[target++] = source.get(sourceIndex + channel)
                }
            }
        }
        return ScreenFrame(width, height, output, timestamp)
    }

    private inline fun <reified T : android.os.Parcelable> Intent.parcelableExtra(key: String): T? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, T::class.java)
        else {
            @Suppress("DEPRECATION")
            getParcelableExtra(key)
        }

    companion object {
        const val ACTION_START = "com.example.aianimator.action.START_SCREEN_CAPTURE"
        const val ACTION_STOP = "com.example.aianimator.action.STOP_SCREEN_CAPTURE"
        const val EXTRA_RESULT_CODE = "screen_capture_result_code"
        const val EXTRA_RESULT_DATA = "screen_capture_result_data"

        private const val RESULT_OK = -1
        private const val NOTIFICATION_ID = 2301
        private const val STOP_PENDING_INTENT_REQUEST = 2302
        private const val NOTIFICATION_CHANNEL = "screen_recognition"
        private const val VIRTUAL_DISPLAY_NAME = "AI Animator screen recognition"
        private const val FRAME_INTERVAL_MS = 1_000L
        private const val STATUS_UPDATE_INTERVAL_MS = 1_000L
        private const val MAX_FRAME_PIXELS = 8_000_000L
        private const val RGBA_BYTES_PER_PIXEL = 4
        private const val PIXEL_FORMAT_RGBA_8888 = android.graphics.PixelFormat.RGBA_8888

        const val STATE_WAITING_FOR_ROBLOX = "waiting_for_roblox"
        const val STATE_ACTIVE_RECOGNITION = "active_recognition"
        const val STATE_STOPPED = "stopped"
        const val STATE_ERROR = "error"
    }
}
