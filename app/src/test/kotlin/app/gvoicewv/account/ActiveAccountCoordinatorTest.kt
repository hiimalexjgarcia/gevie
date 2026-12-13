package app.gvoicewv.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveAccountCoordinatorTest {

    @Test
    fun `notification switch followed by selecting original account switches back`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)

        val notifSwitch = coordinator.requestExplicitSwitch(
            accountId = "a2",
            engineActiveId = Account.DEFAULT_ID,
        )
        assertNotNull(notifSwitch)
        assertEquals("a2", notifSwitch!!.targetAccountId)
        assertTrue(notifSwitch.shouldSwitchEngine)
        assertEquals("a2", coordinator.activeAccountId)

        val backToDefault = coordinator.requestExplicitSwitch(
            accountId = Account.DEFAULT_ID,
            engineActiveId = "a2",
        )
        assertNotNull(backToDefault)
        assertEquals(Account.DEFAULT_ID, backToDefault!!.targetAccountId)
        assertTrue(backToDefault.shouldSwitchEngine)
        assertEquals(Account.DEFAULT_ID, coordinator.activeAccountId)
    }

    @Test
    fun `selecting already active account skips engine switch unless engine disagrees`() {
        val coordinator = ActiveAccountCoordinator("a2")

        val matching = coordinator.requestExplicitSwitch(
            accountId = "a2",
            engineActiveId = "a2",
        )
        assertNotNull(matching)
        assertFalse(matching!!.shouldSwitchEngine)
        assertTrue(coordinator.isLatest(matching.generation))

        val mismatchedEngine = coordinator.requestExplicitSwitch(
            accountId = "a2",
            engineActiveId = Account.DEFAULT_ID,
        )
        assertNotNull(mismatchedEngine)
        assertTrue(mismatchedEngine!!.shouldSwitchEngine)
        assertFalse(coordinator.isLatest(matching.generation))
        assertTrue(coordinator.isLatest(mismatchedEngine.generation))
    }

    @Test
    fun `rapid alternating switches advance generation so older persist writes know they are stale`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)

        val first = coordinator.requestExplicitSwitch("a2")!!
        val second = coordinator.requestExplicitSwitch(Account.DEFAULT_ID)!!

        assertFalse(coordinator.isLatest(first.generation))
        assertTrue(coordinator.isLatest(second.generation))
        assertEquals(Account.DEFAULT_ID, coordinator.activeAccountId)
    }

    @Test
    fun `blank explicit switch returns null without changing active account or generation`() {
        val coordinator = ActiveAccountCoordinator("a2")
        val initialGen = coordinator.currentGeneration

        assertNull(coordinator.requestExplicitSwitch(""))
        assertNull(coordinator.requestExplicitSwitch("   "))
        assertEquals("a2", coordinator.activeAccountId)
        assertEquals(initialGen, coordinator.currentGeneration)
    }

    @Test
    fun `applyStartupPersisted applies persisted account when launch has no override`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)
        val startupGen = coordinator.currentGeneration

        val shouldSwitch = coordinator.applyStartupPersisted(
            persistedAccountId = "a2",
            startupGeneration = startupGen,
            hasExplicitIntentTarget = false,
            engineActiveId = Account.DEFAULT_ID,
        )

        assertTrue(shouldSwitch)
        assertEquals("a2", coordinator.activeAccountId)
    }

    @Test
    fun `applyStartupPersisted ignores persisted account when launched from notification or call`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)
        val startupGen = coordinator.currentGeneration

        val shouldSwitch = coordinator.applyStartupPersisted(
            persistedAccountId = "a2",
            startupGeneration = startupGen,
            hasExplicitIntentTarget = true,
            engineActiveId = Account.DEFAULT_ID,
        )

        assertFalse(shouldSwitch)
        assertEquals(Account.DEFAULT_ID, coordinator.activeAccountId)
    }

    @Test
    fun `applyStartupPersisted ignores persisted account if explicit switch occurred in flight`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)
        val startupGen = coordinator.currentGeneration

        coordinator.requestExplicitSwitch("a3", engineActiveId = Account.DEFAULT_ID)

        val shouldSwitch = coordinator.applyStartupPersisted(
            persistedAccountId = "a2",
            startupGeneration = startupGen,
            hasExplicitIntentTarget = false,
            engineActiveId = "a3",
        )

        assertFalse(shouldSwitch)
        assertEquals("a3", coordinator.activeAccountId)
    }

    @Test
    fun `applyStartupPersisted handles activity recreation with warm engine`() {
        val matchingCoordinator = ActiveAccountCoordinator("a2")
        assertFalse(
            matchingCoordinator.applyStartupPersisted(
                persistedAccountId = "a2",
                startupGeneration = matchingCoordinator.currentGeneration,
                hasExplicitIntentTarget = false,
                engineActiveId = "a2",
            ),
        )
        assertEquals("a2", matchingCoordinator.activeAccountId)

        val mismatchedCoordinator = ActiveAccountCoordinator("a2")
        assertTrue(
            mismatchedCoordinator.applyStartupPersisted(
                persistedAccountId = Account.DEFAULT_ID,
                startupGeneration = mismatchedCoordinator.currentGeneration,
                hasExplicitIntentTarget = false,
                engineActiveId = "a2",
            ),
        )
        assertEquals(Account.DEFAULT_ID, mismatchedCoordinator.activeAccountId)
    }

    @Test
    fun `registry mutation applies result only when not superseded by newer switch`() {
        val coordinator = ActiveAccountCoordinator(Account.DEFAULT_ID)
        val addGen = coordinator.beginRegistryMutation()

        assertTrue(
            coordinator.applyRegistryResult(
                accountId = "a2",
                mutationGeneration = addGen,
                engineActiveId = Account.DEFAULT_ID,
            ),
        )
        assertEquals("a2", coordinator.activeAccountId)

        val removeGen = coordinator.beginRegistryMutation()
        coordinator.requestExplicitSwitch("a3", engineActiveId = "a2")

        assertFalse(
            coordinator.applyRegistryResult(
                accountId = Account.DEFAULT_ID,
                mutationGeneration = removeGen,
                engineActiveId = "a3",
            ),
        )
        assertEquals("a3", coordinator.activeAccountId)
    }

    @Test
    fun `resolveActiveAccountId returns stored id when present and falls back otherwise`() {
        val a2 = Account(id = "a2", label = "Work", profileName = Account.profileNameFor("a2"))
        val accounts = listOf(Account.DEFAULT_ACCOUNT, a2)

        assertEquals("a2", resolveActiveAccountId(accounts, "a2"))
        assertEquals("a2", resolveActiveAccountId(accounts, " a2 "))
        assertEquals(Account.DEFAULT_ID, resolveActiveAccountId(accounts, null))
        assertEquals(Account.DEFAULT_ID, resolveActiveAccountId(accounts, "   "))
        assertEquals(Account.DEFAULT_ID, resolveActiveAccountId(accounts, "missing"))
        assertEquals("a2", resolveActiveAccountId(listOf(a2), "missing"))
        assertEquals(Account.DEFAULT_ID, resolveActiveAccountId(emptyList(), "a2"))
    }
}
