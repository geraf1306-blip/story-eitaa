package ir.storytoeitaa.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentUris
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
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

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
    private var stopCornerView: View? = null
    private var captionOverlayView: View? = null
    private var mediaProjection: MediaProjection? = null

    private var isRecording = false
    private var internalRecorder: InternalScreenRecorder? = null
    private var currentVideoFile: File? = null

    private val handler = Handler(Looper.getMainLooper())
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Main + serviceJob)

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

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasVideoReadPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val types = if (hasAudioPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIF_ID, notif, types)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
        val latestVidBtn = makeIconButton("📤", "#E8F5E9", density) {
            sendLatestGalleryVideo()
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
        container.addView(latestVidBtn)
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

    // Draggable red Stop button starting at BOTTOM CENTER
    private fun showCornerStopButton() {
        hideCornerStopButton()
        val density = resources.displayMetrics.density
        val size = (38 * density).toInt()
        val tapSlop = 10 * density

        val stopBtn = TextView(this).apply {
            text = "⏹"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CCD32F2F"))
                setStroke((1.5f * density).toInt(), Color.WHITE)
                cornerRadius = 19 * density
            }
        }

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (28 * density).toInt()
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        stopBtn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (abs(dx) > tapSlop || abs(dy) > tapSlop) {
                        moved = true
                    }
                    params.x = initialX + dx.toInt()
                    params.y = initialY - dy.toInt()
                    windowManager.updateViewLayout(stopBtn, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && isRecording) {
                        stopRecording()
                    }
                    true
                }
                else -> false
            }
        }

        stopCornerView = stopBtn
        windowManager.addView(stopBtn, params)
    }

    private fun hideCornerStopButton() {
        stopCornerView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        stopCornerView = null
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

    private fun openCaptionWithAutoLink(file: File, mimeType: String) {
        val acc = StoryAccessibilityService.instance
        if (acc != null) {
            acc.autoCopyStoryLink { detectedUser, clickedCopy ->
                handler.post {
                    showCaptionOverlay(file, mimeType, detectedUser, autoPasteClipboard = clickedCopy)
                }
            }
        } else {
            showCaptionOverlay(file, mimeType, StoryAccessibilityService.lastDetectedUsername, autoPasteClipboard = false)
        }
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

                val captured = AtomicBoolean(false)

                fun finishCapture() {
                    try { vd.release() } catch (_: Exception) {}
                    try { reader.close() } catch (_: Exception) {}
                    overlayView?.visibility = View.VISIBLE
                }

                reader.setOnImageAvailableListener({ r ->
                    if (!captured.compareAndSet(false, true)) return@setOnImageAvailableListener
                    try {
                        val image = r.acquireLatestImage()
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
                            finishCapture()
                            openCaptionWithAutoLink(file, "image/png")
                        } else {
                            finishCapture()
                            Toast.makeText(this, "تصویر گرفته نشد؛ دوباره تلاش کنید.", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        finishCapture()
                        Toast.makeText(this, "خطا در اسکرین‌شات: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                }, handler)

                handler.postDelayed({
                    if (captured.compareAndSet(false, true)) {
                        finishCapture()
                        Toast.makeText(this, "زمان اسکرین‌شات تمام شد؛ دوباره بزنید.", Toast.LENGTH_SHORT).show()
                    }
                }, 1500)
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

        // Capture username right before hiding overlay
        StoryAccessibilityService.instance?.detectUsernameFromActiveWindow()

        overlayView?.visibility = View.GONE

        handler.postDelayed({
            try {
                val (rawW, rawH, dpi) = getScreenMetrics()
                val outFile = File(cacheDir, "story_rec_${System.currentTimeMillis()}.mp4")
                currentVideoFile = outFile

                val rec = InternalScreenRecorder()
                val withAudio = rec.start(
                    mediaProjection = mp,
                    rawWidth = rawW,
                    rawHeight = rawH,
                    dpi = dpi,
                    outFile = outFile,
                    tryInternalAudio = hasAudioPermission()
                )
                internalRecorder = rec
                isRecording = true
                updateNotification(recording = true)
                showCornerStopButton()
                val audioHint = if (withAudio) "با صدای داخلی" else "بدون صدا"
                Toast.makeText(this, "ضبط شروع شد ($audioHint)", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                hideCornerStopButton()
                overlayView?.visibility = View.VISIBLE
                Toast.makeText(this, "خطا در شروع ضبط: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                internalRecorder?.stop()
                internalRecorder = null
                isRecording = false
            }
        }, 150)
    }

    private fun stopRecording() {
        val rec = internalRecorder
        val file = currentVideoFile
        internalRecorder = null
        isRecording = false
        hideCornerStopButton()
        updateNotification(recording = false)

        scope.launch {
            withContext(Dispatchers.IO) {
                try { rec?.stop() } catch (_: Exception) {}
            }
            overlayView?.visibility = View.VISIBLE
            if (file != null && file.exists() && file.length() > 1024L) {
                withContext(Dispatchers.IO) {
                    saveFileToGallery(file, "video/mp4", isVideo = true)
                }
                openCaptionWithAutoLink(file, "video/mp4")
            } else {
                Toast.makeText(this@FloatingOverlayService, "فایل ویدیو ذخیره نشد.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sendLatestGalleryVideo() {
        if (!hasVideoReadPermission()) {
            Toast.makeText(this, "ابتدا از تنظیمات برنامه مجوز حافظه را بدهید.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            val pickedFile = withContext(Dispatchers.IO) {
                try {
                    val projection = arrayOf(
                        MediaStore.Video.Media._ID,
                        MediaStore.Video.Media.DISPLAY_NAME
                    )
                    val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"
                    contentResolver.query(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        null,
                        null,
                        sortOrder
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            val uri = ContentUris.withAppendedId(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                                id
                            )
                            val out = File(cacheDir, "latest_video_${System.currentTimeMillis()}.mp4")
                            contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(out).use { output -> input.copyTo(output) }
                            }
                            if (out.exists() && out.length() > 0L) out else null
                        } else null
                    }
                } catch (_: Exception) {
                    null
                }
            }

            if (pickedFile != null) {
                openCaptionWithAutoLink(pickedFile, "video/mp4")
            } else {
                Toast.makeText(this@FloatingOverlayService, "ویدیویی در گالری پیدا نشد.", Toast.LENGTH_SHORT).show()
            }
        }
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

    private fun dismissCaptionOverlay() {
        captionOverlayView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        captionOverlayView = null
    }

    private fun showCaptionOverlay(
        file: File,
        mimeType: String,
        detectedUsername: String,
        autoPasteClipboard: Boolean
    ) {
        dismissCaptionOverlay()
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                setStroke((1 * density).toInt(), Color.parseColor("#CFD8DC"))
                cornerRadius = 16 * density
            }
        }

        val titleTv = TextView(this).apply {
            text = if (mimeType.startsWith("video")) {
                "🎥 ویدیو آماده ارسال به ایتا:"
            } else {
                "📸 عکس آماده ارسال به ایتا:"
            }
            setTextColor(Color.parseColor("#263238"))
            textSize = 14f
            setPadding(0, 0, 0, (6 * density).toInt())
        }
        card.addView(titleTv)

        val captionEt = EditText(this).apply {
            setText(CaptionBuilder.buildDefaultCaption(this@FloatingOverlayService, detectedUsername))
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor("#F5F7FA"))
            minLines = 4
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            textSize = 13.5f
            val etPad = (8 * density).toInt()
            setPadding(etPad, etPad, etPad, etPad)
        }

        val linkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * density).toInt())
        }

        val linkEt = EditText(this).apply {
            hint = "لینک استوری (خودکار پر می‌شود)..."
            setTextColor(Color.BLACK)
            setHintTextColor(Color.parseColor("#78909C"))
            setBackgroundColor(Color.parseColor("#EEF4F8"))
            isSingleLine = true
            textSize = 12.5f
            val p = (7 * density).toInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * density).toInt()
            }
        }

        linkEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString()?.trim().orEmpty()
                if (txt.isNotBlank()) {
                    Prefs.setLastStoryUrl(this@FloatingOverlayService, txt)
                    captionEt.setText(CaptionBuilder.buildCaptionFromUrl(txt, detectedUsername))
                }
            }
        })

        val pasteBtn = Button(this).apply {
            text = "📋 چسباندن"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#00796B"))
            setOnClickListener {
                linkEt.requestFocus()
                linkEt.setText("")
                val pasted = linkEt.onTextContextMenuItem(android.R.id.paste)
                if (!pasted || linkEt.text.isNullOrBlank()) {
                    val fallback = CaptionBuilder.extractUrlFromClipboardOrSaved(this@FloatingOverlayService)
                    if (fallback.isNotBlank()) {
                        linkEt.setText(fallback)
                    }
                }
            }
        }

        linkRow.addView(linkEt)
        linkRow.addView(pasteBtn)
        card.addView(linkRow)
        card.addView(captionEt)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (10 * density).toInt(), 0, 0)
        }

        val sendBtn = Button(this).apply {
            text = "ارسال به ایتا"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#245D83"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * density).toInt()
            }
        }

        val closeBtn = Button(this).apply {
            text = "بستن"
            setTextColor(Color.parseColor("#37474F"))
            setBackgroundColor(Color.parseColor("#ECEFF1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f)
            setOnClickListener { dismissCaptionOverlay() }
        }

        sendBtn.setOnClickListener {
            val captionText = captionEt.text.toString()
            dismissCaptionOverlay()
            Toast.makeText(this@FloatingOverlayService, "در حال ارسال به ایتا در پس‌زمینه...", Toast.LENGTH_SHORT).show()
            scope.launch {
                val (_, msg) = EitaaUploader.sendFile(
                    this@FloatingOverlayService,
                    file,
                    mimeType,
                    captionText
                )
                Toast.makeText(this@FloatingOverlayService, msg, Toast.LENGTH_LONG).show()
            }
        }

        btnRow.addView(sendBtn)
        btnRow.addView(closeBtn)
        card.addView(btnRow)

        val (screenW, _, _) = getScreenMetrics()
        val dialogWidth = (screenW * 0.92f).toInt()

        val params = WindowManager.LayoutParams(
            dialogWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.5f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        captionOverlayView = card
        windowManager.addView(card, params)

        // Auto-paste the freshly copied story link once the overlay window has focus
        handler.postDelayed({
            try {
                linkEt.requestFocus()
                if (autoPasteClipboard) {
                    linkEt.onTextContextMenuItem(android.R.id.paste)
                }
                if (linkEt.text.isNullOrBlank()) {
                    val autoUrl = CaptionBuilder.extractUrlFromClipboardOrSaved(this@FloatingOverlayService)
                    if (autoUrl.isNotBlank()) {
                        linkEt.setText(autoUrl)
                    } else if (detectedUsername.isNotBlank()) {
                        captionEt.setText(CaptionBuilder.buildCaptionFromUrl("", detectedUsername))
                    }
                }
            } catch (_: Exception) {
            }
        }, 220)
    }

    override fun onDestroy() {
        serviceJob.cancel()
        try { internalRecorder?.stop() } catch (_: Exception) {}
        internalRecorder = null
        isRecording = false
        hideCornerStopButton()
        dismissCaptionOverlay()
        overlayView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        overlayView = null
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        super.onDestroy()
    }
}
