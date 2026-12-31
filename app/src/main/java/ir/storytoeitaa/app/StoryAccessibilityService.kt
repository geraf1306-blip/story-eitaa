package ir.storytoeitaa.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class StoryAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: StoryAccessibilityService? = null

        @Volatile
        var lastDetectedUsername: String = ""

        fun isEnabled(): Boolean = instance != null
    }

    private val tokenRegex = Regex("""[a-zA-Z0-9][a-zA-Z0-9._]{1,29}""")
    private val timeOnlyRegex = Regex("""^\d+[smhdw]$""", RegexOption.IGNORE_CASE)
    private val digitsOnlyRegex = Regex("""^\d+$""")

    private val ignoredWords = setOf(
        "instagram", "reels", "reel", "story", "stories", "live", "sponsored",
        "ad", "ads", "close", "more", "options", "share", "send", "message",
        "reply", "mute", "unmute", "verified", "follow", "following", "audio",
        "original", "music", "highlight", "highlights", "profile", "picture",
        "photo", "video", "camera", "search", "home", "explore", "shop", "paid",
        "partnership", "see", "translation", "view", "all", "new", "just", "now"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.contains("instagram", ignoreCase = true)) {
            detectUsernameFromInstagram()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    private fun findInstagramRoot(): AccessibilityNodeInfo? {
        try {
            windows?.forEach { w ->
                val r = w.root
                if (r != null && r.packageName?.toString()?.contains("instagram", ignoreCase = true) == true) {
                    return r
                }
            }
        } catch (_: Exception) {
        }
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString()?.contains("instagram", ignoreCase = true) == true) {
            return active
        }
        return null
    }

    private fun extractCandidate(raw: String): String? {
        if (raw.isBlank()) return null
        val matches = tokenRegex.findAll(raw)
        for (m in matches) {
            val cand = m.value.trim('.')
            if (cand.length < 2) continue
            val lower = cand.lowercase()
            if (lower in ignoredWords) continue
            if (timeOnlyRegex.matches(lower)) continue
            if (digitsOnlyRegex.matches(lower)) continue
            return cand
        }
        return null
    }

    fun detectUsernameFromInstagram(): String {
        val root = findInstagramRoot() ?: return lastDetectedUsername

        val dm = resources.displayMetrics
        val topZoneLimit = (dm.heightPixels * 0.25f).toInt()
        val rect = Rect()

        var bestById: String? = null
        var bestTopText: String? = null
        var bestTopDesc: String? = null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < 350) {
            val node = queue.removeFirst()
            visited++

            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()

            val isHeaderId = id.contains("reel_viewer_title") ||
                id.contains("header_username") ||
                id.contains("row_feed_photo_profile_name") ||
                id.contains("username") ||
                id.contains("profile_name")

            if (isHeaderId) {
                val cand = extractCandidate(text) ?: extractCandidate(desc)
                if (cand != null) {
                    bestById = cand
                    break
                }
            }

            node.getBoundsInScreen(rect)
            if (rect.top in 0..topZoneLimit && rect.bottom > 0) {
                if (bestTopText == null && text.isNotEmpty()) {
                    val cand = extractCandidate(text)
                    if (cand != null) bestTopText = cand
                }
                if (bestTopDesc == null && desc.isNotEmpty()) {
                    val cand = extractCandidate(desc)
                    if (cand != null) bestTopDesc = cand
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        val found = bestById ?: bestTopText ?: bestTopDesc
        if (!found.isNullOrBlank()) {
            lastDetectedUsername = found
        }
        return lastDetectedUsername
    }
}
