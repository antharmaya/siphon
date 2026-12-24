package com.antharmaya.siphon.ui

import com.antharmaya.siphon.ui.app.BrightFrame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightFrameTest {
    private fun grey(v: Int) = (255 shl 24) or (v shl 16) or (v shl 8) or v
    private fun life(at: (Int) -> Int) = BrightFrame.life(IntArray(576) { grey(at(it)) })

    @Test fun blackWhiteAndOneColourSayNothing() { listOf(0, 9, 128, 255).forEach { v -> assertTrue(life { v } < 1) } }
    @Test fun aTitleOnBlackIsPassedOver() = assertTrue(life { if (it % 48 == 0) 255 else 0 } < BrightFrame.ENOUGH)
    @Test fun aSceneIsTaken() = assertTrue(life { 40 + (it * 7) % 160 } > BrightFrame.ENOUGH)
    @Test fun aNightSceneBeatsBlack() = assertTrue(life { (it * 5) % 60 } > life { 2 } + 5)
}
