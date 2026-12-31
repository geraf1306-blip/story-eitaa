package ir.storytoeitaa.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_STOP_RECORDING = "ACTION_STOP_RECORDING"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        private const val CHANNEL_ID = "story_eitaa_overlay_channel"
        private const val NOTIF_ID = 2301
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var mediaProjection: MediaProjection? = null

    private var isRecording = false
    private var mediaRecorder: MediaRecorder? = null
    private var recordVirtualDisplay: VirtualDisplay? = null
    private var currentVideoFile: File? = null

    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_RECORDING -> {
                if (isRecording) stopRecording()
                return START_STICKY
            }
        }

        startAsForeground(recording = false)

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)

        if (resultCode == Activity.RESULT_OK && resultData != null) {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection?.stop()
            mediaProjection = mpm.getMediaProjection(resultCode, resultData)
        }

        if (overlayView == null) {
            showOverlay()
        }

        return START_STICKY
    }

    private fun buildNotification(recording: Boolean): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "پنل شناور استوری ایتا",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)

        if (recording) {
            val stopRecIntent = Intent(this, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val stopPi = PendingIntent.getService(this, 101, stopRecIntent, piFlags)

            builder.setContentTitle("🔴 در حال ضبط استوری...")
                .setContentText("برای پایان ضبط و ارسال به ایتا اینجا بزنید")
                .setContentIntent(stopPi)
                .addAction(0, "⏹ توقف ضبط و ارسال", stopPi)
        } else {
            builder.setContentTitle("استوری ایتا فعال است")
                .setContentText("پنل شناور آماده است")
        }

        return builder.build()
    }

    private fun startAsForeground(recording: Boolean) {
        val notif = buildNotification(recording)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(recording: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(recording))
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (4 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6F4F7FA"))
                setStroke((1 * density).toInt(), Color.parseColor("#CCD6E0"))
                cornerRadius = 16 * density
            }
        }

        val dragHandle = TextView(this).apply {
            text = "≡"
            setTextColor(Color.parseColor("#546E7A"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, (1 * density).toInt(), 0, (2 * density).toInt())
        }
        container.addView(dragHandle)

        val shotBtn = makeIconButton("📸", "#FFF3E0", density) {
            captureScreenshot()
        }
        val recBtn = makeIconButton("🎥", "#E3F2FD", density) {
            if (!isRecording) startRecording()
        }
        val settingsBtn = makeIconButton("⚙️", "#ECEFF1", density) {
            val i = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
        }
        val closeBtn = makeIconButton("✕", "#FFEBEE", density) {
            stopSelf()
        }

        container.addView(shotBtn)
        container.addView(recBtn)
        container.addView(settingsBtn)
        container.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = (8 * density).toInt()
            y = 0
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX - (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        overlayView = container
        windowManager.addView(container, params)
    }

    private fun makeIconButton(icon: String, bgHex: String, density: Float, onClick: () -> Unit): TextView {
        val size = (34 * density).toInt()
        return TextView(this).apply {
            text = icon
            setTextColor(Color.parseColor("#263238"))
            textSize = 15f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 12 * density
            }
            val lp = LinearLayout.LayoutParams(size, size)
            lp.topMargin = (4 * density).toInt()
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun getScreenMetrics(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    private fun captureScreenshot() {
        val mp = mediaProjection
        if (mp == null) {
            Toast.makeText(this, "مجوز تصویربرداری فعال نیست؛ برنامه را دوباره باز کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        overlayView?.visibility = View.INVISIBLE

        handler.postDelayed({
            try {
                val (width, height, dpi) = getScreenMetrics()
                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                val vd = mp.createVirtualDisplay(
                    "StoryShot",
                    width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface, null, null
                )

                handler.postDelayed({
                    try {
                        val image = reader.acquireLatestImage()
                        if (image != null) {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val pixelStride = plane.pixelStride
                            val rowStride = plane.rowStride
                            val rowPadding = rowStride - pixelStride * width
                            val fullBmp = Bitmap.createBitmap(
                                width + rowPadding / pixelStride,
                                height,
                                Bitmap.Config.ARGB_8888
                            )
                            fullBmp.copyPixelsFromBuffer(buffer)
                            image.close()

                            val topCrop = (height * Prefs.getCropTopPercent(this)) / 100
                            val bottomCrop = (height * Prefs.getCropBottomPercent(this)) / 100
                            val cropHeight = (height - topCrop - bottomCrop).coerceAtLeast(100)
                            val cropped = Bitmap.createBitmap(fullBmp, 0, topCrop, width, cropHeight)
                            fullBmp.recycle()

                            val file = File(cacheDir, "story_shot_${System.currentTimeMillis()}.png")
                            FileOutputStream(file).use { out ->
                                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            cropped.recycle()

                            saveFileToGallery(file, "image/png", isVideo = false)
                            openCaptionDialog(file, "image/png")
                        } else {
                            Toast.makeText(this, "تصویر گرفته نشد؛ دوباره تلاش کنید.", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(this, "خطا در اسکرین‌شات: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    } finally {
                        vd.release()
                        reader.close()
                        overlayView?.visibility = View.VISIBLE
                    }
                }, 220)
            } catch (e: Exception) {
                overlayView?.visibility = View.VISIBLE
                Toast.makeText(this, "خطا: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }, 120)
    }

    private fun startRecording() {
        val mp = mediaProjection
        if (mp == null) {
            Toast.makeText(this, "مجوز ضبط صفحه فعال نیست.", Toast.LENGTH_SHORT).show()
            return
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        // Hide floating overlay completely so it is NEVER in the recorded video
        overlayView?.visibility = View.GONE

        handler.postDelayed({
            try {
                val (rawW, rawH, dpi) = getScreenMetrics()
                val width = (rawW / 2) * 2
                val height = (rawH / 2) * 2

                val outFile = File(cacheDir, "story_rec_${System.currentTimeMillis()}.mp4")
                currentVideoFile = outFile

                @Suppress("DEPRECATION")
                val mr = MediaRecorder().apply {
                    if (hasAudioPerm) {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                    }
                    setVideoSource(MediaRecorder.VideoSource.SURFACE)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setOutputFile(outFile.absolutePath)
                    setVideoSize(width, height)
                    setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                    if (hasAudioPerm) {
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioEncodingBitRate(128_000)
                        setAudioSamplingRate(44_100)
                    }
                    setVideoEncodingBitRate(4_500_000)
                    setVideoFrameRate(30)
                    prepare()
                }

                recordVirtualDisplay = mp.createVirtualDisplay(
                    "StoryRecord",
                    width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    mr.surface, null, null
                )

                mr.start()
                mediaRecorder = mr
                isRecording = true
                updateNotification(recording = true)
            } catch (e: Exception) {
                overlayView?.visibility = View.VISIBLE
                Toast.makeText(this, "خطا در شروع ضبط: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                cleanupRecorder()
            }
        }, 150)
    }

    private fun stopRecording() {
        val file = currentVideoFile
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        }
        cleanupRecorder()
        updateNotification(recording = false)
        overlayView?.visibility = View.VISIBLE

        if (file != null && file.exists() && file.length() > 0L) {
            saveFileToGallery(file, "video/mp4", isVideo = true)
            openCaptionDialog(file, "video/mp4")
        } else {
            Toast.makeText(this, "فایل ویدیو ذخیره نشد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun cleanupRecorder() {
        isRecording = false
        try { recordVirtualDisplay?.release() } catch (_: Exception) {}
        recordVirtualDisplay = null
        try { mediaRecorder?.reset() } catch (_: Exception) {}
        try { mediaRecorder?.release() } catch (_: Exception) {}
        mediaRecorder = null
    }

    private fun saveFileToGallery(file: File, mime: String, isVideo: Boolean) {
        try {
            val resolver = contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val dir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/StoryEitaa")
                }
            }
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val uri = resolver.insert(collection, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input -> input.copyTo(out) }
            }
        } catch (_: Exception) {
        }
    }

    private fun openCaptionDialog(file: File, mimeType: String) {
        val i = Intent(this, CaptionSendActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("file_path", file.absolutePath)
            putExtra("mime_type", mimeType)
        }
        startActivity(i)
    }

    override fun onDestroy() {
        cleanupRecorder()
        overlayView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        overlayView = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        super.onDestroy()
    }
}
