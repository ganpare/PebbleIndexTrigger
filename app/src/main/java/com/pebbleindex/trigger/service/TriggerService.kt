package com.pebbleindex.trigger.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.pebbleindex.trigger.MainActivity
import com.pebbleindex.trigger.ble.AdvertisementParser
import com.pebbleindex.trigger.ble.ButtonEvent
import com.pebbleindex.trigger.ble.ButtonStateTracker
import com.pebbleindex.trigger.ble.IndexAdvertisement
import com.pebbleindex.trigger.ble.IndexBleScanner
import com.pebbleindex.trigger.ble.ScanProfile
import com.pebbleindex.trigger.webhook.AppSettings
import com.pebbleindex.trigger.gesture.GestureRecognizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * BLEスキャンを担う Foreground Service (種別: connectedDevice)。
 * - 画面ON時: フィルタなし + LOW_LATENCY で短押し〜長押しを高精度に判定。
 * - 画面OFF時: 録音ビット(0x20)専用ハードウェアフィルタ + BALANCED で待機し、
 *   1回目の押下を検知したら画面を起こしてバイブで通知 → 画面ON高精度スキャンへ自動移行する。
 */
class TriggerService : Service() {
    private var scanner: IndexBleScanner? = null
    private val tracker = ButtonStateTracker()
    private val recognizer = GestureRecognizer()
    private lateinit var dispatcher: GestureDispatcher
    private val handler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.JAPAN)
    private var lastAdvFlags: Int = -1
    private var lastAdvCnt: Int = -1
    private var desiredProfile: ScanProfile = ScanProfile.SCREEN_ON_UNFILTERED
    private var screenReceiver: BroadcastReceiver? = null
    private var lastWakeTriggeredNanos: Long = 0L
    private var ignorePressAfterWakeUntilNanos: Long = 0L
    private var lastScreenOffAdvNanos: Long = 0L
    private var screenOffEnteredNanos: Long = 0L

    private val ticker = object : Runnable {
        override fun run() {
            // ScanResult.timestampNanos は elapsedRealtime 系。ticker も揃える (混在バグの再発防止)。
            val now = SystemClock.elapsedRealtimeNanos()
            if (desiredProfile == ScanProfile.SCREEN_ON_UNFILTERED) {
                if (tracker.checkTimeout(now)) TriggerRuntime.log("STATE", "timeout -> UNKNOWN")
                recognizer.onTick(now).forEach { dispatcher.onGesture(it.gesture) }
            }
            handler.postDelayed(this, 100)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TriggerRuntime.init(this)
        dispatcher = GestureDispatcher(this)
        createNotificationChannel()
        desiredProfile = if (isScreenInteractive()) {
            ScanProfile.SCREEN_ON_UNFILTERED
        } else {
            ScanProfile.SCREEN_OFF_WAKE_FILTER
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON ->
                        applyScanProfile(ScanProfile.SCREEN_ON_UNFILTERED, "screen-on")
                    Intent.ACTION_SCREEN_OFF ->
                        applyScanProfile(ScanProfile.SCREEN_OFF_WAKE_FILTER, "screen-off")
                }
            }
        }
        registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
        )
        screenReceiver = receiver
    }

    private fun isScreenInteractive(): Boolean =
        getSystemService(PowerManager::class.java)?.isInteractive ?: true

    /** 画面ON/OFFに追従してスキャンプロファイルを切り替える (FGSは維持したままスキャナのみ再起動)。 */
    private fun applyScanProfile(profile: ScanProfile, reason: String) {
        if (!TriggerRuntime.scanning || profile == desiredProfile) return
        desiredProfile = profile
        tracker.reset()
        recognizer.reset()
        lastAdvFlags = -1
        lastAdvCnt = -1
        lastScreenOffAdvNanos = 0L
        if (profile == ScanProfile.SCREEN_OFF_WAKE_FILTER) {
            screenOffEnteredNanos = SystemClock.elapsedRealtimeNanos()
        }
        TriggerRuntime.log("SCAN", "profile -> ${profile.label} ($reason)")
        restartScannerOnly()
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenAndVibrate(monoNanos: Long, reason: String) {
        // 連続パケットによる多重ウェイクを 2 秒間抑止
        if (monoNanos - lastWakeTriggeredNanos < 2_000_000_000L) return
        lastWakeTriggeredNanos = monoNanos
        // ウェイクに使った1回目の押下を画面ON直後の操作として誤爆させない
        ignorePressAfterWakeUntilNanos = monoNanos + 2_500_000_000L
        tracker.reset()
        recognizer.reset()
        TriggerRuntime.log("WAKE", "$reason -> waking screen")
        try {
            val pm = getSystemService(PowerManager::class.java)
            val wl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "PebbleTrigger:Wake",
            )
            wl?.acquire(5_000L)
        } catch (e: Exception) {
            TriggerRuntime.log("WAKE", "wakeLock failed: ${e.message}")
        }
        try {
            val effect = VibrationEffect.createOneShot(70L, VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(effect)
            }
        } catch (e: Exception) {
            TriggerRuntime.log("WAKE", "vibrate failed: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopScanning()
                stopSelf()
                START_NOT_STICKY
            }
            else -> {
                startScanning()
                START_STICKY
            }
        }
    }

    private fun startScanning() {
        if (TriggerRuntime.scanning) return
        startForegroundCompat()
        desiredProfile = if (isScreenInteractive()) {
            ScanProfile.SCREEN_ON_UNFILTERED
        } else {
            ScanProfile.SCREEN_OFF_WAKE_FILTER
        }
        TriggerRuntime.scanning = true
        handler.post(ticker)
        startScannerInstance()
    }

    private fun restartScannerOnly() {
        scanner?.stop()
        scanner = null
        startScannerInstance()
    }

    private fun startScannerInstance() {
        val activeProfile = desiredProfile
        val s = IndexBleScanner(this)
        s.profile = activeProfile
        scanner = s
        s.start(
            onResult = { result ->
                val record = result.scanRecord ?: return@start
                val mono = result.timestampNanos
                record.manufacturerSpecificData?.let { msd ->
                    for (i in 0 until msd.size()) {
                        if (msd.keyAt(i) != IndexAdvertisement.COMPANY_ID) continue
                        val parsed = AdvertisementParser.parse(msd.keyAt(i), msd.valueAt(i)) ?: continue
                        TriggerRuntime.packetCount++
                        val advChanged = parsed.flags != lastAdvFlags ||
                            parsed.truncatedCollectionCount != lastAdvCnt
                        if (advChanged) {
                            lastAdvFlags = parsed.flags
                            lastAdvCnt = parsed.truncatedCollectionCount
                        }
                        TriggerRuntime.lastRssi = result.rssi
                        TriggerRuntime.lastFlags = parsed.flags
                        TriggerRuntime.lastPacketAt = timeFmt.format(Date(System.currentTimeMillis()))
                        if (advChanged) TriggerRuntime.log(
                            "ADV",
                            "rssi=${result.rssi} company=0x%04X fp=%08X cnt=%d flags=0x%02X rec=%s raw=%s".format(
                                parsed.companyId, parsed.fingerprint,
                                parsed.truncatedCollectionCount, parsed.flags,
                                parsed.recording, parsed.rawPayloadHex,
                            ),
                        )

                        // 画面OFF待機中: 1回目の押下はウェイク専用にし、画面を起こして終了。
                        // 録音ビット(0x20)が取れた場合は即ウェイク。短押し等で0x20を逃しても、
                        // 解放後の3秒高速Advertisingバースト(2秒以内に連続受信)を検知して確実に起こす。
                        if (desiredProfile == ScanProfile.SCREEN_OFF_WAKE_FILTER) {
                            val deltaMs = if (lastScreenOffAdvNanos > 0L) {
                                (mono - lastScreenOffAdvNanos) / 1_000_000L
                            } else {
                                -1L
                            }
                            lastScreenOffAdvNanos = mono
                            if (parsed.recording) {
                                wakeScreenAndVibrate(mono, "screen-off recording(0x20)")
                            } else if (deltaMs in 1L..2_000L && mono - screenOffEnteredNanos > 2_500_000_000L) {
                                wakeScreenAndVibrate(mono, "screen-off release-burst(dt=${deltaMs}ms)")
                            }
                            continue
                        }

                        // ウェイク押下の残り(押しっぱなし分)を一度離すまでスキップ
                        if (ignorePressAfterWakeUntilNanos > 0L) {
                            if (!parsed.recording || mono >= ignorePressAfterWakeUntilNanos) {
                                ignorePressAfterWakeUntilNanos = 0L
                            } else {
                                continue
                            }
                        }

                        when (val ev = tracker.onRecording(parsed.recording, mono, parsed.truncatedCollectionCount)) {
                            is ButtonEvent.Down -> {
                                TriggerRuntime.downCount++
                                TriggerRuntime.log("EDGE", "DOWN")
                                recognizer.onDown(mono)
                            }
                            is ButtonEvent.Up -> {
                                TriggerRuntime.upCount++
                                val clickNote = if (ev.estimatedClicks > 1) " clicks=${ev.estimatedClicks}(cnt)" else ""
                                TriggerRuntime.log("EDGE", "UP heldMs=${ev.heldNanos / 1_000_000}$clickNote")
                                recognizer.onUp(mono, ev.estimatedClicks).forEach { dispatcher.onGesture(it.gesture) }
                            }
                            null -> Unit
                        }
                    }
                }
            },
            onError = { code -> TriggerRuntime.log("SCAN", "failed code=$code") },
        )
        TriggerRuntime.log(
            "SCAN",
            "start (foreground service) profile=${activeProfile.label} mode=${AppSettings(this).mode}",
        )
    }

    private fun stopScanning() {
        scanner?.stop()
        scanner = null
        handler.removeCallbacks(ticker)
        tracker.reset()
        recognizer.reset()
        if (TriggerRuntime.scanning) {
            TriggerRuntime.scanning = false
            TriggerRuntime.log("SCAN", "stop (foreground service)")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        screenReceiver?.let { unregisterReceiver(it) }
        screenReceiver = null
        stopScanning()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TriggerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Pebble Index Trigger")
            .setContentText("IndexのAdvertisingをスキャン中")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "停止",
                    stopIntent,
                ).build(),
            )
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "スキャン状態", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    companion object {
        const val ACTION_START = "com.pebbleindex.trigger.action.START"
        const val ACTION_STOP = "com.pebbleindex.trigger.action.STOP"
        private const val CHANNEL_ID = "scan_status"
        private const val NOTIF_ID = 1

        fun startIntent(context: Context): Intent =
            Intent(context, TriggerService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent =
            Intent(context, TriggerService::class.java).setAction(ACTION_STOP)
    }
}
