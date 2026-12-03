package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.ProviderSummary
import com.uzairansar.hermex.transport.HermesProfileApplied
import com.uzairansar.hermex.transport.HermesProfileDetails
import com.uzairansar.hermex.transport.HermesProfileModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A bot's Default Model as the host names it: the `model` + `provider` pair from
 * `profiles.describe` (`BotProfileDetails.init`, `BotProfileEditor.swift:21-27`) or from a
 * roster row, the exact `profiles.configure` body iOS builds for it
 * (`BotProfileEditor.changes`, `:373-391`), and how the host's answer reads back
 * (`BotProfileEditor.apply`, `:393-417`).
 *
 * The pair is required on both halves because iOS refuses a write whose model has no provider:
 * a row that names only `model` is shown, never saved.
 */
class BotDefaultModelTest {

    @Test
    fun `from trims both halves of the pair`() {
        assertEquals(BotDefaultModel("gpt-5", "openai"), BotDefaultModel.from("  gpt-5 ", " openai\n"))
    }

    @Test
    fun `from refuses a pair that names only a model, as iOS does`() {
        assertNull(BotDefaultModel.from("gpt-5", null))
        assertNull(BotDefaultModel.from("gpt-5", "   "))
    }

    @Test
    fun `from refuses a pair that names only a provider`() {
        assertNull(BotDefaultModel.from(null, "openai"))
        assertNull(BotDefaultModel.from("", "openai"))
    }

    @Test
    fun `isWritable is false for a blank half`() {
        assertTrue(BotDefaultModel("gpt-5", "openai").isWritable)
        assertFalse(BotDefaultModel("", "openai").isWritable)
        assertFalse(BotDefaultModel("gpt-5", "  ").isWritable)
    }

    @Test
    fun `from details reads the model default and provider`() {
        val details = HermesProfileDetails(
            name = "scout",
            description = "Looks things up",
            instructions = "",
            modelId = "gpt-5",
            modelProvider = "openai",
        )

        assertEquals(BotDefaultModel("gpt-5", "openai"), BotDefaultModel.from(details))
    }

    @Test
    fun `from details is null when the answer names no model`() {
        assertNull(BotDefaultModel.from(null as HermesProfileDetails?))
        assertNull(
            BotDefaultModel.from(
                HermesProfileDetails(name = "scout", description = "", instructions = "", modelId = "gpt-5"),
            ),
        )
    }

    @Test
    fun `from the roster row reads model and provider`() {
        assertEquals(BotDefaultModel("gpt-5", "openai"), BotDefaultModel.from(bot(model = "gpt-5", provider = "openai")))
    }

    @Test
    fun `a roster row that names only the model has no pair`() {
        assertNull(BotDefaultModel.from(bot(model = "gpt-5")))
    }

    @Test
    fun `initial prefers the describe answer over the roster`() {
        val details = HermesProfileDetails(
            name = "scout",
            description = "",
            instructions = "",
            modelId = "claude-x",
            modelProvider = "anthropic",
        )

        val model = BotDefaultModelPolicy.initial(details, bot(model = "gpt-5", provider = "openai"))

        assertEquals(BotDefaultModel("claude-x", "anthropic"), model)
    }

    @Test
    fun `initial falls back to the roster when describe names no model`() {
        val details = HermesProfileDetails(name = "scout", description = "", instructions = "")

        assertEquals(
            BotDefaultModel("gpt-5", "openai"),
            BotDefaultModelPolicy.initial(details, bot(model = "gpt-5", provider = "openai")),
        )
    }

    @Test
    fun `initial is null when neither names a pair`() {
        assertNull(BotDefaultModelPolicy.initial(null, bot()))
    }

    @Test
    fun `changes writes name, model and provider only`() {
        val changes = BotDefaultModelPolicy.changes("scout", BotDefaultModel("gpt-5", "openai"))

        assertEquals(
            setOf("name", "model", "provider"),
            changes.params().keys,
        )
        assertNull(changes.description)
        assertNull(changes.soul)
        assertFalse(changes.confirmExpensiveModel)
        assertTrue(changes.isAdmissible)
    }

    @Test
    fun `changes trims the pair before it goes on the wire`() {
        val changes = BotDefaultModelPolicy.changes("scout", BotDefaultModel("  gpt-5 ", " openai "))

        assertEquals(HermesProfileModel("gpt-5", "openai"), changes.model)
    }

