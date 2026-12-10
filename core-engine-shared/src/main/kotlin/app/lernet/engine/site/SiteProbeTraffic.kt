package app.lernet.engine.site

import app.lernet.engine.compile.LocalListeners

/** Source marker used by the native connection log and both diagnostic APIs. */
object SiteProbeTraffic {
    private const val PREFIX = "lernet-site-probe-"
    private val tagPattern = Regex("$PREFIX[1-9][0-9]*")
    private val logPattern = Regex("""(?:^|\s)outbound/selector\[$PREFIX[1-9][0-9]*]:""")

    internal fun tags(used: Set<String>): Sequence<String> =
        generateSequence(1) { it + 1 }.map { "$PREFIX$it" }.filterNot(used::contains)

    internal fun isTag(value: String): Boolean = tagPattern.matches(value)

    fun isConnection(inbound: String, outbound: String = "", chain: List<String> = emptyList()): Boolean =
        LocalListeners.isAppTraffic(inbound) && (isTag(outbound) || chain.any(::isTag))

    fun isLogLine(line: String): Boolean = logPattern.containsMatchIn(line)
}
