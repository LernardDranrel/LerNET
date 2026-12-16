package app.lernet.ui.routes

import android.app.Application
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineEvent
import app.lernet.engine.EngineSignal
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleSessionConfig
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.compile.EngineDefaults
import app.lernet.review.recordFrame
import app.lernet.routing.BoardShift
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteElse
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteSteps
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.wireDropTarget
import app.lernet.ui.expert.AppModeTabs
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.nav.WorkspaceSpace
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteEditorWorkspaceTest {
    @Test fun installedAppSearchKeepsTheSameViewportWhenNothingMatches() {
        rule.setContent {
            var selected by remember { mutableStateOf(emptyList<String>()) }
            LerNetTheme { AppSelectionField(selected) { selected = it } }
        }
        rule.onNodeWithText(rule.activity.getString(R.string.rule_pick_app)).performClick()
        val id = rule.activity.packageName
        rule.waitUntil(6000) { rule.onAllNodesWithText(id).fetchSemanticsNodes().isNotEmpty() }
        val done = rule.onNodeWithText(rule.activity.getString(R.string.done))
        val original = done.fetchSemanticsNode().boundsInWindow
        rule.onNode(hasSetTextAction()).performTextReplacement("no.such.package.fixture")
        rule.onNodeWithText(rule.activity.getString(R.string.search_profiles_empty)).assertIsDisplayed()
        assertThat(done.fetchSemanticsNode().boundsInWindow).isEqualTo(original)
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNodeWithText(id).assertIsDisplayed()
        assertThat(done.fetchSemanticsNode().boundsInWindow).isEqualTo(original)
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun folderRulesOpenTheSharedMapAndSaveTheOriginalVpnRecord() {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val repository = ConfigRepository(
            db.profileDao(),
            db.outboundDao(),
            db.ruleNodeDao(),
            db.groupDao(),
            db.groupMemberDao(),
            database = db
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val owner = "grp_work"
        val main = TransferOutbound("office-exit", "proxy", "socks", """{"type":"socks","server":"office.example","server_port":1080}""")
        val office = TransferProfile("office", "Офис", "JSON_PASTE", listOf(main), main.id)
        val home = office.copy(id = "home", name = "Дом", outbounds = listOf(main.copy(id = "home-exit")), selectedOutboundId = "home-exit")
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
            TransferRule("another", home.id, sortIndex = 0, action = "proxy", title = "Единый вход"),
        )
        try {
            runBlocking {
                repository.restoreTransferExact(
                    TransferBundle(
                        scope = "all", profiles = listOf(office, home),
                        groups = listOf(TransferGroup("work", "Работа", listOf(office.id), false)), rules = rules
                    )
                )
            }
            val before = runBlocking { repository.listRuleNodes(owner) }
            val untouched = runBlocking { repository.listRuleNodes(home.id) }
            fun load() = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to owner)), repository, controller)
            var vm by mutableStateOf(load())
            rule.setContent {
                val state by vm.state.collectAsState()
                LerNetTheme {
                    RouteEditorScreen(
                        state, vm::onIntent, {},
                        owners = listOf(RouteOwnerChoice(owner, "Работа", true), RouteOwnerChoice(home.id, "Дом")),
                        vpnExceptions = listOf("com.example.bank"),
                        readScheme = vm::readScheme, importScheme = vm::importScheme
                    )
                }
            }
            awaitDatabase { !vm.state.value.loading }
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
            assertThat(runBlocking { repository.listRuleNodes(owner) }).isEqualTo(before)
            // A failed layout write must roll back the preceding replacement of the rules.
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_layout BEFORE INSERT ON groups WHEN NEW.id = 'work' BEGIN SELECT RAISE(ABORT, 'layout failure'); END",
            )
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.save)).performClick()
            awaitDatabase { vm.state.value.fieldErrors.isNotEmpty() && !vm.state.value.saving }
            assertThat(vm.state.value.saved).isFalse()
            assertThat(runBlocking { repository.listRuleNodes(owner) }).isEqualTo(before)
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_layout")
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.save)).performClick()
            awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
            val saved = runBlocking { repository.listRuleNodes(owner) }
            val copiedPin = runBlocking { vm.readScheme(owner) }.layout["pin:rule:sso"]
            assertThat(copiedPin?.shift).isEqualTo(BoardShift(8f, 0f))
            assertThat(saved).containsExactlyElementsIn(before.map { if (it.id == "sso") it.copy(title = "Вход в портал") else it })
            assertThat(runBlocking { repository.listRuleNodes(home.id) }).isEqualTo(untouched)
            rule.onNodeWithTag("branch-workspace-menu").performClick()
            rule.onNodeWithTag("branch-transfer").performClick()
            rule.onNodeWithTag("scheme-copy").performClick()
            rule.onNodeWithText("Конфиг · Дом").performClick()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("В черновик").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("В черновик").performClick()
            awaitDatabase { !vm.state.value.saved }
            assertThat(vm.state.value.nodes.none { it.id in untouched.map { it.id } }).isTrue()
            assertThat(runBlocking { repository.listRuleNodes(owner) }).isEqualTo(saved)
            rule.runOnIdle { vm = load() }
            awaitDatabase { !vm.state.value.loading }
            rule.onNodeWithTag("branch-workspace-menu").performClick()
            rule.onNodeWithTag("branch-search").performClick()
            rule.onNodeWithTag("branch-search-field").performTextInput("Вход в портал")
            rule.onNodeWithTag("branch-search-result:sso").assertTextContains("Рабочие сервисы", substring = true)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun folderEditorAppliesOnlyRealRouteChangesToTheConfirmedRunningSession() {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val starts = AtomicInteger()
        val engine = object : BoxEngine by UnavailableBoxEngine() {
            override val isNativeAvailable = true
            override val events = MutableSharedFlow<EngineSignal>(replay = 1)
            override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                starts.incrementAndGet()
                events.emit(EngineSignal(intent, EngineEvent.Started))
            }
            override suspend fun stop() = Unit
        }
        val persisted = CopyOnWriteArrayList<SimpleSessionConfig>()
        val connected = AtomicBoolean(true)
        val controller = ConnectionController(
            engine,
            scope,
            underlayAvailable = connected::get,
            persistSessionIntent = { record, publication -> publication.publish { if (record != null) persisted.add(record) } }
        )
        val owner = "grp_work"
        val gateway = TransferOutbound("office-exit", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
        val office = TransferProfile("office", "Офис", "JSON_PASTE", listOf(gateway), gateway.id)
        val rules = listOf(
            TransferRule("service", owner, sortIndex = 0, action = "block", title = "Сервис", domains = listOf("private.example")),
            TransferRule("else", owner, sortIndex = 1, action = "proxy"),
            TransferRule("old", office.id, sortIndex = 0, action = "proxy"),
        )
        fun open(id: String = owner): RouteEditorViewModel {
            val model = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to id)), repo, controller)
            awaitDatabase { !model.state.value.loading }
            return model
        }
        fun RouteEditorViewModel.save() {
            onIntent(RouteEditorIntent.Save)
            awaitDatabase { !state.value.saving }
        }
        val defaults = EngineDefaults(tunMtu = 1410, bypassApps = listOf("org.mail"), directDnsServer = "9.9.9.9")
        val health = "https://check.example/status"
        try {
            val failed = open()
            rule.setContent {
                val state by failed.state.collectAsState()
                LerNetTheme { RouteEditorScreen(state, failed::onIntent, {}) }
            }
            rule.onNodeWithText("Не удалось открыть схему", substring = true).assertIsDisplayed()
            runBlocking {
                repo.restoreTransferExact(
                    TransferBundle(
                        scope = "all", profiles = listOf(office),
                        groups = listOf(TransferGroup("work", "Работа", listOf(office.id), false)), rules = rules
                    )
                )
                controller.connect(
                    checkNotNull(repo.getProfile(office.id)), repo.listRuleNodes(owner), RunMode.FULL_VPN, "info",
                    defaults, healthUrl = health
                )
            }
            awaitDatabase { controller.snapshot.value.state == ConnectionState.CONNECTED }
            rule.onNodeWithText(rule.activity.getString(R.string.retry)).performClick()
            awaitDatabase { !failed.state.value.loading }
            assertThat(failed.state.value.routesLocked).isFalse()
            assertThat(open(office.id).state.value.routingOwnerGroupId).isEqualTo("work")

            // A global primary key collision must roll back both the edited tree and its layout.
            val initial = runBlocking { repo.openEditedRoutes(owner) }
            val collision = runCatching {
                runBlocking {
                    repo.saveEditedRoutes(initial, initial.nodes.map { if (it.id == "service") it.copy(id = "old") else it }, "{}")
                }
            }
            assertThat(collision.isFailure).isTrue()
            assertThat(runBlocking { repo.openEditedRoutes(owner) }).isEqualTo(initial)
            assertThat(runBlocking { repo.listRuleNodes(office.id) }.single().id).isEqualTo("old")

            val stale = open()
            failed.onIntent(RouteEditorIntent.Update(initial.nodes.first().copy(title = "Новое название")))
            failed.save()
            assertThat(failed.state.value.saved).isTrue()
            assertThat(failed.state.value.applyPrompt).isFalse()
            assertThat(starts.get()).isEqualTo(1)
            stale.onIntent(RouteEditorIntent.Toggle("service"))
            stale.save()
            assertThat(stale.state.value.saved).isFalse()
            assertThat(stale.state.value.fieldErrors.single()).contains("Черновик")
            assertThat(stale.state.value.nodes.first().enabled).isFalse()
            assertThat(runBlocking { repo.listRuleNodes(owner) }.first().title).isEqualTo("Новое название")

            failed.onIntent(RouteEditorIntent.Toggle("service"))
            failed.save()
            assertThat(failed.state.value.applyPrompt).isTrue()
            rule.onNodeWithText(rule.activity.getString(R.string.apply_routes_body)).assertIsDisplayed()
            rule.onNodeWithText("Полный VPN · Офис").assertIsDisplayed()
            rule.onAllNodesWithText("Работа", substring = true).onLast().assertIsDisplayed()
            captureDialog("android-routes-apply-member")
            rule.onNodeWithText(rule.activity.getString(R.string.apply_routes_now)).performClick()
            awaitDatabase {
                !failed.state.value.saving && starts.get() == 2 && controller.snapshot.value.state == ConnectionState.CONNECTED
            }
            assertThat(persisted.last().defaults).isEqualTo(defaults)
            assertThat(persisted.last().healthUrl).isEqualTo(health)
            assertThat(persisted.last().compiledJson).doesNotContain("private.example")

            val again = open()
            again.onIntent(RouteEditorIntent.Toggle("service"))
            again.save()
            assertThat(again.state.value.applyPrompt).isTrue()
            val pendingRestart = requireNotNull(again.state.value.question).accept()
            runBlocking { controller.disconnect() }
            again.onIntent(pendingRestart)
            awaitDatabase { !again.state.value.saving }
            assertThat(again.state.value.saveNote).isEqualTo(RouteSaveNote.SOURCE_CHANGED)
            assertThat(starts.get()).isEqualTo(2)
            runBlocking {
                controller.connect(
                    checkNotNull(repo.getProfile(office.id)), repo.listRuleNodes(owner), RunMode.FULL_VPN, "info",
                    defaults, healthUrl = health
                )
            }
            awaitDatabase { starts.get() == 3 && controller.snapshot.value.state == ConnectionState.CONNECTED }
            val lost = open()
            lost.onIntent(RouteEditorIntent.Toggle("service"))
            lost.save()
            assertThat(lost.state.value.applyPrompt).isTrue()
            val beforeLoss = requireNotNull(lost.state.value.question).accept()
            connected.set(false)
            runBlocking { controller.onUnderlayLost() }
            awaitDatabase { !lost.state.value.applyPrompt }
            assertThat(lost.state.value.saveNote).isEqualTo(RouteSaveNote.NETWORK_UNAVAILABLE)
            assertThat(lost.state.value.saved).isTrue()
            lost.onIntent(beforeLoss)
            assertThat(starts.get()).isEqualTo(3)
            val offline = open()
            offline.onIntent(RouteEditorIntent.Update(offline.state.value.nodes.first().copy(title = "Новое имя")))
            offline.save()
            assertThat(offline.state.value.applyPrompt).isFalse()
            assertThat(offline.state.value.saveNote).isEqualTo(RouteSaveNote.NETWORK_UNAVAILABLE)
            assertThat(offline.state.value.saved).isTrue()
            assertThat(starts.get()).isEqualTo(3)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h650dp-mdpi")
    fun aMemberLeadsToItsFolderAndSwitchingAfterAWriteWaitsForCommit() {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val repo = ConfigRepository(db.profileDao(), db.outboundDao(), db.ruleNodeDao(), db.groupDao(), db.groupMemberDao(), database = db)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val source = "grp_source"
        val target = "grp_vault"
        val rows = listOf(
            RouteOwnerChoice(source, "Лаборатория", true), RouteOwnerChoice(target, "Архив", true),
            RouteOwnerChoice("grp_other", "Архив", true)
        ) +
            (1..600).map { RouteOwnerChoice("item$it", "Кассета $it", routingOwner = target) }
        var owners by mutableStateOf(rows)
        val exit = TransferOutbound("socks", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":10028}""")
        try {
            runBlocking {
                repo.restoreTransferExact(
                    TransferBundle(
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
                )
            }
            val vm = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to source)), repo, controller)
            awaitDatabase { !vm.state.value.loading }
            assertThat(vm.state.value.saved).isTrue()
            vm.onIntent(RouteEditorIntent.Toggle("site"))
            rule.setContent {
                val state by vm.state.collectAsState()
                LerNetTheme {
                    InstrumentAppearance(125, true) {
                        RouteEditorScreen(
                            state, vm::onIntent, { error("Unexpected back") },
                            owners = owners, onOwner = { error("Unsaved work was skipped") }
                        )
                    }
                }
            }
            fun selectDestination() {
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
            fun queued(tag: String) = requireNotNull(
                rule.onNodeWithTag(tag).fetchSemanticsNode()
                    .config[SemanticsActions.OnClick].action
            )
            selectDestination()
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
            assertThat(runBlocking { repo.listRuleNodes(source).first().enabled }).isTrue()
            selectDestination()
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
            assertThat(runBlocking { repo.listRuleNodes(source).first().enabled }).isFalse()
            assertThat(controller.snapshot.value.activeProfileId).isNull()
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h320dp-land-mdpi")
    fun onAShortBoardTheSaveKeyBelongsToTheHeaderAndTheBackKeyNeverDiscardsSilently() {
        val sent = mutableListOf<RouteEditorIntent>()
        var back = 0
        rule.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalWorkspaceSpace provides WorkspaceSpace(short = true)) {
                    RouteEditorScreen(
                        RouteEditorUiState("standalone", "Схема для командировки", loading = false),
                        { sent.add(it) }, { back++ }
                    )
                }
            }
        }
        val save = rule.onNodeWithTag("routes_save").assertIsDisplayed()
        val menu = rule.onNodeWithTag("branch-workspace-menu").assertIsDisplayed()
        assertThat(save.fetchSemanticsNode().boundsInRoot.center.y)
            .isWithin(3f).of(menu.fetchSemanticsNode().boundsInRoot.center.y)
        capture("routes-landscape-dirty-720", R.string.back)
        rule.onNodeWithTag("pcb-first-rule").assertIsDisplayed().performClick()
        assertThat(sent.last()).isEqualTo(RouteEditorIntent.AddChild(null))
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.back)).performClick()
        rule.onNodeWithTag("routes_stay").performClick()
        assertThat(back).isEqualTo(0)
        save.performClick()
        assertThat(sent.last()).isEqualTo(RouteEditorIntent.Save)
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.back)).performClick()
        rule.onNodeWithTag("routes_discard").performClick()
        assertThat(back).isEqualTo(1)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aWholeNestedEditIsOneStepAndUndoNeverCommitsToStorage() = withNamedRoutes { vm, repo ->
        val original = vm.state.value
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tap(name: String) = rule.onNodeWithTag(name).assertIsDisplayed().assertIsEnabled().performTouchInput { click(center) }
        fun command(intent: RouteEditorIntent) = rule.runOnIdle { vm.onIntent(intent) }
        command(RouteEditorIntent.Edit("service"))
        command(RouteEditorIntent.AddChild("service"))
        val child = vm.state.value.nodes.single { it.id == vm.state.value.editingId }
        val conditions = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("private.example")),
            )
        )
        command(RouteEditorIntent.Update(child.withConditions(conditions)))
        command(RouteEditorIntent.Update(vm.state.value.nodes.single { it.id == child.id }.copy(title = "Работа")))
        command(RouteEditorIntent.DoneEditor)
        command(RouteEditorIntent.DoneEditor)
        val edited = vm.state.value
        assertThat(edited.steps).isEqualTo(RouteSteps(1, 0))
        capture("routes-history-edit-150", R.string.back)
        tap("branch-list-open")
        rule.onNodeWithTag("branch-row:service").performScrollTo().performClick()
        rule.onNodeWithTag("branch-row:" + child.id).assertExists()
        tap("branch-map-open")
        tap("routes_undo")
        rule.onNodeWithTag("branch-map-node:service").assertExists()
        assertThat(vm.state.value.nodes).isEqualTo(original.nodes)
        assertThat(vm.state.value.saved).isTrue()
        rule.onNodeWithTag("routes_save").assertDoesNotExist()
        rule.onNodeWithTag("routes_undo").assertIsNotEnabled()
        capture("routes-history-undo-150", R.string.back)
        command(RouteEditorIntent.Edit("other"))
        command(RouteEditorIntent.Update(original.nodes.single { it.id == "other" }.copy(title = "Отмена")))
        command(RouteEditorIntent.History(RouteStep.REDO))
        assertThat(vm.state.value.editingId).isEqualTo("other")
        command(RouteEditorIntent.CancelEditor)
        tap("routes_redo")
        assertThat(vm.state.value.nodes).isEqualTo(edited.nodes)
        assertThat(vm.state.value.saved).isFalse()
        assertThat(runBlocking { repo.listRuleNodes("main") }.map { it.id }).containsExactlyElementsIn(original.nodes.map { it.id })
        val pin = CanvasPoint(128f, 90f)
        command(RouteEditorIntent.PinNode(CanvasIds.rule(child.id), pin))
        tap("routes_undo")
        assertThat(vm.state.value.layout).isEqualTo(edited.layout)
        command(RouteEditorIntent.Toggle("other"))
        assertThat(vm.state.value.steps.redo).isEqualTo(0)
        tap("routes_save")
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(vm.state.value.steps.available).isFalse()
        val saved = runBlocking { repo.listRuleNodes("main") }
        assertThat(saved.single { it.id == child.id }.parentId).isEqualTo("service")
        assertThat(saved.single { it.id == "other" }.enabled).isFalse()
    }

    @Test
    @Config(qualifiers = "w720dp-h320dp-land-mdpi")
    fun aShortBoardKeepsUndoAndRedoInTheMenuWithoutConsumingTheCanvas() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                CompositionLocalProvider(LocalWorkspaceSpace provides WorkspaceSpace(short = true)) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
        rule.onNodeWithTag("routes_undo").assertDoesNotExist()
        tap("branch-workspace-menu")
        tap("routes_undo")
        assertThat(vm.state.value.saved).isTrue()
        tap("branch-workspace-menu")
        tap("routes_redo")
        assertThat(vm.state.value.saved).isFalse()
        rule.onNodeWithTag("routes_save").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun aTransferredProcessRuleKeepsItsWindowsPathAndCountryChoicesAfterSavingOnThePhone() {
        val transferred = TransferRule(
            "service", "main", sortIndex = 0, action = "proxy", title = "Работа", pipeName = "Офис",
            processes = listOf("Mail.exe"), geoip = listOf("de")
        )
        withNamedRoutes(transferred = transferred) { vm, repo ->
            rule.setContent {
                val state by vm.state.collectAsState()
                LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
            }
            rule.runOnIdle { vm.onIntent(RouteEditorIntent.Edit("service")) }
            fun tag(key: String) = rule.onNodeWithTag(key)
            fun tap(key: String) = tag(key).performScrollTo().assertIsEnabled().performClick()
            rule.onNodeWithText("На Android ветка не выполняется", substring = true).performScrollTo().assertIsDisplayed()
            val editor = requireNotNull(ShadowDialog.getLatestDialog())
            tap("pattern_add")
            val path = "C:\\Tools\\My client, 2.exe"
            tag("pattern_input").performTextReplacement(path)
            tag("pattern_apply").assertIsNotEnabled()
            tap("pattern_path_true")
            tag("pattern_apply").assertIsEnabled()
            captureDialog("android-windows-process-path")
            tag("pattern_apply").performClick()
            tap("country_open")
            tag("country_query").performTextReplacement("нидерланды")
            tag("country_item_nl").assertIsDisplayed().performClick()
            tag("country_apply").performClick()
            tap("rule_add_condition")
            tag("rule_add_PRIVATE").performClick()
            tap("country_!private")
            tag("country_!private").assertIsSelected()
            captureDialog("android-windows-rule-private", editor)
            tag("route_done").performClick()
            rule.waitForIdle()
            assertThat(vm.state.value.fieldErrors).isEmpty()
            assertThat(vm.state.value.editingId).isNull()
            tag("routes_save").performClick()
            awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
            val restored = runBlocking { repo.listRuleNodes("main") }.single { it.id == "service" }.shownConditions()
            fun block(kind: ConditionKind) = restored.blocks.single { it.kind == kind }
            assertThat(block(ConditionKind.PROCESS).values).containsExactly("Mail.exe", path).inOrder()
            assertThat(block(ConditionKind.PROCESS).processFiles).isTrue()
            assertThat(block(ConditionKind.GEOIP).values).containsExactly("de", "nl")
            assertThat(block(ConditionKind.PRIVATE).values).containsExactly("!private")
        }
    }

    private fun withNamedRoutes(
        inFolder: Boolean = false,
        transferred: TransferRule? = null,
        empty: Boolean = false,
        test: (RouteEditorViewModel, ConfigRepository) -> Unit,
    ) {
        val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LerNetDatabase::class.java).build()
        val repo = ConfigRepository(
            database.profileDao(), database.outboundDao(), database.ruleNodeDao(),
            database.groupDao(), database.groupMemberDao(), database = database
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(UnavailableBoxEngine(), scope)
        val exit = TransferOutbound("socks", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":10028}""")
        try {
            val owner = "main"
            runBlocking {
                repo.restoreTransferExact(
                    TransferBundle(
                        scope = "all",
                        profiles = listOf(TransferProfile(owner, "Маршруты", "JSON_PASTE", listOf(exit), exit.id)),
                        groups = if (inFolder) listOf(TransferGroup("vault", "Архив", listOf(owner), false)) else emptyList(),
                        rules = if (empty) {
                            emptyList()
                        } else {
                            listOf(
                                transferred ?: TransferRule(
                                    "service", owner, sortIndex = 0, action = "proxy", title = "Работа",
                                    domains = listOf("private.example"), pipeName = "Офис"
                                ),
                                TransferRule(
                                    "other", owner, sortIndex = 1, action = "direct", title = "Выход",
                                    domains = listOf("other.example")
                                ),
                                TransferRule(
                                    "more", owner, sortIndex = 2, action = "block", title = "Выход",
                                    domains = listOf("more.example")
                                ),
                                TransferRule("else", owner, sortIndex = 3, action = "proxy")
                            )
                        }
                    )
                )
            }
            val model = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to owner)), repo, controller)
            awaitDatabase { !model.state.value.loading }
            if (!inFolder) assertThat(model.state.value.saved).isTrue()
            test(model, repo)
        } finally {
            scope.cancel()
            database.close()
        }
    }

    @Test fun anEmptyBoardIsImmediatelyUsableAndOnlyItsFirstExplicitSaveCreatesRules() = withNamedRoutes(empty = true) { vm, repo ->
        val initial = vm.state.value
        assertThat(initial.saved).isTrue()
        val fallback = initial.nodes.single()
        assertThat(fallback.action).isEqualTo("proxy")
        assertThat(runBlocking { repo.listRuleNodes(initial.ownerId) }).isEmpty()
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule(fallback.id), CanvasPoint(100f, 50f)))
        assertThat(vm.state.value.saved).isFalse()
        assertThat(runBlocking { repo.listRuleNodes(initial.ownerId) }).isEmpty()
        vm.onIntent(RouteEditorIntent.Save)
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(runBlocking { repo.openEditedRoutes(initial.ownerId) }.nodes).containsExactly(fallback)
    }

    @Test fun aligningOnlyClearsTheConfirmedPinsOfThisBoard() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("service"), CanvasPoint(100f, 50f)))
        val old = vm.state.value.layout.filterKeys { it.startsWith("pin:") }
        val owner = vm.state.value.ownerId
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.pipe("Офис"), CanvasPoint.mounted(91f, 19f, 8f, 0f)))
        val current = vm.state.value
        vm.onIntent(RouteEditorIntent.ClearPins(owner, old))
        vm.onIntent(RouteEditorIntent.ClearPins("other", current.layout.filterKeys { it.startsWith("pin:") }))
        assertThat(vm.state.value).isEqualTo(current)
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun tap(name: String) {
            rule.onNodeWithTag(name).assertIsDisplayed().performClick()
            rule.waitForIdle()
        }
        fun offer() {
            tap("branch-workspace-menu")
            rule.onNodeWithText("Масштаб и положение").performClick()
            tap("branch-map-arrange")
            rule.onNodeWithTag("board_align_count").assertTextContains("Закреплено вручную · 2")
        }
        offer()
        captureDialog("android-routes-align")
        tap("board_align_cancel")
        assertThat(vm.state.value.layout.filterKeys { it in old }).isEqualTo(old)
        offer()
        tap("board_align_confirm")
        assertThat(vm.state.value.layout.keys.filter { it.startsWith("pin:") }).isEmpty()
        assertThat(vm.state.value.nodes).isEqualTo(current.nodes)
        assertThat(vm.state.value.saved).isFalse()
    }

    @Test fun cancellingAnIncompleteChildRestoresTheEntireNamedTerminalAndItsPin() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("service"), CanvasPoint(100f, 50f)))
        val unchanged = vm.state.value
        vm.onIntent(RouteEditorIntent.AddChild("service"))
        val id = checkNotNull(vm.state.value.editingId)
        val interim = vm.state.value.nodes
        assertThat(interim.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(interim.single { it.parentId == "service" && it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo(id)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.CloseEditor)
        assertThat(vm.state.value.editingId).isNull()
        assertThat(vm.state.value.nodes).isEqualTo(unchanged.nodes)
        assertThat(vm.state.value.layout).isEqualTo(unchanged.layout)
        assertThat(vm.state.value.saved).isEqualTo(unchanged.saved)
    }

    @Test fun reparentingKeepsTheDestinationFallbackAndPickingTheSameParentKeepsOrder() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Reparent("service", null))
        assertThat(vm.state.value).isEqualTo(original)
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val nested = vm.state.value.nodes
        assertThat(nested.single { it.parentId == "other" && it.isElseRule() }.action).isEqualTo("direct")
        assertThat(nested.single { it.parentId == "other" && !it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.Reparent("other", "service"))
        assertThat(vm.state.value.nodes).isEqualTo(nested)
    }

    @Test fun anEmptyNamedChannelCannotSilentlyBecomeTheDefaultOnDone() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Edit("other"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("other", OutcomeChoice.NAMED))
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo("other")
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
    }

    @Test fun aDuplicateOfAForkKeepsEachChildAndElseWithIndependentIds() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val base = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Duplicate("other"))
        val copy = checkNotNull(vm.state.value.editingId)
        val branch = vm.state.value.nodes.filter { it.parentId == copy }
        assertThat(branch.map { it.id }).containsNoneIn(base.map { it.id })
        assertThat(branch.map { it.pipeName }).containsExactly("Офис", "")
        assertThat(branch.single { it.isElseRule() }.action).isEqualTo("direct")
    }

    @Test
    @Config(qualifiers = "w320dp-h650dp-mdpi")
    fun aChannelCanBeEditedOneSpaceAtATimeNestedAndCancelledOnANarrowPhone() = withNamedRoutes { vm, repo ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Edit("service"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, { error("A sheet leaked its Back event") })
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) = tag(name).performScrollTo().assertIsDisplayed().performClick()
        fun value() = vm.state.value.nodes.single { it.id == "service" }
        tag("route_channel_name").performScrollTo().performTextReplacement("")
        tag("route_done").performClick()
        tag("route_editor_error").assertTextContains("Назовите", substring = true)
        tag("route_channel_name").performScrollTo().performTextInput("Новый")
        tag("route_channel_name").performTextInput(" ")
        tag("route_channel_name").performTextInput("офис ")
        rule.runOnIdle { assertThat(value().pipeName).isEqualTo("Новый офис ") }
        captureDialog("android-channel-spaces-320")
        tap("route_channel_existing")
        tag("route_channel_option").assertTextContains("Офис").performClick()
        tag("route_channel_name").assertTextContains("Офис")
        tag("route_channel_name").performTextReplacement("Новый офис ")
        tap("route_child")
        tag("route_title").assertIsDisplayed()
        tag("route_done").performClick()
        tag("route_editor_error").assertIsDisplayed()
        captureDialog("android-rule-child-incomplete-320")
        tag("route_cancel").performClick()
        tag("route_undo_stay").performClick()
        tag("route_cancel").performClick()
        tag("route_undo_confirm").performClick()
        tag("route_title").assertTextContains("Работа")
        rule.runOnIdle {
            assertThat(vm.state.value.editingId).isEqualTo("service")
            assertThat(value().pipeName).isEqualTo("Новый офис ")
            assertThat(vm.state.value.nodes).hasSize(original.nodes.size)
        }
        tap("route_parent")
        tag("route_parent:service").assertDoesNotExist()
        tag("route_parent:other").assertIsDisplayed()
        tag("route_parent:more").assertIsDisplayed()
        captureDialog("android-rule-parent-duplicates-320")
        tag("route_parent_search").performTextReplacement("nonsense")
        rule.onNodeWithText("Нет подходящих правил").assertIsDisplayed()
        tag("route_parent_search").performTextReplacement("MORE.example")
        tag("route_parent:other").assertDoesNotExist()
        tag("route_parent:more").performClick()
        rule.runOnIdle { assertThat(value().parentId).isEqualTo("more") }
        tag("route_cancel").performClick()
        captureDialog("android-rule-rollback-320")
        tag("route_undo_confirm").performClick()
        tag("route_done").assertDoesNotExist()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes).isEqualTo(original.nodes)
            assertThat(vm.state.value.saved).isTrue()
            vm.onIntent(RouteEditorIntent.Edit("service"))
        }
        tag("route_channel_name").performScrollTo().performTextReplacement("  Сервер офиса  ")
        tag("route_done").performClick()
        rule.runOnIdle {
            assertThat(value().pipeName).isEqualTo("Сервер офиса")
            vm.onIntent(RouteEditorIntent.Save)
        }
        awaitDatabase { vm.state.value.saved && !vm.state.value.saving }
        assertThat(runBlocking { repo.listRuleNodes("main") }.single { it.id == "service" }.pipeName).isEqualTo("Сервер офиса")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun anOtherwiseCaptionAndAChangedTerminalStayLocalUntilTheChoiceIsConfirmed() = withNamedRoutes { vm, _ ->
        val original = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Edit("else"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, { error("Editor lost its draft") })
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) = tag(name).assertIsDisplayed().performTouchInput { click(center) }
        fun direct() = tag("route_outcome_direct").performScrollTo().assertIsDisplayed().performClick()
        tag("route_title").performScrollTo().performTextReplacement("Остальной трафик")
        captureDialog("android-route-otherwise-caption")
        tap("route_done")
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "else" }.title).isEqualTo("Остальной трафик")
            vm.onIntent(RouteEditorIntent.Edit("service"))
        }
        direct()
        tag("route_loss_stay").assertIsDisplayed()
        captureDialog("android-route-disconnect-channel")
        tap("route_loss_stay")
        rule.runOnIdle { assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEqualTo("Офис") }
        direct()
        tap("route_loss_accept")
        rule.runOnIdle {
            val source = vm.state.value.nodes.single { it.id == "service" }
            assertThat(source.pipeName).isEmpty()
            assertThat(source.action).isEqualTo("direct")
            vm.onIntent(RouteEditorIntent.CancelEditor)
            assertThat(vm.state.value.nodes.single { it.id == "service" }).isEqualTo(original.single { it.id == "service" })
        }
        tag("branch-list-open").performClick()
        tag("branch-workspace-menu").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.canvas_help)).performScrollTo().performClick()
        captureDialog("android-route-list-guide")
        rule.onNodeWithText(rule.activity.getString(R.string.expert_node_accept)).assertIsDisplayed().performClick()
        tag("branch-row:service").assertExists()
    }

    @Test fun missingOtherwiseCanBeRepairedWithoutRewritingTheOtherRulesOrSaving() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        val body = original.nodes.filterNot { it.isElseRule() }
        var state by mutableStateOf(
            original.copy(
                nodes = body,
                fieldErrors = listOf("root: ${RouteElse.MISSING}")
            )
        )
        rule.setContent {
            LerNetTheme {
                RouteEditorScreen(state, { intent ->
                    if (intent == RouteEditorIntent.RepairElse) state = state.repairElse { "fallback" }
                }, {})
            }
        }
        val repair = rule.onNodeWithText(rule.activity.getString(R.string.else_repair))
        repair.performScrollTo().assertIsDisplayed()
        capture("routes-repair-otherwise", R.string.back)
        repair.performClick()
        rule.waitForIdle()
        assertThat(state.fieldErrors).isEmpty()
        assertThat(state.saved).isFalse()
        assertThat(state.nodes.filterNot { it.isElseRule() }).isEqualTo(body)
        assertThat(state.nodes.single { it.isElseRule() }.id).isEqualTo("fallback")
        assertThat(state.nodes.single { it.isElseRule() }.sortIndex).isEqualTo(body.size)
        assertThat(vm.state.value).isEqualTo(original)
        repair.assertDoesNotExist()
        rule.runOnIdle { state = state.copy(fieldErrors = listOf(RouteElse.EXTRA)) }
        rule.onNodeWithText(rule.activity.getString(R.string.else_err_extra)).assertIsDisplayed()
        repair.assertDoesNotExist()
    }

    @Test fun anOldConfirmationCannotDeleteAnotherRuleOrApproveAnotherWire() = withNamedRoutes { vm, _ ->
        fun editAndDelete(id: String) {
            vm.onIntent(RouteEditorIntent.Edit(id))
            vm.onIntent(RouteEditorIntent.RequestDelete(id))
            assertThat(vm.state.value.confirmDeleteId).isEqualTo(id)
        }
        editAndDelete("service")
        val previousDelete = requireNotNull(vm.state.value.question).accept()
        val previousDismiss = requireNotNull(vm.state.value.question).dismiss()
        vm.onIntent(previousDismiss)
        vm.onIntent(RouteEditorIntent.CancelEditor)
        editAndDelete("other")
        val latestDelete = vm.state.value
        vm.onIntent(previousDelete)
        vm.onIntent(previousDismiss)
        assertThat(vm.state.value).isEqualTo(latestDelete)
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(RouteEditorIntent.CancelEditor)

        fun review(id: String) {
            vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule(id), CanvasIds.pipe("Офис"))))
            assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo(id)
        }
        review("more")
        val previousWire = requireNotNull(vm.state.value.question).accept()
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        review("other")
        val latestWire = vm.state.value
        vm.onIntent(previousWire)
        vm.onIntent(RouteEditorIntent.Edit("more"))
        assertThat(vm.state.value).isEqualTo(latestWire)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes.single { it.id == "other" }.pipeName).isEqualTo("Офис")
        assertThat(vm.state.value.nodes.single { it.id == "more" }.action).isEqualTo("block")
    }

    @Test fun reopeningTheSameWireDoesNotReuseItsPreviousAnswer() = withNamedRoutes { vm, _ ->
        val join = RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("other"), CanvasIds.pipe("Офис")))
        vm.onIntent(join)
        val old = requireNotNull(vm.state.value.question).accept()
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(join)
        val reopened = vm.state.value
        assertThat(reopened.pendingWire).isNotNull()
        vm.onIntent(old)
        assertThat(vm.state.value).isEqualTo(reopened)
    }

    @Test fun aRepairForAnAlreadyValidBoardIsInert() = withNamedRoutes { vm, _ ->
        val initial = vm.state.value
        assertThat(initial.saved).isTrue()
        vm.onIntent(RouteEditorIntent.RepairElse)
        assertThat(vm.state.value).isEqualTo(initial)
    }

    @Test fun aSecondTapBehindAQuestionCannotChangeItsTargetOrTheNextAnswer() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("service", OutcomeChoice.DIRECT))
        val asked = vm.state.value
        assertThat(asked.pendingOutcome).isNotNull()
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("more", OutcomeChoice.AUTO))
        assertThat(vm.state.value).isEqualTo(asked)
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        vm.onIntent(RouteEditorIntent.CancelEditor)
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestDelete("service"))
        val deleting = vm.state.value
        assertThat(deleting.confirmDeleteId).isEqualTo("service")
        vm.onIntent(RouteEditorIntent.RequestDelete("other"))
        vm.onIntent(RouteEditorIntent.Duplicate("more"))
        assertThat(vm.state.value).isEqualTo(deleting)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes.map { it.id }).containsExactly("other", "more", "else")
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-xhdpi")
    fun aChangedForkCanStayTogetherOffTheBoardWithItsFallbackAfterSaving() = withNamedRoutes { vm, repo ->
        vm.onIntent(RouteEditorIntent.Reparent("other", "service"))
        vm.onIntent(RouteEditorIntent.Reparent("more", "other"))
        val point = CanvasPoint(335f, 145f)
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.rule("more"), point))
        val before = vm.state.value
        val nested = descendants(before.nodes, "service")
        assertThat(nested).hasSize(4)
        vm.onIntent(RouteEditorIntent.Edit("service"))
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme {
                InstrumentAppearance(125, true) {
                    RouteEditorScreen(state, vm::onIntent, {})
                }
            }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        rule.onNodeWithText(rule.activity.getString(R.string.route_branch_terminal)).performScrollTo().performClick()
        tag("route_outcome_direct").performScrollTo().performClick()
        val keep = tag("route_keep_branch")
        keep.performScrollTo().assertIsOn()
        captureDialog("android-route-existing-fork-landscape")
        keep.performClick().assertIsOff()
        tag("route_loss_stay").assertIsDisplayed().performTouchInput { click(center) }
        rule.runOnIdle { assertThat(vm.state.value.nodes).isEqualTo(before.nodes) }
        tag("route_outcome_direct").performScrollTo().performClick()
        keep.assertIsOn()
        tag("route_loss_accept").assertIsDisplayed().performTouchInput { click(center) }
        tag("route_done").assertIsDisplayed().performClick()
        val spare = RouteFolders.orphans(vm.state.value.nodes).single()
        val tree = vm.state.value.nodes
        assertThat(spare.title).isEqualTo("Работа")
        assertThat(tree.single { it.id == "service" }.action).isEqualTo("direct")
        assertThat(descendants(tree, spare.id)).isEqualTo(nested)
        assertThat(tree.single { it.parentId == spare.id && it.isElseRule() }.pipeName).isEqualTo("Офис")
        assertThat(tree.single { it.parentId == "other" && it.isElseRule() }.action).isEqualTo("direct")
        assertThat(vm.state.value.layout[CanvasIds.pin(CanvasIds.rule("more"))]).isEqualTo(point)
        rule.runOnIdle { vm.onIntent(RouteEditorIntent.Save) }
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.fieldErrors).isEmpty()
        val persisted = runBlocking { repo.listRuleNodes("main") }
        assertThat(descendants(persisted, spare.id)).isEqualTo(nested)
        assertThat(RouteFolders.attached(persisted).map { it.id }).containsExactly("service", "else")
    }

    @Test fun changingAForkAndReturningFromTheChildAreOneUndoableEdit() = withNamedRoutes { vm, _ ->
        val original = vm.state.value
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.AddChild("service"))
        val child = vm.state.value.nodes.single { it.id == vm.state.value.editingId }
        val conditions = RuleConditions(
            blocks = listOf(
                ConditionBlock(ConditionKind.DOMAIN, listOf("private.example")),
            )
        )
        vm.onIntent(RouteEditorIntent.Update(child.withConditions(conditions)))
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isEqualTo("service")
        assertThat(vm.state.value.namingNodeId).isNull()
        vm.onIntent(RouteEditorIntent.DoneEditor)
        assertThat(vm.state.value.editingId).isNull()
        val branch = vm.state.value
        assertThat(branch.nodes.single { it.parentId == "service" && it.isElseRule() }.pipeName).isEqualTo("Офис")
        vm.onIntent(RouteEditorIntent.Edit("service"))
        vm.onIntent(RouteEditorIntent.RequestOutcome("service", OutcomeChoice.DIRECT))
        assertThat(vm.state.value.pendingOutcome).isNotNull()
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        assertThat(vm.state.value.nodes).hasSize(original.nodes.size)
        vm.onIntent(RouteEditorIntent.CancelEditor)
        assertThat(vm.state.value).isEqualTo(branch)
        vm.onIntent(RouteEditorIntent.Duplicate("service"))
        vm.onIntent(RouteEditorIntent.CancelEditor)
        assertThat(vm.state.value).isEqualTo(branch)
        vm.onIntent(RouteEditorIntent.RequestDelete("service"))
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        assertThat(vm.state.value).isEqualTo(branch)
    }

    @Test fun movingAnOrphanIntoItsOwnChildIsRejectedWithoutAnyLoop() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        vm.onIntent(RouteEditorIntent.Detach("other"))
        val detached = vm.state.value
        assertThat(detached.nodes.first { it.id == "other" }.parentId).isEqualTo(RouteFolders.ORPHAN)
        vm.onIntent(RouteEditorIntent.PlaceOrphan("other", "service"))
        assertThat(vm.state.value.nodes).isEqualTo(detached.nodes)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.PlaceOrphan("other", null))
        assertThat(vm.state.value.nodes.first { it.id == "other" }.parentId).isNull()
        assertThat(vm.state.value.nodes.first { it.id == "service" }.parentId).isEqualTo("other")
    }

    @Test
    fun aLockedMemberOpensOnlyItsActualFolderAndCannotChangeThePersonalRules() = withNamedRoutes(true) { vm, repo ->
        assertThat(vm.state.value.routesLocked).isTrue()
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        rule.onNodeWithText("Архив", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("routes_save").assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.routes_open_group)).performScrollTo().performClick()
        assertThat(runBlocking { withTimeout(1_000) { vm.events.first() } }).isEqualTo(RouteEditorEvent.OpenOwner("grp_vault"))
        assertThat(runBlocking { repo.routingOwnerForProfile("main") }.first).isEqualTo("grp_vault")
    }

    @Test fun brokenFallbackCanReturnWithoutLosingItsReplacementOrAnyChild() = withNamedRoutes { vm, _ ->
        vm.onIntent(RouteEditorIntent.Reparent("more", "else"))
        val before = vm.state.value.nodes
        val edge = SchemaEdge(SchemaEdgeKind.TREE, CanvasIds.ROOT, CanvasIds.rule("else"))
        vm.onIntent(RouteEditorIntent.RequestBreakEdge(edge))
        assertThat(vm.state.value.confirmEdge).isEqualTo(edge)
        vm.onIntent(requireNotNull(vm.state.value.question).accept())
        val detached = vm.state.value.nodes
        val replacement = detached.single { it.isElseRule() && it.parentId == null }
        assertThat(replacement.id).isNotEqualTo("else")
        assertThat(RouteFolders.attached(detached).none { it.id == "more" }).isTrue()
        vm.onIntent(RouteEditorIntent.PlaceOrphan("else", null, displaced = "missing"))
        assertThat(vm.state.value.nodes).isEqualTo(detached)
        vm.onIntent(RouteEditorIntent.PlaceOrphan("else", null, displaced = replacement.id))
        val after = vm.state.value.nodes
        assertThat(RouteFolders.attached(after)).containsExactlyElementsIn(before)
        assertThat(RouteFolders.orphans(after).single().id).isEqualTo(replacement.id)
        assertThat(after.single { it.id == "more" }.parentId).isEqualTo("else")
    }

    @Test fun aWireCannotSilentlyOverrideARejectionOrAttachAPipeToAFork() = withNamedRoutes { vm, _ ->
        fun join(id: String) = vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule(id), CanvasIds.pipe("Офис"))))
        val before = vm.state.value
        join("more")
        assertThat(vm.state.value.pendingWire?.before?.action).isEqualTo("block")
        vm.onIntent(requireNotNull(vm.state.value.question).dismiss())
        assertThat(vm.state.value).isEqualTo(before)
        join("other")
        val review = requireNotNull(vm.state.value.question)
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        assertThat(vm.state.value.nodes).isEqualTo(before.nodes)
        vm.onIntent(review.dismiss())
        vm.onIntent(RouteEditorIntent.Toggle("other"))
        val changed = vm.state.value
        vm.onIntent(review.accept())
        assertThat(vm.state.value).isEqualTo(changed)
        assertThat(vm.state.value.nodes.single { it.id == "other" }.action).isEqualTo("direct")
        vm.onIntent(RouteEditorIntent.Reparent("service", "other"))
        val nested = vm.state.value.nodes
        join("other")
        assertThat(vm.state.value.pendingWire).isNull()
        assertThat(vm.state.value.nodes).isEqualTo(nested)
        assertThat(vm.state.value.fieldErrors).isNotEmpty()
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("other"), CanvasIds.rule("more"))))
        assertThat(vm.state.value.nodes.first { it.id == "more" }.parentId).isEqualTo("other")
        val current = vm.state.value.nodes
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("more"), CanvasIds.rule("other"))))
        assertThat(vm.state.value.cycleRejected).isTrue()
        assertThat(vm.state.value.nodes).isEqualTo(current)
    }

    @Test
    @Config(qualifiers = "w1080dp-h808dp-land-mdpi")
    fun aChannelCardCanBeMovedAndWiredByTouchOrByKeyboardWithoutChangingOtherRules() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) {
            tag(name).assertIsDisplayed().performClick()
            rule.waitForIdle()
        }
        fun spot(name: String) = tag(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        fun tool() {
            tap("branch-workspace-menu")
            rule.onNodeWithText("Масштаб и положение").performClick()
            tap("pcb-wire-mode")
        }
        val channel = "branch-map-channel:Офис"
        val board = "expert-branch-map"
        tap("branch-map-fit")
        tap(channel)
        tag("channel_source:service").assertIsDisplayed()
        tap("channel_move")
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_move_right)).performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.pcb_position_close)).performClick()
        assertThat(vm.state.value.layout["pin:pipe:Офис"]?.shift).isEqualTo(BoardShift(8f, 0f))
        tap("branch-map-node:other")
        tool()
        tap("pcb-wire-source")
        tag("pcb-wire-target:rule:else").assertDoesNotExist()
        val target = "pcb-wire-target:pipe:Офис"
        tag(target).assertContentDescriptionContains("Офис", substring = true)
        capture("wire-pads", R.string.back)
        tap(target)
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
        tap("wire_stay")
        tap("wire_inputs")
        tag("wire_inputs_title").assertTextContains("Выход · other.example", substring = true)
        captureDialog("android-wire-keyboard")
        tap("channel_source:pipe:Офис")
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
        tap("wire_stay")
        val screen = tag(board).fetchSemanticsNode().boundsInRoot
        val from = spot("pcb-wire-source") - screen.topLeft
        val face = tag(channel).fetchSemanticsNode().boundsInRoot
        val end = Offset(face.left + 2f, face.center.y) - screen.topLeft
        tag(board).performTouchInput {
            val start = from + Offset(13f, -3f)
            down(start)
            moveTo((start + end) / 2f, 85)
        }
        capture("wire-dragging", R.string.back)
        tag("pcb-wire-moving").assertExists()
        assertThat(vm.state.value.pendingWire).isNull()
        tag(board).performTouchInput { cancel() }
        rule.waitForIdle()
        assertThat(vm.state.value.pendingWire).isNull()
        tag(target).assertDoesNotExist()
        tag("pcb-wire-moving").assertDoesNotExist()
        assertThat(vm.state.value.nodes.single { it.id == "other" }.pipeName).isNotEqualTo("Офис")
        tag(board).performTouchInput {
            val start = from + Offset(13f, -3f)
            down(start)
            moveTo((start + end) / 2f, 85)
        }
        tag(board).performTouchInput { moveTo(end, 120) }
        capture("wire-over-channel", R.string.back)
        tag("pcb-wire-preview:pipe:Офис").assertContentDescriptionContains("Офис", substring = true)
        assertThat(vm.state.value.pendingWire).isNull()
        tag(board).performTouchInput {
            up()
        }
        rule.waitForIdle()
        tag("pcb-wire-preview:pipe:Офис").assertDoesNotExist()
        assertThat(vm.state.value.pendingWire?.before?.id).isEqualTo("other")
        tap("wire_place")
        tap("pcb-end-wire")
        tag("pcb-wire-source").assertDoesNotExist()
        assertThat(channelSources(vm.state.value.nodes, "Офис").map { it.id }).containsExactly("service", "other")
        tap("routes_save")
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.saved).isTrue()
        val persisted = runBlocking { repo.openEditedRoutes("main") }
        assertThat(CanvasGraph.decode(persisted.layout)["pin:pipe:Офис"]?.shift).isEqualTo(BoardShift(8f, 0f))
        assertThat(persisted.nodes.first { it.id == "more" }.action).isEqualTo("block")
        assertThat(persisted.nodes.first { it.id == "other" }.pipeName).isEqualTo("Офис")
    }

    @Test
    @Config(qualifiers = "w1080dp-h808dp-land-mdpi")
    fun aTapOnSharedCopperAsksWhichWireAndRemovingAChannelCanBeUndoneSeparately() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) {
            tag(name).assertIsDisplayed().performClick()
            rule.waitForIdle()
        }
        fun bounds(name: String) = tag(name).fetchSemanticsNode().boundsInRoot
        val board = "expert-branch-map"
        val channel = "branch-map-channel:Офис"
        fun tapBoard(x: Float, y: Float) {
            val point = Offset(x, y) - bounds(board).topLeft
            tag(board).performTouchInput { click(point) }
            rule.waitForIdle()
        }
        val original = vm.state.value.nodes
        tap("branch-map-fit")
        tap("branch-map-node:service")
        tap("branch-workspace-menu")
        rule.onNodeWithText("Масштаб и положение").performClick()
        tap("pcb-wire-mode")
        tapBoard(bounds("branch-map-node:service").right + 10f, bounds("branch-map-root").bottom + 6f)
        tag("channel_source:branch:other").assertIsDisplayed()
        tag("channel_source:branch:more").assertIsDisplayed()
        tag("channel_source:branch:service").assertDoesNotExist()
        assertThat(vm.state.value.selectedEdge).isNull()
        captureDialog("android-wire-shared")
        tap("channel_source:branch:more")
        tag("wire_selected_path").assertTextContains("more.example", substring = true)
        val old = requireNotNull(vm.state.value.selectedEdge)
        tap("branch-map-node:other")
        tag("wire_selected_path").assertDoesNotExist()
        rule.runOnIdle { vm.onIntent(RouteEditorIntent.RequestBreakEdge(old, requireSelection = true)) }
        assertThat(vm.state.value.nodes).isEqualTo(original)
        val socket = bounds(channel)
        tapBoard(socket.center.x, socket.top - 4f)
        tag("wire_selected_path").assertTextContains("private.example", substring = true)
        tag("pcb-wire-source").assertDoesNotExist()
        capture("wire-selected", R.string.back)
        tag("pcb-edge-break").assertIsDisplayed().performTouchInput { click() }
        rule.waitForIdle()
        tag("edge_explanation").assertTextContains("private.example", substring = true).assertTextContains("Офис", substring = true)
        tap("edge_stay")
        tap("wire_unselect")
        assertThat(vm.state.value.nodes).isEqualTo(original)
        tap("wire_inputs")
        tap("wire_existing")
        tag("channel_source_query").performTextReplacement("Офис")
        tap("channel_source:pipe:service")
        tap("wire_selected_break")
        tap("edge_confirm")
        assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(vm.state.value.extraPipes).contains("Офис")
        tap("pcb-end-wire")
        tap(channel)
        tap("channel_unused_delete")
        tag(channel).assertDoesNotExist()
        fun undo() = rule.runOnIdle { vm.onIntent(RouteEditorIntent.History(RouteStep.UNDO)) }
        undo()
        tag(channel).assertExists()
        assertThat(vm.state.value.nodes.single { it.id == "service" }.pipeName).isEmpty()
        undo()
        assertThat(vm.state.value.nodes).isEqualTo(original)
        assertThat(runBlocking { repo.listRuleNodes("main") }.single { it.id == "service" }.pipeName).isEqualTo("Офис")
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun aShortPhoneShowsTheReplacementBeforeAnyFallbackIsDetached() = withNamedRoutes { vm, _ ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { InstrumentAppearance(125, true) { RouteEditorScreen(state, vm::onIntent, {}) } }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun tap(name: String) {
            tag(name).assertIsDisplayed().performClick()
            rule.waitForIdle()
        }
        tap("branch-workspace-menu")
        rule.onNodeWithText("Масштаб и положение").performScrollTo().performClick()
        tap("pcb-wire-mode")
        tap("wire_inputs")
        tap("wire_existing")
        tag("channel_source_query").performTextReplacement("Иначе")
        tap("channel_source:branch:else")
        tag("wire_selected_path").assertTextContains("Иначе", substring = true)
        tap("wire_selected_break")
        tag("edge_explanation").assertTextContains("Весь трафик", substring = true)
            .assertTextContains(rule.activity.getString(R.string.action_proxy), substring = true)
        captureDialog("android-wire-else-320")
        tap("edge_stay")
        assertThat(vm.state.value.saved).isTrue()
    }

    @Test fun anExistingTerminalCanAcceptARuleWithoutDroppingItsChannelAndPins() = withNamedRoutes { vm, _ ->
        val pin = CanvasPoint.mounted(91f, 19f, 8f, 0f)
        vm.onIntent(RouteEditorIntent.PinNode(CanvasIds.pipe("Офис"), pin))
        vm.onIntent(RouteEditorIntent.Join(CanvasLink(CanvasIds.rule("service"), CanvasIds.rule("other"))))
        val after = vm.state.value
        val stored = after.nodes.single { it.parentId == "service" && it.isElseRule() }
        assertThat(stored.pipeName).isEqualTo("Офис")
        assertThat(channelSources(after.nodes, "Офис").single()).isEqualTo(stored)
        assertThat(after.nodes.single { it.id == "service" }.pipeName).isEmpty()
        assertThat(after.nodes.single { it.id == "other" }.parentId).isEqualTo("service")
        assertThat(after.layout.getValue("pin:pipe:Офис")).isEqualTo(pin)
    }

    @Test fun aDragEndsOnTheNearestActualPlateAndAmbiguityCancelsIt() {
        val targets = mapOf(
            "left" to Rect(0f, 0f, 20f, 20f),
            "right" to Rect(26f, 0f, 46f, 20f),
        )
        fun drop(x: Float) = wireDropTarget(targets, Offset(x, 10f), 9f)
        assertThat(drop(19f)).isEqualTo("left")
        assertThat(drop(23f)).isNull()
        assertThat(drop(24f)).isEqualTo("right")
        assertThat(drop(27f)).isEqualTo("right")
        assertThat(drop(65f)).isNull()
    }

    @Test fun channelChangesRequireDeliberateConfirmationAndTheSourceOpensItsRule() = withNamedRoutes { vm, repo ->
        rule.setContent {
            val state by vm.state.collectAsState()
            LerNetTheme { RouteEditorScreen(state, vm::onIntent, {}) }
        }
        fun tag(name: String) = rule.onNodeWithTag(name)
        fun intent(action: RouteEditorIntent) = rule.runOnIdle { vm.onIntent(action) }
        val link = CanvasLink(CanvasIds.rule("other"), CanvasIds.pipe("Офис"))
        val edge = SchemaEdge(SchemaEdgeKind.PIPE, link.fromId, link.toId)
        tag("branch-workspace-menu").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.canvas_help)).performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.done)).performScrollTo().performClick()
        tag("branch-list-open").performClick()
        intent(RouteEditorIntent.Join(link))
        tag("wire_stay").performClick()
        assertThat(vm.state.value.saved).isTrue()
        intent(RouteEditorIntent.Join(link))
        tag("wire_confirmation").assertTextContains("Выход · other.example", substring = true)
        captureDialog("android-channel-join-confirm")
        tag("wire_place").performClick()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "other" }.action).isEqualTo("proxy")
            assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).contains(link)
        }
        tag("branch-options:service").performScrollTo().performClick()
        tag("branch-channel").performScrollTo().performClick()
        tag("channel_source:other").assertIsDisplayed()
        captureDialog("android-channel-two-sources")
        tag("channel_source:other").performClick()
        tag("route_title").assertTextContains("Выход")
        tag("route_done").performClick()
        intent(RouteEditorIntent.RequestBreakEdge(edge))
        tag("edge_stay").performClick()
        assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).contains(link)
        intent(RouteEditorIntent.RequestBreakEdge(edge))
        captureDialog("android-channel-unlink")
        tag("edge_confirm").performClick()
        assertThat(CanvasGraph.namedPipeLinks(vm.state.value.nodes)).doesNotContain(link)
        tag("branch-options:service").performScrollTo().performClick()
        tag("route_detach").performScrollTo().performClick()
        tag("branch-row:service").assertDoesNotExist()
        tag("detached_open").performClick()
        tag("detached:service").assertIsDisplayed()
        captureDialog("android-detached-list")
        tag("detached:service").performClick()
        tag("detached_place").assertIsDisplayed()
        val placement = rule.runOnUiThread { requireNotNull(ShadowDialog.getLatestDialog()) }
        tag("route_parent").performScrollTo().performClick()
        tag("route_parent:more").performClick()
        rule.onNodeWithTag("route_parent_detail", useUnmergedTree = true).assertTextContains("more.example", substring = true)
        captureDialog("android-detached-review", placement)
        tag("detached_place").performClick()
        rule.runOnIdle {
            assertThat(vm.state.value.nodes.single { it.id == "service" }.parentId).isEqualTo("more")
            assertThat(vm.state.value.nodes.single { it.parentId == "more" && it.isElseRule() }.action).isEqualTo("block")
        }
        tag("detached_open").assertDoesNotExist()
        intent(RouteEditorIntent.RequestBreakEdge(SchemaEdge(SchemaEdgeKind.TREE, CanvasIds.ROOT, CanvasIds.rule("else"))))
        tag("edge_confirm").performClick()
        tag("detached_open").performClick()
        tag("detached:else").performClick()
        tag("detached_detail").assertTextContains("Прежнее", substring = true)
        captureDialog("android-detached-replace-else")
        tag("detached_place").performClick()
        val spare = RouteFolders.orphans(vm.state.value.nodes).single()
        assertThat(spare.id).isNotEqualTo("else")
        tag("detached_open").performClick()
        tag("detached:" + spare.id).performClick()
        tag("detached_delete").performScrollTo().performClick()
        tag("route_delete_confirm").performClick()
        tag("detached_open").assertDoesNotExist()
        tag("routes_save").performClick()
        awaitDatabase { !vm.state.value.saving }
        assertThat(vm.state.value.fieldErrors).isEmpty()
        assertThat(vm.state.value.saved).isTrue()
        val persisted = runBlocking { repo.listRuleNodes("main") }
        assertThat(persisted.single { it.id == "service" }.parentId).isEqualTo("more")
        assertThat(persisted.single { it.id == "other" }.pipeName).isEmpty()
        assertThat(persisted.single { it.id == "other" }.action).isEqualTo("proxy")
    }

    private fun captureDialog(name: String, window: Dialog? = null) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val dialog = window ?: requireNotNull(ShadowDialog.getLatestDialog())
            check(dialog.isShowing)
            val view = requireNotNull(dialog.window).decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame("$name.png", view)
                val file = File("build/reports/ui/$name.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun awaitDatabase(ready: () -> Boolean) {
        rule.waitUntil(15_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            ready()
        }
    }

    private fun capture(name: String, navigationDescription: Int) {
        rule.waitForIdle()
        val navigation = rule.onNodeWithContentDescription(rule.activity.getString(navigationDescription))
            .assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                recordFrame("android-$name.png", view)
                val file = File("build/reports/ui/android-$name.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val xRange = navigation.left.toInt() until navigation.right.toInt()
                val yRange = navigation.top.toInt() until navigation.bottom.toInt()
                val background = bitmap.getPixel(xRange.first, yRange.first)
                assertThat(yRange.any { y -> xRange.any { x -> bitmap.getPixel(x, y) != background } }).isTrue()
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun modeTabsNavigateOnlyAfterAnExplicitTap() {
        var vpnVisits = 0
        var expertVisits = 0
        rule.setContent {
            var expert by remember { mutableStateOf(false) }
            LerNetTheme {
                AppModeTabs(
                    expert,
                    onVpn = {
                        vpnVisits++
                        expert = false
                    },
                    onExpert = {
                        expertVisits++
                        expert = true
                    },
                )
            }
        }
        rule.runOnIdle {
            assertThat(vpnVisits).isEqualTo(0)
            assertThat(expertVisits).isEqualTo(0)
        }
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_vpn)).assertIsSelected()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_expert)).assertIsDisplayed().performClick().assertIsSelected()
        rule.onNodeWithText(rule.activity.getString(R.string.expert_tab_expert)).assertIsSelected()
        rule.runOnIdle {
            assertThat(vpnVisits).isEqualTo(0)
            assertThat(expertVisits).isEqualTo(1)
        }
    }
}
