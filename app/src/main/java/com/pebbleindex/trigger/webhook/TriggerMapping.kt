package com.pebbleindex.trigger.webhook

import com.pebbleindex.trigger.gesture.Gesture

/**
 * 解釈層: ジェスチャー -> 汎用トリガー名。
 * Android 側は物理入力名 (btn.single 等) だけを送り、
 * 受け取ったトリガーを何のアクションに割り付けるかは Webhook の受け側が決める。
 */
object TriggerMapping {
    const val SOURCE: String = "pebble:remote"
    const val DEVICE_NAME: String = "Pebble Index 01"
    const val DEVICE_PROFILE_ID: String = "pebble:default"

    fun triggerFor(gesture: Gesture): String? = when (gesture) {
        Gesture.SINGLE -> "btn.single"
        Gesture.DOUBLE -> "btn.double"
        Gesture.TRIPLE -> "btn.triple"
        Gesture.HOLD_START -> "btn.hold"
        Gesture.CLICK_THEN_HOLD -> "btn.click_hold"
        Gesture.EXTRA_LONG_HOLD -> "btn.extra_long_hold"
        Gesture.HOLD_END -> null // 長押しの開始側で割り付ける。終了は送らない
    }

    fun labelFor(gesture: Gesture): String = when (gesture) {
        Gesture.SINGLE -> "Pebble Index 01 Single (シングル)"
        Gesture.DOUBLE -> "Pebble Index 01 Double (ダブル)"
        Gesture.TRIPLE -> "Pebble Index 01 Triple (トリプル)"
        Gesture.HOLD_START -> "Pebble Index 01 Hold (長押し)"
        Gesture.CLICK_THEN_HOLD -> "Pebble Index 01 Click+Hold (クリック後長押し)"
        Gesture.EXTRA_LONG_HOLD -> "Pebble Index 01 Extra Long Hold (超長押し)"
        Gesture.HOLD_END -> "Pebble Index 01 Hold End"
    }

    /** Webhook へ送る JSON を組み立てる: {"trigger":...,"source":...,"gesture":...,"payload":{...}} */
    fun triggerEventJson(gesture: Gesture): String? {
        val trigger = triggerFor(gesture) ?: return null
        val payload = "{" +
            "\"label\":${jsonString(labelFor(gesture))}," +
            "\"deviceName\":${jsonString(DEVICE_NAME)}," +
            "\"deviceProfileId\":${jsonString(DEVICE_PROFILE_ID)}," +
            "\"rawValue\":${jsonString(gesture.name.lowercase())}" +
            "}"
        return "{\"trigger\":${jsonString(trigger)},\"source\":${jsonString(SOURCE)},\"gesture\":${jsonString(gesture.name)},\"payload\":$payload}"
    }

    fun jsonString(value: String): String {
        val out = StringBuilder()
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) out.append(String.format("\\u%04x", ch.code)) else out.append(ch)
            }
        }
        out.append('"')
        return out.toString()
    }
}
