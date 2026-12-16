package app.lernet.ui.controls

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Announcements share a workspace with editors, menus and dialogs. Other windows have their own count. */
internal val LocalAnnouncementBlocks = staticCompositionLocalOf<MutableIntState?> { null }

@Composable
fun PauseAnnouncements() {
    val count = LocalAnnouncementBlocks.current ?: return
    DisposableEffect(count) {
        count.intValue++
        onDispose { count.intValue-- }
    }
}

/** Give foreground work the first frame. Once admitted, keep any download alive through focus changes. */
@Composable
fun DeferredAnnouncement(version: String, available: Boolean, content: @Composable () -> Unit) {
    val depth = LocalAnnouncementBlocks.current
    var admitted by remember(depth, version) { mutableStateOf(false) }
    if (admitted) {
        content()
    } else if (available && (depth?.intValue ?: 0) == 0) {
        LaunchedEffect(depth, version) {
            withFrameNanos { }
            if ((depth?.intValue ?: 0) == 0) admitted = true
        }
    }
}

/** Android creates a second composition with the device defaults. Keep the app's chosen type size. */
@Composable
fun InstrumentWindow(onDismissRequest: () -> Unit, properties: DialogProperties, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    PauseAnnouncements()
    Dialog(onDismissRequest, properties = properties) {
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}

private class DialogMetrics(maxWidth: Dp, maxHeight: Dp, scale: Float) {
    val wide = maxWidth >= 620.dp
    val compact = maxHeight < 340.dp * scale.coerceAtLeast(1f)
    val edge = if (wide) 22.dp else 16.dp
    val height = if (compact) 9.dp else edge
    val titleLimit = maxHeight * if (compact) .32f else .38f
}

/** The heading and commands stay in place. Pass the body's scroll state here to use the plate's margin. */
@Composable
fun InstrumentDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    layout: DialogLayout = DialogLayout(),
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    scroll: ScrollState? = null,
    text: (@Composable () -> Unit)? = null,
) {
    InstrumentWindow(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogSurface(onDismissRequest) {
            val metrics = DialogMetrics(maxWidth, maxHeight, LocalDensity.current.fontScale)
            val compact = metrics.compact
            val edge = metrics.edge
            val inset = Modifier.padding(end = edge)
            // A folder or server name can be longer than a landscape window. Keep
            // it readable without ever measuring the commands against zero height.
            Column(
                layout.modifier.widthIn(max = if (metrics.wide) 596.dp else 500.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .clip(InstrumentShapes.medium).instrumentPlate(fasteners = true)
                    .padding(start = edge, top = metrics.height, bottom = metrics.height),
                verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 10.dp),
            ) {
                if (title != null) {
                    val style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge
                    val visible = headingHeight(metrics.titleLimit, style)
                    Box(Modifier.fillMaxWidth().heightIn(max = visible).dialogBody(rememberScrollState(), edge)) {
                        CompositionLocalProvider(LocalContentColor provides LightGuide.ink) {
                            ProvideTextStyle(style, title)
                        }
                    }
                    if (!compact) PrintedDivider(inset)
                }
                if (text != null) {
                    val slot = remember { DialogListSlot() }
                    val list = if (scroll == null) slot.active else null
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth().then(layout.viewport).dialogBody(scroll, edge, list)) {
                        CompositionLocalProvider(LocalContentColor provides LightGuide.ink, LocalDialogList provides slot) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                        }
                    }
                }
                DialogCommands(inset.fillMaxWidth(), dismissButton, confirmButton)
            }
        }
    }
}

/** Stop at a baseline boundary. Caption line metrics can differ between Skia and Android. */
@Composable
private fun headingHeight(limit: Dp, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val sample = remember(measurer, style) { measurer.measure("Щ\nЩ\nЩ\nЩ", style = style) }
    return with(LocalDensity.current) {
        val available = limit.toPx()
        val last = (0 until sample.lineCount).lastOrNull { sample.getLineBottom(it) <= available }
        if (last == null) limit else sample.getLineBottom(last).toDp()
    }
}
