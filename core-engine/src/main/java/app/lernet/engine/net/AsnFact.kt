package app.lernet.engine.net

/** Optional facts for an observed hop. An unassigned address has no inferred network or provider. */
data class AsnFact(
    val country: String?,
    val asn: Int?,
    val org: String?,
)
