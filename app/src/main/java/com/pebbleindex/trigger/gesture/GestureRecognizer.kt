package com.pebbleindex.trigger.gesture

/**
 * ジェスチャー解釈層。閾値は引継ぎ資料の候補値で、実測で調整する前提（固定しない）。
 * 時間は単調時計（ナノ秒）で扱う。
 */
data class GestureConfig(
    val multiClickWindowNanos: Long = 2_500_000_000L, // 2.5秒内の立ち上がりを数える（参考実装）
    val holdThresholdNanos: Long = 800_000_000L,      // これ以上押下で長押し
    val extraLongHoldNanos: Long = 3_000_000_000L,    // 任意: 超長押し
    val singleConfirmDelayNanos: Long = 900_000_000L, // SINGLE確定までの待ち（応答性とトレードオフ）
)

enum class Gesture {
    SINGLE, DOUBLE, TRIPLE, HOLD_START, HOLD_END, CLICK_THEN_HOLD, EXTRA_LONG_HOLD
}

data class GestureEvent(val gesture: Gesture, val monoNanos: Long)

class GestureRecognizer(private val config: GestureConfig = GestureConfig()) {
    private var clickCount = 0
    private var firstClickNanos = 0L
    private var pendingSingleDeadline: Long? = null
    private var currentDownNanos: Long? = null
    private var holdFired = false
    private var extraLongFired = false
    private var clickThenHoldCandidate = false

    fun onDown(monoNanos: Long): List<GestureEvent> {
        // 前回クリック列の窓を過ぎていたらリセット
        if (clickCount > 0 && monoNanos - firstClickNanos > config.multiClickWindowNanos) {
            clickCount = 0
            pendingSingleDeadline = null
        }
        clickThenHoldCandidate = clickCount > 0
        if (clickCount == 0) firstClickNanos = monoNanos
        currentDownNanos = monoNanos
        holdFired = false
        extraLongFired = false
        return emptyList()
    }

    fun onUp(monoNanos: Long, clickIncrement: Int = 1): List<GestureEvent> {
        val down = currentDownNanos ?: return emptyList()
        currentDownNanos = null
        val held = monoNanos - down
        val out = mutableListOf<GestureEvent>()
        if (holdFired) {
            out += GestureEvent(Gesture.HOLD_END, monoNanos)
            clickCount = 0
            pendingSingleDeadline = null
            return out
        }
        if (held < config.holdThresholdNanos) {
            clickCount += clickIncrement.coerceAtLeast(1)
            pendingSingleDeadline = monoNanos + config.singleConfirmDelayNanos
        }
        return out
    }

    /** 画面切替やウェイク時に進行中の判定状態をクリアする。 */
    fun reset() {
        clickCount = 0
        firstClickNanos = 0L
        pendingSingleDeadline = null
        currentDownNanos = null
        holdFired = false
        extraLongFired = false
        clickThenHoldCandidate = false
    }

    /** 定期的に呼ぶ。長押し開始と SINGLE/DOUBLE/TRIPLE の確定を行う。 */
    fun onTick(monoNanos: Long): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        val down = currentDownNanos
        if (down != null) {
            val held = monoNanos - down
            if (!holdFired && held >= config.holdThresholdNanos) {
                holdFired = true
                out += GestureEvent(
                    if (clickThenHoldCandidate) Gesture.CLICK_THEN_HOLD else Gesture.HOLD_START,
                    monoNanos,
                )
                if (clickThenHoldCandidate) {
                    // CLICK_THEN_HOLD は HOLD として継続扱いにする
                    clickCount = 0
                    pendingSingleDeadline = null
                }
            }
            if (holdFired && !extraLongFired && held >= config.extraLongHoldNanos) {
                extraLongFired = true
                out += GestureEvent(Gesture.EXTRA_LONG_HOLD, monoNanos)
            }
            return out
        }
        val deadline = pendingSingleDeadline
        if (deadline != null && monoNanos >= deadline && clickCount > 0) {
            out += GestureEvent(
                when (clickCount) {
                    1 -> Gesture.SINGLE
                    2 -> Gesture.DOUBLE
                    else -> Gesture.TRIPLE
                },
                monoNanos,
            )
            clickCount = 0
            pendingSingleDeadline = null
        }
        return out
    }
}
