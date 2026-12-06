package com.pebbleindex.trigger

import com.pebbleindex.trigger.ble.AdvertisementParser
import com.pebbleindex.trigger.ble.ButtonEvent
import com.pebbleindex.trigger.ble.ButtonStateTracker
import com.pebbleindex.trigger.gesture.Gesture
import com.pebbleindex.trigger.gesture.GestureRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserAndGestureTest {
    @Test fun parse_recordingBit() {
        val payload = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x07, 0x20)
        val p = AdvertisementParser.parse(0x1234, payload)
        assertNotNull(p); assertTrue(p!!.recording)
        assertEquals(0x04030201L, p.fingerprint)
        assertEquals(7, p.truncatedCollectionCount)
    }

    @Test fun parse_tooShortIsDropped() {
        assertNull(AdvertisementParser.parse(0, byteArrayOf(1, 2, 3)))
    }

    @Test fun tracker_edgesOnly() {
        val t = ButtonStateTracker()
        assertTrue(t.onRecording(true, 0L) is ButtonEvent.Down)
        assertNull(t.onRecording(true, 100L))
        assertTrue(t.onRecording(false, 200L) is ButtonEvent.Up)
        assertNull(t.onRecording(false, 300L))
    }

    @Test fun gesture_doubleClick() {
        val r = GestureRecognizer()
        val ms = 1_000_000L
        r.onDown(0); r.onUp(100 * ms)
        r.onDown(600 * ms); r.onUp(700 * ms)
        val out = r.onTick(700 * ms + 900 * ms + 1)
        assertEquals(listOf(Gesture.DOUBLE), out.map { it.gesture })
    }

    @Test fun gesture_hold() {
        val r = GestureRecognizer()
        r.onDown(0)
        val out = r.onTick(800_000_000L)
        assertEquals(listOf(Gesture.HOLD_START), out.map { it.gesture })
    }

    @Test fun fastDoubleClick_mergedWithoutOffPacket_recoveredByCnt() {
        val t = ButtonStateTracker()
        val r = GestureRecognizer()
        val ms = 1_000_000L

        assertTrue(t.onRecording(true, 0L, collectionCount = 162) is ButtonEvent.Down)
        r.onDown(0L)
        // OFFパケットなしで2回目に入り cnt が 162 -> 163
        assertNull(t.onRecording(true, 250 * ms, collectionCount = 163))
        // 2回目解放で cnt が 164
        val up = t.onRecording(false, 420 * ms, collectionCount = 164) as ButtonEvent.Up
        assertEquals(2, up.estimatedClicks)
        r.onUp(420 * ms, up.estimatedClicks)

        val out = r.onTick(420 * ms + 900 * ms + 1)
        assertEquals(listOf(Gesture.DOUBLE), out.map { it.gesture })
    }

    @Test fun fastTripleClick_cntWrapAround_recovered() {
        val t = ButtonStateTracker()
        val r = GestureRecognizer()
        val ms = 1_000_000L

        assertTrue(t.onRecording(true, 0L, collectionCount = 254) is ButtonEvent.Down)
        r.onDown(0L)
        val up = t.onRecording(false, 600 * ms, collectionCount = 1) as ButtonEvent.Up
        assertEquals(3, up.estimatedClicks)
        r.onUp(600 * ms, up.estimatedClicks)

        val out = r.onTick(600 * ms + 900 * ms + 1)
        assertEquals(listOf(Gesture.TRIPLE), out.map { it.gesture })
    }

    @Test fun hold_doesNotMisclassifyEvenIfCntIncreases() {
        val t = ButtonStateTracker()
        val r = GestureRecognizer()
        val ms = 1_000_000L

        assertTrue(t.onRecording(true, 0L, collectionCount = 10) is ButtonEvent.Down)
        r.onDown(0L)
        assertEquals(listOf(Gesture.HOLD_START), r.onTick(800 * ms).map { it.gesture })
        val up = t.onRecording(false, 1500 * ms, collectionCount = 12) as ButtonEvent.Up
        val end = r.onUp(1500 * ms, up.estimatedClicks)
        assertEquals(listOf(Gesture.HOLD_END), end.map { it.gesture })
        assertEquals(emptyList<Gesture>(), r.onTick(3000 * ms).map { it.gesture })
    }

    @Test fun recognizer_resetClearsPendingHold() {
        val r = GestureRecognizer()
        val ms = 1_000_000L
        r.onDown(0L)
        assertEquals(listOf(Gesture.HOLD_START), r.onTick(800 * ms).map { it.gesture })
        r.reset()
        assertEquals(emptyList<Gesture>(), r.onTick(4000 * ms).map { it.gesture })
    }
}
