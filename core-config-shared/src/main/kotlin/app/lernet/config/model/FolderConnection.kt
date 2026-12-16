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
        val source = members.distinct().filter { it != previous }
        val region = countries[previous]
        val eligible = if (previous != null && country == CountryFallback.REQUIRE_PREVIOUS) {
            if (region == null) emptyList() else source.filter { countries[it] == region }
        } else {
            source
        }
        val recent = samples.filterValues { it.freshAt(nowMs) }
        return eligible.sortedWith(
            compareBy<String> {
                previous != null && country == CountryFallback.PREFER_PREVIOUS && region != null && countries[it] != region
            }.thenBy {
                when (order) {
                    MemberOrder.IN_ORDER -> 0L
                    MemberOrder.LATENCY -> recent[it]?.let { sample -> sample.latencyMs ?: Long.MAX_VALUE }
                        ?: Long.MAX_VALUE - 1
                    MemberOrder.STABILITY -> recent[it]?.let { sample ->
                        if (sample.latencyMs == null) Long.MAX_VALUE else -sample.consecutiveSuccesses.toLong()
                    } ?: 0L
                }
            }
        )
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
