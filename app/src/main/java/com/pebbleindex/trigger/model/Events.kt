package com.pebbleindex.trigger.model

/** 1件の受信/判定ログ。実機検証ではこの内容をそのまま証跡として使う。 */
data class LogEntry(
    val wallTimeMs: Long,
    val monoNanos: Long,
    val kind: String,
    val detail: String,
)

enum class ButtonState { UNKNOWN, PRESSED, RELEASED }
