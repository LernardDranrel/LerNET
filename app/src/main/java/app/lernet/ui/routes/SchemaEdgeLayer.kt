package app.lernet.ui.routes

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.ui.controls.PcbConnectionBreak
import app.lernet.ui.controls.SelectedWireBar as SharedSelectedWireBar
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun PcbEdgeBreakButton(edge: SchemaEdge, path: List<Offset>, onBreak: (SchemaEdge) -> Unit) {
    PcbConnectionBreak(path, LerNetDimens.iconButtonSize, { onBreak(edge) }) {
        Icon(LerNetSymbols.close(), stringResource(R.string.edge_break), tint = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun SelectedWireBar(label: String, onBreak: () -> Unit, clear: () -> Unit, modifier: Modifier) {
    SharedSelectedWireBar(
        label, onBreak, clear, modifier,
        deselectLabel = stringResource(R.string.wire_clear_selection), actionLabel = stringResource(R.string.edge_break)
    )
}
