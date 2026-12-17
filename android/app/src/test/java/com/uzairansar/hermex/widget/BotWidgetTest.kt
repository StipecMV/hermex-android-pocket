package com.uzairansar.hermex.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Bot widget's data half (#405), ported from iOS `BotWidgetTests.swift`: where its
 * digest-keyed tap opens, the snapshot its picker reads and the slots the widget resolves.
 */
class BotWidgetTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val hermes = "https://hermes.example"
    private val studio = "https://studio.example"

    private fun file() = BotWidgetSnapshotFile(temp.root)

    @Test
    fun `the server key is the sha-256 of the configured url`() {
        assertEquals(
            "7688b547d9c112b922e318012eab282cd0c963d8faf899bb056c4cb7d734625e",
            BotWidgetDestination.serverKey(hermes),
        )
        assertEquals(
            "7947285b9d432477a119b24bd5dc48fbff838b5a100c87065ad364d37c6ce0be",
            BotWidgetDestination.serverKey(studio),
        )
    }

    @Test
    fun `a tap link round-trips through its url`() {
        val destination = BotWidgetDestination(BotWidgetDestination.serverKey(hermes), "work")

        val url = destination.url()
        assertEquals("hermes-agent://bot-widget?server=${BotWidgetDestination.serverKey(hermes)}&profile=work", url)
        assertEquals(destination, BotWidgetDestination.parse(url))
        assertEquals("${BotWidgetDestination.serverKey(hermes)}|work", destination.entityId)
        assertEquals(destination, BotWidgetDestination.parseEntity(destination.entityId))
    }

    @Test
    fun `a link this build cannot read opens nothing`() {
        assertNull(BotWidgetDestination.parse("hermes-agent://bot?profile=work"))
        assertNull(BotWidgetDestination.parse("hermes-agent://bot-widget?server=&profile=work"))
        assertNull(BotWidgetDestination.parse("hermes-agent://bot-widget?server=abc&profile="))
        assertNull(BotWidgetDestination.parse("https://bot-widget?server=abc&profile=work"))
        assertNull(BotWidgetDestination.parse("hermes-agent://bot-widget"))
        assertNull(BotWidgetDestination.parseEntity("no-separator"))
        assertNull(BotWidgetDestination.parseEntity("|work"))
        assertNull(BotWidgetDestination.parseEntity("key|"))
    }

    @Test
    fun `equal profile names on two servers are two choices`() {
        val work = BotWidgetSnapshot.Bot(profile = "work", title = "Work")
        val publisher = BotWidgetPublisher(file())

        assertTrue(publisher.publish(listOf(work), hermes, "Hermes"))
        assertTrue(publisher.publish(listOf(work), studio, "Studio"))

        val snapshot = file().read()
        val ids = snapshot.servers.flatMap { server ->
            server.bots.map { BotWidgetDestination(server.serverKey, it.profile).entityId }
        }
        assertEquals(2, ids.toSet().size)
        assertNotNull(snapshot.bot(BotWidgetDestination.serverKey(hermes), "work"))
        assertNotNull(snapshot.bot(BotWidgetDestination.serverKey(studio), "work"))
    }

    @Test
    fun `a removed server drops its bots and leaves the other server alone`() {
        val work = BotWidgetSnapshot.Bot(profile = "work", title = "Work")
        val publisher = BotWidgetPublisher(file())
        publisher.publish(listOf(work), hermes, "Hermes")
        publisher.publish(listOf(work), studio, "Studio")

        assertTrue(publisher.remove(hermes))

        val snapshot = file().read()
        assertNull(snapshot.bot(BotWidgetDestination.serverKey(hermes), "work"))
        assertNotNull(snapshot.bot(BotWidgetDestination.serverKey(studio), "work"))
        assertFalse("nothing left to drop", publisher.remove(hermes))
    }

    @Test
    fun `an empty roster drops the server`() {
        val publisher = BotWidgetPublisher(file())
        publisher.publish(listOf(BotWidgetSnapshot.Bot("work", "Work")), hermes, "Hermes")

        assertTrue(publisher.publish(emptyList(), hermes, "Hermes"))

        assertEquals(emptyList<BotWidgetSnapshot.Server>(), file().read().servers)
    }

    @Test
    fun `bots are sorted by title and capped, and an unchanged roster reloads nothing`() {
        var reloads = 0
        val publisher = BotWidgetPublisher(file()) { reloads += 1 }
        val bots = listOf(
            BotWidgetSnapshot.Bot("zeta", "zeta"),
            BotWidgetSnapshot.Bot("alpha", "Alpha"),
            BotWidgetSnapshot.Bot("mid", "mid"),
        )

        assertTrue(publisher.publish(bots, hermes, "Hermes"))
        assertEquals(1, reloads)
        assertEquals(
            listOf("Alpha", "mid", "zeta"),
            file().read().servers.single().bots.map { it.title },
        )
        assertFalse("the same roster writes nothing", publisher.publish(bots.reversed(), hermes, "Hermes"))
        assertEquals(1, reloads)

        val many = (0 until 250).map { BotWidgetSnapshot.Bot("b$it", "Bot $it") }
        assertTrue(publisher.publish(many, hermes, "Hermes"))
        assertEquals(BotWidgetSnapshot.MaxBotsPerServer, file().read().servers.single().bots.size)
    }

    @Test
    fun `at most sixteen servers are kept`() {
        val publisher = BotWidgetPublisher(file())
        for (index in 0 until BotWidgetSnapshot.MaxServers) {
            assertTrue(publisher.publish(listOf(BotWidgetSnapshot.Bot("p", "P")), "https://s$index.example", "S$index"))
        }

        assertFalse(publisher.publish(listOf(BotWidgetSnapshot.Bot("p", "P")), "https://one-too-many.example", "N"))
        assertEquals(BotWidgetSnapshot.MaxServers, file().read().servers.size)
    }

    @Test
    fun `a small widget holds one bot, a wider four and a large eight`() {
        assertEquals(BotWidgetSlots.Small, BotWidgetSlots.count(140, 140))
        assertEquals(BotWidgetSlots.Medium, BotWidgetSlots.count(250, 120))
        assertEquals(BotWidgetSlots.Large, BotWidgetSlots.count(250, 220))
    }

    @Test
    fun `slots resolve chosen bots, leave unchosen empty and a vanished bot unavailable`() {
        val publisher = BotWidgetPublisher(file())
        publisher.publish(
            listOf(BotWidgetSnapshot.Bot("work", "Work"), BotWidgetSnapshot.Bot("home", "Home")),
            hermes,
            "Hermes",
        )
        val snapshot = file().read()
        val key = BotWidgetDestination.serverKey(hermes)
        val chosen = listOf("$key|home", "$key|missing")

        val medium = BotWidgetSlots.resolve(snapshot, chosen, BotWidgetSlots.Medium)
        assertEquals(4, medium.size)
        assertEquals(
            BotWidgetSlot.Bot("Home", BotWidgetDestination(key, "home")),
            medium[0],
        )
        assertEquals(BotWidgetSlot.Unavailable, medium[1])
        assertEquals(BotWidgetSlot.Empty, medium[2])
        assertEquals(BotWidgetSlot.Empty, medium[3])

        val small = BotWidgetSlots.resolve(snapshot, chosen, BotWidgetSlots.Small)
        assertEquals(listOf(medium[0]), small)

        val empty = BotWidgetSlots.resolve(BotWidgetSnapshot(), listOf("$key|home"), BotWidgetSlots.Small)
        assertEquals(listOf(BotWidgetSlot.Unavailable), empty)
    }

    @Test
    fun `a snapshot file that is missing, garbage, another version or too large reads empty`() {
        val file = file()
        assertEquals(BotWidgetSnapshot(), file.read())

        file.directory.mkdirs()
        file.file.writeText("not json")
        assertEquals(BotWidgetSnapshot(), file.read())

        file.file.writeText("""{"version":2,"servers":[]}""")
        assertEquals(BotWidgetSnapshot(), file.read())

        file.file.writeBytes(ByteArray(BotWidgetSnapshot.MaxBytes + 1) { 'x'.code.toByte() })
        assertEquals(BotWidgetSnapshot(), file.read())
    }

    @Test
    fun `the server title falls back to a neutral one instead of showing a host`() {
        assertEquals("Hermes", BotWidgetServerTitle.resolve("Hermes", hermes))
        assertEquals("Server", BotWidgetServerTitle.resolve("", hermes))
        assertEquals("Server", BotWidgetServerTitle.resolve("  ", hermes))
        assertEquals("Server", BotWidgetServerTitle.resolve("hermes.example", hermes))
        assertEquals("Server", BotWidgetServerTitle.resolve(hermes, hermes))
        assertEquals(
            "a host and its URL path are both redacted from the widget title",
            "Server",
            BotWidgetServerTitle.resolve("hermes.example/hermes", "https://hermes.example/hermes"),
        )
    }
}
