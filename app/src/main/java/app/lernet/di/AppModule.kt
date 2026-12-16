package app.lernet.di

import android.content.Context
import androidx.core.content.edit
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionPlatform
import app.lernet.engine.ConnectionProbes
import app.lernet.engine.compile.GeoRuleSetStore
import app.lernet.engine.net.AsnFact
import app.lernet.engine.net.LocalGeoIp
import app.lernet.engine.net.OutboundDialer
import app.lernet.engine.net.ShellPingTracer
import app.lernet.engine.net.TunnelFirstBackupProbe
import app.lernet.engine.policy.ConfigPenalties
import app.lernet.settings.SettingsStore
import app.lernet.ui.home.AndroidTunnelProbe
import app.lernet.vpn.AndroidProtectedDialer
import app.lernet.vpn.DefaultNetworkMonitor
import app.lernet.vpn.SimpleSessionStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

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
        sessionStore: SimpleSessionStore,
        source: AndroidConnectionSource,
    ): ConnectionController = ConnectionController(
        engine,
        scope,
        platform = ConnectionPlatform(
            ruleSetDirectory = GeoRuleSetStore.directory(context),
            underlayAvailable = { DefaultNetworkMonitor.underlyingNetwork() != null },
            persistSessionIntent = sessionStore.persistence,
            siteNetworkRevision = {
                DefaultNetworkMonitor.changes.value.takeIf { DefaultNetworkMonitor.underlyingNetwork() != null }
            },
            siteUnderlay = { DefaultNetworkMonitor.inventory.value.current.takeIf { it.transport.isNotBlank() } },
            sitePackageName = context.packageName,
        ),
        probes = ConnectionProbes(
            outboundDialer = dialer,
            tunnelHealthProbe = AndroidTunnelProbe::measure,
            backupProbe = TunnelFirstBackupProbe(dialer),
        ),
        penalties = persistedPenalties(context),
        boost = source.boost(),
    ).also { controller ->
        source.observe(controller)
        // The ICMP walk uses only the bundled country index. Registry details require a separate action.
        val localGeoIp = LocalGeoIp { context.assets.open("hop-geoip.idx") }
        controller.hops.tracer = ShellPingTracer(annotate = { ip ->
            localGeoIp.country(ip)?.let { AsnFact(it, null, null) }
        })
    }

    /** Resting configs survive an app restart, so a folder cannot swing A → B → A after a relaunch. */
    private fun persistedPenalties(context: Context): ConfigPenalties {
        val prefs = context.getSharedPreferences(RESILIENCE_PREFS, Context.MODE_PRIVATE)
        return ConfigPenalties().also { penalties ->
            penalties.decode(prefs.getString(PENALTIES_KEY, null), System.currentTimeMillis())
            penalties.onChange = { encoded -> prefs.edit { putString(PENALTIES_KEY, encoded) } }
        }
    }

    private const val RESILIENCE_PREFS = "lernet_resilience"
    private const val PENALTIES_KEY = "config_penalties"
}
