package app.lernet.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.engine.boost.BoostRuntime
import app.lernet.review.recordFrame
import app.lernet.review.recordPastChecks
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Gesture and configuration fixtures. Subclasses own the interactions and assertions. */
abstract class LibraryTouchFixture {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    protected val dir = File("build/reports/ui/cassette-touch").apply { mkdirs() }
    protected val receipts = mutableListOf<String>()
    protected lateinit var drawer: DrawerState
    protected var choices = 0
    protected var replacement by mutableStateOf(false)
    protected var arrived by mutableStateOf(false)
    protected val selections = mutableListOf<String>()
    protected val checked = mutableListOf<List<String>>()

    protected fun settle() {
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(600)
        ui.waitForIdle()
        ui.mainClock.advanceTimeByFrame()
        ui.waitForIdle()
    }

    protected fun tap(id: String, x: Float = .5f, y: Float = .5f) {
        val rect = ui.onNodeWithTag(id, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val point = Offset(rect.left + rect.width * x, rect.top + rect.height * y)
        ui.onRoot().performTouchInput { click(point) }
        settle()
        if (::drawer.isInitialized) receipts += "$id tap=${point.x},${point.y} drawer=${drawer.isOpen}"
    }

    protected fun input(expected: Boolean) {
        val focused = ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size
        val ime = shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible
        receipts += "editFocused=$focused imeVisible=$ime"
        assertEquals("focused editable", if (expected) 1 else 0, focused)
        assertEquals("Android input-method visibility", expected, ime)
        if (!expected) ui.onNodeWithTag("library_search").assertDoesNotExist()
    }

    protected fun back() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    protected fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
        val view = if (dialog) {
            requireNotNull(ShadowDialog.getLatestDialog().window).decorView
        } else {
            ui.activity.window.decorView
        }
        val pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(pixels))
        recordFrame(name, view)
        dir.resolve("$name.png").outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
    }

    protected enum class Shelf { STANDARD, DUPLICATES, AUTO, EMPTY, EMPTY_SUBSCRIPTION, SUBSCRIPTION, REPORT, MANY }

    protected fun workshop(
        shelf: Shelf = Shelf.STANDARD,
        large: Boolean = false,
        runtime: BoostRuntime? = null,
        book: SubscriptionBook? = null,
    ) {
        val workshop = Workshop(shelf, runtime, book)
        ui.mainClock.autoAdvance = false
        ui.setContent {
            LerNetTheme { InstrumentAppearance(if (large) 150 else 100, true) { workshop.Content() } }
        }
        settle()
    }

    private inner class Workshop(
        val shelf: Shelf,
        val runtime: BoostRuntime?,
        val book: SubscriptionBook?,
    ) {
        val provider = "https://provider.test/subscription/personal-secret"
        private fun profile(id: String, title: String, url: String? = null): Profile {
            val outbounds = if (runtime == null) {
                emptyList()
            } else {
                listOf(
                    NormalizedOutbound("main", "proxy", "socks", """{"type":"socks","server":"$id.example","server_port":80}""")
                )
            }
            return Profile(id, title, 0, 0, ProfileSource.VLESS, "main", outbounds, url, null)
        }
        private val url = provider.takeIf { shelf == Shelf.SUBSCRIPTION || shelf == Shelf.EMPTY_SUBSCRIPTION }
        private val autoShelf = shelf == Shelf.AUTO
        private val empty = shelf == Shelf.EMPTY || shelf == Shelf.EMPTY_SUBSCRIPTION
        private val many = shelf == Shelf.MANY
        private val report = shelf == Shelf.REPORT
        private var auto by mutableStateOf(autoShelf)
        private var open by mutableStateOf(true)
        private val profiles = if (shelf == Shelf.DUPLICATES) {
            listOf(
                profile("a", "Первый", url), profile("b", "Выход"), profile("c", "выход"), profile("d", "Выход · №1"),
            )
        } else {
            listOf(
                profile("a", if (autoShelf) "Нидерланды" else "Основной", url),
                profile("b", "Резерв"), profile("c", "Отдельный")
            )
        }
        private val probes = mapOf(
            "a" to ProfileProbe(reachable = true, tcpMs = 12L, tunnelChecked = true),
            "b" to ProfileProbe(reachable = false, interrupted = true), "c" to ProfileProbe(tcpMs = 23L, reachable = true)
        )

        init {
            if (runtime != null) {
                val retained = profiles.single { it.id == "b" }
                recordPastChecks(runtime, "base", "a", "b", requireNotNull(retained.selectedOutbound()).singBoxJson)
            }
        }

        private fun groups() = if (report) {
            listOf(
                Group("base", "База", listOf("a", "b"), connection = FolderConnection(boost = FolderBoost(enabled = true))),
                Group("second", "База", emptyList()),
            )
        } else {
            listOf(Group("base", "База", if (empty) emptyList() else listOf("a"), autoFailover = auto, subscriptionUrl = url)) +
                if (many) (1..200).map { Group("office$it", "Офис № $it", emptyList()) } else emptyList()
        }

        private val actions = idleDrawerActions.copy(
            files = idleDrawerActions.files.copy(
                onImportIntoGroup = { selections += "add/$it" },
                onExportGroup = { selections += "export/$it" },
            ),
            profiles = idleDrawerActions.profiles.copy(
                onSelect = { selections += "select/$it" },
                onConfig = { selections += "editor/$it" },
                onDelete = { selections += "remove/" + it.id },
                onDuplicate = { selections += "copy/${it.id}" },
                onRename = { id, name -> selections += "name/$id/$name" },
                onMoveProfile = { id, target, _ -> selections += "move/$id/$target" },
                onReorderUngrouped = { id, before -> selections += "place/$id/$before" },
            ),
            folders = idleDrawerActions.folders.copy(
                onGroupRoutes = { selections += "rules/$it" },
                onRenameGroup = { id, name -> selections += "folder/$id/$name" },
                onDeleteGroup = { selections += "delete/" + it.id },
                onSetAutoFailover = { id, state ->
                    auto = state
                    selections += "auto/$id/$state"
                },
                onMoveGroup = { id, index -> selections += "rank/$id/$index" },
            ),
            connection = DrawerConnection(boostRuntime = runtime),
            subscriptions = DrawerSubscriptions(
                onRefreshSubscription = {
                    assertEquals(provider, it)
                    selections += "refresh"
                },
                subscriptionEntry = { book?.entry(it) },
                subscriptionNotices = book?.notices,
            ),
            onProbe = { checked.add(it) },
        )

        @Composable
        fun Content() {
            val existing = profiles.map { entry ->
                if (replacement && entry.id == "b") entry.copy(name = "Другая кассета") else entry
            }
            val rows = if (arrived) existing + profile("new", "После импорта") else existing
            if (open) {
                Box(Modifier.fillMaxSize().instrumentDesk()) {
                    ConfigDrawer(
                        DrawerCatalog(
                            rows,
                            groups = groups(),
                            activeProfileId = "b",
                            probes = probes,
                        ),
                        actions,
                        window = DrawerWindow(visible = true, onClose = { open = false }),
                    )
                }
            }
        }
    }

    protected fun press(node: SemanticsNodeInteraction) {
        // Bounded scrolls also work with the paused clock when the node is taller than the viewport.
        repeat(8) {
            if (!node.isDisplayed()) {
                var parent = node.fetchSemanticsNode().parent
                val action = SemanticsActions.ScrollBy
                while (parent != null && !parent.config.contains(action)) parent = parent.parent
                val scroller = requireNotNull(parent)
                ui.runOnIdle { scroller.config[action].action!!.invoke(0f, scroller.size.height * .58f) }
                settle()
            }
        }
        settle()
        node.assertIsDisplayed().performTouchInput { click(center) }
        settle()
    }
    protected fun command(title: String) = press(ui.onNode(hasText(title) and hasAnyAncestor(isDialog())))
    protected fun control(key: String) = press(ui.onNodeWithTag(key, useUnmergedTree = true))
}
