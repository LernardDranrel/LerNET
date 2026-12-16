package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import app.lernet.R
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.engine.ConnectionController
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.routing.BoardShift
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteFolderEditingTest : RouteWorkspaceFixture() {
    @Test
    fun folderRulesOpenTheSharedMapAndSaveTheOriginalVpnRecord() = withRouteDatabase { db, repository, scope ->
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val owner = "grp_work"
        val homeId = "home"
        runBlocking { repository.archives.restoreExact(folderBundle(owner, homeId)) }
        val before = runBlocking { repository.routes.nodes(owner) }
        val untouched = runBlocking { repository.routes.nodes(homeId) }
        fun load() = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to owner)), repository, controller)
        var vm by mutableStateOf(load())
        showFolders(owner, homeId) { vm }
        awaitDatabase { !vm.state.value.loading }
        openNestedRule()
        checkPacketAndAppException()
        moveAndRename(vm)
        assertThat(runBlocking { repository.routes.nodes(owner) }).isEqualTo(before)
        // A failed layout write must roll back the preceding replacement of the rules.
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_layout BEFORE INSERT ON groups WHEN NEW.id = 'work' BEGIN SELECT RAISE(ABORT, 'layout failure'); END",
        )
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.save)).performClick()
        awaitDatabase { vm.state.value.fieldErrors.isNotEmpty() && !vm.state.value.saving }
        assertThat(vm.state.value.saved).isFalse()
        assertThat(runBlocking { repository.routes.nodes(owner) }).isEqualTo(before)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_layout")
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.save)).performClick()
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        val saved = runBlocking { repository.routes.nodes(owner) }
        val copiedPin = runBlocking { vm.readScheme(owner) }.layout["pin:rule:sso"]
        assertThat(copiedPin?.shift).isEqualTo(BoardShift(8f, 0f))
        assertThat(saved).containsExactlyElementsIn(before.map { if (it.id == "sso") it.copy(title = "Вход в портал") else it })
        assertThat(runBlocking { repository.routes.nodes(homeId) }).isEqualTo(untouched)
        copyFromHome()
        awaitDatabase { !vm.state.value.saved }
        assertThat(vm.state.value.nodes.none { it.id in untouched.map { it.id } }).isTrue()
        assertThat(runBlocking { repository.routes.nodes(owner) }).isEqualTo(saved)
        rule.runOnIdle { vm = load() }
        awaitDatabase { !vm.state.value.loading }
        rule.onNodeWithTag("branch-workspace-menu").performClick()
        rule.onNodeWithTag("branch-search").performClick()
        rule.onNodeWithTag("branch-search-field").performTextInput("Вход в портал")
        rule.onNodeWithTag("branch-search-result:sso").assertTextContains("Рабочие сервисы", substring = true)
    }

    @Test
    @Config(qualifiers = "w320dp-h650dp-mdpi")
    fun aMemberLeadsToItsFolderAndSwitchingAfterAWriteWaitsForCommit() =
        withRouteDatabase { _, repo, scope ->
            val controller = ConnectionController(UnavailableBoxEngine(), scope)
            val source = "grp_source"
            val target = "grp_vault"
            val rows = listOf(
                RouteOwnerChoice(source, "Лаборатория", true), RouteOwnerChoice(target, "Архив", true),
                RouteOwnerChoice("grp_other", "Архив", true)
            ) +
                (1..600).map { RouteOwnerChoice("item$it", "Кассета $it", routingOwner = target) }
            var owners by mutableStateOf(rows)
            runBlocking { repo.archives.restoreExact(vaultBundle(source)) }
            val vm = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to source)), repo, controller)
            awaitDatabase { !vm.state.value.loading }
            assertThat(vm.state.value.saved).isTrue()
            vm.onIntent(RouteEditorIntent.Toggle("site"))
            showOwnerPicker(vm) { owners }

            fun queued(tag: String) = requireNotNull(
                rule.onNodeWithTag(tag).fetchSemanticsNode()
                    .config[SemanticsActions.OnClick].action
            )
            selectDestination(target)
            val oldDiscard = queued("routes_discard")
            val oldSave = queued("routes_save_and_leave")
            captureDialog("android-routes-stay-320-125")
            rule.runOnIdle { owners = rows.filterNot { it.id == target } }
            rule.runOnIdle {
                oldDiscard()
                oldSave()
            }
            rule.onNodeWithTag("routes_stay").assertIsDisplayed()
            assertThat(vm.state.value.saving).isFalse()
            rule.onNodeWithTag("routes_save_and_leave").assertIsNotEnabled()
            rule.onNodeWithTag("routes_discard").assertDoesNotExist()
            rule.onNodeWithTag("routes_stay").performClick()
            rule.runOnIdle { owners = rows }
            assertThat(vm.state.value.saved).isFalse()
            assertThat(runBlocking { repo.routes.nodes(source).first().enabled }).isTrue()
            selectDestination(target)
            rule.runOnIdle {
                oldSave()
                oldDiscard()
            }
            rule.onNodeWithTag("routes_discard").assertIsDisplayed()
            assertThat(vm.state.value.saved).isFalse()
            rule.onNodeWithTag("routes_save_and_leave").performClick()
            awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
            // Reattach the collector after the transaction as happens during rotation.
            assertThat(runBlocking { withTimeout(1_000) { vm.events.first() } }).isEqualTo(RouteEditorEvent.OpenOwner(target))
            assertThat(runBlocking { repo.routes.nodes(source).first().enabled }).isFalse()
            assertThat(controller.snapshot.value.activeProfileId).isNull()
        }

    private fun folderBundle(owner: String, homeId: String): TransferBundle {
        val main = TransferOutbound("office-exit", "proxy", "socks", """{"type":"socks","server":"office.example","server_port":1080}""")
        val office = TransferProfile("office", "Офис", "JSON_PASTE", listOf(main), main.id)
        val home = office.copy(id = homeId, name = "Дом", outbounds = listOf(main.copy(id = "home-exit")), selectedOutboundId = "home-exit")
        val rules = listOf(
            TransferRule(
                "work",
                owner,
                sortIndex = 0,
                action = "proxy",
                title = "Рабочие сервисы",
                domainSuffixes = listOf("office.example")
            ),
            TransferRule(
                "sso", owner, "work", sortIndex = 0, action = "proxy", title = "Единый вход",
                domains = listOf("login.office.example"), pipeName = "Офис"
            ),
            TransferRule("work-else", owner, "work", sortIndex = 1, action = "direct"),
            TransferRule("local", owner, sortIndex = 1, action = "direct", title = "Локальная сеть", ipCidrs = listOf("10.0.0.0/8")),
            TransferRule("else", owner, sortIndex = 2, action = "proxy"),
            TransferRule("another", homeId, sortIndex = 0, action = "proxy", title = "Единый вход"),
        )
        return TransferBundle(
            scope = "all", profiles = listOf(office, home),
            groups = listOf(TransferGroup("work", "Работа", listOf(office.id), false)), rules = rules
        )
    }

    private fun showFolders(owner: String, homeId: String, model: () -> RouteEditorViewModel) {
        rule.setContent {
            val vm = model()
            val state by vm.state.collectAsState()
            LerNetTheme {
                RouteEditorScreen(
                    state,
                    vm::onIntent,
                    {},
                    sources = RouteEditorSources(
                        owners = listOf(RouteOwnerChoice(owner, "Работа", true), RouteOwnerChoice(homeId, "Дом")),
                        readScheme = vm::readScheme,
                        importScheme = vm::importScheme,
                    ),
                    vpnExceptions = listOf("com.example.bank"),
                )
            }
        }
    }

    private fun openNestedRule() {
        rule.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        rule.onNodeWithTag("branch-list-open").performClick()
        rule.onNodeWithTag("branch-row:work").assertIsDisplayed()
        capture("vpn-branch-list", R.string.back)
        rule.onNodeWithTag("branch-row:work").performClick()
        rule.onNodeWithTag("branch-row:sso").assertIsDisplayed()
        rule.onNodeWithTag("branch-map-open").performClick()
        rule.onNodeWithTag("branch-map-node:sso").performClick()
        rule.onNodeWithTag("branch-workspace-menu").performClick()
        rule.onNodeWithText("Масштаб и положение").performClick()
        rule.onNodeWithTag("branch-map-zoom-in").performClick()
        rule.onNodeWithTag("branch-map-fit").performClick()
        capture("vpn-branch-map", R.string.expert_branch_parent)
    }

    private fun checkPacketAndAppException() {
        rule.onNodeWithTag("branch-workspace-menu").performClick()
        rule.onNodeWithTag("pcb-probe-open").performClick()
        rule.onNodeWithTag("pcb-probe-destination").performTextReplacement("login.office.example:443")
        rule.onNodeWithTag("pcb-probe-run").performClick()
        rule.waitUntil(8_000) { rule.onAllNodesWithTag("pcb-probe-readout").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("pcb-probe-readout").assertTextContains("Канал «Офис»", substring = true)
        capture("vpn-board-packet", R.string.expert_branch_parent)
        rule.onNodeWithTag("pcb-clear-result").performClick()
        rule.onNodeWithTag("pcb-probe-readout").assertDoesNotExist()
        rule.onNodeWithTag("branch-workspace-menu").performClick()
        rule.onNodeWithTag("pcb-probe-open").performClick()
        rule.onNodeWithTag("pcb-probe-exceptions").performScrollTo().performTouchInput { click(center) }
        rule.onNodeWithText("com.example.bank").performTouchInput { click(center) }
        rule.onNodeWithTag("pcb-probe-run").performTouchInput { click(center) }
        rule.waitUntil(8_000) { rule.onAllNodesWithTag("pcb-probe-readout").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("pcb-probe-readout").assertTextContains("Вне VPN · приложение")
            .assertTextContains("По схеме · Канал «Офис»", substring = true)
        capture("vpn-before-board", R.string.expert_branch_parent)
        rule.onNodeWithTag("pcb-clear-result").performClick()
    }

    private fun moveAndRename(vm: RouteEditorViewModel) {
        rule.onNodeWithTag("pcb-locate").performClick()
        rule.onNodeWithTag("pcb-find").performTextReplacement("LOGIN.office.example")
        rule.onNodeWithTag("pcb-locate:rule:sso").assertIsDisplayed().performClick()
        capture("vpn-board-located", R.string.expert_branch_parent)
        rule.onNodeWithTag("branch-map-actions").performClick()
        rule.onNodeWithTag("pcb-position-open").performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_move_right)).performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_position_close)).performClick()
        assertThat(vm.state.value.layout["pin:rule:sso"]?.shift)
            .isEqualTo(BoardShift(8f, 0f))
        capture("vpn-board-mounted", R.string.expert_branch_parent)
        rule.onNodeWithTag("branch-map-edit").performClick()
        rule.onNode(hasText("Единый вход") and hasSetTextAction()).performTextReplacement("Вход в портал")
        rule.onNodeWithText(rule.activity.getString(R.string.done)).performClick()
        rule.onNodeWithTag("branch-list-open").performClick()
        rule.onNodeWithTag("branch-row:sso").assertTextContains("Вход в портал")
    }

    private fun copyFromHome() {
        rule.onNodeWithTag("branch-workspace-menu").performClick()
        rule.onNodeWithTag("branch-transfer").performClick()
        rule.onNodeWithTag("scheme-copy").performClick()
        rule.onNodeWithText("Конфиг · Дом").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("В черновик").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("В черновик").performClick()
    }

    private fun vaultBundle(source: String): TransferBundle {
        val exit = TransferOutbound("socks", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":10028}""")
        return TransferBundle(
            scope = "all",
            profiles = listOf(TransferProfile("item600", "Кассета 600", "JSON_PASTE", listOf(exit), exit.id)),
            groups = listOf(
                TransferGroup("source", "Лаборатория", emptyList(), false),
                TransferGroup("vault", "Архив", listOf("item600"), false)
            ),
            rules = listOf(
                TransferRule("site", source, sortIndex = 0, action = "block", domains = listOf("test.invalid")),
                TransferRule("else", source, sortIndex = 1, action = "proxy")
            )
        )
    }

    private fun showOwnerPicker(vm: RouteEditorViewModel, choices: () -> List<RouteOwnerChoice>) {
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(
                        state,
                        vm::onIntent,
                        { error("Unexpected back") },
                        sources = RouteEditorSources(
                            owners = choices(),
                            onOwner = { error("Unsaved work was skipped") },
                        ),
                    )
                }
            }
        }
    }

    private fun selectDestination(target: String) {
        rule.onNodeWithTag("routes_owner").performClick()
        rule.onNodeWithTag("routes_owner_search").performTextReplacement("не найдено")
        rule.onNodeWithText("Совпадений нет").assertIsDisplayed()
        rule.onNodeWithTag("routes_owner_search").performTextReplacement("  кассета 600 ")
        rule.onNodeWithTag("routes_owner:item600").assertDoesNotExist()
        rule.onNodeWithTag("routes_owner:$target").assertIsDisplayed().assertTextContains("Архив · №1")
        rule.onNodeWithText("В папке · Кассета 600").assertIsDisplayed()
        captureDialog("android-routes-owner-600-320-125")
        rule.onNodeWithTag("routes_owner:$target").performClick()
        rule.onNodeWithTag("routes_save_and_leave").assertIsDisplayed()
    }
}
