package app.lernet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.LightGuide

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstrumentSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState,
        containerColor = LightGuide.panel, contentColor = LightGuide.ink,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(34.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(42.dp, 5.dp).background(
                    Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.well)), RoundedCornerShape(3.dp))
                    .border(1.dp, LightGuide.rim, RoundedCornerShape(3.dp)))
            }
        }, content = content)
}
