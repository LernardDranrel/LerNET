package app.lernet.ui.routes

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.ui.theme.LerNetOk
import app.lernet.ui.theme.LerNetWarn

/** Schema, list, and diag share this palette. */
enum class RouteTone {
    VIA,
    NAMED,
    DIRECT,
    BLOCK,
}

fun routeTone(action: String, pipeName: String): RouteTone = when (action.lowercase()) {
    "direct" -> RouteTone.DIRECT
    "block" -> RouteTone.BLOCK
    "proxy" -> if (pipeName.isBlank()) RouteTone.VIA else RouteTone.NAMED
    else -> RouteTone.VIA
}

fun RouteTone.ink(): Color = when (this) {
    RouteTone.VIA, RouteTone.NAMED -> LerNetWarn
    RouteTone.DIRECT -> LerNetOk
    RouteTone.BLOCK -> Color(0xFFFF5C5C)
}

@Composable
fun outcomeCaption(action: String, pipeName: String, branching: Boolean = false): String {
    if (branching) return stringResource(R.string.route_branch)
    val tone = routeTone(action, pipeName)
    val via = stringResource(R.string.action_proxy)
    val mode = when (tone) {
        RouteTone.NAMED -> pipeName
        // «Через VPN», as on Windows; «· основной канал» added a word the user never chose.
        RouteTone.VIA -> return via
        RouteTone.DIRECT -> return stringResource(R.string.action_direct)
        RouteTone.BLOCK -> return stringResource(R.string.action_block)
    }
    return "$via · $mode"
}
