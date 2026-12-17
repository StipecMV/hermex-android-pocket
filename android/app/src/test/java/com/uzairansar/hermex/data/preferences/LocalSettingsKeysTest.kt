package com.uzairansar.hermex.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Settings flags the App Lock port writes use the iOS UserDefaults key names. */
class LocalSettingsKeysTest {
    @Test
    fun appLockAndPulseKeysMatchIos() {
        assertEquals("appLockEnabled", LocalSettingsKeys.APP_LOCK_ENABLED)
        assertEquals("appHaptics.streamingPulse.isEnabled", LocalSettingsKeys.STREAMING_PULSE_ENABLED)
        assertEquals("appHaptics.isEnabled", LocalSettingsKeys.HAPTICS_ENABLED)
    }
}
