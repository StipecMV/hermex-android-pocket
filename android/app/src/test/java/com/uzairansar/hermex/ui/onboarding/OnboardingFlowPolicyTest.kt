package com.uzairansar.hermex.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingFlowPolicyTest {
    @Test
    fun primaryButtonTitlesMatchIosFlow() {
        assertEquals("Get Started", OnboardingFlowPolicy.primaryButtonTitle(0))
        assertEquals("Set Up", OnboardingFlowPolicy.primaryButtonTitle(1))
        assertEquals("Continue", OnboardingFlowPolicy.primaryButtonTitle(2))
        assertEquals("Continue", OnboardingFlowPolicy.primaryButtonTitle(3))
        assertEquals("Connect", OnboardingFlowPolicy.primaryButtonTitle(4))
    }

    @Test
    fun setupPromptMustBeCopiedBeforeMovingForwardUnlessBypassed() {
        assertTrue(
            OnboardingFlowPolicy.shouldShowCopyReminder(
                page = 2,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = emptySet(),
            ),
        )
        assertFalse(
            OnboardingFlowPolicy.shouldShowCopyReminder(
                page = 2,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = setOf(OnboardingSetupPrompt.Hermes),
            ),
        )
        assertFalse(
            OnboardingFlowPolicy.shouldShowCopyReminder(
                page = 2,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = emptySet(),
                bypassedPrompts = setOf(OnboardingSetupPrompt.Hermes),
            ),
        )
        assertTrue(
            OnboardingFlowPolicy.shouldInterceptForwardNavigationFromAgentPrompt(
                oldPage = 2,
                newPage = 3,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = emptySet(),
            ),
        )
    }

    /** Swapping prompts asks for the new prompt's copy again, even when the other was copied or skipped. */
    @Test
    fun swappingPromptAsksForTheOtherPromptsCopy() {
        val copiedWebui = setOf(OnboardingSetupPrompt.WebUI)
        assertTrue(
            OnboardingFlowPolicy.shouldShowCopyReminder(
                page = 2,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = copiedWebui,
            ),
        )
        assertFalse(
            OnboardingFlowPolicy.shouldShowCopyReminder(
                page = 2,
                shownPrompt = OnboardingSetupPrompt.WebUI,
                copiedPrompts = copiedWebui,
            ),
        )
        assertTrue(
            OnboardingFlowPolicy.shouldInterceptForwardNavigationFromAgentPrompt(
                oldPage = 2,
                newPage = 3,
                shownPrompt = OnboardingSetupPrompt.Hermes,
                copiedPrompts = copiedWebui,
            ),
        )
        assertFalse(
            OnboardingFlowPolicy.shouldInterceptForwardNavigationFromAgentPrompt(
                oldPage = 2,
                newPage = 3,
                shownPrompt = OnboardingSetupPrompt.WebUI,
                copiedPrompts = copiedWebui,
            ),
        )
    }

    @Test
    fun thePromptPageOpensOnTheDashboardPromptAndSwapsToTheWebUiOne() {
        assertEquals(OnboardingSetupPrompt.Hermes, OnboardingSetupPrompt.initial)
        assertEquals(OnboardingSetupPrompt.WebUI, OnboardingSetupPrompt.initial.alternative)
        assertEquals(OnboardingSetupPrompt.Hermes, OnboardingSetupPrompt.WebUI.alternative)
        assertTrue(OnboardingSetupPrompt.Hermes.promptText.contains("Android phone"))
        assertTrue(OnboardingSetupPrompt.Hermes.promptText.contains("hermes dashboard"))
        assertTrue(OnboardingSetupPrompt.Hermes.promptText.contains("dashboard.public_url"))
        assertTrue(OnboardingSetupPrompt.Hermes.promptText.contains("400 Invalid Host header"))
        assertFalse(OnboardingSetupPrompt.Hermes.promptText.contains("iPhone"))
        assertEquals("Set up Hermes", OnboardingSetupPrompt.Hermes.titleKey)
        assertEquals("Using Hermes Web UI instead?", OnboardingSetupPrompt.Hermes.switchTitleKey)
        assertEquals("Back to the Hermes setup", OnboardingSetupPrompt.WebUI.switchTitleKey)
        assertEquals(OnboardingFlowPolicy.AgentSetupPrompt, OnboardingSetupPrompt.WebUI.promptText)
    }

    @Test
    fun promptAndTailscaleTargetAreAndroidSpecific() {
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("Android phone"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("HERMES_WEBUI_PASSWORD"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("Keep the WebUI bound to `127.0.0.1:8787`"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("tailscale serve status"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("tailscale funnel status"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("tailscale serve --bg 8787"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("Never enable Funnel"))
        assertTrue(OnboardingFlowPolicy.AgentSetupPrompt.contains("explicit manual fallback only"))
        assertFalse(OnboardingFlowPolicy.AgentSetupPrompt.contains("If Tailscale Serve is disabled"))
        assertTrue(OnboardingFlowPolicy.TailscalePlayStoreUri.contains("com.tailscale.ipn"))
        assertEquals(OnboardingFlowPolicy.PageCount - 1, OnboardingFlowPolicy.ConnectPageIndex)
    }
}
