package com.uzairansar.hermex.data.move

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.data.transport.OpeningMoveHostCalls
import com.uzairansar.hermex.move.HermesApiMoveReads
import com.uzairansar.hermex.move.HermesApiMoveWrites
import com.uzairansar.hermex.move.MoveDestinationProfile
import com.uzairansar.hermex.move.MoveJournalKey
import com.uzairansar.hermex.move.MoveJournalOpened
import com.uzairansar.hermex.move.MoveToHermesEnvironment
import com.uzairansar.hermex.move.MoveToHermesJournalStorage
import com.uzairansar.hermex.move.MoveToHermesPairedReads
import com.uzairansar.hermex.move.MoveToHermesReadTransport
import com.uzairansar.hermex.move.MoveToHermesRunner
import com.uzairansar.hermex.move.WebuiMoveRunningProbe

/**
 * The Move to Hermes screen's production dependencies (#147): the source's webui client, the
 * destination's dashboard client and host socket, and the Room journal.
 *
 * iOS's `MoveToHermesModel` reads the destination through `BotTransport` and the source through an
 * `APIClient` built from that server's own headers. Android's REST client already carries each
 * server's stored sign-in and headers, so [apiFor] hands out one client per configured server and
 * the pairing is [MoveToHermesPairedReads].
 */
class ProductionMoveToHermesEnvironment(
    private val apiFor: (ServerAccount) -> HermesApiClient,
    private val journal: MoveToHermesJournalStorage,
    private val hostCallsFor: (ServerAccount) -> OpeningMoveHostCalls,
) : MoveToHermesEnvironment {

    private val openHosts = LinkedHashMap<String, OpeningMoveHostCalls>()

    override suspend fun destinationProfiles(destination: ServerAccount): List<MoveDestinationProfile> {
        val profiles = apiFor(destination).profiles().profiles
            ?: throw IllegalStateException("The host returned no Profiles.")
        return profiles.mapNotNull { profile ->
            profile.name?.takeIf { it.isNotBlank() }?.let {
                MoveDestinationProfile(name = it, isDefault = profile.isDefault == true)
            }
        }
    }

    override fun reads(source: ServerAccount, destination: ServerAccount): MoveToHermesReadTransport =
        MoveToHermesPairedReads(HermesApiMoveReads(apiFor(source)), HermesApiMoveReads(apiFor(destination)))

    override fun runner(source: ServerAccount, destination: ServerAccount): MoveToHermesRunner =
        MoveToHermesRunner(
            key = MoveJournalKey(source.id, destination.id),
            storage = journal,
            reads = HermesApiMoveReads(apiFor(destination)),
            writes = HermesApiMoveWrites(apiFor(destination), hostCalls(destination)),
            running = WebuiMoveRunningProbe(HermesApiMoveReads(apiFor(source))),
        )

    override suspend fun openJournal(key: MoveJournalKey): MoveJournalOpened = journal.open(key)

    override suspend fun discardJournal(key: MoveJournalKey) = journal.discard(key)

    /** Closes the sockets the move opened, so leaving the screen leaves no connection behind. */
    override fun release() {
        synchronized(openHosts) {
            openHosts.values.forEach { it.close() }
            openHosts.clear()
        }
    }

    private fun hostCalls(destination: ServerAccount): OpeningMoveHostCalls = synchronized(openHosts) {
        openHosts.getOrPut(destination.id) { hostCallsFor(destination) }
    }
}
