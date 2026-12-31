package ir.storytoeitaa.app

import android.content.Context
import java.util.Calendar

object CaptionBuilder {

    fun toPersianDigits(input: String): String {
        val persian = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '0'..'9') sb.append(persian[ch - '0']) else sb.append(ch)
        }
        return sb.toString()
    }

    fun getTodayJalaliPersian(): String {
        val cal = Calendar.getInstance()
        val gy = cal.get(Calendar.YEAR)
        val gm = cal.get(Calendar.MONTH) + 1
        val gd = cal.get(Calendar.DAY_OF_MONTH)
        val (jy, jm, jd) = gregorianToJalali(gy, gm, gd)
        val formatted = String.format("%04d/%02d/%02d", jy, jm, jd)
        return toPersianDigits(formatted)
    }

    private fun gregorianToJalali(gyInput: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gyInput + 1 else gyInput
        var days = 355666 + (365 * gyInput) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + (days / 31)
            jd = 1 + (days % 31)
        } else {
            jm = 7 + ((days - 186) / 30)
            jd = 1 + ((days - 186) % 30)
        }
        return Triple(jy, jm, jd)
    }

    fun buildCaptionForUsername(usernameInput: String): String {
        val dateStr = getTodayJalaliPersian()
        val user = usernameInput.trim().removePrefix("@")
        return if (user.isNotBlank()) {
            "📌 استوری از صفحه www.instagram.com/$user\n🗓 تاریخ: $dateStr\n🔗 لینک استوری: https://www.instagram.com/stories/$user/"
        } else {
            "📌 استوری از صفحه www.instagram.com/\n🗓 تاریخ: $dateStr\n🔗 لینک استوری: https://www.instagram.com/stories/"
        }
    }

    fun buildDefaultCaption(ctx: Context, detectedUsername: String = ""): String {
        val user = detectedUsername.ifBlank { StoryAccessibilityService.lastDetectedUsername }
        return buildCaptionForUsername(user)
    }
}
