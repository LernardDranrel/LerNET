package app.lernet.ui.config

import app.lernet.config.repo.EditorUpdate
import app.lernet.config.repo.ProfileRoutes
import app.lernet.engine.RunMode
import app.lernet.engine.compile.EngineDefaults
import app.lernet.engine.compile.ProfileCommit
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.routing.CompiledRoute

/** A review compares the selected profile, effective folder rules and connection defaults as seen on opening. */
internal data class ConfigEditorBaseline(
    val routes: ProfileRoutes,
    val exits: ProfileOutbounds,
    val route: CompiledRoute,
    val mode: RunMode,
    val logLevel: String,
    val defaults: EngineDefaults,
    val subscription: String?,
) {
    override fun toString() = "ConfigEditorBaseline(mode=$mode, subscribed=${subscription != null})"

    val profile get() = routes.profile
    val source get() = exits.source

    fun sameLocalSource(other: ConfigEditorBaseline) = subscription == null &&
        other.subscription == null &&
        routes.owner == other.routes.owner &&
        profile.source == other.profile.source &&
        profile.id == other.profile.id &&
        profile.createdAtEpochMs == other.profile.createdAtEpochMs

    fun sameProfile(other: ConfigEditorBaseline) = profile.copy(
        updatedAtEpochMs = other.profile.updatedAtEpochMs,
        lastRefreshEpochMs = other.profile.lastRefreshEpochMs,
        canvasLayout = other.profile.canvasLayout,
    ) == other.profile

    fun changedInputs(other: ConfigEditorBaseline, draft: ProfileDraft): List<String> = buildList {
        if (!routes.sameRules(other.routes)) add("Правила маршрутов")
        if (draft.modeOverride == null && mode != other.mode) {
            add(if (other.mode == RunMode.FULL_VPN) "Общий режим · VPN" else "Общий режим · прокси")
        }
        if (defaults.bypassApps != other.defaults.bypassApps) add("Приложения в обход VPN")
        if (defaults.copy(bypassApps = other.defaults.bypassApps) != other.defaults) add("Настройки подключения")
        if (logLevel != other.logLevel) add("Уровень журнала")
    }

    fun update(commit: ProfileCommit): EditorUpdate {
        if (subscription != null) return EditorUpdate.Subscription(source.outboundId)
        val prepared = commit.active
        return EditorUpdate.Local(
            source.outboundId, prepared.name, prepared.modeOverride,
            prepared.dnsJson, prepared.policy, prepared.extensions, commit.outbounds
        )
    }
}
