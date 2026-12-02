package com.uzairansar.hermex.push

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pairing value object from iOS `Push/PushPairing.swift`: a relay address, a bearer
 * install key, the AES-256-GCM preview key, and whatever the relay last accepted.
 */
class PushPairingTest {
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val relay = "https://relay.example.test"

    private fun pairing(
        install: String = installKey,
        preview: String = previewKey,
        url: String = relay,
    ) = PushPairing(relayUrl = url, installKey = install, previewKey = preview)

    @Test
    fun anInstallKeyIsExactly64LowercaseHexCharacters() {
        assertTrue(pairing().hasWellFormedInstallKey)
        assertFalse("uppercase is not what the relay mints", pairing(install = "A".repeat(64)).hasWellFormedInstallKey)
        assertFalse("one short", pairing(install = installKey.dropLast(1)).hasWellFormedInstallKey)
        assertFalse("one long", pairing(install = installKey + "a").hasWellFormedInstallKey)
        assertFalse("non-hex", pairing(install = "g" + installKey.drop(1)).hasWellFormedInstallKey)
    }

    @Test
    fun aPreviewKeyIsBase64OfExactly32Bytes() {
        assertEquals(32, java.util.Base64.getDecoder().decode(previewKey).size)
        assertTrue(pairing().hasWellFormedPreviewKey)
        val thirtyOneBytes = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=="
        assertFalse("31 bytes is not AES-256", pairing(preview = thirtyOneBytes).hasWellFormedPreviewKey)
        assertFalse("not base64", pairing(preview = "not base64!").hasWellFormedPreviewKey)
    }

    @Test
    fun aPairingIsUsableOnlyWithValidKeysAndAnAcceptableRelay() {
        assertTrue(pairing().isUsable)
        assertFalse(pairing(url = "http://relay.example.test").isUsable)
        assertFalse(pairing(url = "https://user:secret@relay.example.test").isUsable)
    }

    @Test
    fun oneInstallUnderTwoServerEntriesSharesRegistration() {
        val lan = pairing(url = "https://relay.example.test")
        val tunnel = pairing(url = "https://relay.example.test")
        assertTrue(lan.sharesInstallWith(tunnel))
        assertFalse(lan.sharesInstallWith(pairing(install = "b".repeat(64))))
        assertFalse(lan.sharesInstallWith(pairing(url = "https://other.example.test")))
    }

    @Test
    fun aRegisteredTokenIsCarriedOntoThePairingTheRelayAccepted() {
        val registered = pairing().withRegisteredToken("abc123")
        assertEquals("abc123", registered.registeredToken)
        assertNull("the source pairing is not mutated", pairing().registeredToken)
    }

    @Test
    fun rotatingTheTokenKeepsTheInstanceTheDeviceBelongsTo() {
        val instance = "a".repeat(32)
        val first = pairing().withRegisteredToken("tok-1", instance)
        val rotated = first.withRegisteredToken("tok-2")

        assertEquals("tok-2", rotated.registeredToken)
        assertEquals(instance, rotated.registeredInstanceId)
    }

    @Test
    fun preferencesDefaultToTheAppChoicesAndReadSnakeCase() {
        val defaults = PushPreferences.fromJson(null)
        assertEquals(PushPreferences(), defaults)
        assertTrue(defaults.replies)
        assertTrue(defaults.muteSubagents)
        assertTrue(defaults.previews)
        assertTrue(defaults.presenceSuppression)

        val decoded = PushPreferences.fromJson(
            buildJsonObject {
                put("replies", false)
                put("mute_subagents", false)
                put("previews", false)
                put("presence_suppression", false)
            },
        )
        assertEquals(PushPreferences(false, false, false, false), decoded)
    }

    @Test
    fun aMalformedPreferenceFallsBackToItsDefault() {
        val decoded = PushPreferences.fromJson(
            buildJsonObject {
                put("replies", "not-a-boolean")
                put("previews", false)
            },
        )
        assertTrue("unreadable replies stays on", decoded.replies)
        assertFalse(decoded.previews)
        assertTrue("absent flags keep their default", decoded.muteSubagents)
    }

    @Test
    fun aPairingSurvivesAStorageRoundTrip() {
        val stored = pairing().withRegisteredToken("tok").copy(
            preferences = PushPreferences(replies = false, previews = false),
            preferencesNeedSync = true,
        )
        val decoded = PushPairing.fromJson(stored.toJson())
        assertEquals(stored, decoded)
        assertNotNull(decoded?.registeredToken)
    }

    @Test
    fun theRegisteredAppInstanceRoundTripsAndAnOlderDocumentStillReads() {
        val instance = "a".repeat(32)
        val stored = pairing().withRegisteredToken("tok", instance)
        val decoded = PushPairing.fromJson(stored.toJson())
        assertEquals(instance, decoded?.registeredInstanceId)
        assertEquals("tok", decoded?.registeredToken)

        val writtenBeforeTheField = buildJsonObject {
            put("relay_url", relay)
            put("install_key", installKey)
            put("preview_key", previewKey)
            put("registered_token", "tok")
        }
        val older = PushPairing.fromJson(writtenBeforeTheField)
        assertEquals("tok", older?.registeredToken)
        assertNull("an absent instance id is null, not a crash", older?.registeredInstanceId)
    }

    @Test
    fun fieldsAddedLaterAreIgnoredAndMissingRequiredOnesRefuseThePairing() {
        val tolerant = buildJsonObject {
            put("relay_url", relay)
            put("install_key", installKey)
            put("preview_key", previewKey)
            put("something_new", true)
        }
        assertEquals(pairing(), PushPairing.fromJson(tolerant))

        val missingPreview = buildJsonObject {
            put("relay_url", relay)
            put("install_key", installKey)
        }
        assertNull(PushPairing.fromJson(missingPreview))
    }

    @Test
    fun theRelayAddressIsNormalisedWhenThePairingIsRead() {
        val trailingSlash = buildJsonObject {
            put("relay_url", "https://Relay.Example.Test/")
            put("install_key", installKey)
            put("preview_key", previewKey)
        }
        assertEquals("https://relay.example.test", PushPairing.fromJson(trailingSlash)?.relayUrl)
    }
}
