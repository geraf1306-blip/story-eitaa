package ir.storytoeitaa.app

import android.content.ClipboardManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CaptionBuilder {
    private val storyRegex = Regex("""https?://(?:www\.)?instagram\.com/stories/([^/?#]+)/(\d+)""", RegexOption.IGNORE_CASE)
    private val profileRegex = Regex("""https?://(?:www\.)?instagram\.com/([^/?#]+)""", RegexOption.IGNORE_CASE)

    fun extractUrlFromClipboardOrSaved(ctx: Context): String {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
            if (clipText.contains("instagram.com", ignoreCase = true)) {
                Prefs.setLastStoryUrl(ctx, clipText)
                return clipText
            }
        } catch (_: Exception) {
        }
        return Prefs.getLastStoryUrl(ctx)
    }

    fun buildDefaultCaption(ctx: Context): String {
        val rawUrl = extractUrlFromClipboardOrSaved(ctx)
        val dateStr = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date())

        val storyMatch = storyRegex.find(rawUrl)
        if (storyMatch != null) {
            val username = storyMatch.groupValues[1]
            val storyId = storyMatch.groupValues[2]
            val cleanStoryUrl = "https://www.instagram.com/stories/$username/$storyId/"
            return "📌 استوری از صفحه www.instagram.com/$username\n🗓 تاریخ: $dateStr\n🔗 لینک استوری: $cleanStoryUrl"
        }

        val profileMatch = profileRegex.find(rawUrl)
        val username = profileMatch?.groupValues?.get(1)?.takeIf {
            it !in setOf("stories", "p", "reel", "reels", "explore")
        } ?: "USERNAME"

        val linkLine = if (rawUrl.isNotBlank()) rawUrl else "https://www.instagram.com/stories/$username/"
        return "📌 استوری از صفحه www.instagram.com/$username\n🗓 تاریخ: $dateStr\n🔗 لینک استوری: $linkLine"
    }
}
