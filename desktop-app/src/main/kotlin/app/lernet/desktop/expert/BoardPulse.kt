package app.lernet.desktop.expert

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbSocket

internal class BoardPulse(
    packet: PcbProbeResult?,
    branches: DesktopRuleBranches,
    geometry: BranchMapGeometry,
    paths: BoardPaths,
) {
    val packetNodes = packet?.preview?.nodeIds.orEmpty().filter(branches.byId::containsKey).map(PolicyCanvasKeys::node)
    val packetChannels = packet?.preview?.target?.channelPath.orEmpty().map(PolicyCanvasKeys::channel)
    val packetEnd = packet?.preview?.target?.let { exit ->
        if (packetChannels.isEmpty()) {
            geometry.outlets.firstOrNull {
                packetNodes.lastOrNull() in it.sources && it.socket == PcbSocket.forTarget(exit.target)
            }?.id
        } else {
            null
        }
    }
    val packetEdges = (listOf(geometry.rootKey) + packetNodes + packetChannels + listOfNotNull(packetEnd)).zipWithNext()
        .filter(paths::containsKey)
    val packetMatched = packet?.preview?.selected != null
}

@Composable
internal fun BoardPulse.rememberProgress(packet: PcbProbeResult?): () -> Float {
    val progress = remember { Animatable(1f) }
    val reducedMotion = LocalInstrumentMotionReduced.current
    LaunchedEffect(packet?.run, reducedMotion, packetEdges.isEmpty()) {
        if (reducedMotion || packetEdges.isEmpty()) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((packetEdges.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    return { progress.value }
}
