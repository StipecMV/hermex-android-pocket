package com.uzairansar.hermex

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/**
 * The packaged network security config trusts the CAs the user installed (#435): the device-side
 * half of `PrivateCaTrustConfigTest`, parsing the resource as the app ships it.
 */
@RunWith(AndroidJUnit4::class)
class PrivateCaTrustTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theConfigTrustsSystemAndUserCertificates() {
        assertEquals(setOf("system", "user"), trustAnchors())
    }

    @Test
    fun cleartextStaysAsTheManifestHadIt() {
        assertEquals("true", baseConfigAttribute("cleartextTrafficPermitted"))
    }

    private fun trustAnchors(): Set<String> {
        val anchors = mutableSetOf<String>()
        val parser = context.resources.getXml(R.xml.network_security_config)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "certificates") {
                parser.getAttributeValue(null, "src")?.let(anchors::add)
            }
            event = parser.next()
        }
        assertTrue("no trust anchors in the config", anchors.isNotEmpty())
        return anchors
    }

    private fun baseConfigAttribute(name: String): String? {
        var value: String? = null
        val parser = context.resources.getXml(R.xml.network_security_config)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "base-config") {
                value = parser.getAttributeValue(null, name)
            }
            event = parser.next()
        }
        return value
    }
}
