package app.lernet.config.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class MemberOrder { IN_ORDER, STABILITY, LATENCY }

@Serializable
enum class CountryFallback { ANY, PREFER_PREVIOUS, REQUIRE_PREVIOUS }

/** Countries are explicit profile assignments. A host name, flag in a title or a TCP handshake proves no exit location. */
@Serializable
data class FolderConnection(
    val order: MemberOrder = MemberOrder.IN_ORDER,
    val country: CountryFallback = CountryFallback.ANY,
    val countries: Map<String, String> = emptyMap(),
    val boost: FolderBoost = FolderBoost(),
) {
    fun ranked(
        members: List<String>,
        previous: String? = null,
        samples: Map<String, MemberMeasurement> = emptyMap(),
        nowMs: Long,
    ): List<String> {
        val region = previous?.let(countries::get)
        val preferRegion = country == CountryFallback.PREFER_PREVIOUS && region != null
        val recent = samples.filterValues { it.freshAt(nowMs) }
        return eligibleMembers(members, previous, region).sortedWith(
            compareBy<String> { preferRegion && countries[it] != region }.thenBy { score(recent[it]) }
        )
    }

    private fun eligibleMembers(members: List<String>, previous: String?, region: String?): List<String> {
        val others = members.distinct().filter { it != previous }
        if (previous == null || country != CountryFallback.REQUIRE_PREVIOUS) return others
        return if (region == null) emptyList() else others.filter { countries[it] == region }
    }

    // Unknown latency ranks ahead of a failed exit. Ties keep the folder's original order.
    private fun score(sample: MemberMeasurement?): Long = when (order) {
        MemberOrder.IN_ORDER -> 0L
        MemberOrder.LATENCY -> if (sample == null) Long.MAX_VALUE - 1 else sample.latencyMs ?: Long.MAX_VALUE
        MemberOrder.STABILITY -> when {
            sample == null -> 0L
            sample.latencyMs == null -> Long.MAX_VALUE
            else -> -sample.consecutiveSuccesses.toLong()
        }
    }

    fun remap(ids: Map<String, String>): FolderConnection = copy(
        countries =
        countries.mapNotNull { (old, value) -> ids[old]?.let { it to value } }.toMap()
    )

    /** Keep service definitions while requesting consent on the device receiving the archive. */
    fun withoutBoostConsent(): FolderConnection = if (boost.enabled) copy(boost = boost.copy(enabled = false)) else this

    fun encode(): String? = if (this == FolderConnection()) null else codec.encodeToString(serializer(), this)

    companion object {
        const val FRESH_MS = 45_000L
        private val codec = Json { ignoreUnknownKeys = true }
        fun decode(raw: String?): FolderConnection = raw?.let { codec.decodeFromString(serializer(), it) } ?: FolderConnection()
    }
}

/** A completed request through this profile. Reachability of the server socket alone is insufficient. */
data class MemberMeasurement(
    val observedAt: Long,
    val latencyMs: Long?,
    val consecutiveSuccesses: Int = if (latencyMs == null) 0 else 1,
) {
    fun freshAt(nowMs: Long): Boolean = nowMs - observedAt in 0..FolderConnection.FRESH_MS
}
