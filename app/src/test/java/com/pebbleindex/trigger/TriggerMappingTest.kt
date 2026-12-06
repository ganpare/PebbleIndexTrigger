package com.pebbleindex.trigger

import com.pebbleindex.trigger.webhook.TriggerMapping
import com.pebbleindex.trigger.gesture.Gesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerMappingTest {
    @Test fun clickGesturesMapToServerTriggers() {
        assertEquals("btn.single", TriggerMapping.triggerFor(Gesture.SINGLE))
        assertEquals("btn.double", TriggerMapping.triggerFor(Gesture.DOUBLE))
        assertEquals("btn.triple", TriggerMapping.triggerFor(Gesture.TRIPLE))
        assertNull(TriggerMapping.triggerFor(Gesture.HOLD_END))
    }

    @Test fun eventJsonMatchesWebhookShape() {
        val json = TriggerMapping.triggerEventJson(Gesture.DOUBLE)!!
        assertTrue(json.contains("\"trigger\":\"btn.double\""))
        assertTrue(json.contains("\"source\":\"pebble:remote\""))
        assertTrue(json.contains("\"gesture\":\"DOUBLE\""))
        assertTrue(json.contains("\"deviceProfileId\":\"pebble:default\""))
    }
}
