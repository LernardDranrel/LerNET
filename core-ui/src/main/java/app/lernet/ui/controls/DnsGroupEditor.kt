package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.DnsGroupMode
import app.lernet.engine.compile.DnsGroupOptions
import app.lernet.engine.compile.DnsGroupPlan
import app.lernet.engine.compile.DnsServerDraft

internal val DnsGroupMode.title get() = when (this) {
    DnsGroupMode.STABLE -> "До первого сбоя"
    DnsGroupMode.FASTEST -> "По скорости"
    DnsGroupMode.PARALLEL -> "Параллельно"
}

private val DnsGroupMode.description get() = when (this) {
    DnsGroupMode.STABLE -> "Ядро выбирает один из доступных серверов и держится за него, пока он отвечает."
    DnsGroupMode.FASTEST -> "Для сравнения одно имя может уйти сразу нескольким серверам. Следующие запросы получит победитель."
    DnsGroupMode.PARALLEL -> "Запросы вне кеша уходят сразу всем доступным серверам. Ядро берёт первый успешный ответ."
}

/** The group is inert until the user accepts it in the draft and saves the parent profile. */
@Composable
internal fun DnsGroupEditor(plan: DnsGroupPlan, close: () -> Unit, commit: (List<DnsServerDraft>) -> Unit) {
    val source = plan.original
    val known = DnsGroupMode.read(source?.mode.orEmpty())
    var mode by rememberSaveable { mutableStateOf(known ?: DnsGroupMode.STABLE) }
    var primary by rememberSaveable { mutableStateOf(plan.target?.primary == true) }
    var chosen by rememberSaveable { mutableStateOf(plan.selected.toIntArray()) }
    var query by remember { mutableStateOf("") }
    var timing by rememberSaveable { mutableStateOf(false) }
    var repairs by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var errors by rememberSaveable { mutableStateOf<String?>(null) }
    var wins by rememberSaveable { mutableStateOf<String?>(null) }
    val fast = mode == DnsGroupMode.FASTEST
    val repairNeeded = plan.missing != 0 || known == null
    val validTiming = timingsValid(errors, wins, fast)
    val available = remember(plan) { plan.pool.filter(plan::allowed).mapTo(hashSetOf()) { it.index } }
    val ready = membersValid(chosen, available, repairNeeded, repairs) && validTiming
    val members = remember(plan, query) { plan.visible(query) }
    InstrumentDialog(
        close, title = { Text("Группа DNS · " + chosen.size) }, text = {
            DialogList(
                Modifier.fillMaxWidth().heightIn(max = 630.dp).testTag("dns_group_body"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { GroupMode(mode) { mode = it } }
                if (repairNeeded) {
                    repairOptions(plan, known == null, showAll, { showAll = !showAll }, repairs) { repairs = it }
                }
                if (plan.target?.primary != true) {
                    item {
                        InstrumentCheckLine("Сделать основным DNS", primary, modifier = Modifier.testTag("dns_group_primary")) {
                            primary = it
                        }
                    }
                }
                item { MemberSearch(plan.pool.size, chosen.size, query) { query = it } }
                if (members.isEmpty()) item { Text(if (plan.pool.isEmpty()) "Сначала добавьте DNS-сервер." else "Совпадений нет") }
                items(members, key = { it.value.index }) { (order, row) ->
                    GroupMember(row, order, plan.allowed(row), chosen) { chosen = it }
                }
                item { TimingKey(validTiming, fast, timing) { timing = !timing } }
                if (timing) {
                    item {
                        GroupSeconds("После ошибки", "dns_group_errors", 120, source?.errorTtl.orEmpty(), errors) { errors = it }
                    }
                    if (fast) {
                        item {
                            GroupSeconds("После быстрого ответа", "dns_group_wins", 300, source?.winTtl.orEmpty(), wins) { wins = it }
                        }
                    }
                }
            }
        }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("dns_group_cancel")) { Text("Отмена") } },
        confirmButton = {
            InstrumentCommand({
                if (ready) {
                    commit(
                        plan.commit(
                            chosen.toList(), mode, primary, wire(errors, source?.errorTtl),
                            wire(wins.takeIf { fast }, source?.winTtl)
                        )
                    )
                }
            }, Modifier.testTag("dns_group_apply"), enabled = ready) { Text("В черновик") }
        }
    )
}

