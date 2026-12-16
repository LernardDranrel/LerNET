package app.lernet.desktop

import app.lernet.config.redact.DiagnosticLevels
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.engine.boost.BoostMember
import app.lernet.engine.boost.BoostSource
import app.lernet.engine.text.UserText
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Single writer for both workspaces. An edit is visible only after DesktopStore accepts it.
 * A decision about the mounted cassette takes the session lock first, then this monitor.
 * Form and import transactions that need only the library take this monitor alone.
 */
internal class DesktopShelf(
    private val store: DesktopStore,
    private val connectLock: Any,
    initialLibrary: LibraryAccess.Open?,
) {
    private val loaded = runCatching { initialLibrary?.saved ?: store.load() }
    internal val sessionMarks = DesktopSessionMarks(store.workDirectory())
    private val opened = loaded.getOrDefault(StoredState()).withValidSource().withExplicitDns().let { state ->
        if (loaded.isFailure) {
            state
        } else {
            DesktopSubscriptions.adoptAll(state).also { adopted ->
                if (adopted != state) runCatching { store.save(adopted) }
            }
        }
    }.also { DiagnosticLevels.apply(it.logLevel) }
    val mutable = MutableStateFlow(
        DesktopUiState(
            saved = opened,
            message = loaded.exceptionOrNull()?.let { UserText.withReason("Не удалось прочитать конфиги", it) }
                ?: if (store.recoveredFromBackup) {
                    "Конфиги восстановлены из резервной копии"
                } else if (sessionMarks.previousSessionCrashed) {
                    DesktopSessionMarks.CRASH_NOTICE
                } else if (store.recoveredHealthUrl) {
                    "Адрес проверки повреждён. Восстановлен адрес по умолчанию. Проверьте раздел " +
                        "«Проверки и восстановление»."
                } else {
                    ""
                },
        ),
    )
    val state: StateFlow<DesktopUiState> = mutable
    val pendingStart = MutableStateFlow<WindowsSelection?>(null)
    internal val startRequest: StateFlow<WindowsSelection?> = pendingStart

    val readable get() = loaded.isSuccess
    val probeTickets = ConcurrentHashMap<String, Long>()

    // Returning to the same settings after withdrawing automatic switching cannot revive an earlier request.
    private val libraryRevision = AtomicLong()
    val revision get() = libraryRevision.get()

    @Volatile var boostSource = opened.boostSource()
        private set

    private fun StoredState.boostSource(): BoostSource? {
        val folder = groups.firstOrNull { it.id == selectedFolderId && it.connection.boost.enabled } ?: return null
        val members = profiles.mapNotNull { profile ->
            if (profile.groupId == folder.id) profile.selectedOutbound?.let { BoostMember(profile.id, it) } else null
        }
        return BoostSource(folder.id, folder.connection.boost, members)
    }

    inline fun <T> withSession(block: () -> T): T = synchronized(connectLock) { synchronized(this) { block() } }

    fun showMessage(message: String) {
        mutable.update { it.report(message) }
    }

    /** A form must not overwrite a concurrent import, profile edit or selection. */
    fun commitWorkspaceInventoryIfUnchanged(before: TransferBundle, after: TransferBundle) {
        check(
            change { saved ->
                check(TransferCodec.decode(DesktopTransfer.export(saved)) == before) {
                    "Список конфигов изменился. Обновите форму перед сохранением."
                }
                DesktopTransfer.materializeWorkspace(saved, after)
            }
        ) { "Не удалось сохранить внешний выход" }
    }

    fun change(block: (StoredState) -> StoredState): Boolean {
        synchronized(this) {
            if (loaded.isFailure) {
                showMessage("Файл конфигов повреждён. Изменения не сохранены.")
                return false
            }
            val next = block(mutable.value.saved).withValidSource().withExplicitDns()
            runCatching { store.save(next) }.onFailure { error ->
                showMessage(
                    if (error is LibraryChangedOnDisk) {
                        "Библиотека изменилась на диске. Правка не записана. Откройте LerNET заново перед сохранением."
                    } else {
                        UserText.withReason("Не удалось сохранить", error)
                    }
                )
                return false
            }
            publish(next)
            return true
        }
    }

    private fun publish(next: StoredState) {
        boostSource = next.boostSource()
        // The profile id can survive a refresh, an editor save or an undo. Never attach the
        // previous endpoint's result (or a reply still in flight) to a replacement.
        val before = mutable.value.saved
        if (next != before) libraryRevision.incrementAndGet()
        if (next != before && pendingStart.value != null) {
            pendingStart.value = null
            showMessage("Параметры подключения изменились. Проверьте кассету и нажмите «Подключить» ещё раз.")
        }
        val retired = retiredProbes(before, next)
        retired.forEach { probeTickets.remove(it) }
        mutable.update { current ->
            current.copy(
                saved = next,
                probes = if (retired.isEmpty()) current.probes else current.probes - retired,
                networkWarning = if (current.saved.selectedProfileId != next.selectedProfileId) "" else current.networkWarning
            )
        }
        DiagnosticLevels.apply(next.logLevel)
    }

    private fun retiredProbes(before: StoredState, next: StoredState): Set<String> {
        if (before.profiles == next.profiles) return emptySet()
        val fresh = next.profiles.associateBy { it.id }
        return before.profiles.filter { prior ->
            val now = fresh[prior.id]
            now == null || !prior.sameEndpoint(now)
        }.mapTo(mutableSetOf()) { it.id }
    }
}

/**
 * Every config carries its own DNS choice, as on Android. Older Windows builds stored «SYSTEM» (follow the global
 * setting): it becomes the global value once, so changing the global setting later cannot silently move every
 * config's DNS outside the VPN, and an archive taken to Android keeps the same DNS.
 */
internal fun StoredState.withExplicitDns(): StoredState =
    if (profiles.none { it.dnsPolicy == "SYSTEM" }) {
        this
    } else {
        copy(profiles = profiles.map { if (it.dnsPolicy == "SYSTEM") it.copy(dnsPolicy = defaultDnsPolicy) else it })
    }
