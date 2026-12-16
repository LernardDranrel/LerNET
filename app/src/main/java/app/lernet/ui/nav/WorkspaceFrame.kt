package app.lernet.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentRail

/** Actual room for the page, including split windows and the open software keyboard. */
internal data class WorkspaceSpace(val short: Boolean = false, val typing: Boolean = false, val footer: Boolean = false)
internal val LocalWorkspaceSpace = compositionLocalOf { WorkspaceSpace() }

internal class WorkspaceLayout(
    width: Dp,
    height: Dp,
    fontScale: Float,
    secondary: Boolean,
    withSections: Boolean,
    hasIme: Boolean,
) {
    private val short = height < 460.dp || height < 345.dp * fontScale
    private val typing = hasIme && short
    private val focus = secondary && (typing || height < 242.dp)
    private val headerAvailable = secondary && !focus
    val joined = headerAvailable && short && withSections && width >= 612.dp
    val top = headerAvailable && (!short || joined || !withSections)
    val bottom = !focus && !joined && !typing
    val space = WorkspaceSpace(short, typing, bottom && withSections)
}

@Composable
internal fun WorkspaceFrame(
    secondary: Boolean,
    withSections: Boolean,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val hasIme = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(LightGuide.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()
    ) {
        val layout = WorkspaceLayout(maxWidth, maxHeight, density.fontScale, secondary, withSections, hasIme)
        CompositionLocalProvider(LocalWorkspaceSpace provides layout.space) {
            Column(Modifier.fillMaxSize()) {
                // In landscape share the horizontal strip. The editor stays in the same slot
                // when the keyboard opens, the window resizes, or the two rails separate.
                if (layout.joined) {
                    Row(
                        Modifier.fillMaxWidth().instrumentRail().statusBarsPadding()
                            .consumeWindowInsets(WindowInsets.navigationBars).testTag("workspace_joined"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width((this@BoxWithConstraints.maxWidth * .49f).coerceIn(306.dp, 376.dp))) { header() }
                        Box(Modifier.weight(1f)) { footer() }
                    }
                } else if (layout.top) {
                    header()
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .then(
                            when {
                                layout.space.footer -> Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                                secondary -> Modifier.navigationBarsPadding()
                                else -> Modifier
                            }
                        )
                        .then(
                            when {
                                layout.top -> Modifier.consumeWindowInsets(WindowInsets.statusBars)
                                secondary -> Modifier.statusBarsPadding()
                                else -> Modifier
                            }
                        ),
                    content = content
                )
                if (layout.bottom) footer()
            }
        }
    }
}
