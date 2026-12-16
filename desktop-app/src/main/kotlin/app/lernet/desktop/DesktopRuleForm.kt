package app.lernet.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.expert.ExpertSelect
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.ConditionCircuit
import app.lernet.ui.controls.ConnectionNetworkEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.NamedConnectionField
import app.lernet.ui.controls.RouteCountryEditor
import app.lernet.ui.controls.RouteOutcomeDialog
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.RouteParentPicker
import app.lernet.ui.controls.RoutePatternEditor
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.controls.TabOptions

@Composable
internal fun RouteRuleEditor(
    draft: StoredRule,
    rules: List<StoredRule>,
    newOtherwise: Boolean,
    onClose: () -> Unit,
    onSave: (StoredRule) -> Unit,
    extraChannels: Set<String> = emptySet(),
    onReplace: ((StoredRule, Boolean) -> Unit)? = null
) {
    val fields = rememberRuleFields(draft, rules)
    val form = DesktopRuleForm(draft, rules, newOtherwise, onSave, extraChannels, onReplace, fields)
    form.Editor(onClose)
}

private class RuleFields(
    val title: MutableState<String>,
    val parentId: MutableState<String?>,
    val priority: MutableState<Int>,
    val conditions: MutableState<RuleConditions>,
    val action: MutableState<String>,
    val namedPipe: MutableState<Boolean>,
    val pipeName: MutableState<String>,
    val terminal: MutableState<Boolean>,
    val pending: MutableState<StoredRule?>,
)

@Composable
private fun rememberRuleFields(draft: StoredRule, rules: List<StoredRule>) = RuleFields(
    title = rememberSaveable(draft.id) { mutableStateOf(draft.title) },
    parentId = rememberSaveable(draft.id) { mutableStateOf(draft.parentId) },
    priority = rememberSaveable(draft.id) { mutableIntStateOf(draft.sortIndex) },
    conditions = rememberSaveable(draft.id, stateSaver = routeEditorStateSaver<RuleConditions>()) {
        mutableStateOf(
            draft.shownConditions()
        )
    },
    action = rememberSaveable(draft.id) { mutableStateOf(draft.action.uppercase()) },
    namedPipe = rememberSaveable(draft.id) { mutableStateOf(draft.pipeName.isNotBlank()) },
    pipeName = rememberSaveable(draft.id) { mutableStateOf(draft.pipeName) },
    terminal = rememberSaveable(draft.id) { mutableStateOf(false) },
    pending = remember(draft, rules) { mutableStateOf<StoredRule?>(null) },
)

private class DesktopRuleForm(
    val draft: StoredRule,
    val rules: List<StoredRule>,
    newOtherwise: Boolean,
    val onSave: (StoredRule) -> Unit,
    val extraChannels: Set<String>,
    val onReplace: ((StoredRule, Boolean) -> Unit)?,
    fields: RuleFields,
) {
    var title by fields.title
    var parentId by fields.parentId
    var priority by fields.priority
    var conditions by fields.conditions
    var action by fields.action
    var namedPipe by fields.namedPipe
    var pipeName by fields.pipeName
    var terminal by fields.terminal
    var pending by fields.pending
    val wasElse = newOtherwise || rules.firstOrNull { it.id == draft.id }?.let(DesktopRouteTree::isElse) == true
    val currentRule = draft.copy(parentId = parentId, blocksJson = ConditionCodec.encode(conditions))
    val platformNote = DesktopRouteTree.platformNote(currentRule, rules.filterNot { it.id == draft.id } + currentRule)
    val hasChildren = rules.any { it.parentId == draft.id }
    val replacing = terminal && hasChildren && onReplace != null
    val branching = hasChildren && !replacing
    val maxPriority = rules.count {
        it.profileId == draft.profileId && it.parentId == parentId && it.id != draft.id && !DesktopRouteTree.isElse(it)
    }
    val conditionErrors = if (wasElse) emptyList() else RouteCompiler.validateConditions(draft.id, conditions).map { it.message }
    val complete = wasElse || conditions.blocks.isNotEmpty() && conditions.blocks.all { it.filled() }
    val valid = conditionErrors.isEmpty() &&
        complete &&
        (branching || action != "PROXY" || !namedPipe || pipeName.trim().isNotBlank())

    fun save() {
        val next = draft.copy(
            title = title.trim(), parentId = parentId, sortIndex = priority.coerceIn(0, maxPriority),
            action = action, pipeName = if (!branching && action == "PROXY" && namedPipe) pipeName.trim() else ""
        )
        val updated = if (wasElse || conditions == draft.shownConditions()) {
            next
        } else {
            val flat = ConditionCodec.project(conditions)
            next.copy(
                join = conditions.join.name, domains = flat.domains, domainSuffixes = flat.domainSuffixes,
                cidrs = flat.ipCidrs, countries = flat.geoip, processes = flat.processes, apps = flat.apps,
                blocksJson = ConditionCodec.encode(conditions)
            )
        }
        if (replacing || draft.pipeName.isNotBlank() && updated.pipeName.isBlank()) pending = updated else onSave(updated)
    }

    val modified = replacing ||
        title != draft.title ||
        parentId != draft.parentId ||
        priority != draft.sortIndex ||
        conditions != draft.shownConditions() ||
        !action.equals(draft.action, true) ||
        namedPipe != draft.pipeName.isNotBlank() ||
        pipeName != draft.pipeName
}

