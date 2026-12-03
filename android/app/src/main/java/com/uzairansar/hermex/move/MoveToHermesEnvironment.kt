package com.uzairansar.hermex.move

import com.uzairansar.hermex.data.secure.ServerAccount

/** One destination Profile a Move can route a source Profile to. */
data class MoveDestinationProfile(
    val name: String,
    /** The Profile `profiles.list` marks `is_default`, which an unmatched source Profile starts on. */
    val isDefault: Boolean = false,
)

/**
 * What the Move to Hermes screen reaches outside itself (#147), as `MoveToHermesModel.Environment`
 * does on iOS. Tests replace every part; `AppContainer` builds the production one.
 */
interface MoveToHermesEnvironment {
    /** The destination's Profile roster, as Review lists it. Throws when it can't be read. */
    suspend fun destinationProfiles(destination: ServerAccount): List<MoveDestinationProfile>

    /** The webui list from `source`, every destination read from `destination`. */
    fun reads(source: ServerAccount, destination: ServerAccount): MoveToHermesReadTransport

    /** A runner over this pair's journal, with the source's streaming check. */
    fun runner(source: ServerAccount, destination: ServerAccount): MoveToHermesRunner

    /** The journal at [key], without changing anything. */
    suspend fun openJournal(key: MoveJournalKey): MoveJournalOpened

    /** Deletes the journal at [key]: Start Over after damage, or Done once the report is acknowledged. */
    suspend fun discardJournal(key: MoveJournalKey)

    /** Releases the socket a runner's folder writes use, when the screen goes away. */
    fun release() = Unit
}
