package app.lernet.ui.nav

import app.lernet.ui.controls.InstrumentIconKey

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.SessionInspector
import kotlinx.coroutines.launch

internal val LocalOpenInspector = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun InspectorAction() {
    LocalOpenInspector.current?.let { open ->
        InstrumentIconKey(onClick = open) { Icon(Icons.Outlined.Info, contentDescription = "Сведения о сеансе") }
    }
}

@Composable
internal fun SessionInspectorDrawer(
    title: String, readings: List<InspectorReading>, onReport: (() -> Unit)?, onJournal: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val direction = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    val open = { scope.launch { drawer.open() }; Unit }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ModalDrawerSheet(Modifier.widthIn(max = 320.dp)) {
                    SessionInspector(title, readings, onReport?.let { report -> {
                        scope.launch { drawer.close() }
                        report()
                    } }, Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing), onJournal?.let { openJournal ->
                        { scope.launch { drawer.close() }; openJournal() }
                    })
                }
            }
        }) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalOpenInspector provides open) {
                Box(Modifier.fillMaxSize()) {
                    content()
                    if (drawer.isClosed) Box(
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight(.82f).width(18.dp).pointerInput(drawer) {
                            var travel = 0f
                            detectHorizontalDragGestures(onDragStart = { travel = 0f }, onDragEnd = {
                                if (travel < -32.dp.toPx()) open()
                            }) { _, delta -> travel += delta }
                        })
                }
            }
        }
    }
}
