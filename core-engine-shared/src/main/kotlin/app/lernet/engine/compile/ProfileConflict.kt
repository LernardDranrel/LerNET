package app.lernet.engine.compile

enum class ProfileMergeSide { LIBRARY, DRAFT }

/** One review of one library revision. Preparing an answer never writes the profile. */
class ProfileConflict(
    private val pending: ProfileSelection,
    private val latest: ProfileOutbounds?,
    sameLocalSource: Boolean,
) {
    val external = latest?.changedSince(pending.exits) ?: setOf(ProfilePart.SOURCE)
    val local = pending.exits.changes(pending.draft)
    val overlap = external.intersect(local)
    private val supported = setOf(ProfilePart.NAME, ProfilePart.RUN_MODE, ProfilePart.DNS, ProfilePart.EXTENSIONS)
    private val selectable = setOf(ProfilePart.NAME, ProfilePart.RUN_MODE)

    // Even a change to an unknown authentication field, exit order or inactive exit invalidates a transfer.
    val canCombine = sameLocalSource &&
        latest != null &&
        latest.initial.outboundId == pending.exits.initial.outboundId &&
        latest.originals == pending.exits.originals &&
        latest.initial == latest.source &&
        latest.changedIds.isEmpty() &&
        supported.containsAll(external) &&
        selectable.containsAll(overlap)

    val questions = if (canCombine && latest != null) {
        overlap.filterTo(linkedSetOf()) { pending.draft.restore(it, latest.initial.draft) != pending.draft }
    } else {
        emptySet()
    }

    /** The only values shown side by side are the cassette title and the named connection mode. */
    fun label(part: ProfilePart, side: ProfileMergeSide): String {
        require(part in questions)
        val fields = if (side == ProfileMergeSide.DRAFT) pending.draft else requireNotNull(latest).initial.draft
        return when (part) {
            ProfilePart.NAME -> fields.name
            ProfilePart.RUN_MODE -> when (fields.modeOverride) {
                "FULL_VPN" -> "VPN"
                "PROXY" -> "Прокси"
                null -> "Как у всех"
                else -> "Неизвестный режим"
            }
            else -> error("No public label for this field")
        }
    }

    fun combine(answers: Map<ProfilePart, ProfileMergeSide>): ProfileSelection? {
        if (!canCombine || latest == null || answers.keys != questions) return null
        val received = external.filterNot { answers[it] == ProfileMergeSide.DRAFT }
        val fields = received.fold(pending.draft) { draft, part -> draft.restore(part, latest.initial.draft) }
        return pending.exits.onUnchangedExits(latest, fields)
    }
}