@Composable
private fun DesktopRuleForm.Editor(onClose: () -> Unit) {
    RouteEditorModal(
        if (wasElse) "Ветка ИНАЧЕ" else "Правило",
        onClose,
        RouteCommit(
            ::save,
            canSave = valid,
            saveText = "В черновик",
            modified = modified,
            pending = pending != null,
        ),
    ) {
        NameAndParent()
        Conditions()
        Destination()
    }
    pending?.let { next ->
        val count = if (replacing) descendants(rules, draft.id).size else 0
        RouteOutcomeDialog(
            displayTitle(draft), actionLabelDesktop(next), count,
            draft.pipeName, dismiss = { pending = null }
        ) { keep ->
            pending = null
            if (replacing) requireNotNull(onReplace)(next, keep) else onSave(next)
        }
    }
}

@Composable
private fun DesktopRuleForm.NameAndParent() {
    InstrumentField(
        title,
        { title = it },
        modifier = Modifier.fillMaxWidth().testTag("route_title"),
        input = FieldInput(singleLine = true),
        content = FieldContent(label = { Text("Название") }),
    )
    if (platformNote != null) Text(platformNote, color = routeMuted, fontSize = 12.sp)
    RouteParentPicker(draft.id, parentId, ruleBreadcrumb(parentId, rules), !wasElse, catalog = {
        rules.filter { it.profileId == draft.profileId }.map { candidate ->
            RouteParent(
                candidate.id, candidate.parentId, candidate.sortIndex, displayTitle(candidate),
                DesktopRouteTree.isElse(candidate), candidate.shownConditions(), enabled = candidate.enabled
            )
        }
    }) { parent ->
        parentId = parent
        priority = rules.count {
            it.profileId == draft.profileId && it.parentId == parent && it.id != draft.id && !DesktopRouteTree.isElse(it)
        }
    }
    if (!wasElse) {
        Text(
            "Приоритет ${priority.coerceIn(0, maxPriority) + 1} · " +
                "порядок можно изменить в действиях правила или перетаскиванием в списке",
            color = routeMuted, fontSize = 12.sp
        )
    }
}

@Composable
private fun DesktopRuleForm.Conditions() {
    if (!wasElse) {
        val destination = when {
            branching -> "Дочерние правила"
            action == "PROXY" && namedPipe && pipeName.isNotBlank() -> pipeName
            else -> actionLabelDesktop(action)
        }
        RouteConditionsEditor(
            conditions, { conditions = it }, ConditionKind.entries.filterNot { it == ConditionKind.APP },
            destination = destination
        )
        if (!complete || conditionErrors.isNotEmpty()) {
            Text(
                conditionErrors.joinToString("\n").ifBlank { "Добавьте хотя бы одно значение в каждый блок условия." },
                color = routeRed,
                fontSize = 12.sp
            )
        }
    } else {
        Text("Правило срабатывает, когда ни одно предыдущее правило этого уровня не подошло.", color = routeMuted)
    }
}

