package com.pebbleindex.trigger.service

import android.content.Context
import android.util.Log
import com.pebbleindex.trigger.gesture.Gesture
import java.text.SimpleDateFormat
import java.util.Date
import java.util.EnumMap
import java.util.Locale

/**
 * Foreground Service と画面で共有する実行時状態とログの置き場 (プロセス内シングルトン)。
 * ログは logcat とアプリ内ファイルにも残すので、画面が消えていても後から追える。
 */
object TriggerRuntime {
    @Volatile
    var scanning: Boolean = false
    var packetCount = 0
    var downCount = 0
    var upCount = 0
    var lastRssi: Int? = null
    var lastFlags: Int? = null
    var lastPacketAt: String = "-"
    val gestureCounts = EnumMap<Gesture, Int>(Gesture::class.java)

    private const val MAX_LOG_LINES = 300
    private val logLines = mutableListOf<String>()

    @Volatile
    var listener: ((String) -> Unit)? = null
    private var appContext: Context? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.JAPAN)

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun recentLogLines(): List<String> = synchronized(logLines) { logLines.toList() }

    fun reset() {
        packetCount = 0
        downCount = 0
        upCount = 0
        lastRssi = null
        lastFlags = null
        lastPacketAt = "-"
        gestureCounts.clear()
    }

    fun log(kind: String, detail: String) {
        Log.d("PebbleTrigger", "[$kind] $detail")
        val line = "${timeFmt.format(Date(System.currentTimeMillis()))} [$kind] $detail"
        synchronized(logLines) {
            logLines += line
            while (logLines.size > MAX_LOG_LINES) logLines.removeAt(0)
        }
        appContext?.let { ctx ->
            try {
                ctx.openFileOutput("pebble.log", Context.MODE_APPEND).bufferedWriter().use {
                    it.write("${System.currentTimeMillis()} [$kind] $detail\n")
                }
            } catch (_: Exception) {
            }
        }
        listener?.invoke(line)
    }
}
