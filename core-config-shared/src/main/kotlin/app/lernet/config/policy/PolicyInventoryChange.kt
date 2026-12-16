package app.lernet.config.policy

import app.lernet.config.transfer.TransferBundle

/** Additions may extend a live folder; replacing existing credentials or routes always needs explicit application. */
object PolicyInventoryChange {
    fun isAddition(before: TransferBundle?, after: TransferBundle): Boolean {
        if (before == null) return false
        val profiles = after.profiles.associateBy { it.id }
        val previousProfiles = before.profiles.associateBy { it.id }
        val groups = after.groups.associateBy { it.id }
        val previousGroups = before.groups.associateBy { it.id }
        val rules = after.rules.associateBy { it.id }
        val previousRules = before.rules.associateBy { it.id }
        val oldOwners = before.profiles.map { it.id }.toSet() + before.groups.map { "grp_${it.id}" }
        val preservesProfiles = before.profiles.all { profiles[it.id] == it }
        val preservesFolders = before.groups.all { previous ->
            val current = groups[previous.id] ?: return@all false
            current.copy(profileIds = previous.profileIds) == previous &&
                current.profileIds.take(previous.profileIds.size) == previous.profileIds
        }
        val preservesRules = before.rules.all { rules[it.id] == it } &&
            after.rules.none { it.ownerId in oldOwners && it.id !in previousRules }
        if (!preservesProfiles || !preservesFolders || !preservesRules) return false
        return after.profiles.any { it.id !in previousProfiles } ||
            after.groups.any { group ->
                val previousMembers = previousGroups[group.id]?.profileIds?.toSet() ?: return@any true
                group.profileIds.any { it !in previousMembers }
            }
    }
}
