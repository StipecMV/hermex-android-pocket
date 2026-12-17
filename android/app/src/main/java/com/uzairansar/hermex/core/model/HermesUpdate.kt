package com.uzairansar.hermex.core.model

/**
 * Settings' update contract on a Hermes host (#211), ported from iOS
 * `Networking/Hermes/HermesUpdateClient.swift:57-190`: `GET /api/hermes/update/check`, its
 * `POST /api/hermes/update` answer, `GET /api/actions/hermes-update/status` and
 * `GET /api/hermes/update/receipt`.
 *
 * Every type reads tolerantly: a field the host omits or renames is unknown, never a decode
 * failure, and a value this build doesn't know is kept rather than dropped.
 */

/** `GET /api/hermes/update/check`: whether the install is behind, and whether the dashboard can update it in place. */
data class HermesUpdateCheck(
    val installMethod: String?,
    /** The host's release with any build suffix, such as `0.21.5+6146.g46904a3`. */
    val currentVersion: String?,
    /** Commits behind: 0 when current, -1 for an unknown count, null when the check couldn't run. */
    val behind: Int?,
    val updateAvailable: Boolean,
    val canApply: Boolean,
    val updateCommand: String?,
    /** The host's guidance, such as why the check couldn't run. */
    val message: String?,
    /** What the check offers this build, which can be newer than its release channel. */
    val offer: HermesUpdateOffer,
) {
    /**
     * The command for the user to run on the host, or null when there is none to copy: a
     * containerised host's `update_command` is a sentence rather than a command.
     */
    val hostCommand: String?
        get() = if (installMethod == MANAGED_RUNTIME) null else updateCommand?.takeIf { it.isNotEmpty() }

    companion object {
        /** iOS `HermesUpdateCheck.hostCommand`: a containerised host updates outside Hermes. */
        const val MANAGED_RUNTIME: String = "managed-runtime"
    }
}

/** What the check offers this build (iOS `HermesUpdateCheck.Offer`). */
enum class HermesUpdateOffer {
    /** A newer release, or nothing new, by `update_available`. */
    Update,

    /** Nothing to update. */
    Nothing,

    /** `rollback_to`: the only release on offer is older, and applying it moves back. */
    MoveBack,

    /** `held`: the host keeps this build, which is newer than the release on offer. */
    Held,
}

/** `POST /api/hermes/update`'s answer (iOS `HermesUpdateStart`). */
sealed interface HermesUpdateStart {
    /** The update started, or was already running; [pid] is its process on the host. */
    data class Started(val pid: Int?) : HermesUpdateStart

    /** The host can't update this install in place: its reason and the command to run there. */
    data class Refused(val error: String?, val message: String?, val command: String?) : HermesUpdateStart {
        /**
         * The refused command for the user to copy, or null when there is none: a containerised
         * host's is a sentence, and the dashboard refuses a self-managed update entirely.
         */
        val hostCommand: String?
            get() = if (error == MANAGED_EXTERNALLY) null else command?.takeIf { it.isNotEmpty() }
    }

    companion object {
        /** iOS `HermesUpdateStart.hostCommand`: the host updates this install itself. */
        const val MANAGED_EXTERNALLY: String = "dashboard_update_managed_externally"
    }
}

/** A receipt's outcome (iOS `HermesUpdateReceipt.Outcome`). */
sealed interface HermesUpdateOutcome {
    data object Running : HermesUpdateOutcome
    data object Success : HermesUpdateOutcome
    data object Partial : HermesUpdateOutcome
    data object Failed : HermesUpdateOutcome
    data object Refused : HermesUpdateOutcome

    /** A value this build doesn't know, read as a failure. */
    data class Other(val value: String) : HermesUpdateOutcome

    companion object {
        fun from(value: String): HermesUpdateOutcome = when (value) {
            "running" -> Running
            "success" -> Success
            "partial" -> Partial
            "failed" -> Failed
            "refused" -> Refused
            else -> Other(value)
        }
    }
}

/**
 * The summary of an update receipt, the host's durable record of its latest `hermes update`,
 * written when the run finishes, including refused and failed runs, and kept across the
 * dashboard's restart. A run in progress is not in it until it finishes.
 */
data class HermesUpdateReceipt(
    val outcome: HermesUpdateOutcome?,
    /** When the run started, by the host's clock; tells one run's receipt from the next. */
    val startedAt: String?,
    /** The release the update installed; null when the host couldn't read it. */
    val postVersion: String?,
)

/**
 * `GET /api/actions/hermes-update/status`. After the dashboard restarts it no longer tracks
 * the process: `running` is false, `pid` is null, and `exitCode` comes from the log's
 * completion marker or from the latest receipt, which can be an earlier run's.
 */
data class HermesUpdateStatus(
    val running: Boolean,
    val exitCode: Int?,
    /** The update process while this dashboard still tracks it; null after a restart. */
    val pid: Int?,
    /** The tail of the host's update log. */
    val lines: List<String>,
    val receipt: HermesUpdateReceipt?,
    /** The host's wait for running work and its cancel state (#1910); null when the host doesn't say. */
    val wait: HermesUpdateWait? = null,
)

/**
 * What the host says about an update waiting for running work (#1910, iOS `HermesUpdateWait`).
 * Present only when the status carries `waiting_for_idle`, which is how the app tells a host
 * that pauses `hermes update` from one whose waiting turns stop.
 */
data class HermesUpdateWait(
    val actionID: String?,
    val isWaiting: Boolean = false,
    val secondsLeft: Int? = null,
    val canCancel: Boolean = false,
    val isCancelling: Boolean = false,
    val isCancelled: Boolean = false,
    val work: List<HermesUpdateWork> = emptyList(),
)

/** One piece of work holding an update back (#1910, iOS `HermesUpdateWork`). */
data class HermesUpdateWork(
    val kind: String?,
    val title: String?,
    val sessionID: String?,
    val profile: String?,
    val currentTool: String?,
    val elapsedSeconds: Int?,
    val waitsForUser: Boolean = false,
)
