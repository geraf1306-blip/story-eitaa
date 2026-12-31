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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

class CaptionSendActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "ارسال به ایتا"

        val filePath = intent.getStringExtra("file_path").orEmpty()
        val mimeType = intent.getStringExtra("mime_type") ?: "image/png"
        val file = File(filePath)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val infoTv = TextView(this).apply {
            text = if (mimeType.startsWith("video")) {
                "🎥 ویدیوی استوری در گالری ذخیره شد.\nکپشن را بررسی/ویرایش کنید و بفرستید:"
            } else {
                "📸 اسکرین‌شات استوری در گالری ذخیره شد.\nکپشن را بررسی/ویرایش کنید و بفرستید:"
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

        val statusTv = TextView(this).apply {
            text = ""
            textSize = 13f
            setPadding(0, 12, 0, 12)
        }
        root.addView(statusTv)

        val sendBtn = Button(this).apply {
            text = "ارسال به کانال ایتا"
        }
        val closeBtn = Button(this).apply {
            text = "بستن (فقط ذخیره در گالری)"
            setOnClickListener { finish() }
        }

        sendBtn.setOnClickListener {
            sendBtn.isEnabled = false
            statusTv.text = "در حال ارسال به ایتایار..."
            scope.launch {
                val (ok, msg) = EitaaUploader.sendFile(
                    this@CaptionSendActivity,
                    file,
                    mimeType,
                    captionEt.text.toString()
                )
                statusTv.text = msg
                sendBtn.isEnabled = true
                if (ok) {
                    Toast.makeText(this@CaptionSendActivity, msg, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }

        root.addView(sendBtn)
        root.addView(closeBtn)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }
}
