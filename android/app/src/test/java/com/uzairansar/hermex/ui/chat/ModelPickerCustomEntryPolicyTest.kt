package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #672: the "Custom Model" block (exact model ID + provider fields, the "Use Custom"
 * button and its favourite star) is dead weight on a Hermes host — `model.options` is
 * authoritative there, so a typed pick can only resolve onto a catalog row — and is hidden;
 * a webui host keeps it unchanged.
 */
class ModelPickerCustomEntryPolicyTest {

    @Test
    fun aHermesHostHidesTheCustomModelBlock() {
        assertFalse("Hermes host: no Custom Model fields, no Use Custom, no star", showsCustomModelEntry(isHermesHost = true))
    }

    @Test
    fun aWebuiHostKeepsTheCustomModelBlock() {
        assertTrue("webui host keeps Use Custom and its star", showsCustomModelEntry(isHermesHost = false))
    }

    /**
     * Issue #675: a Hermes chat whose composer-config read came back without a catalog (the
     * `model.options` call timed out) re-reads it when Choose Model is opened, so the picker is
     * never stuck on Favorites alone.
     */
    @Test
    fun openingThePickerReloadsAnEmptyHermesCatalogOnce() {
        assertTrue(
            "Hermes host, empty catalog, nothing in flight -> reload",
            shouldReloadModelCatalogOnPickerOpen(isHermesHost = true, catalogModelCount = 0, isLoadingCatalog = false),
        )
        assertFalse(
            "a read already in flight is not doubled",
            shouldReloadModelCatalogOnPickerOpen(isHermesHost = true, catalogModelCount = 0, isLoadingCatalog = true),
        )
        assertFalse(
            "a filled catalog is not reloaded on every open",
            shouldReloadModelCatalogOnPickerOpen(isHermesHost = true, catalogModelCount = 8, isLoadingCatalog = false),
        )
        assertFalse(
            "a webui keeps its own composer-config path",
            shouldReloadModelCatalogOnPickerOpen(isHermesHost = false, catalogModelCount = 0, isLoadingCatalog = false),
        )
    }
}
