package com.pebbleindex.trigger.ble

import com.pebbleindex.trigger.model.ButtonState

sealed class ButtonEvent {
    data class Down(val monoNanos: Long) : ButtonEvent()
    data class Up(
        val monoNanos: Long,
        val heldNanos: Long,
        /** OFFパケットを挟めない超高速連打を cnt 増加分から復元した推定クリック数 (通常 1、最大 3)。 */
        val estimatedClicks: Int = 1,
    ) : ButtonEvent()
}

/**
 * 録音ビットの ON/OFF からエッジだけを取り出す。
 * 同じ状態の連続受信は数えない。初回は UNKNOWN、タイムアウトで UNKNOWN へ戻し、
 * 推測でクリックを確定しない。
 * 素早い連打で OFF パケットを挟めなかった場合は、DOWN〜UP 間の collectionCount 増加分から
 * クリック数を推定する（1バイト wrap-around 対応）。
 */
class ButtonStateTracker(
    private val unknownTimeoutNanos: Long = 5_000_000_000L,
) {
    var state: ButtonState = ButtonState.UNKNOWN
        private set
    private var downNanos: Long = 0L
    private var downCollectionCount: Int? = null
    private var lastSeenNanos: Long = 0L

    fun onRecording(recording: Boolean, monoNanos: Long, collectionCount: Int? = null): ButtonEvent? {
        lastSeenNanos = monoNanos
        val next = if (recording) ButtonState.PRESSED else ButtonState.RELEASED
        if (next == state) return null
        val prev = state
        state = next
        return when {
            next == ButtonState.PRESSED -> {
                downNanos = monoNanos
                downCollectionCount = collectionCount
                ButtonEvent.Down(monoNanos)
            }
            next == ButtonState.RELEASED && prev == ButtonState.PRESSED -> {
                val startCnt = downCollectionCount
                downCollectionCount = null
                val delta = if (startCnt != null && collectionCount != null) {
                    (collectionCount - startCnt) and 0xFF
                } else {
                    1
                }
                val clicks = if (delta in 1..3) delta else 1
                ButtonEvent.Up(monoNanos, monoNanos - downNanos, estimatedClicks = clicks)
            }
            else -> null // UNKNOWN -> RELEASED はエッジとして扱わない
        }
    }

    /** パケットが途絶えたら UNKNOWN へ戻す。戻した場合は true。 */
    fun checkTimeout(monoNanos: Long): Boolean {
        if (state != ButtonState.UNKNOWN && monoNanos - lastSeenNanos > unknownTimeoutNanos) {
            state = ButtonState.UNKNOWN
            downCollectionCount = null
            return true
        }
        return false
    }

    /** 状態を UNKNOWN に戻す（ウェイク切替時など）。 */
    fun reset() {
        state = ButtonState.UNKNOWN
        downNanos = 0L
        downCollectionCount = null
        lastSeenNanos = 0L
    }
}
