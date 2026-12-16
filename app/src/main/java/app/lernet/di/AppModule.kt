package app.lernet.di

import android.content.Context
import androidx.core.content.edit
import app.lernet.LibraryMonitor
import app.lernet.config.db.LerNetDatabase
import app.lernet.config.model.LibraryLabels
import app.lernet.config.net.OkHttpTextFetcher
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.repo.ConfigRepository
import app.lernet.engine.BoxEngine
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.applyFolderSelection
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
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
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
        repository: ConfigRepository,
        settingsStore: SettingsStore,
        monitor: LibraryMonitor,
    ): ConnectionController {
        val boostSource = AtomicReference<BoostSource?>()
        val unnamedNetworks = UUID.randomUUID().toString()
        return ConnectionController(
            engine,
            scope,
            outboundDialer = dialer,
            // Runs only while connected, when LerNET's own requests go through the internal listener.
            tunnelHealthProbe = AndroidTunnelProbe::measure,
            ruleSetDirectory = GeoRuleSetStore.directory(context),
            underlayAvailable = { DefaultNetworkMonitor.underlyingNetwork() != null },
            persistSessionIntent = sessionStore.persistence,
            backupProbe = TunnelFirstBackupProbe(dialer),
            penalties = persistedPenalties(context),
            boostRuntime = BoostRuntime(
                scope,
                BoostJournal.openAsync(
                    scope,
                    context.noBackupFilesDir.resolve("boost-measurements.jsonl").toPath()
                ),
                ruleDirectory = context.noBackupFilesDir.resolve("boost-routes").toPath()
            ),
            boostForProfile = { profileId ->
                val selected = settingsStore.settings.first().selectedFolderId
                val (profiles, groups) = repository.readLibrary()
                val folder = groups.firstOrNull {
                    it.id == selected && profileId in it.profileIds && it.connection.boost.enabled
                }
                folder?.let {
                    val byId = profiles.associateBy { profile -> profile.id }
                    val members = it.profileIds.mapNotNull { id ->
                        byId[id]?.selectedOutbound()?.let { outbound -> BoostMember(id, outbound) }
                    }
                    BoostRequest(
                        it.id, it.connection.boost, it.connection.countries, profileId, members,
                        context.noBackupFilesDir.resolve("boost-routes").absolutePath, folderMemberIds = it.profileIds.toSet()
                    )
                }
            },
            boostEnabled = { id -> boostSource.get()?.folderId == id },
            boostLabels = { plan -> boostSource.get()?.labelsFor(plan).orEmpty() },
            boostPauseReason = { plan ->
                val selected = boostSource.get()
                if (selected == null) BoostSource.OFF else selected.pauseReason(plan)
            },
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
                    if (known.isNotBlank()) {
                        recorded
                    } else {
                        recorded.copy(
                            label = "$label · ${recorded.id.take(6).uppercase(Locale.ROOT)}"
                        )
                    }
                }
            },
        ).also { controller ->
            controller.setFailoverHandlers(
                resolve = repository::failoverTarget,
                read = repository::candidateProfiles,
                onSelected = settingsStore::setResolvedProfile,
            )
            scope.launch {
                val running = controller.snapshot.map { snapshot ->
                    snapshot.activeProfileId.takeIf {
                        snapshot.state != ConnectionState.DISCONNECTED &&
                            snapshot.state != ConnectionState.FAILED
                    }
                }.distinctUntilChanged()
                combine(monitor.preferences, monitor.inventory, running) { preferences, inventory, id ->
                    val settings = preferences.current
                    val snapshot = inventory.current
                    if (settings == null || snapshot == null) {
                        boostSource.set(null)
                        return@combine
                    }
                    val (profiles, groups) = snapshot
                    val labels = LibraryLabels(profiles, groups)
                    boostSource.set(
                        groups.firstOrNull {
                            it.id == settings.selectedFolderId && it.connection.boost.enabled
                        }?.let { folder ->
                            val ids = folder.profileIds.toHashSet()
                            val members = profiles.mapNotNull { profile ->
                                if (profile.id in ids) profile.selectedOutbound()?.let { BoostMember(profile.id, it) } else null
                            }
                            BoostSource(
                                folder.id, folder.connection.boost, members,
                                labels.profiles.filterKeys { it in ids }
                            )
                        }
                    )
                    controller.applyFolderSelection(settings, groups, profiles, id, labels)
                }.collect {}
            }
            scope.launch {
                DefaultNetworkMonitor.changes.collect {
                    if (DefaultNetworkMonitor.underlyingNetwork() != null) {
                        controller.onUnderlayRestored()
                    } else {
                        controller.onUnderlayLost()
                    }
                }
            }
            // The ICMP walk uses only the bundled country index. Registry details require a separate action.
            val localGeoIp = LocalGeoIp { context.assets.open("hop-geoip.idx") }
            controller.pathTracer = ShellPingTracer(annotate = { ip ->
                localGeoIp.country(ip)?.let { AsnFact(it, null, null) }
            })
        }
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
