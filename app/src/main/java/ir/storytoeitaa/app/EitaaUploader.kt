package ir.storytoeitaa.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object EitaaUploader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(token: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext false to "توکن ایتایار وارد نشده است."
        try {
            val encoded = URLEncoder.encode(token.trim(), "UTF-8")
            val req = Request.Builder()
                .url("https://eitaayar.ir/api/$encoded/getMe")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext false to "خطای سرور ایتایار (HTTP ${resp.code})"
                val json = JSONObject(body)
                if (json.optBoolean("ok", false)) {
                    true to "اتصال به ایتایار برقرار شد ✅"
                } else {
                    false to "توکن معتبر نیست یا ایتایار درخواست را رد کرد."
                }
            }
        } catch (e: Exception) {
            false to "خطا در اتصال: ${e.localizedMessage ?: "نامشخص"}"
        }
    }

    suspend fun sendFile(
        ctx: Context,
        file: File,
        mimeType: String,
        caption: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val token = Prefs.getToken(ctx)
        val chatId = Prefs.getChatId(ctx)
        if (token.isBlank() || chatId.isBlank()) {
            return@withContext false to "ابتدا در تنظیمات برنامه، توکن ایتایار و آیدی عددی کانال را وارد کنید."
        }
        if (!file.exists() || file.length() == 0L) {
            return@withContext false to "فایل خروجی خالی است یا پیدا نشد."
        }
        try {
            val encoded = URLEncoder.encode(token, "UTF-8")
            val safeName = file.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("chat_id", chatId)
                .addFormDataPart("caption", caption.take(1000))
                .addFormDataPart("file", safeName, file.asRequestBody(mimeType.toMediaType()))
                .build()

            val req = Request.Builder()
                .url("https://eitaayar.ir/api/$encoded/sendFile")
                .post(body)
                .build()

            client.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext false to "خطای ایتایار (HTTP ${resp.code})"
                }
                val json = JSONObject(respStr)
                if (json.optBoolean("ok", false)) {
                    true to "با موفقیت به ایتا ارسال شد ✅"
                } else {
                    false to "ایتایار ارسال را رد کرد. توکن، آیدی کانال و دسترسی ادمین را بررسی کنید."
                }
            }
        } catch (e: Exception) {
            false to "خطا در ارسال: ${e.localizedMessage ?: "نامشخص"}"
        }
    }
}
