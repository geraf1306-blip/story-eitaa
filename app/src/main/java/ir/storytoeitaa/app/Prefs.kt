package ir.storytoeitaa.app

import android.content.Context

object Prefs {
    private const val NAME = "story_to_eitaa_prefs"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getToken(ctx: Context): String = sp(ctx).getString("eitaaToken", "")?.trim() ?: ""
    fun setToken(ctx: Context, v: String) = sp(ctx).edit().putString("eitaaToken", v.trim()).apply()

    fun getChatId(ctx: Context): String = sp(ctx).getString("eitaaChatId", "")?.trim() ?: ""
    fun setChatId(ctx: Context, v: String) = sp(ctx).edit().putString("eitaaChatId", v.trim()).apply()

    fun getCropTopPercent(ctx: Context): Int = sp(ctx).getInt("cropTopPercent", 4)
    fun setCropTopPercent(ctx: Context, v: Int) = sp(ctx).edit().putInt("cropTopPercent", v.coerceIn(0, 35)).apply()

    fun getCropBottomPercent(ctx: Context): Int = sp(ctx).getInt("cropBottomPercent", 6)
    fun setCropBottomPercent(ctx: Context, v: Int) = sp(ctx).edit().putInt("cropBottomPercent", v.coerceIn(0, 35)).apply()

    fun getLastStoryUrl(ctx: Context): String = sp(ctx).getString("lastStoryUrl", "") ?: ""
    fun setLastStoryUrl(ctx: Context, v: String) = sp(ctx).edit().putString("lastStoryUrl", v.trim()).apply()
}
