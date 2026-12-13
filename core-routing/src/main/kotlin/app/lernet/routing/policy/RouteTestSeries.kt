package app.lernet.routing.policy

/** A short, local replay of user-supplied destinations against one compiled draft. */
object RouteTestSeries {
    const val LIMIT = 32
    const val MAX_CHARS = 9_000

    data class Destination(val label: String, val input: PolicySimulationInput)
    data class Draft(val rows: List<Destination> = emptyList(), val error: String? = null)
    enum class Difference { FIRST, SAME, EXIT, PATH, EVIDENCE }
    data class Result(
        val destination: Destination, val preview: PolicyRoutePreview,
        val previous: PolicyRoutePreview?, val difference: Difference,
    ) {
        val changed: Boolean get() = difference != Difference.FIRST && difference != Difference.SAME
    }

    /** Ports are always explicit. Unbracketed IPv6 is one literal, including the last group. */
    fun parse(text: String, common: PolicySimulationInput): Draft {
        if (text.length > MAX_CHARS) return Draft(error = "Слишком длинный список. Оставьте до $LIMIT адресов.")
        val rows = mutableListOf<Destination>()
        for ((index, line) in text.lineSequence().withIndex()) {
            val label = line.trim()
            if (label.isEmpty()) continue
            if (rows.size >= LIMIT) return Draft(error = "За один раз можно проверить до $LIMIT адресов.")
            val number = index + 1
            val bracketed = label.startsWith('[')
            val host = when {
                bracketed -> label.substringAfter('[').substringBefore(']')
                label.count { it == ':' } == 1 -> label.substringBefore(':')
                else -> label
            }
            val address = PolicyDestinationAddress.normalize(host)?.removeSuffix(".")
            if (address == null || (bracketed && (':' !in host || ']' !in label))) {
                return Draft(error = "Строка $number. Нужен домен или IP без схемы и пути.")
            }
            val suffix = label.drop(host.length + if (bracketed) 2 else 0)
            val port = if (suffix.isEmpty()) null else {
                val value = suffix.drop(1)
                if (suffix.first() != ':' || value.length !in 1..5 || value.any { it !in '0'..'9' } ||
                    value.toInt() !in 1..65535
                ) return Draft(error = "Строка $number. Порт указывается после двоеточия, от 1 до 65535.")
                value.toInt()
            }
            val literal = ':' in address || address.all { it.isDigit() || it == '.' }
            rows += Destination(label, common.copy(domain = address.takeUnless { literal },
                destinationIp = address.takeIf { literal }, destinationPort = port))
        }
        // Keep the original country-only and network-only probe available.
        if (rows.isEmpty()) rows += Destination("Без адреса", common)
        return Draft(rows)
    }

    fun run(program: PolicyProgram, draft: Draft, last: Map<PolicySimulationInput, PolicyRoutePreview>): List<Result> {
        require(draft.error == null && draft.rows.size in 1..LIMIT)
        return draft.rows.map { destination ->
            val old = last[destination.input]
            val now = PolicyFlowMatcher.preview(program, destination.input)
            val difference = when {
                old == null -> Difference.FIRST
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
