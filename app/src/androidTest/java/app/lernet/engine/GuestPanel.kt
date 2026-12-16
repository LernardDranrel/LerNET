package app.lernet.engine

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue

internal enum class GuestGallery(val folder: String) {
    BOOST("boost-acceptance"),
    FOLDER("folder-acceptance"),
    QUICK("quick-acceptance"),
    TRACE("trace-acceptance"),
}

/** Accessibility, physical touch input and screenshots confined to the disposable Studio guest. */
internal class GuestPanel(inst: Instrumentation, gallery: GuestGallery) {
    private val context = inst.targetContext
    private val captures = requireNotNull(context.externalCacheDir).resolve(gallery.folder).let { base ->
        val run = InstrumentationRegistry.getArguments().getString("evidenceRun")
        if (run == null) {
            base.apply { check(isDirectory || mkdirs()) }
        } else {
            require(Regex("[0-9a-f]{32}").matches(run))
            base.resolve(run).apply { check(mkdirs()) { "Use a fresh capture directory" } }
        }
    }
    private val automation = inst.uiAutomation
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null || node.packageName != BuildConfig.APPLICATION_ID) return null
        if (node.text?.contains(text) == true ||
            node.contentDescription?.contains(text) == true ||
            node.stateDescription?.contains(text) == true
        ) {
            return node
        }
        for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }
    suspend fun displayed(text: String, click: Boolean = false) {
        val result = withTimeoutOrNull(20_000L) {
            while (true) {
                var node = find(automation.rootInActiveWindow, text)
                if (node != null && node.isVisibleToUser) {
                    if (!click) break
                    while (node != null && !node.isClickable) node = node.parent
                    if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
                }
                delay(200L)
            }
            true
        }
        assertTrue("No dashboard action or text: $text", result == true)
    }
    private suspend fun visibleNode(text: String): AccessibilityNodeInfo = requireNotNull(
        withTimeoutOrNull(10_000L) {
            var node = find(automation.rootInActiveWindow, text)
            while (node?.isVisibleToUser != true) {
                delay(100L)
                node = find(automation.rootInActiveWindow, text)
            }
            node
        }
    ) { "Not visible on the preview: $text" }

    suspend fun visibleText(part: String): String = requireNotNull(visibleNode(part).text).toString()

    fun assertHidden(text: String) {
        val root = automation.rootInActiveWindow
        check(root?.packageName == BuildConfig.APPLICATION_ID)
        check(find(root, text)?.isVisibleToUser != true) { "Unexpected private entry on the public summary" }
    }

    /** One real tap, irrespective of how quickly the saved settings return to the screen. */
    suspend fun tap(text: String, fractionX: Float = 0.5f) {
        require(fractionX > 0f && fractionX < 1f)
        val box = Rect()
        visibleNode(text).getBoundsInScreen(box)
        check(!box.isEmpty && automation.rootInActiveWindow?.packageName == BuildConfig.APPLICATION_ID)
        val down = SystemClock.uptimeMillis()
        fun inject(action: Int) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action, box.left + box.width() * fractionX, box.exactCenterY(), 0,
            )
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        inject(MotionEvent.ACTION_DOWN)
        inject(MotionEvent.ACTION_UP)
    }

    /** Scroll the observation column once if the compact screen cuts off the map reading. */
    suspend fun revealBelow(anchor: String, text: String) {
        val top = visibleNode(anchor)
        if (find(automation.rootInActiveWindow, text)?.isVisibleToUser != true) {
            val scroll = generateSequence(top) { it.parent }.firstOrNull {
                it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
            }
            if (scroll != null) {
                check(scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                delay(500L)
            }
        }
        displayed(text)
    }

    private fun searchInput(label: String): AccessibilityNodeInfo? {
        val window = automation.rootInActiveWindow ?: return null
        val hint = find(window, label)?.takeIf { it.isVisibleToUser } ?: return null
        fun canEnter(node: AccessibilityNodeInfo): Boolean =
            node.packageName == BuildConfig.APPLICATION_ID &&
                node.windowId == hint.windowId &&
                node.isVisibleToUser &&
                node.isEnabled &&
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

        // Compose may expose the hint separately or put the label on a parent of the focused editor.
        val labelled = generateSequence(hint) { it.parent }.firstOrNull(::canEnter)
        return labelled ?: window.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf(::canEnter)
    }

    suspend fun enter(label: String, value: String) {
        val node = requireNotNull(
            withTimeoutOrNull(10_000L) {
                var field = searchInput(label)
                while (field == null) {
                    delay(100L)
                    field = searchInput(label)
                }
                field
            }
        ) { "No editable search field for $label in the active preview" }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { "Search rejected text" }
    }

    // A cold virtual display can briefly return no frame. Never retry a user action,
    // a network assertion or a capture outside the verified preview window.
    private suspend fun takeFrame(name: String): Bitmap {
        repeat(4) { attempt ->
            delay(if (attempt == 0) 550L else 180L)
            check(automation.rootInActiveWindow?.packageName == BuildConfig.APPLICATION_ID) {
                "Lost preview window before $name"
            }
            val image = automation.takeScreenshot() ?: return@repeat
            if (automation.rootInActiveWindow?.packageName == BuildConfig.APPLICATION_ID) return image
            image.recycle()
            error("Lost preview window during $name")
        }
        error("No image for $name after four capture attempts")
    }

    suspend fun capture(name: String) {
        val image = takeFrame(name)
        try {
            val target = captures.resolve("$name.png")
            check(target.parentFile == captures && Regex("[a-z0-9-]+").matches(name))
            target.outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            image.recycle()
        }
    }
}
