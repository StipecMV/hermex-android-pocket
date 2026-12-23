package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.KanbanAssigneeHistory
import com.uzairansar.hermex.core.model.KanbanBoardSnapshot
import com.uzairansar.hermex.core.model.KanbanCardDetailEnvelope
import com.uzairansar.hermex.core.model.KanbanCardMutationEnvelope
import com.uzairansar.hermex.core.model.KanbanCardSummary
import com.uzairansar.hermex.core.model.KanbanColumn
import com.uzairansar.hermex.core.model.KanbanCreateCardRequestBody
import com.uzairansar.hermex.core.model.KanbanDependencyLinks
import com.uzairansar.hermex.core.model.KanbanEditCardRequestBody
import com.uzairansar.hermex.core.model.KanbanModelGroup
import com.uzairansar.hermex.core.model.KanbanModelOption
import com.uzairansar.hermex.core.model.KanbanOverrideChange
import com.uzairansar.hermex.core.model.KanbanStats
import com.uzairansar.hermex.data.repository.KanbanBrowseDataSource
import com.uzairansar.hermex.data.repository.KanbanBrowseFilters
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KanbanCardEditorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun createStartsWithSafeDefaultsAndValidatesRequiredFields() = runTest {
        val model = createModel(FakeEditorDataSource())

        assertEquals(KanbanCardEditorAvailability.Ready, model.state.value.availability)
        assertEquals("triage", model.state.value.draft.status)
        assertEquals("scratch", model.state.value.draft.workspaceKind)

        model.requestSave()

        assertEquals(
            KanbanCardEditorSubmission.ValidationFailed(KanbanCardEditorField.Title),
            model.state.value.submission,
        )
    }

    @Test
    fun readyUnassignedCreateRequiresExplicitConfirmation() = runTest {
        val repository = FakeEditorDataSource()
        val model = createModel(repository)
        model.updateDraft { it.copy(title = "Ready", status = "ready") }

        model.requestSave()

        assertTrue(model.state.value.readyUnassignedConfirmation)
        assertEquals(0, repository.createCalls)

        model.confirmReadyAndSave()

        assertEquals(1, repository.createCalls)
        assertTrue(model.state.value.submission is KanbanCardEditorSubmission.Succeeded)
    }

    @Test
    fun createNormalizesOptionalFieldsAndKeepsStableIdempotencyKeyAcrossRetry() = runTest {
        val repository = FakeEditorDataSource()
        repository.createLoader = { throw IOException("write disconnected") }
        repository.snapshotLoader = { snapshot(emptyList()) }
        val model = createModel(repository)
        model.updateDraft {
            it.copy(
                title = "  New Card  ",
                body = "  Markdown body  ",
                priorityText = "2",
                assignee = " builder ",
                tenant = " app ",
                workspaceKind = "worktree",
                workspacePath = " /workspace/card ",
                skillsText = " android, review ",
                maximumRuntimeText = "3600",
                prerequisiteId = " CARD-P ",
            )
        }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Failed, model.state.value.submission)
        val first = repository.createBodies.single()
        assertEquals("New Card", first.title)
        assertEquals("  Markdown body  ", first.body)
        assertEquals(listOf("android", "review"), first.skills)
        assertEquals(listOf("CARD-P"), first.parents)
        assertNull(first.modelOverride)
        assertNull(first.providerOverride)
        assertNull(first.reasoningEffort)

        model.retry()

        assertEquals(2, repository.createBodies.size)
        assertEquals(first.idempotencyKey, repository.createBodies.last().idempotencyKey)
    }

    @Test
    fun ambiguousCreateCompletesOnlyWhenExactlyOneNewCanonicalCardMatches() = runTest {
        val repository = FakeEditorDataSource()
        repository.createLoader = { throw IOException("timeout") }
        val canonical = card("CARD-NEW", "Canonical")
        repository.snapshotLoader = { snapshot(listOf(canonical)) }
        val model = createModel(repository)
        model.updateDraft { it.copy(title = "Canonical") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Succeeded("CARD-NEW"), model.state.value.submission)
    }

    @Test
    fun ambiguousCreateWithMultipleMatchesIsUncertainAndCannotRetryBlindly() = runTest {
        val repository = FakeEditorDataSource()
        repository.createLoader = { throw IOException("timeout") }
        repository.snapshotLoader = {
            snapshot(listOf(card("CARD-A", "Duplicate"), card("CARD-B", "Duplicate")))
        }
        val model = createModel(repository)
        model.updateDraft { it.copy(title = "Duplicate") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.OutcomeUncertain, model.state.value.submission)
        assertFalse(model.state.value.canSubmit)
        model.retry()
        assertEquals(1, repository.createCalls)
    }

    @Test
    fun readOnlyMutationResponseClosesTheEditorWriteGate() = runTest {
        val repository = FakeEditorDataSource()
        repository.createLoader = { body ->
            KanbanCardMutationEnvelope(card = cardFromCreate("CARD-NEW", body), readOnly = true)
        }
        val model = createModel(repository)
        model.updateDraft { it.copy(title = "Rejected") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Failed, model.state.value.submission)
        assertTrue(model.state.value.capabilityUnavailable)
        assertFalse(model.state.value.canSubmit)
    }

    @Test
    fun editPreflightDetectsRemoteConflictBeforeAnyWrite() = runTest {
        val repository = FakeEditorDataSource()
        repository.detailLoader = { call ->
            if (call == 1) detail(card("CARD-1", "Original")) else detail(card("CARD-1", "Server changed"))
        }
        val model = editModel(repository)
        model.updateDraft { it.copy(title = "Local draft") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Conflict, model.state.value.submission)
        assertEquals("Local draft", model.state.value.draft.title)
        assertEquals("Server changed", model.state.value.remoteCard?.title)
        assertEquals(0, repository.editCalls)
    }

    @Test
    fun conflictCanReloadServerOrExplicitlyOverwritePreservedDraft() = runTest {
        val repository = FakeEditorDataSource()
        repository.detailLoader = { call ->
            if (call == 1) detail(card("CARD-1", "Original")) else detail(card("CARD-1", "Server changed"))
        }
        val reloadModel = editModel(repository)
        reloadModel.updateDraft { it.copy(title = "Local draft") }
        reloadModel.requestSave()

        reloadModel.reloadServerVersion()

        assertEquals("Server changed", reloadModel.state.value.draft.title)
        assertEquals(KanbanCardEditorSubmission.Idle, reloadModel.state.value.submission)

        val overwriteRepository = FakeEditorDataSource()
        overwriteRepository.detailLoader = { call ->
            if (call == 1) detail(card("CARD-1", "Original")) else detail(card("CARD-1", "Server changed"))
        }
        val overwriteModel = editModel(overwriteRepository)
        overwriteModel.updateDraft { it.copy(title = "Local draft") }
        overwriteModel.requestSave()

        overwriteModel.reviewAndOverwrite()

        assertEquals(1, overwriteRepository.editCalls)
        assertEquals("Local draft", overwriteRepository.editBodies.single().title)
        assertEquals(KanbanCardEditorSubmission.Succeeded("CARD-1"), overwriteModel.state.value.submission)
    }

    @Test
    fun failedEditWriteReconcilesCanonicalResultBeforeSuccess() = runTest {
        val repository = FakeEditorDataSource()
        repository.detailLoader = { call ->
            when (call) {
                1, 2 -> detail(card("CARD-1", "Original"))
                else -> detail(card("CARD-1", "Edited"))
            }
        }
        repository.editLoader = { _, _ -> throw IOException("timeout") }
        val model = editModel(repository)
        model.updateDraft { it.copy(title = "Edited") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Succeeded("CARD-1"), model.state.value.submission)
        assertEquals(3, repository.detailCalls)
    }

    @Test
    fun editPreflightReadFailureIsDefinitiveForTheAttemptAndNeverWrites() = runTest {
        val repository = FakeEditorDataSource()
        val model = editModel(repository)
        repository.detailLoader = { throw IOException("offline before write") }
        model.updateDraft { it.copy(title = "Edited") }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Failed, model.state.value.submission)
        assertEquals(0, repository.editCalls)
    }

    @Test
    fun cardModelAndThinkingOverridesSeedTheEditor() = runTest {
        val overridden = overriddenCard("CARD-1", model = "claude-opus-5-5", provider = "anthropic", thinking = "none")
        val repository = FakeEditorDataSource()
        repository.detailLoader = { detail(overridden) }
        val model = editModel(repository, backend = KanbanBackend.Hermes, baseline = overridden)

        val draft = model.state.value.draft

        assertEquals("claude-opus-5-5", draft.modelOverride?.id)
        assertEquals("anthropic", draft.modelOverride?.providerId)
        assertEquals("none", draft.thinking)
    }

    @Test
    fun webuiBackendNeverAsksForModelOptionsAndOffersNoSection() = runTest {
        val repository = FakeEditorDataSource()
        repository.modelOptionsLoader = { modelGroups() }
        val model = createModel(repository)

        model.loadModelOptions()

        assertEquals(0, repository.modelOptionsCalls)
        assertNull(model.state.value.modelGroups)
        assertFalse(model.state.value.offersModelOverrides)
    }

    @Test
    fun hermesLoadsModelOptionsOnceAndOffersModelOverrides() = runTest {
        val repository = FakeEditorDataSource()
        repository.modelOptionsLoader = { modelGroups() }
        val model = createModel(repository, backend = KanbanBackend.Hermes)

        model.loadModelOptions()
        model.loadModelOptions()

        assertEquals(1, repository.modelOptionsCalls)
        assertEquals(modelGroups(), model.state.value.modelGroups)
        assertTrue(model.state.value.offersModelOverrides)
    }

    @Test
    fun failedModelOptionsLeaveTheModelSectionHidden() = runTest {
        val repository = FakeEditorDataSource()
        repository.modelOptionsLoader = { throw IOException("model-options unavailable") }
        val model = createModel(repository, backend = KanbanBackend.Hermes)

        model.loadModelOptions()

        assertNull(model.state.value.modelGroups)
        assertFalse(model.state.value.offersModelOverrides)
    }

    @Test
    fun archivedCardsHideModelOverridesWhileRunningCardsShowNextRunFooter() = runTest {
        val modelOptions = modelGroups()
        val archivedCard = overriddenCard("CARD-1", status = "archived", model = null, provider = null, thinking = null)
        val archivedRepository = FakeEditorDataSource().apply {
            detailLoader = { detail(archivedCard) }
            modelOptionsLoader = { modelOptions }
        }
        val archived = editModel(archivedRepository, backend = KanbanBackend.Hermes, baseline = archivedCard)
        archived.loadModelOptions()

        assertFalse(archived.state.value.offersModelOverrides)
        assertFalse(archived.state.value.overridesApplyOnNextRun)

        val runningCard = overriddenCard("CARD-1", status = "running", model = null, provider = null, thinking = null)
        val runningRepository = FakeEditorDataSource().apply {
            detailLoader = { detail(runningCard) }
            modelOptionsLoader = { modelOptions }
        }
        val running = editModel(runningRepository, backend = KanbanBackend.Hermes, baseline = runningCard)
        running.loadModelOptions()

        assertTrue(running.state.value.offersModelOverrides)
        assertTrue(running.state.value.overridesApplyOnNextRun)

        val create = createModel(FakeEditorDataSource(), backend = KanbanBackend.Hermes)
        assertFalse(create.state.value.overridesApplyOnNextRun)
    }

    @Test
    fun createSendsOnlyTheOverridesTheUserPicked() = runTest {
        val repository = FakeEditorDataSource()
        val model = createModel(repository, backend = KanbanBackend.Hermes)
        model.loadModelOptions()
        model.updateDraft {
            it.copy(
                title = "New Card",
                modelOverride = option("claude-opus-5-5"),
                thinking = "high",
            )
        }

        model.requestSave()

        assertEquals(KanbanCardEditorSubmission.Succeeded("CARD-NEW"), model.state.value.submission)
        val body = repository.createBodies.single()
        assertEquals("claude-opus-5-5", body.modelOverride)
        assertEquals("anthropic", body.providerOverride)
        assertEquals("high", body.reasoningEffort)
    }

    @Test
    fun editSendsOnlyTheOverridesThatChanged() = runTest {
        val modelOptions = modelGroups()
        val cases = listOf(
            EditOverrideCase(
                opened = overriddenCard("CARD-1", model = "claude-opus-5-5", provider = "anthropic", thinking = "high"),
                edit = { it.copy(title = "Renamed") },
                sentModel = null,
                sentThinking = null,
            ),
            EditOverrideCase(
                opened = overriddenCard("CARD-1", model = "claude-opus-5-5", provider = "anthropic", thinking = "high"),
                edit = { it.copy(modelOverride = option("claude-sonnet-5-5"), thinking = "none") },
                sentModel = KanbanOverrideChange.Set(option("claude-sonnet-5-5")),
                sentThinking = KanbanOverrideChange.Set("none"),
            ),
            EditOverrideCase(
                opened = overriddenCard("CARD-1", model = "claude-sonnet-5-5", provider = "anthropic", thinking = "none"),
                edit = { it.copy(modelOverride = null, thinking = null) },
                sentModel = KanbanOverrideChange.Inherit,
                sentThinking = KanbanOverrideChange.Inherit,
            ),
        )
        cases.forEach { case ->
            val repository = FakeEditorDataSource().apply {
                detailLoader = { detail(case.opened) }
                modelOptionsLoader = { modelOptions }
                editLoader = { id, body ->
                    KanbanCardMutationEnvelope(card = appliedEdit(case.opened.copy(cardId = id), body), readOnly = false)
                }
            }
            val model = editModel(repository, backend = KanbanBackend.Hermes, baseline = case.opened)
            model.loadModelOptions()
            assertTrue("model section offered for ${case.opened}", model.state.value.offersModelOverrides)

            model.updateDraft(case.edit)
            model.requestSave()

            assertEquals(KanbanCardEditorSubmission.Succeeded("CARD-1"), model.state.value.submission)
            val body = repository.editBodies.single()
            assertEquals(case.sentModel, body.modelOverride)
            assertEquals(case.sentThinking, body.reasoningEffort)
        }
    }

    private data class EditOverrideCase(
        val opened: KanbanCardSummary,
        val edit: (KanbanCardEditorDraft) -> KanbanCardEditorDraft,
        val sentModel: KanbanOverrideChange<KanbanModelOption>?,
        val sentThinking: KanbanOverrideChange<String>?,
    )

    private fun createModel(
        repository: FakeEditorDataSource,
        backend: KanbanBackend = KanbanBackend.Webui,
    ) = KanbanCardEditorViewModel(
        repository = repository,
        board = "main",
        mode = KanbanCardEditorMode.Create,
        profileOptions = listOf("builder"),
        tenantOptions = listOf("app"),
        prerequisiteOptions = listOf(card("CARD-P", "Parent")),
        baselineCards = listOf(card("CARD-OLD", "Old")),
        allowsMutation = true,
        idempotencyKey = "stable-idempotency-key",
        backend = backend,
    )

    private fun editModel(
        repository: FakeEditorDataSource,
        backend: KanbanBackend = KanbanBackend.Webui,
        baseline: KanbanCardSummary = card("CARD-1", "Original"),
    ) = KanbanCardEditorViewModel(
        repository = repository,
        board = "main",
        mode = KanbanCardEditorMode.Edit(checkNotNull(baseline.cardId)),
        profileOptions = listOf("builder"),
        tenantOptions = listOf("app"),
        prerequisiteOptions = emptyList(),
        baselineCards = listOf(baseline),
        allowsMutation = true,
        backend = backend,
    )

    private class FakeEditorDataSource : KanbanBrowseDataSource {
        var detailCalls = 0
        var createCalls = 0
        var editCalls = 0
        var modelOptionsCalls = 0
        val createBodies = mutableListOf<KanbanCreateCardRequestBody>()
        val editBodies = mutableListOf<KanbanEditCardRequestBody>()
        var modelOptionsLoader: suspend () -> List<KanbanModelGroup> = { emptyList() }
        var detailLoader: suspend (Int) -> KanbanCardDetailEnvelope = { detail(card("CARD-1", "Original")) }
        var snapshotLoader: suspend () -> KanbanBoardSnapshot = { snapshot(emptyList()) }
        var createLoader: suspend (KanbanCreateCardRequestBody) -> KanbanCardMutationEnvelope = { body ->
            KanbanCardMutationEnvelope(card = cardFromCreate("CARD-NEW", body), readOnly = false)
        }
        var editLoader: suspend (String, KanbanEditCardRequestBody) -> KanbanCardMutationEnvelope = { id, body ->
            KanbanCardMutationEnvelope(card = cardFromEdit(id, body), readOnly = false)
        }

        override suspend fun compatibilityHandshake() = error("unused")
        override suspend fun boardSnapshot(board: String, filters: KanbanBrowseFilters): KanbanBoardSnapshot =
            snapshotLoader()
        override suspend fun stats(board: String): KanbanStats = error("unused")
        override suspend fun assignees(board: String): KanbanAssigneeHistory = error("unused")
        override suspend fun cardDetail(cardId: String, board: String): KanbanCardDetailEnvelope {
            detailCalls += 1
            return detailLoader(detailCalls)
        }
        override suspend fun createCard(board: String, body: KanbanCreateCardRequestBody): KanbanCardMutationEnvelope {
            createCalls += 1
            createBodies += body
            return createLoader(body)
        }
        override suspend fun editCard(
            cardId: String,
            board: String,
            body: KanbanEditCardRequestBody,
        ): KanbanCardMutationEnvelope {
            editCalls += 1
            editBodies += body
            return editLoader(cardId, body)
        }

        override suspend fun kanbanModelOptions(): List<KanbanModelGroup> {
            modelOptionsCalls += 1
            return modelOptionsLoader()
        }
    }

    private companion object {
        fun card(id: String, title: String) = KanbanCardSummary(
            cardId = id,
            title = title,
            body = null,
            status = "triage",
            priority = 0,
            workspaceKind = "scratch",
        )
        fun detail(card: KanbanCardSummary) = KanbanCardDetailEnvelope(
            card = card,
            links = KanbanDependencyLinks(prerequisites = emptyList()),
            readOnly = false,
        )
        fun snapshot(cards: List<KanbanCardSummary>) = KanbanBoardSnapshot(
            columns = listOf(KanbanColumn(name = "triage", cards = cards)),
            changed = true,
            readOnly = false,
        )
        fun cardFromCreate(id: String, body: KanbanCreateCardRequestBody) = KanbanCardSummary(
            cardId = id,
            title = body.title,
            body = body.body,
            status = body.status,
            priority = body.priority,
            assignee = body.assignee,
            tenant = body.tenant,
            workspaceKind = body.workspaceKind,
            workspacePath = body.workspacePath,
            skills = body.skills,
            maxRuntimeSeconds = body.maxRuntimeSeconds,
            modelOverride = body.modelOverride,
            providerOverride = body.providerOverride,
            reasoningEffort = body.reasoningEffort,
        )
        fun cardFromEdit(id: String, body: KanbanEditCardRequestBody) = KanbanCardSummary(
            cardId = id,
            title = body.title,
            body = body.body,
            status = body.status ?: "triage",
            priority = body.priority,
            assignee = body.assignee,
            tenant = body.tenant,
            workspaceKind = "scratch",
        )
        fun option(id: String, provider: String = "anthropic") =
            KanbanModelOption(id = id, displayName = id, providerId = provider)
        fun modelGroups() = listOf(
            KanbanModelGroup(
                id = "anthropic",
                name = "anthropic",
                providerId = "anthropic",
                models = listOf(option("claude-opus-5-5"), option("claude-sonnet-5-5")),
            ),
            KanbanModelGroup(
                id = "custom",
                name = "custom",
                providerId = "custom",
                models = listOf(option("hermex-stub", provider = "custom")),
            ),
        )
        fun overriddenCard(
            id: String,
            status: String = "ready",
            model: String? = "claude-opus-5-5",
            provider: String? = "anthropic",
            thinking: String? = "high",
        ) = KanbanCardSummary(
            cardId = id,
            title = "Ready card",
            status = status,
            priority = 0,
            workspaceKind = "scratch",
            modelOverride = model,
            providerOverride = provider,
            reasoningEffort = thinking,
        )
        fun appliedEdit(existing: KanbanCardSummary, body: KanbanEditCardRequestBody): KanbanCardSummary {
            val modelChange = body.modelOverride
            val thinkingChange = body.reasoningEffort
            return existing.copy(
                title = body.title,
                body = body.body,
                tenant = body.tenant,
                priority = body.priority,
                assignee = body.assignee,
                status = body.status ?: existing.status,
                modelOverride = if (modelChange == null) existing.modelOverride else modelChange.value?.id,
                providerOverride = if (modelChange == null) existing.providerOverride else modelChange.value?.providerId,
                reasoningEffort = if (thinkingChange == null) existing.reasoningEffort else thinkingChange.value,
            )
        }
    }
}
