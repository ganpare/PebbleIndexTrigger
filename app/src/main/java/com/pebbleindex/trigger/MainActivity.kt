package com.pebbleindex.trigger

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.pebbleindex.trigger.webhook.AppMode
import com.pebbleindex.trigger.webhook.AppSettings
import com.pebbleindex.trigger.gesture.Gesture
import com.pebbleindex.trigger.service.GestureDispatcher
import com.pebbleindex.trigger.service.TriggerRuntime
import com.pebbleindex.trigger.service.TriggerService

/**
 * 操作・表示画面。スキャン実体は TriggerService (Foreground Service) が持ち、
 * この画面は TriggerRuntime の状態を表示し、開始/停止とモード切替だけを行う。
 * - テストモード（疎通確認）: パケット/エッジ/ジェスチャーを数えて表示するだけ。サーバーへは何も送らない。
 * - 本番モード: 判定したジェスチャーを生トリガーとして Webhook へ送る。
 */
class MainActivity : Activity() {
    private lateinit var logView: TextView
    private lateinit var statusView: TextView
    private lateinit var statsView: TextView
    private lateinit var modeButton: Button
    private lateinit var serverField: EditText
    private lateinit var settings: AppSettings
    private lateinit var dispatcher: GestureDispatcher
    private val uiHandler = Handler(Looper.getMainLooper())

    private val uiTicker = object : Runnable {
        override fun run() {
            refreshStatus()
            refreshStats()
            uiHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TriggerRuntime.init(this)
        settings = AppSettings(this)
        dispatcher = GestureDispatcher(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusView = TextView(this).apply { text = "停止中" }
        modeButton = Button(this).apply {
            setOnClickListener {
                settings.mode = if (settings.mode == AppMode.TEST) AppMode.LIVE else AppMode.TEST
                refreshModeLabel()
                TriggerRuntime.log("MODE", "-> ${settings.mode}")
            }
        }
        serverField = EditText(this).apply {
            setText(settings.webhookUrl)
            setSingleLine(true)
            hint = "Webhook URL"
        }
        val saveServerBtn = Button(this).apply {
            text = "Webhook URL保存"
            setOnClickListener {
                settings.webhookUrl = serverField.text.toString()
                serverField.setText(settings.webhookUrl)
                TriggerRuntime.log("MODE", "webhook=${settings.webhookUrl}")
            }
        }
        val startBtn = Button(this).apply {
            text = "スキャン開始"
            setOnClickListener { ensurePermissionThenStart() }
        }
        val stopBtn = Button(this).apply {
            text = "スキャン停止"
            setOnClickListener { startService(TriggerService.stopIntent(this@MainActivity)) }
        }
        val manualBtn = Button(this).apply {
            text = "btn.single を手動送信（本番モードのみ送信）"
            setOnClickListener { dispatcher.onGesture(Gesture.SINGLE, manual = true) }
        }
        val resetBtn = Button(this).apply {
            text = "カウンタリセット"
            setOnClickListener {
                TriggerRuntime.reset()
                TriggerRuntime.log("TEST", "counters reset")
                refreshStats()
            }
        }
        statsView = TextView(this)
        logView = TextView(this).apply {
            movementMethod = ScrollingMovementMethod()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        root.addView(statusView); root.addView(modeButton); root.addView(serverField)
        root.addView(saveServerBtn); root.addView(startBtn); root.addView(stopBtn)
        root.addView(manualBtn); root.addView(resetBtn); root.addView(statsView); root.addView(logView)
        setContentView(root)
        refreshModeLabel()
        refreshStatus()
        refreshStats()
    }

    override fun onResume() {
        super.onResume()
        logView.text = TriggerRuntime.recentLogLines().joinToString("\n") + "\n"
        TriggerRuntime.listener = { line ->
            runOnUiThread { logView.append(line + "\n") }
        }
        uiHandler.post(uiTicker)
    }

    override fun onPause() {
        TriggerRuntime.listener = null
        uiHandler.removeCallbacks(uiTicker)
        super.onPause()
    }

    private fun refreshModeLabel() {
        modeButton.text = if (settings.mode == AppMode.TEST) {
            "モード: テスト（疎通確認・送信しない）— タップで本番へ"
        } else {
            "モード: 本番（Webhookへ送信）— タップでテストへ"
        }
    }

    private fun refreshStatus() {
        statusView.text = if (TriggerRuntime.scanning) "スキャン中（Foreground Service）" else "停止中"
    }

    private fun refreshStats() {
        val counts = Gesture.entries.joinToString(" ") {
            "${it.name}=${TriggerRuntime.gestureCounts[it] ?: 0}"
        }
        statsView.text = "受信=${TriggerRuntime.packetCount} DOWN=${TriggerRuntime.downCount} " +
            "UP=${TriggerRuntime.upCount} RSSI=${TriggerRuntime.lastRssi ?: "-"} " +
            "flags=${TriggerRuntime.lastFlags?.let { "0x%02X".format(it) } ?: "-"} " +
            "最終受信=${TriggerRuntime.lastPacketAt}\n$counts"
    }

    private fun ensurePermissionThenStart() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed += Manifest.permission.BLUETOOTH_SCAN
            }
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), 1)
            return
        }
        startForegroundService(TriggerService.startIntent(this))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        // POST_NOTIFICATIONS の拒否はスキャン開始を妨げない (通知が抑制されるだけ)
        val deniedCore = perms.zip(results.toList()).any {
            it.first != Manifest.permission.POST_NOTIFICATIONS &&
                it.second != PackageManager.PERMISSION_GRANTED
        }
        if (results.isNotEmpty() && !deniedCore) {
            startForegroundService(TriggerService.startIntent(this))
        } else {
            TriggerRuntime.log(
                "PERM",
                "denied: " + perms.zip(results.toList()).joinToString { "${it.first}=${it.second}" },
            )
        }
    }
}
