package ir.storytoeitaa.app

import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class CaptionSendActivity : AppCompatActivity() {

    companion object {
        private val bgScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "ارسال به ایتا"

        val filePath = intent.getStringExtra("file_path").orEmpty()
        val mimeType = intent.getStringExtra("mime_type") ?: "video/mp4"
        val file = File(filePath)
        val appCtx = applicationContext

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val infoTv = TextView(this).apply {
            text = if (mimeType.startsWith("video")) {
                "🎥 ویدیو آماده ارسال به ایتا:"
            } else {
                "📸 تصویر آماده ارسال به ایتا:"
            }
            textSize = 14f
        }
        root.addView(infoTv)

        val captionEt = EditText(this).apply {
            setText(CaptionBuilder.buildDefaultCaption(this@CaptionSendActivity))
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textSize = 14f
        }
        root.addView(captionEt)

        val sendBtn = Button(this).apply {
            text = "ارسال به کانال ایتا"
        }
        val closeBtn = Button(this).apply {
            text = "بستن"
            setOnClickListener { finish() }
        }

        sendBtn.setOnClickListener {
            val captionText = captionEt.text.toString()
            Toast.makeText(appCtx, "در حال ارسال به ایتا در پس‌زمینه...", Toast.LENGTH_SHORT).show()
            finish()
            bgScope.launch {
                val (_, msg) = EitaaUploader.sendFile(appCtx, file, mimeType, captionText)
                Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show()
            }
        }

        root.addView(sendBtn)
        root.addView(closeBtn)

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
