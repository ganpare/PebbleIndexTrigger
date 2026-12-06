package com.pebbleindex.trigger.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context

/** スキャン設定プロファイル。画面ON/OFFでOS制約と取りこぼし対策を両立する。 */
enum class ScanProfile(val label: String) {
    /** 画面ON時: フィルタなし + LOW_LATENCY。コントローラAPCFによる重複間引きを回避し短押しを確実に拾う。 */
    SCREEN_ON_UNFILTERED("unfiltered+LOW_LATENCY"),

    /** 画面OFF時: 0x0EEA 全0マスクのハードウェアフィルタ + BALANCED。消灯下で継続し、押下検知で画面を起こす。 */
    SCREEN_OFF_WAKE_FILTER("mfr:0x0EEA+BALANCED"),
}

/** BLEスキャナ。画面ONはフィルタなし連続受信、画面OFFは録音ビット専用ハードウェアフィルタで待機。 */
class IndexBleScanner(context: Context) {
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private var scanner: BluetoothLeScanner? = null
    var callback: ScanCallback? = null

    var profile: ScanProfile = ScanProfile.SCREEN_ON_UNFILTERED

    @SuppressLint("MissingPermission")
    fun start(onResult: (ScanResult) -> Unit, onError: (Int) -> Unit) {
        val adapter = bluetoothManager?.adapter ?: return onError(-1)
        scanner = adapter.bluetoothLeScanner ?: return onError(-2)

        val filters: List<ScanFilter>?
        val scanMode: Int
        when (profile) {
            ScanProfile.SCREEN_ON_UNFILTERED -> {
                // 2026-12-06 実機検証: 0x0EEA 全0マスクのハードウェアフィルタ(APCF)を付けると
                // LOW_LATENCY でもコントローラ側で数秒単位のパケット間引きが発生した。
                // 画面ON時はフィルタなしで全パケットをリアルタイム受信する。
                filters = null
                scanMode = ScanSettings.SCAN_MODE_LOW_LATENCY
            }
            ScanProfile.SCREEN_OFF_WAKE_FILTER -> {
                // 2026-12-06 実機検証: payload[5] に 0x20 ビットマスクを掛けるとこの端末では
                // 1パケットも上がってこなかった。実績のある全0マスク (Company ID 一致) を使う。
                filters = listOf(
                    ScanFilter.Builder()
                        .setManufacturerData(
                            IndexAdvertisement.COMPANY_ID,
                            ByteArray(IndexAdvertisement.MIN_PAYLOAD_BYTES),
                            ByteArray(IndexAdvertisement.MIN_PAYLOAD_BYTES),
                        )
                        .build(),
                )
                scanMode = ScanSettings.SCAN_MODE_BALANCED
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setReportDelay(0L)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = onResult(result)
            override fun onScanFailed(errorCode: Int) = onError(errorCode)
        }
        callback = cb
        scanner?.startScan(filters, settings, cb)
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        callback?.let { scanner?.stopScan(it) }
        callback = null
    }
}