@Composable
private fun DesktopRuleForm.Destination() {
    if (hasChildren && onReplace != null) {
        InstrumentAuxKey({ terminal = !terminal }, Modifier.fillMaxWidth().testTag("route_convert_branch")) {
            Text(if (replacing) "Оставить вложенные правила" else "Превратить в конечное правило")
        }
    }
    if (branching) {
        Text("ВЛОЖЕННЫЕ ПРАВИЛА", color = routeBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Этот блок проверяет условие. Действие задают его дочерние правила, включая обязательное «Иначе».",
            color = routeMuted,
            fontSize = 12.sp
        )
    } else {
        Text("ДЕЙСТВИЕ", color = routeMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val outcomes = basicDesktopActions(draft.action.equals("BLOCK", ignoreCase = true))
        InstrumentTabs(
            outcomes,
            action,
            { actionLabelDesktop(it) },
            { action = it },
            options = TabOptions(tag = { "route_outcome_" + it.lowercase() }),
        )
        if (action == "BLOCK") {
            Text(BASIC_BLOCK_EXPERT_ONLY, color = routeAmber, fontSize = 12.sp)
        }
        if (action == "PROXY") {
            InstrumentTabs(
                listOf(false, true),
                namedPipe,
                { if (it) "Другой канал" else "Основной канал" },
                { namedPipe = it },
                options = TabOptions(tag = { if (it) "route_mode_NAMED" else "route_mode_AUTO" }),
            )
            if (namedPipe) {
                NamedConnectionField(
                    pipeName, { pipeName = it },
                    remember(rules, extraChannels) { (namedChannelSources(rules, draft.profileId).keys + extraChannels).toList() }
                )
            }
        }
    }
}

@Composable
internal fun RouteConditionsEditor(
    conditions: RuleConditions,
    onChange: (RuleConditions) -> Unit,
    kinds: List<ConditionKind>,
    exactProgramByDefault: Boolean = false,
    destination: String = "Действие правила",
) {
    ConditionCircuit(conditions, destination, onChange) { index, block ->
        RouteConditionBlockEditor(block, onChange = { next ->
            onChange(conditions.copy(blocks = conditions.blocks.toMutableList().also { it[index] = next }))
        }, onRemove = {
            onChange(conditions.copy(blocks = conditions.blocks.filterIndexed { i, _ -> i != index }))
        }, exactProgramByDefault = exactProgramByDefault)
    }
    ExpertSelect<ConditionKind?>(
        "Добавить условие",
        listOf(null to "Выбери тип") + kinds.map { it to conditionKindTitle(it) },
        null,
        tag = "route_add_kind"
    ) { kind ->
        if (kind != null) {
            onChange(
                conditions.copy(
                    blocks = conditions.blocks + ConditionBlock(
                        kind,
                        if (kind == ConditionKind.PRIVATE) listOf("private") else emptyList()
                    )
                )
            )
        }
    }
}

private fun conditionKindTitle(kind: ConditionKind): String = when (kind) {
    ConditionKind.DOMAIN -> "Домены"
    ConditionKind.GEOIP -> "Страны"
    ConditionKind.PRIVATE -> "Частные сети"
    ConditionKind.CIDR -> "IP / CIDR"
    ConditionKind.PORT -> "Порт назначения"
    ConditionKind.NETWORK -> "TCP, UDP или ICMP"
    ConditionKind.PROCESS -> "Windows-процессы"
    ConditionKind.APP -> "Android-приложения"
    ConditionKind.CONNECTION_NETWORK -> "Сеть подключения"
}

@Composable
internal fun RouteConditionBlockEditor(
    block: ConditionBlock,
    onChange: (ConditionBlock) -> Unit,
    onRemove: () -> Unit,
    exactProgramByDefault: Boolean = false,
) {
    var processPicker by remember { mutableStateOf(false) }
    Surface(color = routeCard, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, routeBorder)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(conditionKindTitle(block.kind), color = routeText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                InstrumentIconKey(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                    KeyIcon(
                        KeyGlyph.Close,
                        description = "Удалить блок «" + conditionKindTitle(block.kind) + "»", tint = routeRed
                    )
                }
            }
            when (block.kind) {
                ConditionKind.CIDR, ConditionKind.PORT, ConditionKind.NETWORK ->
                    RouteValueEditor(block, onChange)
                ConditionKind.CONNECTION_NETWORK -> ConnectionNetworkEditor(block.connection) {
                    onChange(block.copy(connection = it))
                }
                ConditionKind.GEOIP, ConditionKind.PRIVATE -> RouteCountryEditor(block, onChange)
                ConditionKind.DOMAIN, ConditionKind.APP, ConditionKind.PROCESS -> {
                    if (block.kind == ConditionKind.APP) {
                        Text(
                            "Эта ветка и её дочерние правила действуют только на Android. Условия сохранятся при переносе.",
                            color = routeMuted, fontSize = 12.sp
                        )
                    }
                    if (block.kind == ConditionKind.PROCESS) {
                        InstrumentAuxKey(
                            onClick = { processPicker = true },
                            modifier = Modifier.fillMaxWidth().testTag("route_process_pick")
                        ) {
                            Text("Выбрать программу")
                        }
                    }
                    RoutePatternEditor(block, onChange)
                }
            }
        }
    }
    if (processPicker) {
        WindowsProgramPicker(block.values, exactProgramByDefault, { processPicker = false }) {
            if (block.values != it) onChange(block.withReviewedPatterns(it))
            processPicker = false
        }
    }
}

private fun ruleBreadcrumb(parentId: String?, rules: List<StoredRule>): String {
    val byId = rules.associateBy { it.id }
    val visited = mutableSetOf<String>()
    var current = parentId
    val reversed = mutableListOf<String>()
    while (current != null && visited.add(current)) {
        val rule = byId[current] ?: break
        reversed += displayTitle(rule)
        current = rule.parentId
    }
    reversed += when (current) {
        null -> "Корень схемы"
        RouteTree.ORPHAN -> "Вне схемы"
        else -> "Неизвестный родитель"
    }
    return reversed.asReversed().joinToString("  ›  ")
}
