package cn.armpal.rehab.tracking

import org.junit.Assert.assertEquals
import org.junit.Test

class DemoTrackingSourceTest {

    @Test
    fun `没人点按钮时开场先做错再做对再看左右差`() {
        DemoScriptControl.pin(null)
        val source = DemoTrackingSource()
        source.currentFrame(1_000L)
        assertEquals(DemoScript.INSUFFICIENT, DemoScriptControl.active.value)
        source.currentFrame(1_000L + 9_000L)
        assertEquals(DemoScript.GOOD, DemoScriptControl.active.value)
        source.currentFrame(1_000L + 17_000L)
        assertEquals(DemoScript.ASYMMETRIC, DemoScriptControl.active.value)
    }

    @Test
    fun `点了按钮就锁住不再跟着开场走`() {
        DemoScriptControl.pin(DemoScript.GOOD)
        val source = DemoTrackingSource()
        source.currentFrame(5_000L)
        assertEquals(DemoScript.GOOD, DemoScriptControl.active.value)
        source.currentFrame(5_000L + 3_000L)
        assertEquals(DemoScript.GOOD, DemoScriptControl.active.value)
        DemoScriptControl.pin(null)
    }
}
