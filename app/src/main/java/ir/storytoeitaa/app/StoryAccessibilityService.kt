package ir.storytoeitaa.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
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

    private val handler = Handler(Looper.getMainLooper())
    private val usernameRegex = Regex("""^[a-zA-Z0-9._]{2,30}$""")

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (!pkg.contains("instagram", ignoreCase = true)) return
        detectUsernameFromActiveWindow()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun detectUsernameFromActiveWindow(): String {
        val root = rootInActiveWindow ?: return lastDetectedUsername
        val pkg = root.packageName?.toString().orEmpty()
        if (!pkg.contains("instagram", ignoreCase = true)) return lastDetectedUsername

        val dm = resources.displayMetrics
        val topZoneLimit = (dm.heightPixels * 0.22f).toInt()
        val rect = Rect()

        var bestById: String? = null
        var bestTopText: String? = null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < 220) {
            val node = queue.removeFirst()
            visited++

            val text = node.text?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName?.lowercase().orEmpty()

            if (text.isNotEmpty() && !text.contains(" ")) {
                val candidate = text.removePrefix("@")
                if (usernameRegex.matches(candidate) &&
                    candidate.lowercase() !in setOf("instagram", "reels", "story", "stories", "live", "sponsored", "ad", "close")
                ) {
                    if (id.contains("reel_viewer_title") ||
                        id.contains("header_username") ||
                        id.contains("row_feed_photo_profile_name") ||
                        id.contains("username")
                    ) {
                        bestById = candidate
                        break
                    }
                    node.getBoundsInScreen(rect)
                    if (rect.top in 1..topZoneLimit && bestTopText == null) {
                        bestTopText = candidate
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        val found = bestById ?: bestTopText
        if (!found.isNullOrBlank()) {
            lastDetectedUsername = found
        }
        return lastDetectedUsername
    }

    /**
     * Automatically clicks Instagram Story Share/Send (or More) -> clicks "Copy link"
     * so the exact story URL is copied to clipboard without manual taps.
     */
    fun autoCopyStoryLink(onFinished: (username: String, clickedCopy: Boolean) -> Unit) {
        val detectedUser = detectUsernameFromActiveWindow()
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        if (root == null || !pkg.contains("instagram", ignoreCase = true)) {
            onFinished(detectedUser, false)
            return
        }

        // Step 1: Click Share/Send button (or More button)
        val shareNode = findShareOrMoreButton(root)
        if (shareNode == null) {
            onFinished(detectedUser, false)
            return
        }

        clickNodeOrParent(shareNode)

        // Step 2: Wait for bottom sheet and click "Copy link"
        handler.postDelayed({
            val copyNode = findCopyLinkInAllWindows()
            if (copyNode != null) {
                clickNodeOrParent(copyNode)
                handler.postDelayed({
                    // If bottom sheet is still open, close it cleanly
                    if (findCopyLinkInAllWindows() != null) {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    handler.postDelayed({
                        onFinished(detectedUser, true)
                    }, 180)
                }, 380)
            } else {
                // Retry once more in case sheet animated slowly
                handler.postDelayed({
                    val retryCopy = findCopyLinkInAllWindows()
                    if (retryCopy != null) {
                        clickNodeOrParent(retryCopy)
                        handler.postDelayed({
                            if (findCopyLinkInAllWindows() != null) {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                            }
                            handler.postDelayed({
                                onFinished(detectedUser, true)
                            }, 180)
                        }, 380)
                    } else {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        handler.postDelayed({
                            onFinished(detectedUser, false)
                        }, 200)
                    }
                }, 420)
            }
        }, 550)
    }

    private fun findShareOrMoreButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var shareFallback: AccessibilityNodeInfo? = null
        var moreFallback: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty() && visited < 260) {
            val node = queue.removeFirst()
            visited++

            val cls = node.className?.toString().orEmpty()
            val isEditText = cls.contains("EditText", ignoreCase = true)
            if (!isEditText) {
                val id = node.viewIdResourceName?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                val txt = node.text?.toString()?.lowercase().orEmpty()

                if (id.contains("toolbar_share") ||
                    id.contains("share_button") ||
                    id.contains("direct_share") ||
                    id.contains("story_share") ||
                    id.contains("send_button")
                ) {
                    return node
                }

                if ((desc == "share" || desc == "send" || desc.contains("share") ||
                        desc.contains("اشتراک") || desc == "ارسال" || txt == "ارسال") &&
                    !desc.contains("message") && !desc.contains("پیام")
                ) {
                    if (shareFallback == null) shareFallback = node
                }

                if (id.contains("reel_viewer_menu") ||
                    id.contains("menu_button") ||
                    desc == "more" || desc == "more options" || desc.contains("بیشتر")
                ) {
                    if (moreFallback == null) moreFallback = node
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        return shareFallback ?: moreFallback
    }

    private fun findCopyLinkInAllWindows(): AccessibilityNodeInfo? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots.add(it) }
        try {
            windows?.forEach { w ->
                w.root?.let { r ->
                    if (roots.none { it == r }) roots.add(r)
                }
            }
        } catch (_: Exception) {}

        var softMatch: AccessibilityNodeInfo? = null

        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 280) {
                val node = queue.removeFirst()
                visited++

                val txt = node.text?.toString()?.trim()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                val combined = "$txt $desc"

                if (combined.contains("copy link") ||
                    combined.contains("کپی لینک") ||
                    combined.contains("کپی پیوند") ||
                    combined.contains("رونوشت")
                ) {
                    return node
                }

                if (txt == "link" || desc == "link" || txt == "لینک" || txt == "پیوند") {
                    if (softMatch == null) softMatch = node
                }

                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.add(it) }
                }
            }
        }
        return softMatch
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
