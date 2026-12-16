package app.lernet.ui.controls

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import app.lernet.ui.routes.RouteMapHop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracePlayerTest {
    private val first = RouteMapHop(1, "1.1.1.1", "DE", 15)
    private val unknown = RouteMapHop(2, null, null, null)
    private val last = RouteMapHop(3, "8.8.8.8", "NL", 42)
    private val player = TracePlayer(mutableFloatStateOf(Float.POSITIVE_INFINITY), mutableStateOf(null))

    private fun frame() = TraceFrame(listOf(first, unknown, last), listOf(first, last), player.position, player.userChoice)

    @Test fun inspectingAnUnmappedHopShowsTheWholePathAndPlaysFromThePreviousMarker() {
        player.choose(unknown)
        assertEquals(unknown, frame().active)
        assertEquals(last, frame().reached)
        assertEquals(0f, frame().playhead, 0f)
        player.toggle(frame(), reduced = false)
        assertTrue(player.playing)
        assertTrue(frame().inTransit)
        assertEquals(first, frame().active)
        assertNull(player.userChoice)
    }

    @Test fun scrubbingStopsPlaybackAndResumesAtTheFractionalPosition() {
        player.toggle(frame(), reduced = false)
        player.seek(.75f)
        assertFalse(player.playing)
        assertEquals(first, frame().reached)
        player.toggle(frame(), reduced = false)
        assertEquals(.75f, frame().cursor, 0f)
        player.choose(last)
        assertFalse(player.playing)
        player.toggle(frame(), reduced = false)
        assertEquals(0f, frame().cursor, 0f)
    }

    @Test fun reducedMotionDoesNotStartPlaybackAndMissingCoordinatesKeepTheListUsable() {
        player.toggle(frame(), reduced = true)
        assertFalse(player.playing)
        assertEquals(last, frame().active)
        val unplaced = TraceFrame(listOf(unknown), emptyList(), Float.POSITIVE_INFINITY, null)
        assertEquals(unknown, unplaced.active)
        assertNull(unplaced.reached)
        assertEquals(0f, unplaced.cursor, 0f)
    }
}
