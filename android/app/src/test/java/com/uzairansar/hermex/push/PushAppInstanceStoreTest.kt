package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-install id registers this device under. It survives everything but an app-data
 * wipe, and it is kept beside the pairing in the Keystore-encrypted store — never in plain
 * preferences.
 */
class PushAppInstanceStoreTest {
    @Test
    fun theIdIsMintedOnceAndThenReadBack() {
        val secrets = MemorySecrets()
        val store = PushAppInstanceStore(secrets)

        val first = store.appInstanceId()
        val second = PushAppInstanceStore(secrets).appInstanceId()

        assertTrue(PushAppInstance.isWellFormed(first))
        assertEquals("a new store instance reads the same id, not a new one", first, second)
        assertEquals(1, secrets.writtenKeys.count { it == PushAppInstanceStore.STORAGE_KEY })
    }

    @Test
    fun aStoredIdIsTrustedWhenItHasTheRightShape() {
        val stored = "0123456789abcdef0123456789abcdef"
        val secrets = MemorySecrets()
        secrets.values[PushAppInstanceStore.STORAGE_KEY] = stored

        assertEquals(stored, PushAppInstanceStore(secrets).appInstanceId())
        assertTrue(secrets.writtenKeys.isEmpty())
    }

    @Test
    fun aMalformedStoredIdIsReplacedRatherThanTrusted() {
        val secrets = MemorySecrets()
        secrets.values[PushAppInstanceStore.STORAGE_KEY] = "not-an-instance"

        val replaced = PushAppInstanceStore(secrets).appInstanceId()

        assertTrue(PushAppInstance.isWellFormed(replaced))
        assertEquals(replaced, secrets.values[PushAppInstanceStore.STORAGE_KEY])
    }

    @Test
    fun twoMintedIdsDiffer() {
        assertNotEquals(PushAppInstance.mint(), PushAppInstance.mint())
    }

    @Test
    fun anIdIsExactly32LowercaseHexCharacters() {
        assertTrue(PushAppInstance.isWellFormed("a".repeat(32)))
        assertFalse("uppercase", PushAppInstance.isWellFormed("A".repeat(32)))
        assertFalse("one short", PushAppInstance.isWellFormed("a".repeat(31)))
        assertFalse("one long", PushAppInstance.isWellFormed("a".repeat(33)))
        assertFalse("non-hex", PushAppInstance.isWellFormed("g" + "a".repeat(31)))
    }
}

/**
 * The build half of the identity (iOS `PushBuildIdentity` + `PushEnvironment`): the relay's
 * `bundle_id` is Android's applicationId, and the environment follows the build type because
 * there is no `aps-environment` entitlement to read.
 */
class PushDeviceIdentityTest {
    @Test
    fun aDebugBuildIsSandboxAndAReleaseBuildIsProduction() {
        assertEquals(PushRelayEnvironment.Sandbox, PushRelayEnvironment.forBuild(debuggable = true))
        assertEquals(PushRelayEnvironment.Production, PushRelayEnvironment.forBuild(debuggable = false))
        assertEquals("sandbox", PushRelayEnvironment.Sandbox.wireValue)
        assertEquals("production", PushRelayEnvironment.Production.wireValue)
    }

    @Test
    fun anUnknownEnvironmentStringIsRefusedRatherThanGuessed() {
        assertEquals(PushRelayEnvironment.Sandbox, PushRelayEnvironment.fromWire(" sandbox "))
        assertEquals(PushRelayEnvironment.Production, PushRelayEnvironment.fromWire("production"))
        assertEquals(null, PushRelayEnvironment.fromWire("development"))
        assertEquals(null, PushRelayEnvironment.fromWire(""))
    }

    @Test
    fun anIdentityIsWellFormedOnlyWithAnApplicationIdAndAnInstanceId() {
        val identity = PushDeviceIdentity("sk.stipecmv.hermex.pocket", PushRelayEnvironment.Production, "a".repeat(32))
        assertTrue(identity.isWellFormed)
        assertFalse(identity.copy(applicationId = " ").isWellFormed)
        assertFalse(identity.copy(appInstanceId = "nope").isWellFormed)
    }

    @Test
    fun thisBuildsIdentityIsTheApplicationIdAndTheBuildType() {
        val identity = PushDeviceIdentity.forThisBuild("a".repeat(32))

        assertEquals(com.uzairansar.hermex.BuildConfig.APPLICATION_ID, identity.applicationId)
        assertEquals(
            PushRelayEnvironment.forBuild(com.uzairansar.hermex.BuildConfig.DEBUG),
            identity.environment,
        )
        assertEquals("a".repeat(32), identity.appInstanceId)
    }
}
