package app.lernet.routing.policy

import app.lernet.routing.IpLiteral

/** A short, local replay of user-supplied destinations against one compiled draft. */
object RouteTestSeries {
    const val LIMIT = 32
    const val MAX_CHARS = 9_000

    data class Destination(val label: String, val input: PolicySimulationInput)
    data class Draft(val rows: List<Destination> = emptyList(), val error: String? = null)
    enum class Difference { FIRST, SAME, EXIT, PATH, EVIDENCE, PRIORITY }
    data class Result(
        val destination: Destination,
        val preview: PolicyRoutePreview,
        val previous: PolicyRoutePreview?,
        val difference: Difference,
    ) {
        val changed: Boolean get() = difference != Difference.FIRST && difference != Difference.SAME
    }

    /** Only supplied data. An optional domain = IP pair allows two predicates without a DNS lookup. */
    fun parse(text: String, common: PolicySimulationInput): Draft {
        if (text.length > MAX_CHARS) return Draft(error = "Слишком длинный список. Оставьте до $LIMIT адресов.")
        val rows = mutableListOf<Destination>()
        for ((index, line) in text.lineSequence().withIndex()) {
            val label = line.trim()
            if (label.isEmpty()) continue
            if (rows.size >= LIMIT) return Draft(error = "За один раз можно проверить до $LIMIT адресов.")
            val target = Target(label)
            val error = target.error()
            if (error != null) return Draft(error = "Строка ${index + 1}. $error")
            rows += Destination(label, target.input(common))
        }
        // Keep the original country-only and network-only probe available.
        if (rows.isEmpty()) rows += Destination("Без адреса", common)
        return Draft(rows)
    }

    private class Target(label: String) {
        private val paired = '=' in label
        private val supplied = if (paired) IpLiteral.parse(label.substringAfter('=').trim()) else null
        private val left = label.substringBefore('=').trimEnd()
        private val bracketed = left.startsWith('[')
        private val host = when {
            bracketed -> left.substringAfter('[').substringBefore(']')
            left.count { it == ':' } == 1 -> left.substringBefore(':')
            else -> left
        }
        private val suffix = left.drop(host.length + if (bracketed) 2 else 0)
        private val port = suffix.removePrefix(":").takeIf { it.isNotBlank() && SimulationAddress.port(it) }?.toInt()
        private val literal = IpLiteral.parse(host)
        private val domain = if (literal == null) PolicyDestinationAddress.hostname(host)?.removeSuffix(".") else null

        fun error(): String? = when {
            paired && supplied == null -> "Справа от = нужен IP без порта."
            bracketed && (literal?.bits != 128 || ']' !in left) -> HOST_ERROR
            literal == null && domain == null -> HOST_ERROR
            suffix.isNotEmpty() && (!suffix.startsWith(':') || port == null) ->
                "Порт указывается после двоеточия, от 1 до 65535."
            paired && literal != null -> "Слева от = нужно имя сайта."
            else -> null
        }

        fun input(common: PolicySimulationInput) = common.copy(
            domain = domain,
            destinationIp = (supplied ?: literal)?.asAddress()?.hostAddress,
            destinationPort = port ?: common.destinationPort,
        )
    }

    private const val HOST_ERROR = "Нужен домен или IP без схемы и пути."

    fun run(
        program: PolicyProgram,
        draft: Draft,
        last: Map<PolicySimulationInput, PolicyRoutePreview>,
        vpn: VpnEntryRules? = null,
    ): List<Result> {
        require(draft.error == null && draft.rows.size in 1..LIMIT)
        val priorities = vpn?.takeIf { program.isValid }?.previewFor(program)
        return draft.rows.map { destination ->
            val old = last[destination.input]
            val board = PolicyFlowMatcher.preview(program, destination.input)
            val now = priorities?.invoke(destination.input)?.let { board.copy(beforeBoard = it) } ?: board
            val difference = when {
                old == null -> Difference.FIRST
                old.beforeBoard != now.beforeBoard -> Difference.PRIORITY
                old.confidence != now.confidence || old.missingFacts != now.missingFacts || old.errors != now.errors ->
                    Difference.EVIDENCE
                old.target != now.target || old.redirect != now.redirect || old.protected != now.protected -> Difference.EXIT
                old.nodeIds != now.nodeIds || old.scopes != now.scopes -> Difference.PATH
                else -> Difference.SAME
            }
            Result(destination, now, old, difference)
        }
    }
}
