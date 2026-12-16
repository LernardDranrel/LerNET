package app.lernet.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.SessionInspector
import kotlin.math.abs
import kotlinx.coroutines.launch

internal val LocalOpenInspector = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun DismissInputOnDrawerOpen(drawer: DrawerState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawer.targetValue) {
        if (drawer.targetValue == DrawerValue.Open) {
            keyboard?.hide()
            focus.clearFocus(force = true)
        }
    }
}

/**
 * Material measures the closed sheet to anchor gestures. Keep that width without
 * composing or exposing its controls offscreen. The first pixel of a pull can
 * precede a change in targetValue. A closing sheet stays mounted until it lands.
 */
@Composable
internal fun DrawerState.intersectsWindow(measuredWidth: State<Int>): Boolean =
    remember(this, measuredWidth) {
        derivedStateOf {
            isOpen ||
                targetValue == DrawerValue.Open ||
                (measuredWidth.value > 0 && currentOffset > -measuredWidth.value + .5f)
        }
    }.value

@Composable
internal fun SessionInspectorDrawer(
    title: String,
    readings: List<InspectorReading>,
    onReport: (() -> Unit)?,
    onJournal: (() -> Unit)? = null,
    onTrace: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    DismissInputOnDrawerOpen(drawer)
    val direction = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    val open = {
        scope.launch { drawer.open() }
        Unit
    }
    val close = {
        scope.launch { drawer.close() }
        Unit
    }
    val rightInset = WindowInsets.systemGestures.getRight(LocalDensity.current, direction)
    val fromSide = Modifier.pointerInput(drawer, rightInset) {
        // Start just inside Android's Back inset. Watch the parent's events rather
        // than overlaying a strip that takes taps away from the screen below.
        val reach = maxOf(44.dp.toPx(), rightInset + 24.dp.toPx())
        val threshold = 32.dp.toPx()
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false)
            if (!drawer.isClosed ||
                drawer.targetValue != DrawerValue.Closed ||
                first.position.x < size.width - reach ||
                first.position.y !in size.height * .09f..size.height * .91f
            ) {
                return@awaitEachGesture
            }
            var pulling = false
            while (true) {
                val point = awaitPointerEvent().changes.singleOrNull() ?: break
                if (point.id != first.id || point.isConsumed) break
                val delta = first.position - point.position
                if (!point.pressed) {
                    if (pulling && delta.x >= threshold && delta.x > abs(delta.y)) {
                        point.consume()
                        open()
                    }
                    break
                }
                if (!pulling && delta.getDistance() >= viewConfiguration.touchSlop) {
                    if (delta.x <= abs(delta.y)) break
                    pulling = true
                }
                if (pulling) point.consume()
            }
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                val measured = remember { mutableIntStateOf(0) }
                val panel = Modifier.width(320.dp).onSizeChanged { measured.intValue = it.width }
                if (!drawer.intersectsWindow(measured)) {
                    Spacer(panel.fillMaxHeight())
                } else {
                    ModalDrawerSheet(panel) {
                        SessionInspector(
                            title, readings,
                            onReport?.let { report ->
                                {
                                    scope.launch { drawer.close() }
                                    report()
                                }
                            },
                            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing),
                            onJournal?.let { openJournal ->
                                {
                                    scope.launch { drawer.close() }
                                    openJournal()
                                }
                            },
                            onTrace?.let { trace ->
                                {
                                    scope.launch { drawer.close() }
                                    trace()
                                }
                            },
                            onClose = close
                        )
                    }
                }
            }
        }) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalOpenInspector provides open) {
                Box(Modifier.fillMaxSize().then(fromSide)) { content() }
            }
        }
    }
    // The destination may be subcomposed after its host (e.g. on window resize).
    // Register on opening, after its own Back handlers, and remove on dismissal.
    if (drawer.isOpen || drawer.targetValue == DrawerValue.Open) BackHandler(onBack = close)
}
