package app.lernet.engine.boost

import app.lernet.config.model.BoostService
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Source rule sets watched by the native router. Updates apply only to new connections. */
internal class BoostAutoRoutes(private val plan: BoostAutoPlan) {
    // An automatic core restart can reuse the same files while starting a new observer.
    private val assignments = buildMap {
        for (exit in plan.exits) {
            for (domain in read(exit)) putIfAbsent(domain, exit.outboundTag)
        }
    }.toMutableMap()

    fun selected(domain: String): String? = assignments[domain]
    fun selections(): Map<String, String> = assignments.toMap()

    fun select(domain: String, candidate: String?): Boolean {
        val previous = assignments[domain]
        if (candidate == previous) return true
        val target = candidate?.let { tag -> plan.exits.firstOrNull { it.outboundTag == tag } ?: return false }
        val old = plan.exits.firstOrNull { it.outboundTag == previous }
        return move(domain, old, target)
    }

    private fun move(domain: String, old: BoostAutoExit?, target: BoostAutoExit?): Boolean {
        if (old != null) {
            if (!replace(old, domainsFor(old) - domain)) return false
            assignments.remove(domain)
        }
        if (target == null) return true
        if (replace(target, domainsFor(target) + domain)) {
            assignments[domain] = target.outboundTag
            return true
        }
        if (old != null && replace(old, domainsFor(old) + domain)) assignments[domain] = old.outboundTag
        return false
    }

    fun clear(): Boolean {
        var complete = true
        for (exit in plan.exits) {
            if (exit.outboundTag !in assignments.values) continue
            if (replace(exit, emptySet())) {
                assignments.values.removeAll { it == exit.outboundTag }
            } else {
                complete = false
            }
        }
        return complete
    }

    private fun domainsFor(exit: BoostAutoExit): Set<String> =
        assignments.filterValues { it == exit.outboundTag }.keys

    companion object {
        fun initialize(plan: BoostAutoPlan?): Boolean = plan?.exits.orEmpty().all { replace(it, emptySet()) }

        private fun read(exit: BoostAutoExit): List<String> = runCatching {
            val path = Paths.get(exit.file)
            if (Files.size(path) > 65_536) return emptyList()
            val document = Json.parseToJsonElement(String(Files.readAllBytes(path), Charsets.UTF_8)).jsonObject
            document.getValue("rules").jsonArray.flatMap { rule ->
                rule.jsonObject.getValue("domain").jsonArray.mapNotNull { BoostService.observedDomain(it.jsonPrimitive.content) }
            }
        }.getOrDefault(emptyList())

        private fun replace(exit: BoostAutoExit, domains: Set<String>): Boolean {
            try {
                val to = Paths.get(exit.file)
                Files.createDirectories(to.parent)
                val staged = Files.createTempFile(to.parent, ".boost-", ".tmp")
                try {
                    val content = buildJsonObject {
                        put("version", 3)
                        put(
                            "rules",
                            buildJsonArray {
                                if (domains.isNotEmpty()) {
                                    add(
                                        buildJsonObject {
                                            put("domain", buildJsonArray { domains.sorted().forEach { add(JsonPrimitive(it)) } })
                                        }
                                    )
                                }
                            }
                        )
                    }
                    Files.write(staged, content.toString().toByteArray(Charsets.UTF_8))
                    BoostFiles.publish(staged, to)
                } finally {
                    BoostFiles.discard(staged)
                }
                return true
            } catch (_: IOException) {
                return false
            } catch (_: SecurityException) {
                return false
            }
        }
    }
}
