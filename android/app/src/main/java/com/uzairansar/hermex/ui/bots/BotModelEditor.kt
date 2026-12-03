package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import com.uzairansar.hermex.data.repository.BotModelGateway
import com.uzairansar.hermex.data.repository.BotModelWrite
import com.uzairansar.hermex.data.repository.BotProfileRead
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Why a Default Model read or write did not land, in the sheet's own terms. Local failures are
 * an enum rather than text so every one of them is rendered through the localization catalog;
 * only [Refused] carries the host's words, which are server data and already in its language.
 */
sealed interface BotModelEditorError {
    /** The host socket was not ready: nothing was read or written. */
    data object Unavailable : BotModelEditorError

    /** The host answered a refusal; [message] is its own wording, when it gave one. */
    data class Refused(val message: String?) : BotModelEditorError

    /** The host answered, but the model field did not land. */
    data object Failed : BotModelEditorError
}

/** A pending expensive-model confirmation: the host asked before it will write. */
data class BotModelConfirmation(val message: String?)

/**
 * The bot Default Model sheet's state holder (the screen's ViewModel without an Android
 * `ViewModel` base, so a JVM test can drive it directly).
 *
 * It owns exactly the iOS editor's model field (`BotProfileEditor.draft.model`): the choice on
 * screen, the last choice the host confirmed ([State.baseline]), a pending confirmation, and
 * truthfully-named failures. Saves go through [BotModelGateway] — `profiles.configure` — so the
 * only place a bot's Default Model is stored is the host.
 */
class BotModelEditor(
    private val bot: BotSummary,
    private val gateway: BotModelGateway,
) {
    data class State(
        /** The choice the sheet shows; null when the bot names no model at all. */
        val model: BotDefaultModel? = null,
        /** The last choice the host confirmed (or the roster's, before any write). */
        val baseline: BotDefaultModel? = null,
        val isLoading: Boolean = false,
        val isSaving: Boolean = false,
        /** The last write landed; the sheet may close. */
        val isSaved: Boolean = false,
        val confirmation: BotModelConfirmation? = null,
        val error: BotModelEditorError? = null,
    ) {
        /** The host holds a different model than the one on screen. */
        val isDirty: Boolean
            get() = model != null && model != baseline

        val canSave: Boolean
            get() = isDirty && !isSaving
    }

    private val _state = MutableStateFlow(State(model = BotDefaultModel.from(bot), baseline = BotDefaultModel.from(bot)))
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Reads `profiles.describe` so the pair on screen is the host's current one, not a roster
     * row that may be older. The roster's pair stays the baseline when the read cannot land:
     * a connection problem must not turn a visible value into "no model".
     */
    suspend fun load() {
        _state.update { it.copy(isLoading = true, error = null) }
        when (val read = gateway.describe(bot.id)) {
            is BotProfileRead.Loaded -> {
                val model = BotDefaultModelPolicy.initial(read.details, bot)
                _state.update { current ->
                    // A pick made while the read was in flight is the user's, not stale data.
                    if (current.isDirty) {
                        current.copy(isLoading = false, baseline = model ?: current.baseline)
                    } else {
                        current.copy(isLoading = false, model = model, baseline = model, error = null)
                    }
                }
            }

            BotProfileRead.Unavailable ->
                _state.update { it.copy(isLoading = false, error = BotModelEditorError.Unavailable) }

            is BotProfileRead.Refused ->
                _state.update {
                    it.copy(isLoading = false, error = BotModelEditorError.Refused(read.message))
                }
        }
    }

    /** The user picked a row in the shared picker. Nothing is written until [save]. */
    fun select(model: ModelSummary) {
        val id = model.modelIdentifier ?: return
        val provider = model.normalizedProvider ?: return
        _state.update {
            it.copy(
                model = BotDefaultModel(id, provider),
                isSaved = false,
                confirmation = null,
                error = null,
            )
        }
    }

    /** Writes the pair on screen with no confirmation flag (iOS `save()`). */
    suspend fun save() = write(confirmed = false)

    /**
     * Resends the pair the host asked to confirm (iOS `confirmModelChange()`): same body, plus
     * `confirm_expensive_model: true`. Declining leaves the choice on screen and unsaved.
     */
    suspend fun confirm() {
        if (_state.value.confirmation == null) return
        _state.update { it.copy(confirmation = null) }
        write(confirmed = true)
    }

    /** The user declined; the choice stays unsaved and the host is untouched. */
    fun declineConfirmation() {
        _state.update { it.copy(confirmation = null) }
    }

    private suspend fun write(confirmed: Boolean) {
        val model = _state.value.model ?: return
        // iOS `save(fields:confirmedModel:)` returns unless a field is dirty (`:337`): an
        // unchanged pair never reaches the host, however the sheet got here.
        if (!_state.value.isDirty) return
        if (!model.isWritable || _state.value.isSaving) return
        _state.update { it.copy(isSaving = true, error = null) }
        when (val write = gateway.configure(BotDefaultModelPolicy.changes(bot.id, model, confirmed))) {
            is BotModelWrite.Applied -> when (val outcome = BotDefaultModelPolicy.outcome(model, write.applied)) {
                is BotModelSaveOutcome.Saved -> _state.update {
                    it.copy(baseline = outcome.model, model = outcome.model, isSaved = true)
                }

                is BotModelSaveOutcome.ConfirmationRequired -> _state.update {
                    it.copy(confirmation = BotModelConfirmation(outcome.message))
                }

                is BotModelSaveOutcome.Failed -> _state.update {
                    it.copy(error = BotModelEditorError.Failed)
                }
            }

            BotModelWrite.Unavailable ->
                _state.update { it.copy(error = BotModelEditorError.Unavailable) }

            is BotModelWrite.Refused ->
                _state.update { it.copy(error = BotModelEditorError.Refused(write.message)) }
        }
        _state.update { it.copy(isSaving = false) }
    }
}
