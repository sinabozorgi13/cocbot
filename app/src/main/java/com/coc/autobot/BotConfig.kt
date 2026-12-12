package com.coc.autobot

import android.content.Context

data class BotSettings(
    val minGold: Int = 450000,
    val minElixir: Int = 450000,
    val minDark: Int = 3500,
    val deadBaseMinLoot: Int = 300000,
    val strategy: Int = 1
)

object BotConfig {
    private const val PREF_NAME = "coc_bot_prefs"

    fun save(context: Context, settings: BotSettings) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt("minGold", settings.minGold)
            .putInt("minElixir", settings.minElixir)
            .putInt("minDark", settings.minDark)
            .putInt("deadBaseMinLoot", settings.deadBaseMinLoot)
            .putInt("strategy", settings.strategy)
            .apply()
    }

    fun load(context: Context): BotSettings {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return BotSettings(
            minGold = sp.getInt("minGold", 450000),
            minElixir = sp.getInt("minElixir", 450000),
            minDark = sp.getInt("minDark", 3500),
            deadBaseMinLoot = sp.getInt("deadBaseMinLoot", 300000),
            strategy = sp.getInt("strategy", 1)
        )
    }
}
