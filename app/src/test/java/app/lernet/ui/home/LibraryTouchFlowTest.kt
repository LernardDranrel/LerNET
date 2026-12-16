package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.R
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.engine.boost.BoostRuntime
import app.lernet.review.recordFrame
import app.lernet.review.recordPastChecks
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.nav.DismissInputOnDrawerOpen
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryTouchFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/reports/ui/cassette-touch").apply { mkdirs() }
    private val receipts = mutableListOf<String>()
    private lateinit var drawer: DrawerState
    private var choices = 0
    private var replacement by mutableStateOf(false)
    private var arrived by mutableStateOf(false)
    private val selections = mutableListOf<String>()
    private val checked = mutableListOf<List<String>>()

    private fun render(expert: Boolean = false, choosing: Boolean = !expert, activeFolder: String? = null) {
        fun profile(id: String, title: String) = Profile(id, title, 0, 0, ProfileSource.VLESS, "main", emptyList(), null, null)
        val profiles = listOf(profile("a", "Основной"), profile("b", "Резерв"))
        val groups = listOf(Group("office", "Работа", listOf("a")))
        ui.mainClock.autoAdvance = false
        ui.setContent {
            LerNetTheme {
                drawer = rememberDrawerState(DrawerValue.Closed)
                DismissInputOnDrawerOpen(drawer)
                val scope = rememberCoroutineScope()
                val close = {
                    scope.launch { drawer.close() }
                    Unit
                }
                val actions = DrawerActions(
                    onSelect = {
                        selections += "profile/$it"
                        close()
                    }, onImport = {}, onImportIntoGroup = {},
                    onImportArchive = {}, onExportAll = {}, onExportGroup = {}, onCreateGroup = {}, onGroupRoutes = {},
                    onRoutes = {}, onConfig = {
                        selections += "editor/$it"
                        close()
                    }, onDelete = {}, onDuplicate = {},
                    onRename = { _, _ -> }, onProbe = { checked.add(it) }, onMoveProfile = { _, _, _ -> }, onRenameGroup = { _, _ -> },
                    onDeleteGroup = {}, onSetAutoFailover = { _, _ -> }, onMoveGroup = { _, _ -> },
                    onReorderUngrouped = { _, _ -> }, managementOnly = expert,
                    onSelectFolder = {
                        selections += "folder/$it"
                        close()
                    },
                )
                ModalNavigationDrawer(modifier = Modifier.instrumentDesk(), drawerState = drawer, drawerContent = {
                    ConfigDrawer(
                        profiles, groups, if (expert) "b" else "a", mapOf("a" to ProfileProbe(reachable = false)), actions,
                        activeFolderId = activeFolder,
                        visible = drawer.targetValue == DrawerValue.Open, onClose = close, choosingSource = choosing
                    )
                }) {
                    ProfileLine("Основной", groups.first(), false, {
                        choices++
                        scope.launch { drawer.open() }
                    }, latencyMs = 24)
                }
            }
        }
        settle()
    }

    private fun settle() {
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(600)
        ui.waitForIdle()
        ui.mainClock.advanceTimeByFrame()
        ui.waitForIdle()
    }

    private fun tap(id: String, x: Float = .5f, y: Float = .5f) {
        val rect = ui.onNodeWithTag(id, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val point = Offset(rect.left + rect.width * x, rect.top + rect.height * y)
        ui.onRoot().performTouchInput { click(point) }
        settle()
        if (::drawer.isInitialized) receipts += "$id tap=${point.x},${point.y} drawer=${drawer.isOpen}"
    }

    private fun input(expected: Boolean) {
        val focused = ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size
        val ime = shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible
        receipts += "editFocused=$focused imeVisible=$ime"
        assertEquals("focused editable", if (expected) 1 else 0, focused)
        assertEquals("Android input-method visibility", expected, ime)
        if (!expected) ui.onNodeWithTag("library_search").assertDoesNotExist()
    }

    private fun back() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun capture(name: String, dialog: Boolean = false) = ui.runOnIdle {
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

    private fun workshop(
        large: Boolean = false,
        many: Boolean = false,
        subscription: Boolean = false,
        empty: Boolean = false,
        autoShelf: Boolean = false,
        duplicates: Boolean = false,
        report: Boolean = false,
        runtime: BoostRuntime? = null,
        book: SubscriptionBook? = null
    ) {
        val provider = "https://provider.test/subscription/personal-secret"
        fun profile(id: String, title: String, url: String? = null): Profile {
            val outbounds = if (runtime == null) {
                emptyList()
            } else {
                listOf(
                    NormalizedOutbound("main", "proxy", "socks", """{"type":"socks","server":"$id.example","server_port":80}""")
                )
            }
            return Profile(id, title, 0, 0, ProfileSource.VLESS, "main", outbounds, url, null)
        }
        val url = provider.takeIf { subscription }
        val profiles = if (duplicates) {
            listOf(
                profile("a", "Первый", url), profile("b", "Выход"), profile("c", "выход"), profile("d", "Выход · №1"),
            )
        } else {
            listOf(
                profile("a", if (autoShelf) "Нидерланды" else "Основной", url),
                profile("b", "Резерв"), profile("c", "Отдельный")
            )
        }
        if (runtime != null) {
            val retained = profiles.single { it.id == "b" }
            recordPastChecks(runtime, "base", "a", "b", requireNotNull(retained.selectedOutbound()).singBoxJson)
        }
        val probes = mapOf(
            "a" to ProfileProbe(reachable = true, tcpMs = 12L, tunnelChecked = true),
            "b" to ProfileProbe(reachable = false, interrupted = true), "c" to ProfileProbe(tcpMs = 23L, reachable = true)
        )
        ui.mainClock.autoAdvance = false
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(if (large) 150 else 100, true) {
                    var auto by remember { mutableStateOf(autoShelf) }
                    val groups = if (report) {
                        listOf(
                            Group("base", "База", listOf("a", "b"), connection = FolderConnection(boost = FolderBoost(enabled = true))),
                            Group("second", "База", emptyList()),
                        )
                    } else {
                        listOf(Group("base", "База", if (empty) emptyList() else listOf("a"), autoFailover = auto, subscriptionUrl = url)) +
                            if (many) (1..200).map { Group("office$it", "Офис № $it", emptyList()) } else emptyList()
                    }
                    var open by remember { mutableStateOf(true) }
                    val actions = DrawerActions(
                        boostRuntime = runtime,
                        subscriptionNotices = book?.notices,
                        subscriptionEntry = { book?.entry(it) },
                        onSelect = { selections += "select/$it" }, onImport = {}, onImportIntoGroup = { selections += "add/$it" },
                        onImportArchive = {}, onExportAll = {}, onExportGroup = { selections += "export/$it" },
                        onCreateGroup = {}, onGroupRoutes = { selections += "rules/$it" }, onRoutes = {}, onConfig = {
                            selections +=
                                "editor/$it"
                        },
                        onDelete = { selections += "remove/" + it.id }, onDuplicate = { selections += "copy/${it.id}" },
                        onRename = { id, name -> selections += "name/$id/$name" }, onProbe = { checked.add(it) },
                        onMoveProfile = { id, target, _ -> selections += "move/$id/$target" },
                        onRenameGroup = { id, name -> selections += "folder/$id/$name" },
                        onDeleteGroup = { selections += "delete/" + it.id },
                        onSetAutoFailover = { id, state ->
                            auto = state
                            selections += "auto/$id/$state"
                        },
                        onMoveGroup = { id, index -> selections += "rank/$id/$index" },
                        onReorderUngrouped = { id, before -> selections += "place/$id/$before" },
                        onRefreshSubscription = {
                            assertEquals(provider, it)
                            selections += "refresh"
                        }
                    )
                    val existing = profiles.map { entry ->
                        if (replacement && entry.id == "b") entry.copy(name = "Другая кассета") else entry
                    }
                    val rows = if (arrived) existing + profile("new", "После импорта") else existing
                    if (open) {
                        Box(Modifier.fillMaxSize().instrumentDesk()) {
                            ConfigDrawer(rows, groups, "b", probes, actions, visible = true, onClose = { open = false })
                        }
                    }
                }
            }
        }
        settle()
    }

    private fun press(node: SemanticsNodeInteraction) {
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
    private fun command(title: String) = press(ui.onNode(hasText(title) and hasAnyAncestor(isDialog())))
    private fun control(key: String) = press(ui.onNodeWithTag(key, useUnmergedTree = true))

    @Test fun equalCassetteNamesKeepTheirNumbersDuringSearchAndRenameGetsTheActualName() {
        workshop(large = true, duplicates = true)
        ui.onNodeWithTag("library_profile_b").assertTextContains("Выход · №2")
        ui.onNodeWithTag("library_profile_c").assertTextContains("выход · №3")
        ui.onNodeWithTag("library_profile_d").assertTextContains("Выход · №1")
        capture("android-library-equal-names-150")
        tap("library_search_toggle")
        ui.onNodeWithTag("library_search").performTextReplacement("№3")
        settle()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_c").assertTextContains("выход · №3")
        capture("android-library-equal-search-150")
        tap("library_manage_c")
        command("Переименовать")
        val editor = ui.onNodeWithTag("library_rename_input").fetchSemanticsNode()
        assertEquals("выход", editor.config[SemanticsProperties.EditableText].text)
        capture("android-library-equal-rename-150", dialog = true)
        assertTrue(selections.isEmpty())
    }

    @Test fun theAppScaleSurvivesASeparateDialogWindow() {
        var outside = 0f
        var inside = 0f
        ui.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    val parent = LocalDensity.current.fontScale
                    SideEffect { outside = parent }
                    InstrumentDialog({}, confirmButton = { Text("Закрыть") }, text = {
                        val scale = LocalDensity.current.fontScale
                        SideEffect { inside = scale }
                        Text("Размер надписей")
                    })
                }
            }
        }
        ui.waitForIdle()
        assertTrue(outside >= 1.5f)
        assertEquals(outside, inside, .001f)
    }

    @Test fun theAutomaticFolderKeepsItsCountAndMemberReadableWithLargeTypeAt320dp() {
        workshop(large = true, autoShelf = true)
        tap("library_expand_base")
        capture("android-shelf-320-150")
        ui.onNodeWithText("1 конфиг", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("АВТО", useUnmergedTree = true).assertIsDisplayed()
        val lines = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Нидерланды", useUnmergedTree = true).assertIsDisplayed().performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) { it(lines) }
        val label = lines.single()
        // The layout box uses whole pixels. Verify every visible character and the actual line bounds.
        assertEquals(1, label.lineCount)
        assertEquals("Нидерланды".length, label.getLineEnd(0, visibleEnd = true))
        assertFalse(label.didOverflowHeight || label.isLineEllipsized(0))
        assertTrue(label.getLineRight(0) - label.getLineLeft(0) <= label.size.width + 1f)
        tap("library_manage_a")
        ui.onNodeWithTag("library_move_profile").assertIsDisplayed()
        assertTrue(selections.isEmpty())
    }

    @Test fun emptyFolderOffersAnImmediateImportIntoThatFolderWithoutCheckingANonexistentExit() {
        workshop(large = true, empty = true)
        tap("library_folder_actions_base")
        ui.onNodeWithTag("library_folder_probe").assertDoesNotExist()
        ui.onNodeWithText("Добавьте первый конфиг в папку.").assertIsDisplayed()
        capture("android-folder-empty-150", dialog = true)
        command("Добавить конфиг сюда")
        ui.onNodeWithTag("library_folder_panel").assertDoesNotExist()
        assertEquals(listOf("add/base"), selections)
        assertTrue(checked.isEmpty())
    }

    @Test fun openingAnEmptySubscriptionExplainsItsSourceWithoutStartingADownload() {
        workshop(large = true, empty = true, subscription = true)
        tap("library_expand_base")
        ui.onNodeWithTag("library_empty_place_base").assertIsDisplayed()
        ui.onNodeWithText("Добавить кассету").assertDoesNotExist()
        ui.onNodeWithTag("empty_action").assertTextContains("Открыть подписку")
        capture("android-empty-subscription-150")
        control("empty_action")
        ui.onNodeWithText("provider.test").assertExists()
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        control("subscription_close")
        tap("library_expand_base")
        ui.onNodeWithTag("library_empty_place_base").assertDoesNotExist()
        assertTrue(selections.isEmpty())
        assertTrue(checked.isEmpty())
    }

    @Test fun anEmptyFolderIsSearchableByItsDisplayNumberEvenIfTheResultContainsNoCassettes() {
        workshop(large = true, report = true)
        tap("library_search_toggle")
        ui.onNodeWithTag("library_search").performTextReplacement("База · №2")
        settle()
        ui.waitUntil(5_000) {
            ui.onAllNodesWithText("Сверяем выходы…").fetchSemanticsNodes().isEmpty()
        }
        settle()
        ui.onNodeWithTag("library_empty_filter").assertDoesNotExist()
        ui.onNodeWithTag("library_found").assertTextContains("Папок · 1")
        ui.onNodeWithTag("library_folder_actions_second").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_actions_base").assertDoesNotExist()
        capture("android-library-empty-match-150")
        ui.onNodeWithTag("library_empty_place_second").assertIsDisplayed()
        ui.onNodeWithTag("empty_action").performScrollTo().performClick()
        settle()
        assertEquals(listOf("add/second"), selections)
        assertTrue(checked.isEmpty())
    }

    @Test fun shelfResultsExplainTransportBeforeShowingOnlyUnansweredCassettes() {
        workshop(large = true)
        tap("library_check_summary")
        ui.onNodeWithText("Сервер · 1/1", substring = true).assertExists()
        ui.onNodeWithText("Полный путь · 0/1", substring = true).assertExists()
        ui.onNodeWithText("Без замера · 1", substring = true).assertExists()
        ui.onNodeWithTag("library_overview_boost").assertDoesNotExist()
        capture("android-library-checks-150", dialog = true)
        control("library_overview_failed")
        ui.onNodeWithTag("library_found").assertTextContains("Без ответа · 1")
        ui.onNodeWithTag("library_profile_a").assertIsDisplayed()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_profile_c").assertDoesNotExist()
        assertTrue(checked.isEmpty())
        assertTrue(selections.isEmpty())
        tap("library_filter_reset")
        ui.onNodeWithTag("library_found").assertDoesNotExist()
        ui.onNodeWithTag("library_search").assertIsDisplayed()
    }

    @Test fun shelfChecksHaveAnIndependentLinkToAnUnambiguousBoostFolder() {
        workshop(report = true)
        tap("library_check_summary")
        ui.onNodeWithTag("library_overview_boost").assertTextContains("Статистика Boost · База · №1")
        capture("android-library-boost-link", dialog = true)
        control("library_overview_boost")
        ui.onNodeWithText("Статистика Boost").assertIsDisplayed()
        ui.onNodeWithText("Папка · База · №1").assertIsDisplayed()
        capture("android-library-boost-direct", dialog = true)
        control("boost_report_settings")
        ui.onNodeWithText("Boost · База · №1").assertIsDisplayed()
        ui.onNodeWithTag("folder-boost-statistics").assertExists()
        assertTrue(checked.isEmpty())
        assertTrue(selections.isEmpty())
    }

    @Test fun anOfflineFolderChecksTheSavedExitBeforeCreditingThePreviousServer() {
        val runtime = BoostRuntime(CoroutineScope(EmptyCoroutineContext), now = { 2_000_000L })
        workshop(report = true, runtime = runtime)
        tap("library_check_summary")
        control("library_overview_boost")
        val past = "Основной · прежняя версия 1"
        repeat(15) {
            if (ui.onAllNodesWithText(past, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) settle()
        }
        ui.onNodeWithText(past, useUnmergedTree = true).assertExists()
        ui.onNodeWithText("3 / 5", useUnmergedTree = true).assertExists()
        ui.onNodeWithTag("boost_report_comparison").assertDoesNotExist()
        ui.onNodeWithText("5 / 5", useUnmergedTree = true).assertExists()
        capture("android-boost-replaced-offline", dialog = true)
        assertTrue(selections.isEmpty())
        assertTrue(checked.isEmpty())
    }

    @Test fun folderCountsUseTheMeasuredPathAndEachFolderKeyKeepsItsOwnScope() {
        workshop(large = true)
        ui.onNodeWithText("Проверено 2 из 3 · с ответом 1").assertExists()
        ui.onNodeWithText("С ответом 0 из 1").assertExists()
        tap("library_folder_actions_base")
        capture("android-folder-actions-150", dialog = true)
        ui.onNodeWithText("Полный путь · 0/1").assertExists()
        control("library_folder_probe")
        assertEquals(listOf(listOf("a")), checked)
        control("library_folder_swap")
        assertEquals(listOf("auto/base/true"), selections)
        ui.onNodeWithTag("library_folder_swap").assertIsOn()
        capture("android-folder-swap-150", dialog = true)
        command("Правила папки")
        assertEquals(listOf("auto/base/true", "rules/base"), selections)
        tap("library_folder_actions_base")
        command("Экспортировать папку")
        tap("library_folder_actions_base")
        command("Добавить конфиг сюда")
        tap("library_folder_actions_base")
        command("Переименовать")
        val name = ui.onNodeWithTag("library_rename_input")
        name.performTextReplacement("Пере\u0007нос")
        settle()
        ui.onNodeWithText("Сохранить").assertIsNotEnabled()
        name.performImeAction()
        settle()
        capture("android-folder-name-invalid-150", dialog = true)
        name.performTextReplacement("  Для дома  ")
        name.performImeAction()
        settle()
        assertEquals(listOf("export/base", "add/base", "folder/base/Для дома"), selections.takeLast(3))
        tap("library_folder_actions_base")
        control("library_folder_delete")
        capture("android-folder-delete-150", dialog = true)
        command("Отмена")
        assertEquals(5, selections.size)
        tap("library_folder_actions_base")
        control("library_folder_delete")
        control("library_confirm_delete")
        assertEquals("delete/base", selections.last())
    }

    private fun shelfPoint(id: String): Offset {
        val row = ui.onNodeWithTag(id, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        return Offset(row.left + row.width * .26f, row.center.y)
    }

    private fun holdShelfItem(id: String) {
        val point = shelfPoint(id)
        ui.onRoot().performTouchInput { down(point) }
        ui.mainClock.advanceTimeBy(720)
        ui.waitForIdle()
        ui.onRoot().performTouchInput { advanceEventTime(720) }
        ui.onNodeWithText("Вставить в пульт").assertIsDisplayed()
    }

    private fun hover(point: Offset) {
        ui.onRoot().performTouchInput { moveTo(point, 66L) }
        ui.mainClock.advanceTimeBy(160)
        ui.waitForIdle()
    }

    private fun release() {
        ui.onRoot().performTouchInput { up() }
        settle()
    }

    private fun dockPoint() = ui.onNodeWithText("Вставить в пульт").fetchSemanticsNode().boundsInRoot.center

    @Test fun draggingACassetteCanMoveItOrMountItButCannotMountItsReplacement() {
        workshop()
        holdShelfItem("library_profile_c")
        hover(shelfPoint("library_folder_base"))
        capture("android-library-drag-group-320")
        assertTrue(selections.isEmpty())
        release()
        assertEquals(listOf("move/c/base"), selections)

        holdShelfItem("library_profile_b")
        hover(dockPoint())
        capture("android-library-drag-dock-320")
        ui.runOnIdle { replacement = true }
        settle()
        release()
        assertEquals(listOf("move/c/base"), selections)
        holdShelfItem("library_profile_b")
        hover(dockPoint())
        release()
        assertEquals(listOf("move/c/base", "select/b"), selections)
    }

    @Test fun aSubscriptionCanBeMountedButHoveringAnotherCassetteCannotSuggestAPosition() {
        workshop(subscription = true)
        tap("library_expand_base")
        holdShelfItem("library_profile_a")
        hover(shelfPoint("library_profile_b"))
        ui.onNodeWithText("Перетащите к пульту вверху").assertIsDisplayed()
        release()
        assertTrue(selections.isEmpty())
        holdShelfItem("library_profile_a")
        hover(dockPoint())
        release()
        assertEquals(listOf("select/a"), selections)
    }

    @Test fun anImportedCassetteCanBeDraggedWithoutReopeningTheLibrary() {
        workshop()
        holdShelfItem("library_profile_c")
        ui.onRoot().performTouchInput { cancel() }
        settle()
        assertTrue(selections.isEmpty())
        ui.runOnIdle { arrived = true }
        settle()
        holdShelfItem("library_profile_new")
        hover(dockPoint())
        release()
        assertEquals(listOf("select/new"), selections)
    }

    @Test fun movingBeforeARootCassetteIsNotTheSameAsMovingToTheTopAndBackCancelsPlacement() {
        workshop()
        tap("library_expand_base")
        fun choose() {
            tap("library_manage_a")
            control("library_move_profile")
            control("library_choose_position")
        }
        choose()
        ui.onNodeWithTag("library_cancel_position").assertExists()
        back()
        ui.onNodeWithTag("library_cancel_position").assertDoesNotExist()
        ui.onNodeWithTag("library_drawer").assertIsDisplayed()
        assertTrue(selections.isEmpty())
        choose()
        capture("android-library-place-320")
        control("library_profile_c")
        assertEquals(listOf("place/a/c"), selections)
        ui.onNodeWithTag("library_cancel_position").assertDoesNotExist()
        tap("library_manage_a")
        command("Переименовать")
        ui.onNodeWithTag("library_rename_input").performTextReplacement("  Дом  ")
        command("Сохранить")
        assertEquals("name/a/Дом", selections.last())
    }

    @Test fun theConfirmationCannotFollowAReplacementWithTheSameId() {
        workshop(large = true)
        tap("library_manage_b")
        command("Удалить конфиг")
        capture("android-cassette-delete-150", dialog = true)
        ui.onNodeWithTag("library_confirm_delete").assertIsEnabled()
        ui.runOnIdle { replacement = true }
        settle()
        ui.onNodeWithTag("library_confirm_delete").assertDoesNotExist()
        assertTrue(selections.isEmpty())
        tap("library_manage_b")
        command("Удалить конфиг")
        command("Отмена")
        assertTrue(selections.isEmpty())
        tap("library_manage_b")
        command("Удалить конфиг")
        control("library_confirm_delete")
        assertEquals(listOf("remove/b"), selections)
    }

    @Test fun aHiddenOrVanishedTargetCannotBeCommittedAndSearchCanReachFolderTwoHundred() {
        workshop(large = true, many = true)
        tap("library_expand_base")
        tap("library_manage_a")
        control("library_move_profile")
        val search = ui.onNodeWithTag("library_destination_search")
        search.performTextReplacement("№ 199")
        search.performImeAction()
        settle()
        control("destination_folder_office199")
        ui.onNodeWithTag("destination_folder_office199").assertIsSelected()
        ui.onNodeWithText("Переместить").assertIsEnabled()
        search.performTextReplacement("№ 201")
        settle()
        ui.onNodeWithText("Переместить").assertIsNotEnabled()
        ui.onNodeWithText("Совпадений нет").assertIsDisplayed()
        capture("android-move-empty-150", dialog = true)
        search.performTextReplacement("офис № 200")
        search.performImeAction()
        settle()
        ui.onNodeWithText("Переместить").assertIsNotEnabled()
        control("destination_folder_office200")
        capture("android-move-selected-150", dialog = true)
        command("Переместить")
        assertEquals(listOf("move/a/office200"), selections)
    }

    @Test fun aHeldChangeIsVisibleOnTheShelfAndReadingTheReceiptDoesNotFetchOrSelect() {
        val book = SubscriptionBook(Files.createTempDirectory("lernet-library-review").resolve("book.json"))
        val source = "https://provider.test/subscription/personal-secret"
        workshop(large = true, subscription = true, book = book)
        fun awaitTag(key: String, present: Boolean = true) {
            val until = System.nanoTime() + 10_000_000_000L
            fun found() = ui.onAllNodes(hasTestTag(key), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            while (found() != present && System.nanoTime() < until) settle()
            assertEquals(key, present, found())
        }
        val key = "subscription_notice_base"
        awaitTag(key, false)
        book.update(source) {
            it.withReceipt(RefreshReceipt(12, needsReview = true, reviewCounts = mapOf("TLS_DISABLED" to 1)))
        }
        awaitTag(key)
        settle()
        ui.onNodeWithTag(key).assertTextContains("Сверить изменения защиты").assertIsDisplayed()
        capture("android-subscription-notice-150")
        tap(key)
        awaitTag("subscription_review_pending")
        ui.onNodeWithTag("subscription_review_pending").assertTextContains("отключится TLS", substring = true)
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        book.update(source) { it.withReceipt(RefreshReceipt(17, changed = 1)) }
        awaitTag("subscription_review_pending", false)
        control("subscription_close")
        awaitTag(key, false)
        assertTrue(selections.isEmpty())
    }

    @Test fun subscriptionActionsNeverOfferToEditAnOwnedCassetteOrAppendAnotherOne() {
        workshop(subscription = true)
        tap("library_folder_actions_base")
        ui.onNodeWithText("Добавить конфиг сюда").assertDoesNotExist()
        command("Сведения о подписке")
        ui.onNodeWithText("provider.test").assertExists()
        ui.onNodeWithText("personal-secret", substring = true).assertDoesNotExist()
        capture("android-folder-provider-320", dialog = true)
        control("subscription_close")
        tap("library_folder_actions_base")
        command("Обновить список")
        assertEquals(listOf("refresh"), selections)
        tap("library_expand_base")
        tap("library_manage_a")
        ui.onNodeWithText("Изменить конфиг").assertDoesNotExist()
        ui.onNodeWithText("Удалить конфиг").assertDoesNotExist()
        ui.onNodeWithText("Переместить").assertDoesNotExist()
        command("Скопировать себе")
        assertEquals(listOf("refresh", "copy/a"), selections)
        tap("library_manage_a")
        control("library_subscription_profile")
        assertEquals(listOf("refresh", "copy/a", "editor/a"), selections)
    }

    @Test fun everyCassetteSurfaceOpensOneUnfocusedShelfAndBackClosesIt() {
        render()
        capture("cassette-320")
        for ((target, x, y) in listOf(
            Triple("rim", .03f, .05f), Triple("label", .4f, .42f),
            Triple("reel", .76f, .37f), Triple("meter", .5f, .91f)
        )) {
            val old = choices
            receipts += target
            tap("home_profile_line", x, y)
            assertEquals(old + 1, choices)
            assertTrue(drawer.isOpen)
            input(false)
            ui.onNodeWithTag("library_picker_close").assertIsDisplayed()
            val ungrouped = ui.activity.getString(R.string.drawer_ungrouped)
            ui.onNodeWithText(ungrouped).assertIsDisplayed()
            ui.onNode(hasText(ungrouped) and hasClickAction()).assertDoesNotExist()
            ui.onNodeWithContentDescription("Проверить все конфиги").assertDoesNotExist()
            ui.onNodeWithContentDescription(ui.activity.getString(R.string.more)).assertDoesNotExist()
            if (target == "label") capture("library-320")
            back()
            assertTrue(drawer.isClosed)
            input(false)
        }
        assertTrue(selections.isEmpty())
        dir.resolve("cassette-taps.txt").writeText(receipts.joinToString("\n"))
    }

    @Test fun onlyVisibleResultsAreCheckedAndFilterResetKeepsTheSearchField() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_search_toggle")
        tap("library_filter")
        ui.onNodeWithText("Без ответа").performClick()
        settle()
        ui.onNodeWithTag("library_profile_a").assertIsDisplayed().assertIsSelected()
        ui.onNodeWithTag("library_profile_b").assertDoesNotExist()
        ui.onNodeWithTag("library_found").assertTextEquals("Без ответа · 1")
        capture("library-filter-320")
        ui.onNodeWithContentDescription("Проверить найденные конфиги").performClick()
        assertEquals(listOf(listOf("a")), checked)
        ui.onNodeWithTag("library_filter_reset").performTouchInput { click() }
        settle()
        ui.onNodeWithTag("library_found").assertDoesNotExist()
        ui.onNodeWithTag("library_search").performTextReplacement("Резерв")
        settle()
        ui.onNodeWithContentDescription("Проверить найденные конфиги").performClick()
        assertEquals(listOf("b"), checked.last())
        assertTrue(selections.isEmpty())
    }

    @Test fun listSearchSelectionBackAndSwipeReleaseTheKeyboard() {
        render()
        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        ui.onNodeWithTag("library_search").performTextReplacement("Резерв")
        settle()
        tap("library_profile_b", .4f)
        assertEquals(listOf("profile/b"), selections)
        assertTrue(drawer.isClosed)
        input(false)

        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        back()
        assertTrue(drawer.isOpen)
        input(false)
        tap("library_folder_office", .45f)
        assertEquals(listOf("profile/b", "folder/office"), selections)
        assertTrue(drawer.isClosed)

        tap("home_profile_line")
        tap("library_search_toggle")
        input(true)
        ui.onRoot().performTouchInput { swipeLeft(startX = width * .8f, endX = width * .1f) }
        settle()
        assertTrue(drawer.isClosed)
        input(false)
        tap("home_profile_line")
        input(false)
        dir.resolve("list-gestures.txt").writeText(receipts.joinToString("\n"))
    }

    @Test fun expertShelfOpensEditorOnTheFirstProfileTap() {
        render(expert = true)
        tap("home_profile_line")
        input(false)
        ui.onNodeWithTag("library_profile_b").assertIsNotSelected()
        tap("library_profile_b", .4f)
        assertEquals(listOf("editor/b"), selections)
        assertTrue(drawer.isClosed)
        input(false)
    }

    @Test fun searchKeyAndOverflowFreeTheKeyboardAndKeepTheMatchedObject() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_search_toggle")
        val search = ui.onNodeWithTag("library_search")
        search.performTextReplacement("Резерв")
        search.performImeAction()
        settle()
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
        ui.onNodeWithTag("library_profile_b").assertIsDisplayed()
        ui.onNodeWithTag("library_folder_office").assertDoesNotExist()
        search.performTouchInput { click(center) }
        settle()
        input(true)
        val row = ui.onNodeWithTag("library_profile_b")
        row.onChildren().filterToOne(hasContentDescription(ui.activity.getString(R.string.more)))
            .performTouchInput { click(center) }
        settle()
        assertFalse(shadowOf(ui.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible)
        assertEquals(0, ui.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true).fetchSemanticsNodes().size)
        ui.onNodeWithText(ui.activity.getString(R.string.rename)).assertIsDisplayed()
        assertTrue(selections.isEmpty())
    }

    @Test fun managementUsesTheActualProbeAndDistinguishesMountedFolderFromMember() {
        render(choosing = false, activeFolder = "office")
        tap("home_profile_line")
        tap("library_expand_office")
        val overflow = hasContentDescription(ui.activity.getString(R.string.more)) and
            hasAnyAncestor(hasTestTag("library_profile_a"))
        ui.onNode(overflow).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("На пульт").assertIsDisplayed()
        ui.onNodeWithText("Нет измерения").assertDoesNotExist()
    }

    @Test fun directlyMountedProfileHasNoRepeatMountCommand() {
        render(choosing = false)
        tap("home_profile_line")
        tap("library_expand_office")
        ui.onNode(
            hasContentDescription(ui.activity.getString(R.string.more)) and
                hasAnyAncestor(hasTestTag("library_profile_a"))
        ).performTouchInput { click(center) }
        settle()
        ui.onNode(hasText("Сервер не отвечает") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNodeWithText("На пульт").assertDoesNotExist()
        ui.onNodeWithText("Закрыть").assertIsDisplayed()
    }
}