private fun timingsValid(errors: String?, wins: String?, fast: Boolean) = validSeconds(errors) && (!fast || validSeconds(wins))

private fun membersValid(chosen: IntArray, available: Set<Int>, repairNeeded: Boolean, repairs: Boolean) =
    chosen.size in 1..DnsGroupOptions.LIMIT && chosen.all { it in available } && (!repairNeeded || repairs)

@Composable
private fun GroupMode(mode: DnsGroupMode, change: (DnsGroupMode) -> Unit) {
    InstrumentSelector("Как выбирать ответ", mode, DnsGroupMode.entries, { it.title }, change, "dns_group_mode")
    Text(
        mode.description, Modifier.padding(top = 7.dp), style = MaterialTheme.typography.bodySmall,
        color = if (mode == DnsGroupMode.STABLE) LightGuide.muted else LightGuide.warning
    )
}

private fun LazyListScope.repairOptions(
    plan: DnsGroupPlan,
    unknownMode: Boolean,
    showAll: Boolean,
    expand: () -> Unit,
    repairs: Boolean,
    accept: (Boolean) -> Unit,
) {
    item {
        val removed = if (plan.missing > 0) "Ссылок с ошибками · ${plan.missing}. " else ""
        val reset = if (unknownMode) "Исходный режим неизвестен. " else ""
        Text(removed + reset + "Оставим только выбранные серверы и режим.", color = LightGuide.problem)
    }
    items(if (showAll) plan.rejected else plan.rejected.take(3)) { entry ->
        val problem = when (entry.problem) {
            DnsGroupPlan.Problem.EMPTY -> "Пустая ссылка"
            DnsGroupPlan.Problem.NOT_FOUND -> "Нет такого сервера"
            DnsGroupPlan.Problem.CYCLE -> "Обратная зависимость"
            DnsGroupPlan.Problem.DUPLICATE -> "Сервер уже в группе"
            DnsGroupPlan.Problem.AMBIGUOUS -> "Несколько серверов с этим именем"
        }
        val name = entry.tag.take(64).filterNot(Char::isISOControl).trim()
        Text(if (name.isBlank()) problem else "$name · $problem", style = MaterialTheme.typography.bodyMedium)
    }
    if (plan.missing > 3) {
        item {
            InstrumentAuxKey(expand, Modifier.fillMaxWidth().testTag("dns_group_problems")) {
                Text(if (showAll) "Свернуть" else "Показать все ошибки · ${plan.missing}")
            }
        }
    }
    item {
        InstrumentCheckLine("Исправить в черновике", repairs, modifier = Modifier.testTag("dns_group_repair")) { accept(it) }
    }
}

private fun DnsGroupPlan.visible(query: String): List<IndexedValue<DnsServerDraft>> {
    val key = query.trim()
    return pool.withIndex().filter { (idx, row) ->
        key.isEmpty() || row.label(idx).contains(key, true) || row.summary().contains(key, true)
    }
}

