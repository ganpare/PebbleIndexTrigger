package com.pebbleindex.trigger.webhook

import android.content.Context

/** アプリの動作モード。テスト = 疎通確認のみで何も送らない。本番 = 設定した Webhook URL へ送信する。 */
enum class AppMode { TEST, LIVE }

class AppSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("pebble_trigger", Context.MODE_PRIVATE)

    var mode: AppMode
        get() = if (prefs.getString(KEY_MODE, AppMode.TEST.name) == AppMode.LIVE.name) AppMode.LIVE else AppMode.TEST
        set(value) { prefs.edit().putString(KEY_MODE, value.name).apply() }

    var webhookUrl: String
        get() = prefs.getString(KEY_SERVER, DEFAULT_WEBHOOK_URL) ?: DEFAULT_WEBHOOK_URL
        set(value) {
            val normalized = value.trim().trimEnd('/')
            prefs.edit().putString(KEY_SERVER, normalized.ifBlank { DEFAULT_WEBHOOK_URL }).apply()
        }

    companion object {
        // 例示用のプレースホルダ。利用時は自分の Webhook エンドポイントの URL に書き換えること
        const val DEFAULT_WEBHOOK_URL: String = "http://192.168.0.2:8080/webhook"
        private const val KEY_MODE = "mode"
        private const val KEY_SERVER = "webhook_url"
    }
}
