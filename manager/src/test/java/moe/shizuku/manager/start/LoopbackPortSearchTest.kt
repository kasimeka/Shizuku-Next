package moe.shizuku.manager.start

import moe.shizuku.manager.start.LoopbackPortSearch.AdbdLost
import moe.shizuku.manager.start.LoopbackPortSearch.AdbdReady
import moe.shizuku.manager.start.LoopbackPortSearch.AwaitingAdbd
import moe.shizuku.manager.start.LoopbackPortSearch.Effect
import moe.shizuku.manager.start.LoopbackPortSearch.Step
import moe.shizuku.manager.start.LoopbackPortSearch.Tick
import moe.shizuku.manager.start.LoopbackPortSearch.VerifyingAdbd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LoopbackPortSearchTest {

    private fun run(vararg ticks: Tick): List<Step> {
        var state = LoopbackPortSearch.start
        return ticks.map { tick -> LoopbackPortSearch.step(state, tick).also { state = it.next } }
    }

    @Test
    fun `adbd answering stops the asking, and answering a second later connects`() {
        val steps =
            run(
                Tick(now = 0, portAnswers = false, settingOn = false),
                Tick(now = 500, portAnswers = true, settingOn = true),
                Tick(now = 1_000, portAnswers = true, settingOn = true),
                Tick(now = 1_500, portAnswers = true, settingOn = true),
            )
        assertEquals(Step(VerifyingAdbd(500), Effect.STOP_REQUESTING), steps[1])
        assertEquals(Step(VerifyingAdbd(500)), steps[2])
        assertEquals(Step(AdbdReady), steps[3])
    }

    @Test
    fun `adbd gone once the asking stopped ends the attempt`() {
        val steps =
            run(
                Tick(now = 0, portAnswers = true, settingOn = true),
                Tick(now = 1_000, portAnswers = false, settingOn = true),
            )
        assertEquals(Step(AdbdLost), steps[1])
    }

    @Test
    fun `the setting stuck on with adbd stopped is bounced after two seconds, then counted again`() {
        val steps =
            run(
                Tick(now = 0, portAnswers = false, settingOn = true),
                Tick(now = 1_500, portAnswers = false, settingOn = true),
                Tick(now = 2_000, portAnswers = false, settingOn = true),
                Tick(now = 2_500, portAnswers = false, settingOn = true),
            )
        assertEquals(Step(AwaitingAdbd(0)), steps[1])
        assertEquals(Step(AwaitingAdbd(), Effect.BOUNCE), steps[2])
        assertEquals(Step(AwaitingAdbd(2_500)), steps[3])
    }

    @Test
    fun `the setting reading off resets the stuck clock`() {
        val steps =
            run(
                Tick(now = 0, portAnswers = false, settingOn = true),
                Tick(now = 1_500, portAnswers = false, settingOn = false),
                Tick(now = 2_500, portAnswers = false, settingOn = true),
            )
        assertEquals(Step(AwaitingAdbd()), steps[1])
        assertEquals(Step(AwaitingAdbd(2_500)), steps[2])
    }

    @Test
    fun `a tick after the end is a bug`() {
        assertThrows(IllegalStateException::class.java) {
            LoopbackPortSearch.step(AdbdReady, Tick(now = 0, portAnswers = true, settingOn = true))
        }
    }
}
