package app.lernet.desktop

import app.lernet.desktop.expert.ExpertProtection
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.ProtectionLease
import app.lernet.desktop.protection.ProtectionPlan
import app.lernet.desktop.protection.ProtectionReport
import app.lernet.desktop.protection.ProtectionState
import app.lernet.engine.policy.ExpertRuntimeState
import java.nio.file.Path

/** The persisted request and the filters read back from Windows are independent facts. */
internal class WindowsGuardControl(
    root: Path,
    private val service: WindowsExpertProtection,
    private val preference: WindowsGuardPreference = WindowsGuardPreference(root),
) {
    @Volatile private var saved = preference.read()
    val requested: Boolean get() = saved == true
    val preferenceKnown: Boolean get() = saved != null
    private var expected: ProtectionPlan? = null

    private fun persist(value: Boolean) {
        try {
            preference.write(value)
        } catch (failure: Exception) {
            saved = preference.read()
            throw failure
        }
        saved = value
    }

    @Synchronized
    fun arm(plan: ProtectionPlan, lease: ProtectionLease?, explicit: Boolean = false) {
        val fresh = !requested
        check(!fresh || explicit) { "Включение защиты Windows нужно подтвердить." }
        if (fresh) persist(true)
        try {
            service.arm(plan, lease).getOrThrow()
            expected = plan
        } catch (failure: Exception) {
            // A failed native call can still have installed persistent filters. Never
            // discard the original request on a partial or unavailable readback.
            if (fresh && service.inspect().getOrNull()?.state == ProtectionState.OFF) {
                try {
                    persist(false)
                } catch (write: Exception) {
                    failure.addSuppressed(write)
                }
            }
            throw failure
        }
    }

    @Synchronized
    fun recover(approvedKeys: Set<String>? = null, stopped: () -> Boolean) {
        check(stopped()) { "Остановка Эксперта не подтверждена. Защита сохранена. Повтори остановку." }
        service.recover(approvedKeys).getOrThrow()
        expected = null
        if (saved != false) persist(false)
    }

    @Synchronized
    fun read(tunnelPresent: Boolean): GuardReading {
        if (!preferenceKnown && !tunnelPresent) saved = preference.read()
        val plan = expected?.let {
            if (tunnelPresent) it else it.copy(filters = it.filters.filter { filter -> filter.persistent })
        }
        return GuardReading(requested, service.inspect(plan).getOrNull(), preferenceKnown)
    }
}

internal data class GuardReading(val requested: Boolean, val report: ProtectionReport?, val preferenceKnown: Boolean = true) {
    fun present(previous: ExpertProtection, time: String): ExpertProtection {
        val current = report?.state
        val explanation = buildList {
            add(report?.description ?: "Не удалось прочитать системные фильтры Windows. Состояние защиты неизвестно.")
            if (!preferenceKnown) add(WindowsGuardPreference.UNKNOWN)
            if (requested && current != ProtectionState.ACTIVE) {
                add("При запуске Эксперта LerNET снова попробует включить защиту. Чтобы отменить это, восстанови обычный доступ.")
            }
            if (preferenceKnown && !requested && current != null && current != ProtectionState.OFF) {
                add(
                    "На компьютере есть фильтры LerNET. В этой версии защита не настроена. Проверь другие запущенные версии " +
                        "перед изменением."
                )
            }
            report?.limitations?.let { addAll(it) }
        }.joinToString("\n")
        return previous.copy(
            systemGuardEnforced = current == ProtectionState.ACTIVE,
            requested = requested, preferenceKnown = preferenceKnown, observed = current, checkedAt = time, explanation = explanation,
            persistentKeys = report?.persistentKeys,
        )
    }
}

/** A changing clock or a byte counter does not invalidate consent. A different TUN does. */
internal fun guardConsentCurrent(visible: ExpertUiState, latest: ExpertUiState, runtime: ExpertRuntimeState?): Boolean {
    if (!visible.administrator || !latest.administrator || visible.busy || latest.busy) return false
    // The operation sets changing after the click. Only the displayed state had to be idle.
    if (visible.protection.changing || visible.protection.evidence != latest.protection.evidence) return false
    if (!visible.sameTunnel(latest) || !visible.sameWorkspace(latest)) return false
    return if (runtime == null) {
        visible.nativeTunnel == null && !visible.expertInUse
    } else {
        runtime.tun == visible.nativeTunnel &&
            !runtime.applying &&
            runtime.phase.name == visible.phase.name &&
            runtime.desiredEnabled == visible.desiredEnabled &&
            runtime.appliedPolicy == visible.applied
    }
}

private fun ExpertUiState.sameTunnel(latest: ExpertUiState) =
    phase == latest.phase && desiredEnabled == latest.desiredEnabled &&
        nativeTunnel == latest.nativeTunnel && tunnelIdentity == latest.tunnelIdentity

private fun ExpertUiState.sameWorkspace(latest: ExpertUiState) =
    applied == latest.applied && selectedTemplateId == latest.selectedTemplateId && workspaceReady == latest.workspaceReady
