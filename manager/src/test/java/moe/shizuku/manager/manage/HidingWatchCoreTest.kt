package moe.shizuku.manager.manage

import moe.shizuku.manager.manage.HidingWatchCore.RestoreTrigger
import moe.shizuku.manager.manage.HidingWatchCore.WatchDelay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingWatchCoreTest {

    @Test
    fun `prefers accessibility restore when enabled and not hidden`() {
        assertEquals(
            RestoreTrigger.Accessibility,
            HidingWatchCore.selectRestoreTrigger(
                hasAccessibility = true,
                accessibilityHidden = false,
                hasUsageAccess = true,
                hasShell = true,
            ),
        )
    }

    @Test
    fun `falls back to usage poll when accessibility is itself hidden`() {
        assertEquals(
            RestoreTrigger.UsagePoll(HidingWatchCore.RESTORE_POLL_MS),
            HidingWatchCore.selectRestoreTrigger(
                hasAccessibility = true,
                accessibilityHidden = true,
                hasUsageAccess = true,
                hasShell = true,
            ),
        )
    }

    @Test
    fun `falls back to shell poll when only shell is available`() {
        assertEquals(
            RestoreTrigger.ShellPoll(HidingWatchCore.SHELL_POLL_MS),
            HidingWatchCore.selectRestoreTrigger(
                hasAccessibility = false,
                accessibilityHidden = false,
                hasUsageAccess = false,
                hasShell = true,
            ),
        )
    }

    @Test
    fun `returns null when no watch source is available`() {
        assertNull(
            HidingWatchCore.selectRestoreTrigger(
                hasAccessibility = false,
                accessibilityHidden = false,
                hasUsageAccess = false,
                hasShell = false,
            )
        )
    }

    @Test
    fun `waits for event while idle with fast-hide hook and no aux work`() {
        assertEquals(
            WatchDelay.WaitForEvent,
            HidingWatchCore.nextWatchDelay(
                holding = false,
                hasFastHideHook = true,
                hasAuxWork = false,
                trigger = RestoreTrigger.UsagePoll(HidingWatchCore.RESTORE_POLL_MS),
            ),
        )
    }

    @Test
    fun `waits for event while holding with accessibility restore`() {
        assertEquals(
            WatchDelay.WaitForEvent,
            HidingWatchCore.nextWatchDelay(
                holding = true,
                hasFastHideHook = false,
                hasAuxWork = false,
                trigger = RestoreTrigger.Accessibility,
            ),
        )
    }

    @Test
    fun `polls at restore interval while holding without accessibility`() {
        assertEquals(
            WatchDelay.PollAfter(HidingWatchCore.RESTORE_POLL_MS),
            HidingWatchCore.nextWatchDelay(
                holding = true,
                hasFastHideHook = false,
                hasAuxWork = false,
                trigger = RestoreTrigger.UsagePoll(HidingWatchCore.RESTORE_POLL_MS),
            ),
        )
    }

    @Test
    fun `polls while idle when force dark or rotation needs foreground`() {
        assertEquals(
            WatchDelay.PollAfter(HidingWatchCore.IDLE_POLL_MS),
            HidingWatchCore.nextWatchDelay(
                holding = false,
                hasFastHideHook = true,
                hasAuxWork = true,
                trigger = RestoreTrigger.UsagePoll(HidingWatchCore.RESTORE_POLL_MS),
            ),
        )
    }

    @Test
    fun `fast-hide matches listed package only when not paused`() {
        val listed = setOf("com.emcrey.cibpay")
        assertTrue(HidingWatchCore.shouldFastHide("com.emcrey.cibpay", listed, paused = false))
        assertFalse(HidingWatchCore.shouldFastHide("com.emcrey.cibpay", listed, paused = true))
        assertFalse(HidingWatchCore.shouldFastHide("com.other.app", listed, paused = false))
        assertFalse(HidingWatchCore.shouldFastHide(null, listed, paused = false))
    }
}
