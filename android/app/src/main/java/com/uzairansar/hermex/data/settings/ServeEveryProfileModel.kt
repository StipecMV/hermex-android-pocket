package com.uzairansar.hermex.data.settings

import com.uzairansar.hermex.core.network.ApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Serve Every Profile screen's state (iOS `ServeEveryProfileModel`,
 * `ServeEveryProfileView.swift:8-174`): reads the host's preflight, removes a duplicate bot
 * credential from the Profile the user says shouldn't keep it, then starts the migration after one
 * confirmation, waits for the restarted gateway, and checks that `profile`'s chats open.
 */
data class ServeEveryProfileState(
    val phase: Phase = Phase.Loading,
    /** Per duplicate bot id, the Profile that keeps it; the one that answers today until the user picks. */
    val keepers: Map<String, String> = emptyMap(),
    /** The Profile whose chats couldn't open, checked once the gateway is back; nil from Settings. */
    val profile: String? = null,
) {
    sealed interface Phase {
        data object Loading : Phase
        /** A read or write failed; Try Again reads the plan again. */
        data class Failed(val message: String) : Phase
        /** The preflight, blocked or clear. */
        data class Ready(val plan: HermesMigrationPlan) : Phase
        data class Working(val step: Step) : Phase
        /** The gateway serves every Profile, and `profile` opens. */
        data object Served : Phase
        /** The wait ran out before the gateway served every Profile, or `profile` still didn't open. */
        data object Unconfirmed : Phase
    }

    enum class Step { Removing, Restarting, Checking }

    /** The Profile that keeps [bot]. */
    fun keeper(bot: HermesDuplicateBot): String = keepers[bot.id] ?: bot.keeper

    /** The Profile [bot]'s credential is removed from: whichever of its two doesn't keep it. */
    fun loser(bot: HermesDuplicateBot): String = if (keeper(bot) == bot.keeper) bot.other else bot.keeper
}

