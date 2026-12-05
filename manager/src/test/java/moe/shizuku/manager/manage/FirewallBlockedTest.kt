package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filtering stale firewall entries for apps that have been uninstalled. */
class FirewallBlockedTest {

    @Test
    fun `uninstalled apps are dropped from the recorded firewall set for enumerated users`() {
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = setOf("com.example.installed", "com.example.uninstalled", "10:com.example.work"),
                installed = setOf("com.example.installed", "10:com.example.work", "com.example.other"),
                enumeratedUsers = setOf(0, 10),
            )

        assertEquals(setOf("com.example.installed", "10:com.example.work"), active)
    }

    @Test
    fun `work profile entries are preserved when only the primary user listing succeeded`() {
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = setOf("com.example.installed", "com.example.uninstalled", "10:com.example.work"),
                installed = setOf("com.example.installed", "com.example.other"),
                enumeratedUsers = setOf(0),
            )

        assertEquals(setOf("com.example.installed", "10:com.example.work"), active)
    }

    @Test
    fun `recorded firewall entries are kept when no user enumeration succeeded`() {
        val recorded = setOf("com.example.hidden", "10:com.example.work")
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = recorded,
                installed = emptySet(),
                enumeratedUsers = emptySet(),
            )

        assertEquals(recorded, active)
    }

    @Test
    fun `entries for a deleted profile are dropped`() {
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = setOf("com.example.installed", "10:com.example.work"),
                installed = setOf("com.example.installed"),
                enumeratedUsers = setOf(0),
                deletedUsers = setOf(10),
            )

        assertEquals(setOf("com.example.installed"), active)
    }

    @Test
    fun `a deleted profile is dropped even when no package listing succeeded`() {
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = setOf("10:com.example.work"),
                installed = emptySet(),
                enumeratedUsers = emptySet(),
                deletedUsers = setOf(10),
            )

        assertEquals(emptySet<String>(), active)
    }

    @Test
    fun `entries for a profile that still exists are kept`() {
        val active =
            FirewallList.installedFirewallBlocked(
                recorded = setOf("com.example.installed", "10:com.example.work"),
                installed = setOf("com.example.installed"),
                enumeratedUsers = setOf(0),
                deletedUsers = emptySet(),
            )

        assertEquals(setOf("com.example.installed", "10:com.example.work"), active)
    }

    @Test
    fun `pruning preserves entries recorded while enumeration was running`() {
        val updated =
            FirewallList.applyFirewallPrune(
                current = setOf("com.example.installed", "com.example.uninstalled", "com.example.added"),
                recordedBefore = setOf("com.example.installed", "com.example.uninstalled"),
                activeAfter = setOf("com.example.installed"),
            )

        assertEquals(setOf("com.example.installed", "com.example.added"), updated)
    }

    @Test
    fun `unblocking a missing uid succeeds only when absence is confirmed`() {
        assertTrue(AppFirewall.unblockMissingUidApplied(blocked = false, confirmedAbsent = true))
        assertFalse(AppFirewall.unblockMissingUidApplied(blocked = true, confirmedAbsent = true))
        assertFalse(AppFirewall.unblockMissingUidApplied(blocked = false, confirmedAbsent = false))
        assertFalse(AppFirewall.unblockMissingUidApplied(blocked = true, confirmedAbsent = false))
    }
}
