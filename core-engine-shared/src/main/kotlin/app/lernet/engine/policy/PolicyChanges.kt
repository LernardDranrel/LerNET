package app.lernet.engine.policy

import app.lernet.config.redact.SecretRedactor
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.ExitLifecyclePolicy
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.routing.policy.normalized

/**
 * A local review of edits, never a claim that a packet was observed. No entry holds a policy,
 * outbound, subscription address, device identifier, executable path or raw condition list.
 */
class PolicyChanges private constructor(
    val entries: List<Entry>,
    val fromRevision: Long,
    val toRevision: Long,
) {
    class Entry(
        val subject: String,
        val details: List<String>,
        val reviewProtection: Boolean,
        val presentationOnly: Boolean,
    ) {
        fun matches(query: String): Boolean = subject.contains(query, true) || details.any { it.contains(query, true) }
        override fun toString() = "Change(reviewProtection=$reviewProtection, presentationOnly=$presentationOnly)"
    }

    val attention = entries.count { it.reviewProtection }
    val presentationOnly = entries.isNotEmpty() && entries.all { it.presentationOnly }
    override fun toString() = "PolicyChanges($fromRevision -> $toRevision, entries=${entries.size}, attention=$attention)"

    companion object {
        fun compare(
            before: NetworkPolicy,
            after: NetworkPolicy,
            profile: (String) -> String? = { null },
            folder: (String) -> String? = { null },
        ): PolicyChanges {
            val review = Review(profile, folder)
            review.compare(before, after)
            return PolicyChanges(
                review.entries.sortedWith(compareBy<Entry>({ !it.reviewProtection }, { it.presentationOnly })),
                before.revision, after.revision
            )
        }
    }

    private class Review(val profile: (String) -> String?, val folder: (String) -> String?) {
        val entries = mutableListOf<Entry>()
        private fun add(subject: String, lines: List<String>, attention: Boolean = false, appearance: Boolean = false) {
            if (lines.isNotEmpty()) entries += Entry(subject, lines, attention, appearance)
        }

        private val unsafe = Regex("""(?i)://|[@{}]|(?:pass(?:word)?|пароль|secret|auth|token|key|sid)\s*[:=]""")
        private fun label(raw: String?, fallback: String): String {
            val value = raw?.trim()?.takeIf { it.isNotBlank() && it.length <= 120 } ?: return fallback
            if (unsafe.containsMatchIn(value) || value.any(Char::isISOControl)) return fallback
            return SecretRedactor.redact(value).takeUnless { it.contains("***") } ?: fallback
        }
        private fun cassette(id: String) = label(profile(id), "Кассета")
        private fun directory(id: String) = label(folder(id), "Папка")
        private fun scope(value: PolicyScope) = when (value) {
            PolicyScope.Device -> "Устройство"
            is PolicyScope.Profile -> "Конфиг · " + cassette(value.id)
            is PolicyScope.Folder -> "Папка · " + directory(value.id)
        }

        private fun target(value: PolicyTarget, channels: Map<String, PolicyChannel>) = when (value) {
            PolicyTarget.Direct -> "напрямую"
            PolicyTarget.Block -> "запрет"
            PolicyTarget.CurrentExit -> "текущий выход"
            is PolicyTarget.Profile -> "конфиг «${cassette(value.id)}»"
            is PolicyTarget.Folder -> "папка «${directory(value.id)}»"
            is PolicyTarget.Channel -> "канал «${label(channels[value.id]?.name, "без названия")}»"
        }
        private fun PolicyTarget.bypass() = this == PolicyTarget.Direct ||
            this is PolicyTarget.Profile && fallback == UnavailableFallback.DIRECT ||
            this is PolicyTarget.Folder && fallback == UnavailableFallback.DIRECT

        private fun PolicyTarget.scope() = when (this) {
            is PolicyTarget.Profile -> routeScope
            is PolicyTarget.Folder -> routeScope
            else -> null
        }
        private fun PolicyTarget.fallbackName() = when (this) {
            is PolicyTarget.Profile -> fallback
            is PolicyTarget.Folder -> fallback
            else -> null
        }?.let { if (it == UnavailableFallback.DIRECT) "напрямую" else "запрет" }

        private fun change(what: String, a: Any?, b: Any?): String =
            "$what · ${a ?: "—"} → ${b ?: "—"}"

        private fun MutableList<String>.targets(a: PolicyTarget?, b: PolicyTarget?) {
            if (a == b) return
            val left = a?.let { target(it, oldChannels) }
            val right = b?.let { target(it, newChannels) }
            if (left != right) add(change("Выход", left, right))
            if (a?.scope() != b?.scope()) add(if (b?.scope() == null) "Убрана вложенная схема" else "Изменён вход во вложенную схему")
            if (a?.fallbackName() != b?.fallbackName() && b?.fallbackName() != null) {
                add(change("Если выход недоступен", a?.fallbackName(), b.fallbackName()))
            }
            if (left == right && a?.scope() == b?.scope() && a?.fallbackName() == b?.fallbackName()) {
                add("Другой выход с таким же названием")
            }
        }

        private fun condition(block: ConditionBlock): String {
            val caption = when (block.kind) {
                ConditionKind.DOMAIN -> "домен"
                ConditionKind.CIDR -> "адрес"
                ConditionKind.GEOIP -> "страна"
                ConditionKind.PRIVATE -> "локальная сеть"
                ConditionKind.APP -> "приложение"
                ConditionKind.PROCESS -> "процесс"
                ConditionKind.CONNECTION_NETWORK -> "сеть устройства"
                ConditionKind.NETWORK -> "транспорт"
                ConditionKind.PORT -> "порт"
            }
            val sample = when (block.kind) {
                ConditionKind.PORT -> block.displayValues().take(3).filter { it.length <= 12 && it.all { c -> c in "0123456789!–-:" } }
                ConditionKind.NETWORK -> block.displayValues().take(3).filter { it.removePrefix("!") in setOf("TCP", "UDP", "ICMP") }
                else -> emptyList()
            }
            return when {
                sample.isNotEmpty() -> "$caption ${sample.joinToString(", ")}" + if (block.values.size > sample.size) "…" else ""
                block.values.size > 1 -> "$caption ×${block.values.size}"
                else -> caption
            }
        }
        private fun conditions(value: RuleConditions): String {
            if (value.blocks.isEmpty()) return "без условия"
            val join = if (value.join == MatchJoin.AND) " И " else " ИЛИ "
            return value.blocks.joinToString(join, limit = 5, truncated = "…", transform = ::condition)
        }
        private fun toggle(value: Boolean?) = value?.let { if (it) "вкл" else "выкл" }
        private fun duration(ms: Long): String = when {
            ms > 0 && ms % 60_000L == 0L -> "${ms / 60_000} мин"
            ms % 1_000L == 0L -> "${ms / 1_000} с"
            else -> "$ms мс"
        }

        private fun MutableList<String>.lifecycle(a: ExitLifecyclePolicy?, b: ExitLifecyclePolicy?) {
            if (a == b) return
            val old = a ?: ExitLifecyclePolicy()
            val now = b ?: ExitLifecyclePolicy()
            if (old.coldStart != now.coldStart) add(change("Сон до запроса", toggle(old.coldStart), toggle(now.coldStart)))
            if (old.idleTimeoutMs != now.idleTimeoutMs) add(change("Простой", duration(old.idleTimeoutMs), duration(now.idleTimeoutMs)))
            if (old.firstFlowTimeoutMs != now.firstFlowTimeoutMs) {
                add(change("Первый запрос", duration(old.firstFlowTimeoutMs), duration(now.firstFlowTimeoutMs)))
            }
            if (old.startupTimeoutMs != now.startupTimeoutMs) {
                add(change("Запуск", duration(old.startupTimeoutMs), duration(now.startupTimeoutMs)))
            }
            if (old.maxPendingFlows != now.maxPendingFlows) add(change("Очередь", old.maxPendingFlows, now.maxPendingFlows))
        }

        private var oldChannels = emptyMap<String, PolicyChannel>()
        private var newChannels = emptyMap<String, PolicyChannel>()

        fun compare(a: NetworkPolicy, b: NetworkPolicy) {
            if (a == b) return
            oldChannels = a.channels.associateBy { it.id }
            newChannels = b.channels.associateBy { it.id }
            if (a.schemaVersion != b.schemaVersion) add("Формат", listOf(change("Версия", a.schemaVersion, b.schemaVersion)))
            if (a.dns != b.dns) {
                fun dns(x: PolicyDnsSettings) = when {
                    x.mode == PolicyDnsMode.SYSTEM -> "системный"
                    x.isValid() -> x.server
                    else -> "адрес требует проверки"
                }
                add(
                    "DNS устройства",
                    listOf(
                        if (dns(a.dns) != dns(b.dns)) {
                            change("Сервер", dns(a.dns), dns(b.dns))
                        } else {
                            "Изменён сохранённый адрес DNS"
                        }
                    ),
                    attention = dns(a.dns) != dns(b.dns)
                )
            }
            val old = a.health
            val now = b.health
            if (old != now) {
                add(
                    "Проверка выходов",
                    buildList {
                        fun interval(v: PolicyHealthSettings) = duration(v.minimumIntervalMs) + " – " + duration(v.maximumIntervalMs)
                        if (interval(old) != interval(now)) add(change("Интервал", interval(old), interval(now)))
                        if (old.activeTimeoutMs != now.activeTimeoutMs) {
                            add(
                                change("Ждать ответ", duration(old.activeTimeoutMs), duration(now.activeTimeoutMs))
                            )
                        }
                        if (old.failedChecksBeforeRecovery != now.failedChecksBeforeRecovery) {
                            add(change("Сбоев до восстановления", old.failedChecksBeforeRecovery, now.failedChecksBeforeRecovery))
                        }
                    }
                )
            }
            val oldTrees = (listOf(a.device) + a.trees).associateBy { it.scope }
            val newTrees = (listOf(b.device) + b.trees).associateBy { it.scope }
            for (id in oldTrees.keys + newTrees.keys) tree(id, oldTrees[id], newTrees[id])
            for (id in oldChannels.keys + newChannels.keys) channel(oldChannels[id], newChannels[id])
            val oldFolders = a.folderPolicies.associateBy { it.folderId }
            val newFolders = b.folderPolicies.associateBy { it.folderId }
            for (id in oldFolders.keys + newFolders.keys) settings(id, oldFolders[id], newFolders[id])
            val oldProfiles = a.profilePolicies.associateBy { it.profileId }
            val newProfiles = b.profilePolicies.associateBy { it.profileId }
            for (id in oldProfiles.keys + newProfiles.keys) {
                if (oldProfiles[id] == newProfiles[id]) continue
                add(
                    "Конфиг · ${cassette(id)}",
                    buildList {
                        lifecycle(oldProfiles[id]?.lifecycle, newProfiles[id]?.lifecycle)
                        if (isEmpty()) add(if (id in newProfiles) "Сохранены настройки выхода" else "Возврат к общим настройкам")
                    }
                )
            }
        }

        private fun tree(id: PolicyScope, a: PolicyTree?, b: PolicyTree?) {
            if (a == b) return
            val place = scope(id)
            if (a == null || b == null || a.defaultTarget != b.defaultTarget) {
                val previous = a?.defaultTarget
                val next = b?.defaultTarget
                add(
                    "$place · по умолчанию",
                    buildList {
                        if (a == null) add("Добавлена схема")
                        if (b == null) add("Схема удалена")
                        targets(previous, next)
                    },
                    attention = (next?.bypass() == true && previous?.bypass() != true) ||
                        previous == PolicyTarget.Block || b == null
                )
            }
            val left = a?.nodes.orEmpty().associateBy { it.id }
            val right = b?.nodes.orEmpty().associateBy { it.id }
            val peers = left.keys.intersect(right.keys).filterTo(mutableSetOf()) { left[it]?.parentId == right[it]?.parentId }
            fun order(rows: Map<String, PolicyNode>) = buildMap<String, Int> {
                rows.values.filter { it.id in peers }.groupBy { it.parentId }.values.forEach { siblings ->
                    siblings.sortedWith(compareBy({ it.sortIndex }, { it.id })).forEachIndexed { index, node ->
                        put(node.id, index + 1)
                    }
                }
            }
            val oldOrder = order(left)
            val newOrder = order(right)

            // Removed/disabled parents can disable a protected descendant. Walk up iteratively,
            // including malformed and circular drafts, without relying on successful compilation.
            fun critical(rows: Map<String, PolicyNode>): Set<String> {
                val seen = hashSetOf<String>()
                rows.values.filter { it.protected || it.target == PolicyTarget.Block }.forEach { node ->
                    var cursor: PolicyNode? = node
                    while (cursor != null && seen.add(cursor.id)) cursor = cursor.parentId?.let(rows::get)
                }
                return seen
            }
            val guarded = critical(left)
            val moved = a?.positions.orEmpty() != b?.positions.orEmpty()
            var renumbered = false
            for ((index, key) in (left.keys + right.keys).withIndex()) {
                val prev = left[key]
                val next = right[key]
                val rank = key in peers && oldOrder[key] != newOrder[key]
                if (prev == next && !rank) continue
                val node = next ?: requireNotNull(prev)
                val title = label(node.title, if (node.otherwise) "Иначе" else "Правило ${index + 1}")
                val cosmetic = prev != null && next != null && !rank &&
                    prev.copy(title = next.title, sortIndex = next.sortIndex) == next
                if (cosmetic && prev.title == next.title) {
                    renumbered = true
                    continue
                }
                val detail = buildList {
                    when {
                        prev == null -> add("Добавлено · ${conditions(node.conditions)}")
                        next == null -> add("Удалено · ${conditions(node.conditions)}")
                        else -> {
                            if (prev.title != next.title) {
                                add(
                                    change("Название", label(prev.title, "без названия"), label(next.title, "без названия"))
                                )
                            }
                            if (prev.parentId != next.parentId) add("Другая родительская ветка")
                            if (rank) add(change("Очерёдность", oldOrder[key], newOrder[key]))
                            if (prev.otherwise != next.otherwise) {
                                add(
                                    if (next.otherwise) "Стало веткой «Иначе»" else "Проверяется по условию"
                                )
                            }
                            if (prev.conditions != next.conditions) {
                                val old = conditions(prev.conditions)
                                val now = conditions(next.conditions)
                                add(if (old == now) "Заменены значения · $now" else change("Условие", old, now))
                            }
                        }
                    }
                    if (prev?.enabled != next?.enabled && (next?.enabled == false || prev?.enabled == false && next != null)) {
                        add(if (next.enabled) "Включено" else "Выключено")
                    }
                    if (prev?.detached != next?.detached && next != null && (next.detached || prev != null)) {
                        add(if (next.detached) "Отсоединено от схемы" else "Присоединено к схеме")
                    }
                    if (prev?.protected == true && next?.protected != true) add("Убрана защита")
                    if (next?.protected == true && prev?.protected != true) add("Включена защита")
                    targets(prev?.target, next?.target)
                    if (prev?.redirect != next?.redirect) {
                        if (prev?.redirect?.address != next?.redirect?.address) {
                            add(if (next?.redirect?.address == null) "Убрана подмена адреса" else "Изменён адрес назначения")
                        }
                        val oldPort = prev?.redirect?.port
                        val newPort = next?.redirect?.port
                        if (oldPort != newPort) add(change("Порт назначения", oldPort, newPort))
                    }
                }
                val attention = (!cosmetic && key in guarded) ||
                    next?.target?.bypass() == true && (prev?.target?.bypass() != true || rank || prev.conditions != next.conditions) ||
                    next?.redirect != null && next.redirect != prev?.redirect
                add("$place · $title", detail, attention, cosmetic)
            }
            if (moved || renumbered) {
                add(
                    "$place · плата",
                    buildList {
                        if (moved) add("Изменено расположение модулей")
                        if (renumbered) add("Обновлены номера без перестановки соседних правил")
                    },
                    appearance = true
                )
            }
        }

        private fun channel(a: PolicyChannel?, b: PolicyChannel?) {
            if (a == b) return
            val channel = b ?: requireNotNull(a)
            add(
                "Канал · ${label(channel.name, "без названия")}",
                buildList {
                    if (a == null) add("Добавлен")
                    if (b == null) add("Удалён")
                    if (a != null && b != null && a.name != b.name) {
                        add(change("Название", label(a.name, "без названия"), label(b.name, "без названия")))
                    }
                    if (a?.owner != b?.owner) add(change("Владелец", a?.owner?.let(::scope), b?.owner?.let(::scope)))
                    targets(a?.target, b?.target)
                    lifecycle(a?.lifecycle, b?.lifecycle)
                },
                attention = b == null || b.target != a?.target && b.target.bypass(),
                appearance = b != null && a?.copy(name = b.name) == b
            )
        }

        private fun settings(id: String, a: FolderPolicy?, b: FolderPolicy?) {
            if (a == b) return
            val old = a ?: FolderPolicy(id)
            val now = b ?: FolderPolicy(id)
            fun strategy(v: FolderPolicy) = when (v.selection.normalized()) {
                FolderSelection.PREFERRED -> "предпочитаемый"
                FolderSelection.LATENCY_AT_SELECTION -> "по отклику при выборе"
                else -> "стабильный"
            }
            add(
                "Папка · ${directory(id)}",
                buildList {
                    if (strategy(old) != strategy(now)) add(change("Выбор", strategy(old), strategy(now)))
                    if (old.preferredProfileId != now.preferredProfileId) {
                        add(change("Предпочтение", old.preferredProfileId?.let(::cassette), now.preferredProfileId?.let(::cassette)))
                    }
                    if (old.autoSwap != now.autoSwap) add(change("Автосмена", toggle(old.autoSwap), toggle(now.autoSwap)))
                    if (old.freshnessMs != now.freshnessMs) add(change("Срок замера", duration(old.freshnessMs), duration(now.freshnessMs)))
                    if (old.cooldownMs != now.cooldownMs) add(change("Пауза", duration(old.cooldownMs), duration(now.cooldownMs)))
                    lifecycle(old.lifecycle, now.lifecycle)
                    if (isEmpty()) add(if (b == null) "Возврат к общим настройкам" else "Сохранены настройки папки")
                },
                attention = old.autoSwap && !now.autoSwap
            )
        }
    }
}
