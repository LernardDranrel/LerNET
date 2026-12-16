package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window

/** AWT window dimensions and Compose desktop window sizes share logical units, even at 150% scaling. */
internal enum class DesktopWindowSize(private val width: Int, private val height: Int) {
    MAIN(1180, 760),
    ANALYSIS(1220, 840),
    EDITOR(860, 760),
    RECOVERY(560, 624),
    QUICK(370, 500);

    fun fit(area: Rectangle): DpSize = DpSize(
        width.coerceAtMost((area.width - MARGIN * 2).coerceAtLeast(1)).dp,
        height.coerceAtMost((area.height - MARGIN * 2).coerceAtLeast(1)).dp
    )

    /** Only the first size is constrained. Recomposition must not undo the user's resize. */
    @Composable
    fun initial(): DpSize = remember(this) {
        if (GraphicsEnvironment.isHeadless()) {
            DpSize(width.dp, height.dp)
        } else {
            val monitor = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow?.graphicsConfiguration
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
            fit(workArea(monitor))
        }
    }

    @Composable
    fun rememberState(position: WindowPosition = WindowPosition.Aligned(Alignment.Center)): WindowState =
        rememberWindowState(position = position, size = initial())

    companion object {
        private const val MARGIN = 8

        fun workArea(screen: Rectangle, edges: Insets) = Rectangle(
            screen.x + edges.left, screen.y + edges.top,
            screen.width - edges.left - edges.right, screen.height - edges.top - edges.bottom
        )

        private fun workArea(monitor: GraphicsConfiguration) =
            workArea(monitor.bounds, Toolkit.getDefaultToolkit().getScreenInsets(monitor))

        /** Executed only by the isolated first-launch check on the packaged window. */
        fun checkVisible(window: Window) {
            val area = workArea(window.graphicsConfiguration)
            check(window.isShowing && area.contains(window.bounds)) {
                "First window ${window.bounds} is outside the desktop work area $area"
            }
        }
    }
}
