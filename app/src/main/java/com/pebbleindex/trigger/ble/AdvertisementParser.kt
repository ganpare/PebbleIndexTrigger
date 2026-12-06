package com.pebbleindex.trigger.ble

import java.util.UUID

/**
 * Pebble Index 01 の BLE Advertising (Manufacturer Specific Data) 解析。
 *
 * 手掛かりは ericmigi/index01-detector の main.swift（参考実装であり固定仕様とは断定しない）。
 * Android の ScanRecord.getManufacturerSpecificData() は Company ID をキー、
 * 残りの payload を値として返すため、CoreBluetooth 側のような先頭2バイト除去は行わない。
 */
object IndexAdvertisement {
    val SERVICE_UUID: UUID = UUID.fromString("607B5C9B-3700-4E94-F44A-2DF900BCB0C3")
    const val FLAG_DARK: Int = 0x08
    const val FLAG_HAS_DEBUG_INFO: Int = 0x10
    const val FLAG_RECORDING: Int = 0x20
    const val FLAG_NEEDS_SERVICING: Int = 0x40
    const val FLAG_MOVING: Int = 0x80
    const val MIN_PAYLOAD_BYTES: Int = 6
    /** Manufacturer Data の Company ID。独立スキャンによる実測で確認した値 */
    const val COMPANY_ID: Int = 0x0EEA
}

data class ParsedAdvertisement(
    val companyId: Int,
    val fingerprint: Long,
    val truncatedCollectionCount: Int,
    val flags: Int,
    val rawPayloadHex: String,
) {
    val recording: Boolean get() = flags and IndexAdvertisement.FLAG_RECORDING != 0
}

object AdvertisementParser {
    /** payload が 6 バイト未満なら破棄（null）。 */
    fun parse(companyId: Int, payload: ByteArray?): ParsedAdvertisement? {
        if (payload == null || payload.size < IndexAdvertisement.MIN_PAYLOAD_BYTES) return null
        val fingerprint = (payload[0].toLong() and 0xFF) or
            ((payload[1].toLong() and 0xFF) shl 8) or
            ((payload[2].toLong() and 0xFF) shl 16) or
            ((payload[3].toLong() and 0xFF) shl 24)
        return ParsedAdvertisement(
            companyId = companyId,
            fingerprint = fingerprint,
            truncatedCollectionCount = payload[4].toInt() and 0xFF,
            flags = payload[5].toInt() and 0xFF,
            rawPayloadHex = payload.joinToString(" ") { "%02X".format(it) },
        )
    }
}
