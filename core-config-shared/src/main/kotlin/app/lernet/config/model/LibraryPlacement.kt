package app.lernet.config.model

import app.lernet.config.subscription.SubscriptionFolders

/** Anchors allow a single move to be undone without replaying an obsolete copy of the library. */
data class LibraryPosition(
    val folderId: String?,
    val index: Int,
    val previous: String?,
    val next: String?,
    val country: String?,
) {
    fun resolve(siblings: List<String>): Int {
        val after = next?.let(siblings::indexOf) ?: -1
        if (after >= 0) return after
        val before = previous?.let(siblings::indexOf) ?: -1
        return if (before >= 0) before + 1 else index.coerceIn(0, siblings.size)
    }

    companion object {
        fun of(siblings: List<String>, id: String, folderId: String? = null, country: String? = null): LibraryPosition {
            val index = siblings.indexOf(id)
            require(index >= 0)
            return LibraryPosition(folderId, index, siblings.getOrNull(index - 1), siblings.getOrNull(index + 1), country)
        }
    }
}

data class LibraryMove(
    val profileId: String,
    val from: LibraryPosition,
    val to: LibraryPosition,
)

data class LibraryPlacement(val groups: List<Group>, val order: List<String>, val move: LibraryMove)

/** One view of both the flat storage order and the folders shown to the user. */
class LibraryLayout(private val groups: List<Group>, private val order: List<String>) {
    private val ungrouped by lazy {
        val grouped = groups.flatMapTo(hashSetOf()) { it.profileIds }
        order.filterNot { it in grouped }
    }

    /** The index refers to visible siblings after lifting the cassette. */
    fun plan(
        profileId: String,
        targetId: String?,
        index: Int,
        subscription: Boolean,
        undo: LibraryMove? = null,
        beforeId: String? = null,
    ): LibraryPlacement? {
        if (subscription || profileId !in order) return null
        val move = endpoints(profileId, targetId, undo)?.locate(profileId, index, undo, beforeId) ?: return null
        val nextOrder = move.reorder() ?: return null
        return LibraryPlacement(groups.map { group -> move.update(group) }, nextOrder, move)
    }

    private fun endpoints(profileId: String, targetId: String?, undo: LibraryMove?): Endpoints? {
        val owners = groups.filter { profileId in it.profileIds }
        if (owners.size > 1) return null
        val source = owners.singleOrNull()
        val destination = targetId?.let { id -> groups.singleOrNull { it.id == id } ?: return null }
        val managed = SubscriptionFolders.owned(source?.subscriptionUrl) || SubscriptionFolders.owned(destination?.subscriptionUrl)
        val stale = undo != null && (undo.profileId != profileId || source?.id != undo.to.folderId || targetId != undo.from.folderId)
        return if (managed || stale) null else Endpoints(source, destination)
    }

    private inner class Endpoints(val source: Group?, val destination: Group?) {
        fun locate(id: String, index: Int, undo: LibraryMove?, beforeId: String?): LibraryMove? {
            val old = source?.profileIds ?: ungrouped
            val start = old.indexOf(id)
            if (start < 0) return null
            val others = (destination?.profileIds ?: ungrouped).filterNot { it == id }
            val position = when {
                undo != null -> undo.from.resolve(others)
                beforeId != null -> others.indexOf(beforeId).takeIf { it >= 0 } ?: return null
                else -> index.coerceIn(0, others.size)
            }
            if (source?.id == destination?.id && start == position) return null
            val country = source?.connection?.countries?.get(id)
            val transferred = country ?: if (source == null) undo?.from?.country else null
            val from = LibraryPosition(source?.id, start, old.getOrNull(start - 1), old.getOrNull(start + 1), country)
            val to = LibraryPosition(
                destination?.id, position, others.getOrNull(position - 1), others.getOrNull(position),
                transferred.takeIf { destination != null }
            )
            return LibraryMove(id, from, to)
        }
    }

    private fun LibraryMove.update(group: Group): Group = when (group.id) {
        to.folderId -> {
            val members = group.profileIds.filterNot { it == profileId }.toMutableList().apply { add(to.index, profileId) }
            val labels = group.connection.countries - profileId
            group.copy(
                profileIds = members,
                connection = group.connection.copy(countries = to.country?.let { labels + (profileId to it) } ?: labels)
            )
        }
        from.folderId -> group.copy(
            profileIds = group.profileIds - profileId,
            connection = group.connection.copy(countries = group.connection.countries - profileId)
        )
        else -> group
    }

    private fun LibraryMove.reorder(): List<String>? {
        val rest = order.toMutableList().apply { remove(profileId) }
        val offset = when {
            to.next != null -> rest.indexOf(to.next).takeIf { it >= 0 } ?: return null
            to.previous != null -> (rest.indexOf(to.previous).takeIf { it >= 0 } ?: return null) + 1
            else -> rest.size
        }
        rest.add(offset, profileId)
        return rest
    }
}
