package com.uzairansar.hermex.move

/**
 * The two servers a Move reads from, as one [MoveToHermesReadTransport]: the webui list comes from
 * the source, and every destination read (Profile pages, one row, one snapshot) from the Hermes
 * host.
 *
 * iOS passes `APIClient` (webui) and `BotTransport` (Hermes) separately into `MoveToHermesScan.run`.
 * The ported scan takes one transport ([MoveToHermesScan.run]) because its checks always run the
 * same way, so production pairs the two clients here instead of changing the tested core.
 */
class MoveToHermesPairedReads(
    private val source: MoveToHermesReadTransport,
    private val destination: MoveToHermesReadTransport,
) : MoveToHermesReadTransport {

    override suspend fun webuiListing(): MoveWebuiListing = source.webuiListing()

    override suspend fun scanPage(profile: String, offset: Int, limit: Int): MoveHermesScanPage =
        destination.scanPage(profile, offset, limit)

    override suspend fun sessionRow(profile: String, id: String): MoveRowLookup =
        destination.sessionRow(profile, id)

    override suspend fun snapshot(profile: String, id: String): MoveSnapshotRead =
        destination.snapshot(profile, id)
}

/**
 * The source's streaming chats, read from its own list (`GET /api/sessions?all_profiles=1`), which
 * is what iOS's running check reads before each pass (R4).
 *
 * A list that can't be read is `null` — unknown, never "none" — so the runner pauses instead of
 * copying under a reply that is still streaming.
 */
class WebuiMoveRunningProbe(
    private val source: MoveToHermesReadTransport,
) : MoveRunningProbe {

    override suspend fun running(): Set<String>? = try {
        source.webuiListing().rows.filter { it.isRunning }.map { it.id }.toSet()
    } catch (cancellation: kotlinx.coroutines.CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}