@Composable
private fun MemberSearch(serverCount: Int, checked: Int, query: String, edit: (String) -> Unit) {
    GroupLegend("Серверы")
    if (serverCount > 6) {
        InstrumentSearch(
            query, edit, "Имя, адрес или протокол",
            Modifier.fillMaxWidth(), wellHeight = 46.dp, inputModifier = Modifier.testTag("dns_group_search")
        )
    }
    if (checked == 0) Text("Отметьте хотя бы один сервер.", style = MaterialTheme.typography.bodySmall)
    if (checked >= DnsGroupOptions.LIMIT) {
        Text("В группе до 64 серверов.", color = LightGuide.warning, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GroupMember(row: DnsServerDraft, order: Int, allowed: Boolean, chosen: IntArray, change: (IntArray) -> Unit) {
    val checked = row.index in chosen
    val hint = if (allowed) row.summary() else "Повтор имени или обратная зависимость"
    InstrumentCheckLine(
        row.label(order) + "\n" + hint,
        checked,
        Modifier.testTag("dns_member_" + row.index),
        enabled = allowed && (checked || chosen.size < DnsGroupOptions.LIMIT),
    ) { selected ->
        val members = if (selected) {
            (chosen + row.index).distinct().toIntArray()
        } else {
            chosen.filterNot { it == row.index }.toIntArray()
        }
        change(members)
    }
}

@Composable
private fun TimingKey(validTiming: Boolean, fast: Boolean, timing: Boolean, toggle: () -> Unit) {
    InstrumentJackRow(
        "Время учёта",
        when {
            !validTiming -> "Проверьте срок в секундах"
            fast -> "Как долго помнить ошибки и быстрые ответы"
            else -> "Как долго помнить ошибки"
        },
        if (timing) "Свернуть" else "Изменить", toggle,
        Modifier.testTag("dns_group_times"), valueColor = if (validTiming) LightGuide.muted else LightGuide.problem
    )
}

private fun validSeconds(value: String?) = value == null || value.isEmpty() || value.toIntOrNull() in 1..Int.MAX_VALUE
private fun wire(seconds: String?, original: String?) = when (seconds) {
    null -> original.orEmpty()
    "" -> ""
    else -> original?.takeIf { DnsGroupOptions.wholeSeconds(it) == seconds.toInt() } ?: (seconds.toInt().toString() + "s")
}

@Composable
private fun GroupSeconds(title: String, tag: String, default: Int, imported: String, seconds: String?, set: (String?) -> Unit) {
    val target = remember { BringIntoViewRequester() }
    var reveal by remember { mutableStateOf(false) }
    LaunchedEffect(reveal) {
        if (reveal) {
            // The compact row may have been the last visible item before expansion.
            withFrameNanos { }
            target.bringIntoView()
            reveal = false
        }
    }
    InstrumentPlate(Modifier.bringIntoViewRequester(target)) {
        val custom = imported.takeIf { it.isNotBlank() }
        var expanded by rememberSaveable(tag, imported) { mutableStateOf(false) }
        val converted = remember(imported) { DnsGroupOptions.wholeSeconds(imported)?.toString() }
        val value = seconds ?: converted.orEmpty()
        if (!expanded && seconds == null && custom != null && imported != converted?.plus("s")) {
            InstrumentJackRow(
                title, "Из конфига · " + custom.take(32), "Изменить",
                {
                    expanded = true
                    reveal = true
                }, Modifier.testTag(tag + "_edit")
            )
        } else {
            val keepOriginal = seconds == null && custom != null && converted == null
            SecondsInput(title, tag, default, value, imported.takeIf { keepOriginal }, set)
        }
        if ((seconds != null || expanded) && custom != null) {
            InstrumentAuxKey({
                set(null)
                expanded = false
            }, Modifier.fillMaxWidth().testTag(tag + "_reset")) {
                Text("Как в конфиге")
            }
        }
    }
}

@Composable
private fun SecondsInput(
    title: String,
    tag: String,
    default: Int,
    value: String,
    imported: String?,
    set: (String?) -> Unit,
) {
    val keepOriginal = imported != null
    InstrumentNumberField(
        title,
        value,
        set,
        NumberFormatSpec(
            1..Int.MAX_VALUE,
            initial = default,
            unit = "с",
            blank = if (!keepOriginal) BlankNumber.DEFAULT else BlankNumber.REQUIRED,
        ),
        modifier = Modifier.testTag(tag),
        presentation = NumberPresentation(
            error = when {
                validSeconds(value) -> null
                value.toIntOrNull() == 0 -> "От 1 секунды. Очистите поле для значения по умолчанию."
                else -> "Слишком большой срок. Укажите меньше секунд."
            },
            hint = "По умолчанию · $default с",
            emptyPrompt = if (imported != null) "Пока поле пустое, останется ${imported.take(32)}" else null,
        ),
    )
    if (keepOriginal) {
        InstrumentAuxKey({ set("") }, Modifier.fillMaxWidth().testTag(tag + "_default")) {
            Text("По умолчанию · $default с")
        }
    }
}
