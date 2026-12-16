package app.lernet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.LightGuide

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstrumentSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest, sheetState = sheetState,
        containerColor = LightGuide.panel, contentColor = LightGuide.ink,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        dragHandle = {
            val handle = stringResource(R.string.sheet_handle)
            Box(
                Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = handle },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(42.dp, 5.dp).background(
                        Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.well)), RoundedCornerShape(3.dp)
                    )
                        .border(1.dp, LightGuide.rim, RoundedCornerShape(3.dp))
                )
            }
        }
    ) {
        CompositionLocalProvider(LocalDensity provides density) { content() }
    }
}
