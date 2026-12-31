package ir.storytoeitaa.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var accStatusBtn: Button? = null

    private val multiPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        launchProjectionIfReady()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "استوری ایتا (v3.0.0)"

        handleIncomingShare(intent)

        val density = resources.displayMetrics.density
        val pad = (18 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val guideTv = TextView(this).apply {
            text = "۱. ابتدا سرویس «دسترسی‌پذیری» را یک‌بار روشن کنید تا یوزرنیم و لینک دقیق استوری خودکار برداشته شود.\n" +
                    "۲. توکن ایتایار و آیدی عددی کانال را ذخیره کرده و پنل شناور را شروع کنید.\n" +
                    "۳. پس از عکاسی یا پایان ضبط، برنامه خودش لینک استوری را کپی می‌کند و هر دو لینک (پیج و استوری) را با تاریخ شمسی آماده می‌سازد."
            textSize = 13.5f
            setPadding(0, 0, 0, (14 * density).toInt())
        }
        root.addView(guideTv)

        val accBtn = Button(this).apply {
            setOnClickListener {
                Toast.makeText(
                    this@MainActivity,
                    "در صفحه بازشده، «استوری ایتا» را پیدا و فعال کنید",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        accStatusBtn = accBtn
        root.addView(accBtn)

        val tokenLabel = TextView(this).apply {
            text = "توکن ایتایار (EitaaYar Token):"
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        val tokenEt = EditText(this).apply {
            setText(Prefs.getToken(this@MainActivity))
            hint = "مثال: bot123456:..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        root.addView(tokenLabel)
        root.addView(tokenEt)

        val chatLabel = TextView(this).apply {
            text = "آیدی عددی کانال ایتا (Chat ID):"
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        val chatEt = EditText(this).apply {
            setText(Prefs.getChatId(this@MainActivity))
            hint = "مثال: 12345678"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(chatLabel)
        root.addView(chatEt)

        val topVal = Prefs.getCropTopPercent(this)
        val topLabel = TextView(this).apply {
            text = "برش بالای اسکرین‌شات: $topVal%"
            setPadding(0, (14 * density).toInt(), 0, 0)
        }
        val topSeek = SeekBar(this).apply {
            max = 35
            progress = topVal
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    topLabel.text = "برش بالای اسکرین‌شات: $p%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(topLabel)
        root.addView(topSeek)

        val bottomVal = Prefs.getCropBottomPercent(this)
        val bottomLabel = TextView(this).apply {
            text = "برش پایین اسکرین‌شات: $bottomVal%"
            setPadding(0, (10 * density).toInt(), 0, 0)
        }
        val bottomSeek = SeekBar(this).apply {
            max = 35
            progress = bottomVal
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    bottomLabel.text = "برش پایین اسکرین‌شات: $p%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(bottomLabel)
        root.addView(bottomSeek)

        val statusTv = TextView(this).apply {
            text = ""
            setPadding(0, (12 * density).toInt(), 0, (12 * density).toInt())
        }
        root.addView(statusTv)

        val saveBtn = Button(this).apply {
            text = "ذخیره تنظیمات"
            setOnClickListener {
                Prefs.setToken(this@MainActivity, tokenEt.text.toString())
                Prefs.setChatId(this@MainActivity, chatEt.text.toString())
                Prefs.setCropTopPercent(this@MainActivity, topSeek.progress)
                Prefs.setCropBottomPercent(this@MainActivity, bottomSeek.progress)
                statusTv.text = "تنظیمات ذخیره شد ✅"
            }
        }
        root.addView(saveBtn)

        val testBtn = Button(this).apply {
            text = "تست اتصال به ایتایار"
            setOnClickListener {
                val tk = tokenEt.text.toString().trim()
                Prefs.setToken(this@MainActivity, tk)
                statusTv.text = "در حال تست..."
                scope.launch {
                    val (_, msg) = EitaaUploader.testConnection(tk)
                    statusTv.text = msg
                }
            }
        }
        root.addView(testBtn)

        val startOverlayBtn = Button(this).apply {
            text = "🚀 شروع پنل شناور روی اینستاگرام"
            setOnClickListener {
                Prefs.setToken(this@MainActivity, tokenEt.text.toString())
                Prefs.setChatId(this@MainActivity, chatEt.text.toString())
                Prefs.setCropTopPercent(this@MainActivity, topSeek.progress)
                Prefs.setCropBottomPercent(this@MainActivity, bottomSeek.progress)

                val needed = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    needed.add(Manifest.permission.RECORD_AUDIO)
                }
                val storagePerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_VIDEO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, storagePerm)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    needed.add(storagePerm)
                }

                if (needed.isNotEmpty()) {
                    multiPermLauncher.launch(needed.toTypedArray())
                } else {
                    launchProjectionIfReady()
                }
            }
        }
        root.addView(startOverlayBtn)

        val stopOverlayBtn = Button(this).apply {
            text = "توقف پنل شناور"
            setOnClickListener {
                val i = Intent(this@MainActivity, FloatingOverlayService::class.java).apply {
                    action = FloatingOverlayService.ACTION_STOP
                }
                startService(i)
                statusTv.text = "پنل شناور بسته شد."
            }
        }
        root.addView(stopOverlayBtn)

        setContentView(ScrollView(this).apply { addView(root) })
        refreshAccessibilityButton()
    }

    override fun onResume() {
        super.onResume()
        refreshAccessibilityButton()
    }

    private fun refreshAccessibilityButton() {
        val active = StoryAccessibilityService.isEnabled()
        accStatusBtn?.text = if (active) {
            "✅ سرویس خواندن خودکار لینک فعال است"
        } else {
            "🔗 فعال‌سازی خواندن خودکار لینک استوری (کلیک کنید)"
        }
    }

    private fun launchProjectionIfReady() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "لطفاً مجوز «نمایش روی برنامه‌های دیگر» را فعال کنید و برگردید",
                Toast.LENGTH_LONG
            ).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(permIntent)
        } else {
            startActivity(Intent(this, ProjectionPermissionActivity::class.java))
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncomingShare(intent)
    }

    private fun handleIncomingShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val type = intent.type.orEmpty()
        if (type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (sharedText.contains("instagram.com", ignoreCase = true)) {
                Prefs.setLastStoryUrl(this, sharedText)
                Toast.makeText(this, "لینک استوری برای کپشن ذخیره شد ✅", Toast.LENGTH_SHORT).show()
            }
        } else if (type.startsWith("video/") || type.startsWith("image/")) {
            @Suppress("DEPRECATION")
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
            try {
                val ext = if (type.startsWith("video/")) "mp4" else "png"
                val out = File(cacheDir, "shared_media_${System.currentTimeMillis()}.$ext")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(out).use { output -> input.copyTo(output) }
                }
                if (out.exists() && out.length() > 0L) {
                    val i = Intent(this, CaptionSendActivity::class.java).apply {
                        putExtra("file_path", out.absolutePath)
                        putExtra("mime_type", if (type.startsWith("video/")) "video/mp4" else "image/png")
                    }
                    startActivity(i)
                }
            } catch (_: Exception) {
                Toast.makeText(this, "خواندن فایل اشتراک‌گذاری‌شده ناموفق بود.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
