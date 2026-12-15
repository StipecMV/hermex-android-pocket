package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeServerSwitcherModelTest {
    @Test
    fun mapsServersInOrderAndMarksTheActiveOne() {
        val model = HomeServerSwitcherModel.from(
            servers = listOf(
                server(id = "https://one.example/", displayName = "Work"),
                server(id = "https://two.example/", displayName = "Home"),
            ),
            activeServerId = "https://two.example/",
        )

        assertEquals(listOf("https://one.example/", "https://two.example/"), model.entries.map { it.id })
        assertEquals(listOf("Work", "Home"), model.entries.map { it.displayName })
        assertEquals(listOf(false, true), model.entries.map { it.isActive })
        assertEquals("https://two.example/", model.activeId)
        assertTrue(model.entries.last().isActive)
        assertFalse(model.entries.first().isActive)
    }

    @Test
    fun fallsBackToTheHostWhenTheServerHasNoName() {
        val model = HomeServerSwitcherModel.from(
            servers = listOf(
                server(id = "https://named.example/", displayName = ""),
                server(id = "https://192.168.1.20:8787/", displayName = ""),
            ),
            activeServerId = "https://named.example/",
        )

        assertEquals(listOf("named.example", "192.168.1.20"), model.entries.map { it.displayName })
    }

    @Test
    fun keepsTheRawAddressWhenItDoesNotParseAsAHost() {
        val model = HomeServerSwitcherModel.from(
            servers = listOf(server(id = "not a url", displayName = "")),
            activeServerId = null,
        )

        assertEquals("not a url", model.entries.single().displayName)
        assertNull(model.activeId)
        assertFalse(model.entries.single().isActive)
    }

    @Test
    fun hasNoActiveIdWhenTheActiveServerIsNotListed() {
        val model = HomeServerSwitcherModel.from(
            servers = listOf(server(id = "https://one.example/", displayName = "Work")),
            activeServerId = "https://gone.example/",
        )

        assertNull(model.activeId)
        assertFalse(model.entries.single().isActive)
    }

    private fun server(id: String, displayName: String): ServerAccount = ServerAccount(
        id = id,
        urlString = id,
        displayName = displayName,
        initials = "",
    )
}
