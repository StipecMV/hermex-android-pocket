package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingPulsePolicyTest {
    @Test
    fun throttleAllowsOneTickPerInterval() {
        val throttle = StreamingPulseThrottle()

        assertTrue("first token pulses immediately", throttle.shouldPulse(nowMillis = 10_000L))
        assertFalse(throttle.shouldPulse(nowMillis = 10_100L))
        assertFalse("just under the 320 ms window stays quiet", throttle.shouldPulse(nowMillis = 10_319L))
        assertTrue(throttle.shouldPulse(nowMillis = 10_320L))
        assertFalse("the window restarts from the last pulse, not the last token", throttle.shouldPulse(nowMillis = 10_500L))

        throttle.reset()
        assertTrue("reset makes the next token pulse again", throttle.shouldPulse(nowMillis = 10_510L))
    }

    @Test
    fun pulseRequiresBothHapticTogglesAndAFreshTrigger() {
        assertTrue(StreamingPulsePolicy.shouldPulse(0, 1, hapticsEnabled = true, streamingPulseEnabled = true))
        assertFalse(StreamingPulsePolicy.shouldPulse(1, 1, hapticsEnabled = true, streamingPulseEnabled = true))
        assertFalse(StreamingPulsePolicy.shouldPulse(0, 1, hapticsEnabled = false, streamingPulseEnabled = true))
        assertFalse(StreamingPulsePolicy.shouldPulse(0, 1, hapticsEnabled = true, streamingPulseEnabled = false))
        assertFalse(StreamingPulsePolicy.shouldPulse(0, 1, hapticsEnabled = false, streamingPulseEnabled = false))
    }
}
