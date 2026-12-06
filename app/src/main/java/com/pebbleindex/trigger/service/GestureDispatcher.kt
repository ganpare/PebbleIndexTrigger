package com.pebbleindex.trigger.service

import android.content.Context
import com.pebbleindex.trigger.webhook.AppMode
import com.pebbleindex.trigger.webhook.AppSettings
import com.pebbleindex.trigger.webhook.WebhookClient
import com.pebbleindex.trigger.webhook.TriggerMapping
import com.pebbleindex.trigger.gesture.Gesture

/** ジェスチャー確定時の分岐。テストでは数えるだけ、本番では Webhook へ生トリガーを送る。 */
class GestureDispatcher(context: Context) {
    private val settings = AppSettings(context)
    private val triggerClient = WebhookClient()

    fun onGesture(gesture: Gesture, manual: Boolean = false) {
        TriggerRuntime.gestureCounts[gesture] = (TriggerRuntime.gestureCounts[gesture] ?: 0) + 1
        val trigger = TriggerMapping.triggerFor(gesture)
        if (settings.mode == AppMode.TEST) {
            TriggerRuntime.log(
                "TEST",
                "caught ${gesture.name} trigger=$trigger（送信しない）${if (manual) " [manual]" else ""}",
            )
            return
        }
        val body = TriggerMapping.triggerEventJson(gesture) ?: run {
            TriggerRuntime.log("GESTURE", "${gesture.name}（送信対象外）")
            return
        }
        TriggerRuntime.log("SEND", "$body -> ${settings.webhookUrl}")
        triggerClient.send(settings.webhookUrl, body) { status, error ->
            when {
                error != null -> TriggerRuntime.log("SEND", "failed: $error")
                status == 400 -> TriggerRuntime.log("SEND", "HTTP 400 (webhook endpoint rejected trigger=$trigger)")
                status in 200..299 -> TriggerRuntime.log("SEND", "HTTP $status dispatched trigger=$trigger")
                else -> TriggerRuntime.log("SEND", "HTTP $status trigger=$trigger")
            }
        }
    }
}
