package conectate.com.presentation.live

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveBubbleOffsetTest {
    private val window = IntSize(1080, 2400)
    private val bubble = IntSize(600, 160)
    // Resting at the bottom end, 40 px from both edges.
    private val resting = IntOffset(1080 - 600 - 40, 2400 - 160 - 40)

    @Test fun dragInsideTheWindowIsKept() {
        assertEquals(IntOffset(-200, -500), clampedLiveBubbleOffset(IntOffset(-200, -500), resting, bubble, window))
    }

    @Test fun dragPastAnEdgeStopsWithTheWholeBubbleVisible() {
        assertEquals(IntOffset(40, 40), clampedLiveBubbleOffset(IntOffset(900, 900), resting, bubble, window))
        assertEquals(IntOffset(-resting.x, -resting.y), clampedLiveBubbleOffset(IntOffset(-5000, -5000), resting, bubble, window))
    }

    @Test fun unknownSizesLeaveTheDragUnchanged() {
        assertEquals(IntOffset(900, 900), clampedLiveBubbleOffset(IntOffset(900, 900), resting, IntSize.Zero, window))
    }
}
