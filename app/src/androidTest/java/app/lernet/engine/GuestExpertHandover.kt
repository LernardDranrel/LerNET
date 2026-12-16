package app.lernet.engine

import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.Network
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.lernet.LerNetApp
import app.lernet.LibraryMonitor
import app.lernet.R
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.net.AppTraffic
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.di.AndroidConnectionSource
import app.lernet.di.AppModule
import app.lernet.engine.compile.EnginePlatform
import app.lernet.engine.expert.ExpertAndroidEngine
import app.lernet.engine.expert.ExpertNativeBridge
import app.lernet.engine.expert.ExpertNativeSession
import app.lernet.engine.expert.ExpertSessionProvider
import app.lernet.engine.policy.ExpertBackendEvent
import app.lernet.engine.policy.ExpertTunnelAck
import app.lernet.engine.policy.PolicyAssemblyOptions
import app.lernet.engine.policy.PolicyConfigAssembler
import app.lernet.routing.policy.PolicyProgram
import app.lernet.settings.SettingsStore
import app.lernet.vpn.AndroidEngineProcessHost
import app.lernet.vpn.LibboxPlatformRegistry
import app.lernet.vpn.SimpleSessionStore
import app.lernet.vpn.VpnRuntime
import app.lernet.vpn.expert.AndroidExpertEnvironment
import app.lernet.vpn.expert.ExpertVpnSession
import io.nekohasekai.libbox.PlatformInterface
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Real controller, engine, service and native sessions. Only the test application's UID enters either TUN. */
internal class GuestExpertHandover(
    private val manager: ConnectivityManager,
    private val initial: PolicyWorkspace,
    private val replacement: PolicyWorkspace,
    private val healthUrl: String,
    private val simpleTrust: (String) -> String,
    private val open: (String) -> ExpertNativeSession,
    private val exchange: (Network, Char, Int) -> Unit,
) : ExpertSessionProvider {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LerNetApp
    private val root = Files.createTempDirectory(app.cacheDir.toPath(), "expert-switch-").toFile()
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = root
        override fun getNoBackupFilesDir() = root
        override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(root.name, mode)
    }
    private val scope = AppModule.appScope()
    private val database = Room.inMemoryDatabaseBuilder(app, LerNetDatabase::class.java).build()
    private val repository = AppModule.repository(database)
    private val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { root.resolve("state.preferences_pb") })
    private val native = LibboxBoxEngine(app, AndroidEngineProcessHost(app))
    private val launches = AtomicInteger()
    private val reservations = AtomicInteger()
    private val primary = initial.legacy.profiles.first().id
    private val engine = object : BoxEngine by native {
        override suspend fun start(compiledJson: String, mode: RunMode, intent: Long) {
            check(mode == RunMode.FULL_VPN)
            launches.incrementAndGet()
            native.start(simpleTrust(isolateTun(compiledJson)), mode, intent)
        }
    }
    private val simple = AppModule.connectionController(
        engine, scope, AppModule.outboundDialer(), context, SimpleSessionStore(context),
        AndroidConnectionSource(context, repository, settings, LibraryMonitor(repository, settings, scope), scope),
    )
    private val expert = ExpertAndroidEngine(
        context, native, simple, AndroidExpertEnvironment(app), settings, scope, this
    )

    override val capabilities get() = ExpertNativeBridge().capabilities

    override fun create(ingressJson: String, platform: PlatformInterface): ExpertNativeSession {
        check(platform === LibboxPlatformRegistry.peek() && ExpertVpnSession.isOwned)
        check(AppTraffic.route == AppTraffic.Route.Closed)
        if (reservations.incrementAndGet() == 1) error("Guest refuses the first Expert session after service reservation")
        return open(ingressJson)
    }

    suspend fun exercise() {
        try {
            check(!ExpertVpnSession.isOwned && vpnNetwork(manager) == null)
            connectSimple()
            val original = verifySimple(1)
            val first = compile(initial)
            val rejected = runCatching { start(first) }.exceptionOrNull()
            assertTrue(rejected is IllegalStateException)
            assertEquals(1, reservations.get())
            assertEquals(context.getString(R.string.expert_platform_start_failed_restored), rejected?.message)
            assertFalse(ExpertVpnSession.isOwned)
            assertFalse(original.current)
            val restored = verifySimple(2)
            val running = start(first)
            assertFalse(restored.current)
            assertEquals(2, reservations.get())
            verifyPolicyChange(running)
        } finally {
            try {
                expert.stop(null)
                simple.disconnect()
                withTimeout(15_000L) {
                    while (vpnNetwork(manager) != null || VpnRuntime.current() != null) delay(100)
                }
                check(!ExpertVpnSession.isOwned && AppTraffic.route == AppTraffic.Route.Direct)
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
                native.stop()
                database.close()
                app.deleteSharedPreferences(root.name)
                root.deleteRecursively()
            }
        }
    }

    private suspend fun connectSimple() {
        repository.archives.restoreExact(initial.legacy)
        settings.setActiveProfile(primary, null)
        settings.setMode(RunMode.FULL_VPN)
        check(settings.setHealthUrl(healthUrl))
        val profile = repository.readLibrary().profiles.single { it.id == primary }
        val fallback = RuleNodeRecord(
            id = "all", profileId = primary, parentId = null, enabled = true, sortIndex = 0, action = "proxy",
            apps = emptyList(), domains = emptyList(), domainSuffixes = emptyList(), ipCidrs = emptyList(), geoip = emptyList(),
        )
        simple.connect(
            profile,
            listOf(fallback),
            RunMode.FULL_VPN,
            settings = ConnectionSettings(healthUrl = healthUrl),
        )
    }

    private suspend fun verifySimple(expected: Int): AppTraffic.Binding {
        withTimeout(30_000L) {
            simple.snapshot.first {
                check(it.state != ConnectionState.FAILED) { "Simple #$expected failed with ${it.cause?.javaClass?.simpleName}" }
                it.state == ConnectionState.CONNECTED && it.activeProfileId == primary
            }
        }
        val network = awaitGuestSocketRoute(manager)
        val route = AppTraffic.bind()
        check(route.route is AppTraffic.Route.Through)
        exchange(network, 'a', expected)
        assertEquals(expected, launches.get())
        return route
    }

    private fun compile(workspace: PolicyWorkspace): PolicyProgram {
        val plan = PolicyConfigAssembler.assemble(
            workspace,
            EnginePlatform.ANDROID,
            PolicyAssemblyOptions(probeUrl = healthUrl),
        )
        check(plan.isValid)
        expert.updateWorkspace(workspace)
        return plan.program
    }

    private suspend fun start(program: PolicyProgram): ExpertTunnelAck {
        expert.authorizeStart(automatic = false, source = expert.simpleOrigin(), arm = { true }, current = { true })
        return expert.start(program)
    }

    private suspend fun activePath(ack: ExpertTunnelAck): AppTraffic.Binding {
        withTimeout(12_000) {
            expert.events.first {
                it is ExpertBackendEvent.NetworkStatus &&
                    it.identity == ack.identity &&
                    it.revision == ack.revision &&
                    it.reason == null
            }
        }
        return AppTraffic.bind().also { check(it.route is AppTraffic.Route.Policy) }
    }

    private suspend fun verifyPolicyChange(started: ExpertTunnelAck) {
        val network = awaitGuestSocketRoute(manager)
        val lease = requireNotNull(ExpertVpnSession.identity)
        val route = activePath(started)
        exchange(network, 'a', 3)
        val program = compile(replacement)
        val current = expert.apply(program, started.identity)
        assertFalse(route.current)
        assertEquals(started.identity, current.identity)
        assertEquals(program.revision, current.revision)
        activePath(current)
        assertEquals(lease, ExpertVpnSession.identity)
        assertEquals(network, vpnNetwork(manager))
        exchange(network, 'b', 4)
        checkGuestTunnel(manager, network)
        assertEquals(2, launches.get())
    }
}
