package app.lernet.desktop

import app.lernet.engine.compile.AssembledConfig
import app.lernet.engine.compile.ConfigTruth
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.ProfileDraft
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfileProblem
import app.lernet.engine.compile.TruthInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Public setting names only. Never display a JSON diff, server addresses or log contents here. */
internal fun StoredState.pathChanges(current: StoredState, edited: StoredProfile): List<String> = buildList {
    val profile = current.profiles.singleOrNull { it.id == edited.id }
    val owner = edited.groupId?.let { "grp_$it" } ?: edited.id
    if (profile?.groupId != edited.groupId) {
        add("Папка и её правила")
    } else if (rules.filter { it.profileId == owner } != current.rules.filter { it.profileId == owner }) {
        add("Правила маршрутов")
    }
    if (edited.modeOverride == null && mode != current.mode) add("Общий режим подключения")
    if (engineDefaults() != current.engineDefaults()) add("Настройки подключения")
    if (logLevel != current.logLevel) add("Уровень журнала")
    if (isEmpty()) add("Параметры подключения")
}

/** Nothing computed for the previous keystroke can authorize a different draft. */
internal class ProfileDraftReview private constructor(
    val problem: ProfileProblem? = null,
    val candidate: StoredProfile? = null,
    val preview: AssembledConfig? = null,
    val fields: List<FieldView> = emptyList(),
    val fullJson: String = "",
) {
    companion object {
        suspend fun inspect(
            saved: StoredState,
            profile: StoredProfile,
            exits: ProfileOutbounds,
            edit: ProfileDraft,
            assemble: (StoredState, StoredProfile) -> AssembledConfig,
        ): ProfileDraftReview = withContext(Dispatchers.Default) {
            try {
                exits.issue(edit)?.let { return@withContext ProfileDraftReview(problem = it) }
                val commit = exits.prepare(edit)
                val prepared = commit.active
                val next = profile.copy(
                    name = prepared.name,
                    groupId = saved.profiles.firstOrNull { it.id == profile.id }?.groupId,
                    modeOverride = prepared.modeOverride,
                    selectedOutboundId = exits.source.outboundId,
                    outbounds = commit.outbounds.map { StoredOutbound(it.id, it.tag, it.type, it.singBoxJson) },
                    dnsJson = prepared.dnsJson, extensionsJson = prepared.extensions, dnsPolicy = prepared.policy.name,
                )
                val result = assemble(saved, next)
                if (!result.isValid) return@withContext ProfileDraftReview(preview = result)
                val fields = ConfigTruth.fields(
                    TruthInput(
                        prepared.outboundJson, prepared.dnsJson, prepared.policy, saved.logLevel, result.json, result.notes,
                        saved.engineDefaults(), result.systemRoutePrefix, result.userRoute,
                    )
                )
                ProfileDraftReview(
                    candidate = next,
                    preview = result,
                    fields = fields,
                    fullJson = ConfigTruth.prettyEngineJson(result.json)
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ProfileDraftReview()
            }
        }
    }
}
