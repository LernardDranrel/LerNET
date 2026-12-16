package app.lernet.config.repo

import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileEntity
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.subscription.SubscriptionFolders

/** A write is meaningful only against a complete, reviewed [ProfileRoutes]. */
sealed class EditorUpdate(private val selected: String) {
    class Subscription(selected: String) : EditorUpdate(selected)

    /** The only supported exit changes are content patches, never identity, source or order. */
    class Local(
        selected: String,
        val name: String,
        val mode: String?,
        val dnsJson: String?,
        val dnsPolicy: DnsPolicy,
        val extensions: String?,
        exits: List<NormalizedOutbound>,
    ) : EditorUpdate(selected) {
        private val after = exits.toList()

        internal fun applyTo(profile: ProfileEntity): ProfileEntity {
            require(name.isNotBlank() && name.none(Char::isISOControl))
            require(mode == null || mode == "FULL_VPN" || mode == "PROXY")
            return profile.copy(
                name = name.trim(), modeOverride = mode, dnsJson = dnsJson, dnsPolicy = dnsPolicy.name,
                extensionsJson = if (extensions == profile.extensionsJson) extensions else ProfileExtensions.stored(extensions ?: "{}")
            )
        }

        internal fun patch(before: List<OutboundEntity>): List<OutboundEntity> {
            require(after.size == before.size)
            return before.mapIndexed { index, row ->
                val next = after[index]
                require(next.id == row.id && next.type == row.type && next.tag == row.tag)
                if (next.singBoxJson == row.singBoxJson) row else row.copy(singBoxJson = next.singBoxJson)
            }
        }
    }

    internal class Rows(val profile: ProfileEntity, val exits: List<OutboundEntity>, val changes: List<OutboundEntity>)

    internal fun prepare(profile: ProfileEntity, rows: List<OutboundEntity>, now: Long): Rows {
        if (SubscriptionFolders.owned(profile.subscriptionUrl) != (this is Subscription) || rows.none { it.id == selected }) {
            throw EditorConflictException()
        }
        val next = profile.copy(selectedOutboundId = selected, updatedAtEpochMs = now)
        return when (this) {
            is Subscription -> Rows(next, rows, emptyList())
            is Local -> {
                val patched = patch(rows)
                Rows(applyTo(next), patched, patched.filterIndexed { index, row -> row != rows[index] })
            }
        }
    }
}
