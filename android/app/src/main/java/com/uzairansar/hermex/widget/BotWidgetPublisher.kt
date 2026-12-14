package com.uzairansar.hermex.widget

/**
 * Keeps the Bot widget's snapshot (#1643/#405) in step with each server's roster: the Bots inbox
 * hands it every roster it reads (`publish`), and a forgotten server drops its section (`remove`).
 *
 * The Kotlin twin of iOS `BotWidgetPublisher`'s merge rules: one section per server key, an empty
 * roster drops the server, at most [BotWidgetSnapshot.MaxServers] servers, bots sorted by title
 * (iOS's `localizedStandardCompare`, here case-insensitive), the write only when something
 * changed, and the widget reloaded only after a write that landed.
 */
class BotWidgetPublisher(
    private val file: BotWidgetSnapshotFile,
    private val reloadWidget: () -> Unit = {},
) {
    /**
     * Replaces [serverUrl]'s bots with [bots] (already capped and titled by the caller, or not —
     * the cap is applied here). Returns true when the snapshot changed and was written.
     */
    fun publish(bots: List<BotWidgetSnapshot.Bot>, serverUrl: String, title: String): Boolean {
        val key = BotWidgetDestination.serverKey(serverUrl)
        val sorted = bots.take(BotWidgetSnapshot.MaxBotsPerServer)
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        val current = file.read()
        val index = current.servers.indexOfFirst { it.serverKey == key }
        val entry = BotWidgetSnapshot.Server(
            serverKey = key,
            title = title.trim().ifEmpty { BotWidgetServerTitle.NEUTRAL },
            bots = sorted,
        )
        val next = when {
            sorted.isEmpty() && index >= 0 ->
                current.copy(servers = current.servers.filterIndexed { i, _ -> i != index })
            sorted.isEmpty() -> current
            index >= 0 -> current.copy(
                servers = current.servers.mapIndexed { i, server -> if (i == index) entry else server },
            )
            current.servers.size >= BotWidgetSnapshot.MaxServers -> current
            else -> current.copy(servers = current.servers + entry)
        }
        if (next == current) return false
        if (!file.write(next)) return false
        reloadWidget()
        return true
    }

    /** Drops a removed server's bots, and nothing when the snapshot never held them. */
    fun remove(serverUrl: String): Boolean {
        val key = BotWidgetDestination.serverKey(serverUrl)
        val current = file.read()
        if (current.servers.none { it.serverKey == key }) return false
        val next = current.copy(servers = current.servers.filterNot { it.serverKey == key })
        if (!file.write(next)) return false
        reloadWidget()
        return true
    }
}