class ServeEveryProfileModel(
    private val client: GatewayMigrationClient,
    profile: String? = null,
    private val restartDelaysMillis: List<Long> = DEFAULT_RESTART_DELAYS_MILLIS,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val _state = MutableStateFlow(ServeEveryProfileState(profile = profile))
    val state: StateFlow<ServeEveryProfileState> = _state

    /** Called once, when the gateway serves every Profile. */
    var onServed: (() -> Unit)? = null

    /** Duplicate bots a removal didn't clear; every later plan read shows them as blockers the fix doesn't handle. */
    private var unhandled: Set<String> = emptySet()

    fun keep(bot: HermesDuplicateBot, profile: String) {
        _state.value = _state.value.copy(keepers = _state.value.keepers + (bot.id to profile))
    }

    suspend fun reload() {
        _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Loading)
        readPlan()
    }

    /**
     * Removes each duplicate bot's credential from the Profile that doesn't keep it, then reads the
     * plan again. A duplicate the host still reports could not be removed from here, so it joins
     * the blockers the recovery chat is for (`unhandled`).
     */
    suspend fun removeDuplicates() {
        val ready = _state.value.phase as? ServeEveryProfileState.Phase.Ready ?: return
        val plan = ready.plan
        _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Working(ServeEveryProfileState.Step.Removing))
        try {
            for (bot in plan.duplicateBots) {
                client.remove(bot, _state.value.loser(bot))
            }
            val next = client.plan()
            unhandled = unhandled + (plan.duplicateBots.map { it.id }.intersect(next.duplicateBots.map { it.id }.toSet()))
            _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Ready(next.unhandling(unhandled)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Failed(error.message.orEmpty()))
        }
    }

    /**
     * Starts the migration, then waits for the restarted gateway to serve every Profile, and checks
     * that the Profile's chats open.
     */
    suspend fun migrate() {
        val ready = _state.value.phase as? ServeEveryProfileState.Phase.Ready ?: return
        val plan = ready.plan
        if (plan.isBlocked) return
        _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Working(ServeEveryProfileState.Step.Restarting))
        try {
            client.migrate()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ApiError.Network) {
            // A request the restart dropped started the migration as surely as an answer.
        } catch (error: Throwable) {
            _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Failed(error.message.orEmpty()))
            return
        }
        val last = lastAnswer(
            delays = restartDelaysMillis,
            probe = {
                try {
                    client.plan()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            },
            isFinal = { it.servesEveryProfile },
        )
        if (last == null || !last.servesEveryProfile) {
            // A migration the host refused leaves its blockers in the plan.
            _state.value = _state.value.copy(
                phase = when {
                    last == null -> ServeEveryProfileState.Phase.Unconfirmed
                    last.isBlocked -> ServeEveryProfileState.Phase.Ready(last)
                    else -> ServeEveryProfileState.Phase.Unconfirmed
                },
            )
            return
        }
        confirmServed()
    }

    private suspend fun readPlan() {
        try {
            val plan = client.plan().unhandling(unhandled)
            if (plan.servesEveryProfile && !plan.isBlocked) {
                confirmServed()
            } else {
                _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Ready(plan))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Failed(error.message.orEmpty()))
        }
    }

    /**
     * The gateway serves every Profile: `profile`'s socket opens, or it's Unconfirmed. Migration
     * and every plan read that finds it so (Check Again included) end here.
     */
    private suspend fun confirmServed() {
        val profile = _state.value.profile
        if (profile != null) {
            _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Working(ServeEveryProfileState.Step.Checking))
            val opens = client.opens(profile)
            if (!opens) {
                _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Unconfirmed)
                return
            }
        }
        _state.value = _state.value.copy(phase = ServeEveryProfileState.Phase.Served)
        onServed?.invoke()
    }

    /**
     * Sleeps each of [delays] in turn and then asks [probe], until [isFinal] holds for its answer or
     * the schedule runs out (iOS `HermesRestartWait.lastAnswer`). The last answer stands.
     */
    private suspend fun lastAnswer(
        delays: List<Long>,
        probe: suspend () -> HermesMigrationPlan?,
        isFinal: (HermesMigrationPlan) -> Boolean,
    ): HermesMigrationPlan? {
        var answer: HermesMigrationPlan? = null
        for (delayMillis in delays) {
            try {
                sleep(delayMillis)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                break
            }
            answer = probe()
            if (answer != null && isFinal(answer)) break
        }
        return answer
    }

    companion object {
        /** The Profile a gateway serving only one serves, where the recovery chat opens. */
        const val SERVED_PROFILE = "default"

        /** iOS's default restart schedule: 2, 2, 3, 3, 5, 5, then six tens, in milliseconds. */
        val DEFAULT_RESTART_DELAYS_MILLIS: List<Long> = listOf(2, 2, 3, 3, 5, 5, 10, 10, 10, 10, 10, 10)
            .map { it * 1_000L }

        /**
         * The recovery chat's text for blockers Hermex can't fix on the phone (iOS
         * `ServeEveryProfileModel.openRecoveryChat`): names the unserved Profile and the host's
         * words, and asks the agent to explain the dry run and propose commands, under the triage
         * playbook's guardrails. Nothing is sent until the user does.
         */
        fun recoveryPrompt(profile: String?, blockers: List<String>): String {
            val who = if (profile != null) {
                "the $profile Profile's chats"
            } else {
                "chats on every Profile but $SERVED_PROFILE"
            }
            return "Hermex, the Android app I use to reach you, can't open $who on this host's Webapp: " +
                "its gateway serves only one Profile. The host says:\n\n" +
                blockers.joinToString("\n\n") +
                "\n\nExplain what blocks it and how to make one gateway serve every Profile. " +
                "You can run `hermes gateway migrate --multiplex --dry-run`, which changes nothing, " +
                "and walk me through its output. Then propose each command or config change for me to " +
                "run, and explain it. Don't read `.env` or other credential files, and don't restart " +
                "the gateway or change config yourself: restarting it ends this chat."
        }
    }
}
