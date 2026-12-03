package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.data.repository.BotModelGateway
import com.uzairansar.hermex.data.repository.BotModelWrite
import com.uzairansar.hermex.data.repository.BotProfileRead
import com.uzairansar.hermex.transport.HermesProfileApplied
import com.uzairansar.hermex.transport.HermesProfileChanges
import com.uzairansar.hermex.transport.HermesProfileDetails
import com.uzairansar.hermex.transport.HermesProfileModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Default Model sheet's state holder, field for field against
 * `BotProfileEditor` (`HermesMobile/Features/Bots/BotProfileEditor.swift`):
 *
 *  - picking a row only moves the draft (`setModel`, `:211`);
 *  - `canSave` needs an unsaved change and no write in flight (`:137`);
 *  - `save()` writes the draft without `confirm_expensive_model` (`:294`, `:336-371`);
 *  - a host that asks first keeps the choice unsaved until `confirmModelChange()` resends the
 *    same pair with the flag (`:296-299`);
 *  - a landed write advances the baseline (`:430`), a refused one never does (`:393-417`).
 */
class BotModelEditorTest {

    @Test
    fun `a bot's roster pair is the draft and the baseline when the editor opens`() {
        val editor = BotModelEditor(bot(model = "gpt-5", provider = "openai"), gateway())

        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.baseline)
        assertFalse(editor.state.value.isDirty)
        assertFalse(editor.state.value.canSave)
    }

    @Test
    fun `a bot with no model opens with nothing selected and nothing to save`() {
        val editor = BotModelEditor(bot(), gateway())

        assertNull(editor.state.value.model)
        assertNull(editor.state.value.baseline)
        assertFalse(editor.state.value.isDirty)
        assertFalse(editor.state.value.canSave)
    }

    @Test
    fun `selecting a row changes the draft and writes nothing`() {
        val host = gateway()
        val editor = BotModelEditor(bot(), host)

        editor.select(ModelSummary(id = "gpt-5", provider = "openai", label = "GPT-5"))

        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
        assertNull(editor.state.value.baseline)
        assertTrue(editor.state.value.isDirty)
        assertTrue(editor.state.value.canSave)
        assertFalse(editor.state.value.isSaved)
        assertTrue(host.configured.isEmpty())
    }

    @Test
    fun `selecting a row without a provider is ignored`() {
        val editor = BotModelEditor(bot(), gateway())

        editor.select(ModelSummary(id = "gpt-5", provider = null))

        assertNull(editor.state.value.model)
        assertFalse(editor.state.value.isDirty)
        assertFalse(editor.state.value.canSave)
    }

    @Test
    fun `save with an unchanged pair never reaches the host`() = runBlocking {
        val host = gateway()
        val editor = BotModelEditor(bot(model = "gpt-5", provider = "openai"), host)

        editor.save()

        assertTrue(host.configured.isEmpty())
        assertFalse(editor.state.value.isSaved)
    }

    @Test
    fun `save writes the pair on screen and advances the baseline`() = runBlocking {
        val host = gateway(
            BotModelWrite.Applied(HermesProfileApplied(fields = setOf("model"))),
        )
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        editor.save()

        assertEquals(listOf(HermesProfileModel("gpt-5", "openai")), host.configured.map { it.model })
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.baseline)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
        assertTrue(editor.state.value.isSaved)
        assertFalse(editor.state.value.isDirty)
        assertFalse(editor.state.value.canSave)
        assertFalse(editor.state.value.isSaving)
        assertNull(editor.state.value.error)
    }

    @Test
    fun `save carries no confirmation flag and no field the sheet never read`() = runBlocking {
        val host = gateway(BotModelWrite.Applied(HermesProfileApplied(fields = setOf("model"))))
        val editor = BotModelEditor(bot(id = "scout"), host)
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        editor.save()

        val changes = host.configured.single()
        assertEquals("scout", changes.name)
        assertEquals(HermesProfileModel("gpt-5", "openai"), changes.model)
        assertFalse(changes.confirmExpensiveModel)
        assertNull(changes.description)
        assertNull(changes.soul)
    }

    @Test
    fun `canSave is false while a save is in flight`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val editor = BotModelEditor(bot(), GatedGateway(started, release))
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        val job = launch(Dispatchers.Default) { editor.save() }
        withTimeout(2_000) { started.await() }

        assertTrue(editor.state.value.isSaving)
        assertFalse(editor.state.value.canSave)
        assertTrue(editor.state.value.isDirty)

        release.complete(Unit)
        withTimeout(2_000) { job.join() }
        assertTrue(editor.state.value.isSaved)
        assertFalse(editor.state.value.canSave)
    }

    @Test
    fun `a host that asks first leaves the choice unsaved until confirmed`() = runBlocking {
        val host = gateway(
            BotModelWrite.Applied(
                HermesProfileApplied(confirmRequired = true, confirmMessage = "This model costs a lot. Continue?"),
            ),
        )
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5-expensive", provider = "openai"))

        editor.save()

        assertEquals("This model costs a lot. Continue?", editor.state.value.confirmation?.message)
        assertFalse(editor.state.value.isSaved)
        assertTrue(editor.state.value.isDirty)
        assertNull(editor.state.value.baseline)
        assertFalse(host.configured.single().confirmExpensiveModel)
        assertFalse(editor.state.value.isSaving)
    }

    @Test
    fun `confirm resends the same pair with the confirmation flag`() = runBlocking {
        val host = gateway(
            BotModelWrite.Applied(
                HermesProfileApplied(confirmRequired = true, confirmMessage = "Continue?"),
            ),
            BotModelWrite.Applied(HermesProfileApplied(fields = setOf("model"))),
        )
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5-expensive", provider = "openai"))
        editor.save()

        editor.confirm()

        val resent = host.configured.last()
        assertEquals(HermesProfileModel("gpt-5-expensive", "openai"), resent.model)
        assertTrue(resent.confirmExpensiveModel)
        assertNull(editor.state.value.confirmation)
        assertEquals(BotDefaultModel("gpt-5-expensive", "openai"), editor.state.value.baseline)
        assertTrue(editor.state.value.isSaved)
        assertFalse(editor.state.value.isDirty)
        assertEquals(2, host.configured.size)
    }

    @Test
    fun `declining leaves the choice on screen and unsaved`() = runBlocking {
        val host = gateway(
            BotModelWrite.Applied(HermesProfileApplied(confirmRequired = true, confirmMessage = "Continue?")),
        )
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5-expensive", provider = "openai"))
        editor.save()

        editor.declineConfirmation()

        assertNull(editor.state.value.confirmation)
        assertEquals(BotDefaultModel("gpt-5-expensive", "openai"), editor.state.value.model)
        assertTrue(editor.state.value.isDirty)
        assertFalse(editor.state.value.isSaved)
        assertNull(editor.state.value.baseline)
        assertEquals(1, host.configured.size)
    }

    @Test
    fun `confirm without a pending confirmation writes nothing`() = runBlocking {
        val host = gateway()
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        editor.confirm()

        assertTrue(host.configured.isEmpty())
        assertTrue(editor.state.value.isDirty)
    }

    @Test
    fun `selecting another row clears a pending confirmation and the last error`() = runBlocking {
        val host = gateway(
            BotModelWrite.Applied(HermesProfileApplied(confirmRequired = true, confirmMessage = "Continue?")),
            BotModelWrite.Refused("Not this model."),
        )
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5-expensive", provider = "openai"))
        editor.save()
        assertEquals("Continue?", editor.state.value.confirmation?.message)

        editor.confirm()
        assertEquals(BotModelEditorError.Refused("Not this model."), editor.state.value.error)

        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        assertNull(editor.state.value.confirmation)
        assertNull(editor.state.value.error)
    }

    @Test
    fun `a refused write keeps the draft and shows the host's words`() = runBlocking {
        val host = gateway(BotModelWrite.Refused("That provider is not configured."))
        val editor = BotModelEditor(bot(model = "gpt-5", provider = "openai"), host)
        editor.select(ModelSummary(id = "gpt-5-expensive", provider = "openai"))

        editor.save()

        assertEquals(
            BotModelEditorError.Refused("That provider is not configured."),
            editor.state.value.error,
        )
        assertEquals(BotDefaultModel("gpt-5-expensive", "openai"), editor.state.value.model)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.baseline)
        assertTrue(editor.state.value.isDirty)
        assertFalse(editor.state.value.isSaved)
    }

    @Test
    fun `a write the socket could not carry reads as unavailable`() = runBlocking {
        val host = gateway(BotModelWrite.Unavailable)
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        editor.save()

        assertEquals(BotModelEditorError.Unavailable, editor.state.value.error)
        assertNull(editor.state.value.baseline)
        assertTrue(editor.state.value.isDirty)
        assertFalse(editor.state.value.isSaving)
    }

    @Test
    fun `an answer that applied nothing is a failure, not a save`() = runBlocking {
        val host = gateway(BotModelWrite.Applied(HermesProfileApplied()))
        val editor = BotModelEditor(bot(), host)
        editor.select(ModelSummary(id = "gpt-5", provider = "openai"))

        editor.save()

        assertEquals(BotModelEditorError.Failed, editor.state.value.error)
        assertNull(editor.state.value.baseline)
        assertTrue(editor.state.value.isDirty)
        assertFalse(editor.state.value.isSaved)
    }

    @Test
    fun `load shows the host's pair, not the roster row`() = runBlocking {
        val host = gateway(
            describe = BotProfileRead.Loaded(
                HermesProfileDetails(
                    name = "scout",
                    description = "",
                    instructions = "",
                    modelId = "claude-x",
                    modelProvider = "anthropic",
                ),
            ),
        )
        val editor = BotModelEditor(bot(model = "gpt-5", provider = "openai"), host)

        editor.load()

        assertEquals(BotDefaultModel("claude-x", "anthropic"), editor.state.value.model)
        assertEquals(BotDefaultModel("claude-x", "anthropic"), editor.state.value.baseline)
        assertFalse(editor.state.value.isDirty)
        assertFalse(editor.state.value.isLoading)
        assertNull(editor.state.value.error)
        assertEquals(listOf("scout"), host.described)
    }

    @Test
    fun `load keeps the roster pair when the socket is unavailable`() = runBlocking {
        val editor = BotModelEditor(
            bot(model = "gpt-5", provider = "openai"),
            gateway(describe = BotProfileRead.Unavailable),
        )

        editor.load()

        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.baseline)
        assertEquals(BotModelEditorError.Unavailable, editor.state.value.error)
    }

    @Test
    fun `load falls back to the roster pair when describe names no model`() = runBlocking {
        val editor = BotModelEditor(
            bot(model = "gpt-5", provider = "openai"),
            gateway(
                describe = BotProfileRead.Loaded(
                    HermesProfileDetails(name = "scout", description = "", instructions = ""),
                ),
            ),
        )

        editor.load()

        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.baseline)
    }

    @Test
    fun `load reports a refused describe without dropping the visible pair`() = runBlocking {
        val editor = BotModelEditor(
            bot(model = "gpt-5", provider = "openai"),
            gateway(describe = BotProfileRead.Refused("Profiles are off for this host.")),
        )

        editor.load()

        assertEquals(BotModelEditorError.Refused("Profiles are off for this host."), editor.state.value.error)
        assertEquals(BotDefaultModel("gpt-5", "openai"), editor.state.value.model)
    }

    @Test
    fun `load does not overwrite a pick made while it was reading`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val editor = BotModelEditor(
            bot(model = "gpt-5", provider = "openai"),
            GatedDescribeGateway(
                HermesProfileDetails(
                    name = "scout",
                    description = "",
                    instructions = "",
                    modelId = "gpt-4.1",
                    modelProvider = "openai",
                ),
                started,
                release,
            ),
        )

        val job = launch(Dispatchers.Default) { editor.load() }
        withTimeout(2_000) { started.await() }
        editor.select(ModelSummary(id = "claude-x", provider = "anthropic"))
        release.complete(Unit)
        withTimeout(2_000) { job.join() }

        assertEquals(BotDefaultModel("claude-x", "anthropic"), editor.state.value.model)
        assertEquals(BotDefaultModel("gpt-4.1", "openai"), editor.state.value.baseline)
        assertTrue(editor.state.value.isDirty)
        assertTrue(editor.state.value.canSave)
    }

    private class ScriptedGateway(
        var describe: BotProfileRead = BotProfileRead.Unavailable,
        private val replies: MutableList<BotModelWrite> = mutableListOf(),
    ) : BotModelGateway {
        val described = CopyOnWriteArrayList<String>()
        val configured = CopyOnWriteArrayList<HermesProfileChanges>()

        override suspend fun describe(profileName: String): BotProfileRead {
            described += profileName
            return describe
        }

        override suspend fun configure(changes: HermesProfileChanges): BotModelWrite {
            configured += changes
            check(replies.isNotEmpty()) { "the test scripted no profiles.configure answer" }
            return replies.removeAt(0)
        }
    }

    private class GatedGateway(
        private val started: CompletableDeferred<Unit>,
        private val release: CompletableDeferred<Unit>,
    ) : BotModelGateway {
        override suspend fun describe(profileName: String): BotProfileRead = BotProfileRead.Unavailable

        override suspend fun configure(changes: HermesProfileChanges): BotModelWrite {
            started.complete(Unit)
            release.await()
            return BotModelWrite.Applied(HermesProfileApplied(fields = setOf("model")))
        }
    }

    private class GatedDescribeGateway(
        private val details: HermesProfileDetails,
        private val started: CompletableDeferred<Unit>,
        private val release: CompletableDeferred<Unit>,
    ) : BotModelGateway {
        override suspend fun describe(profileName: String): BotProfileRead {
            started.complete(Unit)
            release.await()
            return BotProfileRead.Loaded(details)
        }

        override suspend fun configure(changes: HermesProfileChanges): BotModelWrite =
            BotModelWrite.Applied(HermesProfileApplied())
    }

    private fun gateway(vararg replies: BotModelWrite): ScriptedGateway =
        ScriptedGateway(replies = replies.toMutableList())

    private fun gateway(describe: BotProfileRead): ScriptedGateway =
        ScriptedGateway(describe = describe)

    private fun bot(
        id: String = "scout",
        model: String? = null,
        provider: String? = null,
    ) = BotSummary(
        id = id,
        name = "Scout",
        description = null,
        model = model,
        provider = provider,
        isActive = false,
        isDefault = false,
    )
}
