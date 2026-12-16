package app.lernet.ui.routes

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import app.lernet.R
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferGroup
import app.lernet.config.transfer.TransferOutbound
import app.lernet.config.transfer.TransferProfile
import app.lernet.config.transfer.TransferRule
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionPlatform
import app.lernet.engine.ConnectionSettings
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineEvent
import app.lernet.engine.EngineSignal
import app.lernet.engine.RunMode
import app.lernet.engine.SimpleSessionConfig
import app.lernet.engine.UnavailableBoxEngine
import app.lernet.engine.compile.EngineDefaults
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RouteConnectedEditTest : RouteWorkspaceFixture() {
    @Test
    fun folderEditorAppliesOnlyRealRouteChangesToTheConfirmedRunningSession() =
        withRouteDatabase { _, repo, scope ->
            with(ActiveFolder(repo, scope)) {
                retryAfterConnect()
                checkConflictAndTitleChange()
                confirmRestart()
                disconnectDuringConfirmation()
                connect()
                awaitDatabase { starts.get() == 3 && controller.snapshot.value.state == ConnectionState.CONNECTED }
                loseNetworkDuringConfirmation()
            }
        }

    private inner class ActiveFolder(private val repo: ConfigRepository, scope: CoroutineScope) {
        val starts = AtomicInteger()
        private val engine = object : BoxEngine by UnavailableBoxEngine() {
            override val isNativeAvailable = true
            override val events = MutableSharedFlow<EngineSignal>(replay = 1)
            override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
                starts.incrementAndGet()
                events.emit(EngineSignal(intent, EngineEvent.Started))
            }
            override suspend fun stop() = Unit
        }
        private val persisted = CopyOnWriteArrayList<SimpleSessionConfig>()
        private val connected = AtomicBoolean(true)
        val controller = ConnectionController(
            engine,
            scope,
            platform = ConnectionPlatform(
                underlayAvailable = connected::get,
                persistSessionIntent = { record, publication -> publication.publish { if (record != null) persisted.add(record) } },
            ),
        )
        private val owner = "grp_work"
        private val gateway =
            TransferOutbound("office-exit", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
        private val office = TransferProfile("office", "Офис", "JSON_PASTE", listOf(gateway), gateway.id)
        private val rules = listOf(
            TransferRule("service", owner, sortIndex = 0, action = "block", title = "Сервис", domains = listOf("private.example")),
            TransferRule("else", owner, sortIndex = 1, action = "proxy"),
            TransferRule("old", office.id, sortIndex = 0, action = "proxy"),
        )
        private fun open(id: String = owner): RouteEditorViewModel {
            val model = RouteEditorViewModel(SavedStateHandle(mapOf("profileId" to id)), repo, controller)
            awaitDatabase { !model.state.value.loading }
            return model
        }
        private fun RouteEditorViewModel.save() {
            onIntent(RouteEditorIntent.Save)
            awaitDatabase { !state.value.saving }
        }
        private val defaults = EngineDefaults(tunMtu = 1410, bypassApps = listOf("org.mail"), directDnsServer = "9.9.9.9")
        private val health = "https://check.example/status"

        private val editor = open()

        fun retryAfterConnect() {
            rule.setContent {
                val state by editor.state.collectAsState()
                LerNetTheme { RouteEditorScreen(state, editor::onIntent, {}) }
            }
            rule.onNodeWithText("Не удалось открыть схему", substring = true).assertIsDisplayed()
            runBlocking {
                repo.archives.restoreExact(
                    TransferBundle(
                        scope = "all", profiles = listOf(office),
                        groups = listOf(TransferGroup("work", "Работа", listOf(office.id), false)), rules = rules
                    )
                )
            }
            connect()
            rule.onNodeWithText(rule.activity.getString(R.string.retry)).performClick()
            awaitDatabase { !editor.state.value.loading }
            assertThat(editor.state.value.routesLocked).isFalse()
            assertThat(open(office.id).state.value.routingOwnerGroupId).isEqualTo("work")
        }

        fun connect() {
            runBlocking {
                controller.connect(
                    checkNotNull(repo.getProfile(office.id)),
                    repo.routes.nodes(owner),
                    RunMode.FULL_VPN,
                    settings = ConnectionSettings(logLevel = "info", defaults = defaults, healthUrl = health),
                )
            }
            awaitDatabase { controller.snapshot.value.state == ConnectionState.CONNECTED }
        }

        fun checkConflictAndTitleChange() {
            // A global primary key collision must roll back both the edited tree and its layout.
            val initial = runBlocking { repo.routes.open(owner) }
            val collision = runCatching {
                runBlocking {
                    repo.routes.save(initial, initial.nodes.map { if (it.id == "service") it.copy(id = "old") else it }, "{}")
                }
            }
            assertThat(collision.isFailure).isTrue()
            assertThat(runBlocking { repo.routes.open(owner) }).isEqualTo(initial)
            assertThat(runBlocking { repo.routes.nodes(office.id) }.single().id).isEqualTo("old")

            val stale = open()
            editor.onIntent(RouteEditorIntent.Update(initial.nodes.first().copy(title = "Новое название")))
            editor.save()
            assertThat(editor.state.value.saved).isTrue()
            assertThat(editor.state.value.applyPrompt).isFalse()
            assertThat(starts.get()).isEqualTo(1)
            stale.onIntent(RouteEditorIntent.Toggle("service"))
            stale.save()
            assertThat(stale.state.value.saved).isFalse()
            assertThat(stale.state.value.fieldErrors.single()).contains("Черновик")
            assertThat(stale.state.value.nodes.first().enabled).isFalse()
            assertThat(runBlocking { repo.routes.nodes(owner) }.first().title).isEqualTo("Новое название")
        }

        fun confirmRestart() {
            editor.onIntent(RouteEditorIntent.Toggle("service"))
            editor.save()
            assertThat(editor.state.value.applyPrompt).isTrue()
            rule.onNodeWithText(rule.activity.getString(R.string.apply_routes_body)).assertIsDisplayed()
            rule.onNodeWithText("Полный VPN · Офис").assertIsDisplayed()
            rule.onAllNodesWithText("Работа", substring = true).onLast().assertIsDisplayed()
            captureDialog("android-routes-apply-member")
            rule.onNodeWithText(rule.activity.getString(R.string.apply_routes_now)).performClick()
            awaitDatabase {
                !editor.state.value.saving && starts.get() == 2 && controller.snapshot.value.state == ConnectionState.CONNECTED
            }
            assertThat(persisted.last().defaults).isEqualTo(defaults)
            assertThat(persisted.last().healthUrl).isEqualTo(health)
            assertThat(persisted.last().compiledJson).doesNotContain("private.example")
        }

        fun disconnectDuringConfirmation() {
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
        }

        fun loseNetworkDuringConfirmation() {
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
        }
    }
}
