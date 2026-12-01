package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesSubscriptionRegistryTest {
    @Test
    fun theFirstConsumerResumesAndTheSecondSharesIt() {
        val registry = HermesSubscriptionRegistry()

        assertTrue(registry.acquire("chat", "work", "s-1"))
        assertFalse(registry.acquire("split", "work", "s-1"))
        assertEquals(2, registry.subscribersOf("work", "s-1"))
    }

    @Test
    fun onlyTheLastLeaverDetaches() {
        val registry = HermesSubscriptionRegistry()
        registry.acquire("chat", "work", "s-1")
        registry.acquire("split", "work", "s-1")
        registry.noteSubscription("work", "s-1", "sub-1")

        assertTrue(registry.release("chat").isEmpty())

        val detaches = registry.release("split")
        assertEquals(1, detaches.size)
        assertTrue(detaches.single().toString().contains("\"subscription_id\":\"sub-1\""))
        assertEquals(0, registry.subscribersOf("work", "s-1"))
    }

    @Test
    fun aSessionThatWasNeverAnsweredCannotDetach() {
        val registry = HermesSubscriptionRegistry()
        registry.acquire("chat", "work", "s-1")

        assertTrue(registry.release("chat").isEmpty())
    }

    @Test
    fun oneConsumerMayHoldSeveralSessions() {
        val registry = HermesSubscriptionRegistry()
        registry.acquire("chat", "work", "s-1")
        registry.acquire("chat", "work", "s-2")
        registry.noteSubscription("work", "s-1", "sub-1")
        registry.noteSubscription("work", "s-2", "sub-2")

        val detaches = registry.release("chat")

        assertEquals(2, detaches.size)
    }

    @Test
    fun releasingAnUnknownConsumerIsHarmless() {
        val registry = HermesSubscriptionRegistry()
        assertTrue(registry.release("nobody").isEmpty())
    }
}
