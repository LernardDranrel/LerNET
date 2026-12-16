package app.lernet.di

import android.content.Context
import app.lernet.LibraryMonitor
import app.lernet.config.model.LibraryLabels
import app.lernet.config.repo.ConfigRepository
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.engine.ConnectionBoost
import app.lernet.engine.ConnectionController
import app.lernet.engine.ConnectionState
import app.lernet.engine.applyFolderSelection
import app.lernet.engine.boost.BoostJournal
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostRequest
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.boost.BoostSource
import app.lernet.settings.SettingsStore
import app.lernet.vpn.DefaultNetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Read a single library snapshot for each launch. Observers can relabel a future launch only. */
@Singleton
class AndroidConnectionSource @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: ConfigRepository,
    private val settingsStore: SettingsStore,
    private val monitor: LibraryMonitor,
    private val scope: CoroutineScope,
) {
    private val source = AtomicReference<BoostSource?>()
    private val unnamedNetworks = UUID.randomUUID().toString()
    private val routes = context.noBackupFilesDir.resolve("boost-routes")
    private val measurements = context.noBackupFilesDir.resolve("boost-measurements.jsonl")

    fun boost() = ConnectionBoost(
        runtime = BoostRuntime(scope, BoostJournal.openAsync(scope, measurements.toPath()), ruleDirectory = routes.toPath()),
        forProfile = ::request,
        enabled = { id -> source.get()?.folderId == id },
        labels = { plan -> source.get()?.labelsFor(plan).orEmpty() },
        pauseReason = { plan ->
            val selected = source.get()
            if (selected == null) BoostSource.OFF else selected.pauseReason(plan)
        },
        network = ::network,
    )

    private suspend fun request(profileId: String): BoostRequest? {
        val selected = settingsStore.settings.first().selectedFolderId
        val (profiles, groups) = repository.readLibrary()
        val folder = groups.firstOrNull {
            it.id == selected && profileId in it.profileIds && it.connection.boost.enabled
        } ?: return null
        val byId = profiles.associateBy { it.id }
        val members = folder.profileIds.mapNotNull { id ->
            byId[id]?.selectedOutbound()?.let { outbound -> BoostMember(id, outbound) }
        }
        return BoostRequest(
            folder.id, folder.connection.boost, folder.connection.countries, profileId, members,
            routes.absolutePath, folderMemberIds = folder.profileIds.toSet()
        )
    }

    private fun network(): BoostNetwork? {
        val network = DefaultNetworkMonitor.underlyingNetwork() ?: return null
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
        if (known.isNotBlank()) return recorded
        return recorded.copy(label = "$label · ${recorded.id.take(6).uppercase(Locale.ROOT)}")
    }

    fun observe(controller: ConnectionController) {
        controller.setFailoverHandlers(
            resolve = repository.routes::failoverTarget,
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
                    source.set(null)
                    return@combine
                }
                val (profiles, groups) = snapshot
                val labels = LibraryLabels(profiles, groups)
                source.set(selection(settings.selectedFolderId, snapshot, labels))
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
    }

    private fun selection(selectedId: String?, snapshot: LibrarySnapshot, labels: LibraryLabels): BoostSource? {
        val folder = snapshot.groups.firstOrNull { it.id == selectedId && it.connection.boost.enabled } ?: return null
        val ids = folder.profileIds.toHashSet()
        val members = snapshot.profiles.mapNotNull { profile ->
            profile.takeIf { it.id in ids }?.selectedOutbound()?.let { BoostMember(profile.id, it) }
        }
        return BoostSource(folder.id, folder.connection.boost, members, labels.profiles.filterKeys { it in ids })
    }
}
