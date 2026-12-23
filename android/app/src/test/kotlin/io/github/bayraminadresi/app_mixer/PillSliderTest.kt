package io.github.bayraminadresi.app_mixer

import android.app.Application
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Touch on the panel's tall slider. Density is 1 here, so dp and pixels are the same. */
@RunWith(RobolectricTestRunner::class)
class PillSliderTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val changes = mutableListOf<Float>()
    private var chevrons = 0

    // 277 high: the track runs from y=30 (full) to y=215 (empty), or to y=185 with the chevron.
    private fun slider(chevron: Boolean = false, markAt: Float? = null) = PillSlider(
        app, PanelColors(app), null, chevron, markAt,
        onChange = { changes += it }, onTouch = {}, onChevron = { chevrons++ },
    ).apply {
        measure(
            View.MeasureSpec.makeMeasureSpec(57, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(277, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, 57, 277)
    }

    private fun PillSlider.touch(action: Int, y: Float) {
        val e = MotionEvent.obtain(0, 0, action, 28f, y, 0)
        onTouchEvent(e)
        e.recycle()
    }

    @Test
    fun `the finger sets the level from bottom to top`() {
        val s = slider()
        s.touch(MotionEvent.ACTION_DOWN, 215f)
        assertEquals(0f, s.level, 0.001f)
        s.touch(MotionEvent.ACTION_MOVE, 122.5f)
        assertEquals(0.5f, s.level, 0.001f)
        s.touch(MotionEvent.ACTION_MOVE, 30f)
        assertEquals(1f, s.level, 0.001f)
        assertEquals(listOf(0f, 0.5f, 1f), changes)
    }

    @Test
    fun `sliding past the ends stays at 0 and 100`() {
        val s = slider()
        s.touch(MotionEvent.ACTION_DOWN, 100f)
        s.touch(MotionEvent.ACTION_MOVE, -500f)
        assertEquals(1f, s.level, 0f)
        s.touch(MotionEvent.ACTION_MOVE, 900f)
        assertEquals(0f, s.level, 0f)
    }

    @Test
    fun `lands on the mark when close to it`() {
        val s = slider(markAt = 0.5f)
        s.touch(MotionEvent.ACTION_DOWN, 119f) // 0.519
        assertEquals(0.5f, s.level, 0f)
        s.touch(MotionEvent.ACTION_MOVE, 111f) // 0.562
        assertEquals(0.562f, s.level, 0.001f)
    }

    @Test
    fun `lifting the finger ends the drag`() {
        val s = slider()
        s.touch(MotionEvent.ACTION_DOWN, 100f)
        assertTrue(s.dragging)
        s.touch(MotionEvent.ACTION_UP, 100f)
        assertFalse(s.dragging)
    }

    @Test
    fun `a touch taken away by Android ends the drag too`() {
        val s = slider()
        s.touch(MotionEvent.ACTION_DOWN, 100f)
        s.touch(MotionEvent.ACTION_CANCEL, 100f)
        assertFalse(s.dragging)
    }

    @Test
    fun `the arrow below the track opens the panel and leaves the level alone`() {
        val s = slider(chevron = true)
        s.level = 0.4f
        s.touch(MotionEvent.ACTION_DOWN, 250f)
        s.touch(MotionEvent.ACTION_UP, 250f)
        assertEquals(1, chevrons)
        assertEquals(0.4f, s.level, 0f)
        assertTrue(changes.isEmpty())
    }
}