    @Test
    fun `changes adds the confirmation flag only when asked`() {
        val model = BotDefaultModel("gpt-5", "openai")

        assertFalse("confirm_expensive_model" in BotDefaultModelPolicy.changes("scout", model).params())

        val confirmed = BotDefaultModelPolicy.changes("scout", model, confirmExpensiveModel = true)
        assertTrue(confirmed.confirmExpensiveModel)
        assertEquals(
            "true",
            confirmed.params()["confirm_expensive_model"].toString(),
        )
    }

    @Test
    fun `outcome is saved when the host applied the model field`() {
        val model = BotDefaultModel("gpt-5", "openai")

        assertEquals(
            BotModelSaveOutcome.Saved(model),
            BotDefaultModelPolicy.outcome(model, HermesProfileApplied(fields = setOf("model"))),
        )
    }

    @Test
    fun `outcome is a confirmation when the host asks first, with its words`() {
        val model = BotDefaultModel("gpt-5-expensive", "openai")

        assertEquals(
            BotModelSaveOutcome.ConfirmationRequired(model, "This model costs a lot. Continue?"),
            BotDefaultModelPolicy.outcome(
                model,
                HermesProfileApplied(confirmRequired = true, confirmMessage = "This model costs a lot. Continue?"),
            ),
        )
    }

    @Test
    fun `outcome is a confirmation with no message when the host sends none`() {
        val model = BotDefaultModel("gpt-5-expensive", "openai")

        assertEquals(
            BotModelSaveOutcome.ConfirmationRequired(model, null),
            BotDefaultModelPolicy.outcome(model, HermesProfileApplied(confirmRequired = true)),
        )
    }

    @Test
    fun `outcome is failed when the host wrote nothing`() {
        val model = BotDefaultModel("gpt-5", "openai")

        assertEquals(
            BotModelSaveOutcome.Failed(model, null),
            BotDefaultModelPolicy.outcome(model, HermesProfileApplied(fields = setOf("description"))),
        )
    }

    @Test
    fun `outcome reads applied before confirm_required, as iOS does`() {
        val model = BotDefaultModel("gpt-5", "openai")

        assertEquals(
            BotModelSaveOutcome.Saved(model),
            BotDefaultModelPolicy.outcome(
                model,
                HermesProfileApplied(fields = setOf("model"), confirmRequired = true, confirmMessage = "Sure?"),
            ),
        )
    }

    @Test
    fun `matches is case-insensitive and provider-scoped`() {
        val model = BotDefaultModel("GPT-5", "OpenAI")

        assertTrue(model.matches(ModelSummary(id = "gpt-5", provider = "openai")))
        assertFalse(model.matches(ModelSummary(id = "gpt-5", provider = "azure")))
        assertFalse(model.matches(ModelSummary(id = "gpt-4", provider = "openai")))
    }

    @Test
    fun `modelName prefers the catalog label, then the host id`() {
        val model = BotDefaultModel("gpt-5", "openai")
        val catalog = listOf(ModelSummary(id = "gpt-5", provider = "openai", label = "GPT-5"))

        assertEquals("GPT-5", BotModelLabels.modelName(model, catalog))
        assertEquals("gpt-5", BotModelLabels.modelName(model, emptyList()))
        assertNull(BotModelLabels.modelName(null, catalog))
    }

    @Test
    fun `providerName prefers the name, then the display name, then the id`() {
        val named = listOf(ProviderSummary(id = "openai", name = "OpenAI"))
        val displayed = listOf(ProviderSummary(id = "openai", displayName = "Open AI"))
        val bare = listOf(ProviderSummary(id = "openai"))

        assertEquals("OpenAI", BotModelLabels.providerName("openai", named))
        assertEquals("Open AI", BotModelLabels.providerName("openai", displayed))
        assertEquals("openai", BotModelLabels.providerName("openai", bare))
        assertEquals("openai", BotModelLabels.providerName("openai", emptyList()))
        assertNull(BotModelLabels.providerName(null, named))
        assertNull(BotModelLabels.providerName("   ", named))
    }

    private fun bot(model: String? = null, provider: String? = null) = BotSummary(
        id = "scout",
        name = "Scout",
        description = null,
        model = model,
        provider = provider,
        isActive = false,
        isDefault = false,
    )
}
