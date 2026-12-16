package app.lernet.engine.compile

import app.lernet.config.model.NormalizedOutbound
import app.lernet.routing.policy.PolicyDestinationAddress

/** Only an ordinal, protocol and validated destination. No raw tags, paths or keys. */
class ProfileExitChoice(val id: String, val number: Int, val protocol: String, val address: String) {
    val title = "№$number · $protocol"
    fun matches(query: String) = title.contains(query, true) || address.contains(query, true)
}

class ProfileProblem(val outboundId: String, val part: ProfilePart)
class ProfileExitEdits internal constructor(
    val number: Int,
    internal val source: ProfileEditSource,
    internal val draft: ProfileDraft,
) {
    val id get() = source.outboundId
    val parts = draft.changesFrom(source.draft, source.owned)
    val issue = draft.exitIssue(source.owned)
}
class ProfileSelection(val exits: ProfileOutbounds, val draft: ProfileDraft)
class ProfileCommit(val active: PreparedProfile, val outbounds: List<NormalizedOutbound>)

/**
 * Selection is part of the unsaved draft. Moving between exits preserves their independent fields.
 * Name, application mode, DNS and extensions always belong to the whole profile.
 */
class ProfileOutbounds private constructor(
    private val catalog: Catalog,
    val source: ProfileEditSource,
    private val parked: Map<String, ProfileExitEdits>,
) {
    constructor(initial: ProfileEditSource, outbounds: List<NormalizedOutbound>) :
        this(Catalog(initial, outbounds), initial, emptyMap())

    private class Catalog(val initial: ProfileEditSource, val rows: List<NormalizedOutbound>) {
        val byId = rows.associateBy { it.id }
        init {
            require(rows.isNotEmpty() && byId.size == rows.size)
            require(byId[initial.outboundId]?.singBoxJson == initial.outboundJson)
        }
        val choices by lazy(LazyThreadSafetyMode.PUBLICATION) {
            rows.mapIndexed { index, row -> choice(index, row, OutboundPatch.read(row.singBoxJson)) }
        }

        fun source(id: String): ProfileEditSource {
            if (id == initial.outboundId) return initial
            val row = byId.getValue(id)
            return ProfileEditSource(
                initial.name, id, row.singBoxJson, initial.dnsJson, initial.policy,
                initial.extensions, initial.modeOverride
            )
        }
    }

    val originals get() = catalog.rows
    val initial get() = catalog.initial
    val current get() = catalog.byId.getValue(source.outboundId)
    val changedIds get() = parked.keys
    val edits get() = parked.values
    fun edits(id: String) = parked[id]
    val multiple get() = originals.size > 1
    val choices get() = catalog.choices
    fun reading(server: String, port: String): ProfileExitChoice =
        choice(active.number - 1, current, source.owned.copy(server = server, port = port))

    fun list(current: ProfileExitChoice): List<ProfileExitChoice> = choices.map { row ->
        val draft = parked[row.id]?.draft
        when {
            row.id == current.id -> current
            draft == null -> row
            else -> choice(row.number - 1, catalog.byId.getValue(row.id), OwnedOutbound(server = draft.server, port = draft.port))
        }
    }
    val active: ProfileExitChoice by lazy(LazyThreadSafetyMode.PUBLICATION) {
        choice(originals.indexOfFirst { it.id == source.outboundId }, current, source.owned)
    }

    private fun ProfileDraft.withExit(fields: ProfileDraft) = copy(
        server = fields.server, port = fields.port, sni = fields.sni, path = fields.path, mode = fields.mode,
        fingerprint = fields.fingerprint, utlsDisabled = fields.utlsDisabled, certificate = fields.certificate,
    )

    fun select(id: String, draft: ProfileDraft): ProfileSelection {
        if (id == source.outboundId || id !in catalog.byId) return ProfileSelection(this, draft)
        val edits = parked.toMutableMap()
        val local = source.draft.withExit(draft)
        if (local != source.draft) edits[source.outboundId] = ProfileExitEdits(active.number, source, local)
        val next = catalog.source(id)
        val selected = draft.withExit(edits.remove(id)?.draft ?: next.draft)
        return ProfileSelection(ProfileOutbounds(catalog, next, edits), selected)
    }

    fun restore(part: ProfilePart, draft: ProfileDraft, exitId: String? = null): ProfileSelection {
        if (exitId == null) {
            return when (part) {
                ProfilePart.SELECTION -> select(initial.outboundId, draft)
                ProfilePart.OTHER_EXITS -> ProfileSelection(this, draft)
                else -> ProfileSelection(this, draft.restore(part, source.draft))
            }
        }
        // Only undo the named field on that exit. A late click cannot reset other drafts.
        val edit = parked[exitId] ?: return ProfileSelection(this, draft)
        if (part !in edit.parts) return ProfileSelection(this, draft)
        val next = edit.draft.restore(part, edit.source.draft)
        val changes = if (next == edit.source.draft) {
            parked - exitId
        } else {
            parked + (exitId to ProfileExitEdits(edit.number, edit.source, next))
        }
        return ProfileSelection(ProfileOutbounds(catalog, source, changes), draft)
    }
    fun changes(draft: ProfileDraft): Set<ProfilePart> = buildSet {
        if (initial.outboundId != source.outboundId) add(ProfilePart.SELECTION)
        addAll(draft.changesFrom(source.draft, source.owned))
        if (parked.isNotEmpty()) add(ProfilePart.OTHER_EXITS)
    }

    /** Unedited inactive exits never block a switch away from a broken imported exit. */
    fun issue(draft: ProfileDraft): ProfileProblem? {
        draft.issue(source.owned)?.let { return ProfileProblem(source.outboundId, it) }
        parked.forEach { (id, fields) ->
            fields.issue?.let { return ProfileProblem(id, it) }
        }
        return null
    }

    fun prepare(draft: ProfileDraft): ProfileCommit {
        check(parked.values.none { it.issue != null })
        val active = source.prepare(draft)
        val rows = originals.map { row ->
            val edited = parked[row.id]
            when {
                row.id == source.outboundId -> row.copy(singBoxJson = active.outboundJson)
                edited == null -> row
                else -> row.copy(singBoxJson = edited.source.patch(edited.draft))
            }
        }
        return ProfileCommit(active, rows)
    }

    fun committed(change: ProfileCommit): ProfileOutbounds {
        val ready = change.active
        val saved = ProfileEditSource(
            ready.name, source.outboundId, ready.outboundJson, ready.dnsJson,
            ready.policy, ready.extensions, ready.modeOverride
        )
        return ProfileOutbounds(saved, change.outbounds)
    }

    internal fun onUnchangedExits(latest: ProfileOutbounds, draft: ProfileDraft): ProfileSelection {
        require(originals == latest.originals && initial.outboundId == latest.initial.outboundId)
        val next = latest.catalog
        val edits = parked.mapValues { (id, edit) ->
            val start = next.source(id)
            ProfileExitEdits(edit.number, start, start.draft.withExit(edit.draft))
        }
        return ProfileSelection(ProfileOutbounds(next, next.source(source.outboundId), edits), draft)
    }

    fun changedSince(previous: ProfileOutbounds): Set<ProfilePart> {
        val result = initial.changedSince(previous.initial).toMutableSet()
        if (initial.outboundId != previous.initial.outboundId) result.add(ProfilePart.SELECTION)
        if (originals.filterNot { it.id == initial.outboundId } !=
            previous.originals.filterNot { it.id == initial.outboundId }
        ) {
            result.add(ProfilePart.OTHER_EXITS)
        }
        if (result.size > 1) result.remove(ProfilePart.SOURCE)
        return result
    }

    private companion object {
        fun choice(index: Int, row: NormalizedOutbound, owned: OwnedOutbound): ProfileExitChoice {
            val host = PolicyDestinationAddress.normalize(owned.server.trim())
            val port = owned.port.toIntOrNull()?.takeIf { it in 1..65535 }
            val address = when {
                host == null -> "Проверьте адрес"
                port == null -> host
                ':' in host -> "[$host]:$port"
                else -> "$host:$port"
            }
            val protocol = row.type.takeIf { it.length in 1..32 && it.all { c -> c.isLetterOrDigit() || c in "-_" } }
            return ProfileExitChoice(row.id, index + 1, protocol?.uppercase() ?: "Выход", address)
        }
    }
}
