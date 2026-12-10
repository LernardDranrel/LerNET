package app.lernet.di

import android.content.Context
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.engine.net.AsnCaches
import app.lernet.engine.net.AsnFact
import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.RipeStatHopDetails
import app.lernet.engine.net.ShellPingTracer
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.AndroidTunnelProbe
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.VpnRuntime
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): LerNetDatabase = LerNetDatabase.create(context)

    @Provides
    @Singleton
    fun repository(db: LerNetDatabase): ConfigRepository =
        ConfigRepository(
            profileDao = db.profileDao(),
            outboundDao = db.outboundDao(),
            ruleNodeDao = db.ruleNodeDao(),
            groupDao = db.groupDao(),
            groupMemberDao = db.groupMemberDao(),
            database = db,
        )

    @Provides
    @Singleton
    fun fetcher(): RemoteTextFetcher = OkHttpTextFetcher()

    @Provides
    @Singleton
    fun importer(fetcher: RemoteTextFetcher): ImportCoordinator = ImportCoordinator(fetcher)

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context): SettingsStore = SettingsStore(context)

    @Provides
    @Singleton
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Provides
    @Singleton
    fun outboundDialer(): OutboundDialer = AndroidProtectedDialer()

    @Provides
    @Singleton
    fun connectionController(
        engine: BoxEngine,
        scope: CoroutineScope,
        dialer: OutboundDialer,
        @ApplicationContext context: Context,
        sessionStore: app.lernet.vpn.SimpleSessionStore,
        repository: ConfigRepository,
        settingsStore: SettingsStore,
    ): ConnectionController {
        val enabledFolders = AtomicReference(setOf<String>())
        val unnamedNetworks = UUID.randomUUID().toString()
        scope.launch {
            combine(repository.groups, settingsStore.settings) { groups, settings ->
                groups.filter { it.id == settings.selectedFolderId && it.connection.boost.enabled }.map { it.id }.toSet()
            }.collect(enabledFolders::set)
        }
        return ConnectionController(
        engine,
        scope,
        outboundDialer = dialer,
        // Runs only while connected, when LerNET's own requests go through the internal listener.
        tunnelHealthProbe = {
            AndroidTunnelProbe.measure((app.lernet.config.net.AppTraffic.route as? app.lernet.config.net.AppTraffic.Route.Through)?.access)
        },
        ruleSetDirectory = GeoRuleSetStore.install(context),
        underlayAvailable = { app.lernet.vpn.DefaultNetworkMonitor.underlyingNetwork() != null },
        persistSessionIntent = { config -> kotlinx.coroutines.withContext(Dispatchers.IO) {
            sessionStore.write(config)
        } },
        backupProbe = app.lernet.engine.net.TunnelFirstBackupProbe(dialer),
        penalties = persistedPenalties(context),
        boostRuntime = BoostRuntime(scope, BoostJournal(context.noBackupFilesDir.resolve("boost-measurements.jsonl").toPath())),
        boostForProfile = { profileId ->
            val selected = settingsStore.settings.first().selectedFolderId
            val folder = repository.groups.first().firstOrNull {
                it.id == selected && profileId in it.profileIds && it.connection.boost.enabled
            }
            folder?.let {
                val byId = repository.profiles.first().associateBy { profile -> profile.id }
                val members = it.profileIds.mapNotNull { id -> byId[id]?.selectedOutbound()?.let { outbound -> BoostMember(id, outbound) } }
                BoostRequest(it.id, it.connection.boost, it.connection.countries, profileId, members,
                    context.noBackupFilesDir.resolve("boost-routes").absolutePath)
            }
        },
        boostEnabled = { id -> id in enabledFolders.get() },
        siteNetworkRevision = { DefaultNetworkMonitor.changes.value.takeIf { DefaultNetworkMonitor.underlyingNetwork() != null } },
        siteUnderlay = { DefaultNetworkMonitor.inventory.value.current.takeIf { it.transport.isNotBlank() } },
        sitePackageName = context.packageName,
        boostNetwork = {
            DefaultNetworkMonitor.underlyingNetwork()?.let { network ->
                val facts = DefaultNetworkMonitor.inventory.value.current
                val known = when (facts.transport) {
                    "wifi" -> facts.ssid
                    "cellular" -> facts.subscription
                    "ethernet" -> facts.profile
                    else -> ""
                }
                val label = when (facts.transport) {
                    "wifi" -> listOf("Wi-Fi", facts.ssid).filter(String::isNotBlank).joinToString(" · ")
                    "cellular" -> listOf("Мобильная сеть", facts.subscriptionName).filter(String::isNotBlank).joinToString(" · ")
                    "ethernet" -> facts.profileName.ifBlank { facts.adapterName.ifBlank { "Ethernet" } }
                    else -> "Сеть Android"
                }
                val identity = if (known.isNotBlank()) "${facts.transport}:$known" else "$unnamedNetworks:${network.networkHandle}"
                val recorded = BoostNetwork.identify(identity, label)
                if (known.isNotBlank()) recorded else recorded.copy(label = "$label · ${recorded.id.take(6).uppercase(java.util.Locale.ROOT)}")
            }
        },
    ).also { controller ->
        scope.launch {
            app.lernet.vpn.DefaultNetworkMonitor.changes.collect {
                if (app.lernet.vpn.DefaultNetworkMonitor.underlyingNetwork() != null) controller.onUnderlayRestored()
            }
        }
        AsnCaches.protect = VpnRuntime::protectDatagram
        val localGeoIp = LocalGeoIp { context.assets.open("hop-geoip.idx") }
        val hopDetails = RipeStatHopDetails()
        controller.pathTracer = ShellPingTracer(annotate = { ip ->
            localGeoIp.country(ip)?.let { AsnFact(it, null, null) } ?: AsnCaches.shared.lookup(ip)
        }, details = hopDetails::lookup)
    }
    }

    /** Resting configs survive an app restart, so a folder cannot swing A → B → A after a relaunch. */
    private fun persistedPenalties(context: Context): app.lernet.engine.policy.ConfigPenalties {
        val prefs = context.getSharedPreferences(RESILIENCE_PREFS, Context.MODE_PRIVATE)
        return app.lernet.engine.policy.ConfigPenalties().also { penalties ->
            penalties.decode(prefs.getString(PENALTIES_KEY, null), System.currentTimeMillis())
            penalties.onChange = { encoded -> prefs.edit().putString(PENALTIES_KEY, encoded).apply() }
        }
    }

    private const val RESILIENCE_PREFS = "lernet_resilience"
    private const val PENALTIES_KEY = "config_penalties"
}
