package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DisplayNames
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

private fun PolicyTree.destinations(): List<RouteParent> {
    val index = nodes.associateBy { it.id }
    val active = mutableMapOf<String, Boolean>()
    fun available(rule: PolicyNode): Boolean {
        val ancestors = linkedSetOf<String>()
        var candidate = rule
        while (true) {
            val result = active[candidate.id] ?: when {
                !ancestors.add(candidate.id) || ancestors.size > RouteTree.MAX_DEPTH -> return false
                !candidate.enabled || candidate.detached -> false
                candidate.parentId == null -> true
                else -> {
                    candidate = index[candidate.parentId] ?: return false
                    continue
                }
            }
            ancestors.forEach { active[it] = result }
            return result
        }
    }
    return nodes.map { rule ->
        RouteParent(
            rule.id, rule.parentId, rule.sortIndex,
            if (rule.otherwise) "ИНАЧЕ" else rule.title.ifBlank { "Без названия" },
            rule.otherwise, rule.conditions, available(rule) && PolicyEditing.canAddChild(rule), rule.enabled
        )
    }
}

/** An unlinked root remembers its previous parent. A move reattaches the entire branch. */
@Composable
fun PolicyParentField(
    tree: PolicyTree,
    node: PolicyNode,
    editable: Boolean,
    change: (PolicyNode) -> Unit,
) {
    val rows = remember(tree) { tree.destinations() }
    val selected = if (node.detached) RouteTree.ORPHAN else node.parentId
    val path = remember(rows, node.id, selected) { RouteParents(rows, node.id).path(selected) }
    var explanation by remember(node.id) { mutableStateOf<Pair<PolicyTarget, String>?>(null) }
    RouteParentPicker(node.id, selected, path, editable && !node.otherwise, { rows }) { parent ->
        if (editable) {
            val moved = PolicyEditing.moveBranch(tree, node, parent)
            explanation = branchMoveNotice(node, moved)?.let { moved.target to it }
            change(moved)
        }
    }
    explanation?.takeIf {
        it.first == node.target
    }?.let { Text(it.second, style = MaterialTheme.typography.bodySmall, color = LightGuide.warning) }
    if (!node.otherwise) {
        InstrumentCheckLine(
            "Хранить отдельно от дерева",
            node.detached,
            Modifier.testTag("expert_branch_detached"),
            enabled = editable,
        ) { detached ->
            if (editable) change(if (detached) node.copy(detached = true) else PolicyEditing.moveBranch(tree, node, node.parentId))
        }
        if (node.detached) {
            Text(
                "Ветка и вложенные правила не выполняются. Выберите родителя, чтобы вернуть их в схему.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
        }
    }
}

private fun branchMoveNotice(previous: PolicyNode, moved: PolicyNode): String? = when {
    previous.target == PolicyTarget.Direct && moved.target == PolicyTarget.Block ->
        "Родитель запрещает прямой выход. Пока выбран запрет трафика. Можно выбрать VPN или прокси."
    previous.target != moved.target -> "Для защищённой ветки отключён запасной выход напрямую."
    !previous.protected && moved.protected -> "Запрет прямого выхода сохранён. Теперь он действует на самой ветке."
    else -> null
}

data class PolicyOwner(
    val scope: PolicyScope,
    val name: String,
    val folder: PolicyScope.Folder? = null,
    val suggestedTree: PolicyScope = scope,
)

/** Stable order and distinct labels for duplicate cassette and folder names. */
class PolicyOwners(entries: List<PolicyOwner>, extra: List<PolicyScope> = emptyList()) {
    private val available = entries.mapTo(hashSetOf()) { it.scope }
    private val rows = buildList {
        val members = entries.filter { it.folder != null }.groupBy { it.folder }
        add(PolicyOwner(PolicyScope.Device, "Всё устройство"))
        entries.forEach { folder ->
            val owner = folder.scope as? PolicyScope.Folder ?: return@forEach
            add(folder)
            addAll(members[owner].orEmpty())
        }
        addAll(entries)
        extra.forEach { add(PolicyOwner(it, "Недоступно")) }
    }.distinctBy { it.scope }
    private val index = rows.associateBy { it.scope }
    val scopes = rows.map { it.scope }
    private val names = DisplayNames.siblings(
        rows, { it.scope::class to it.folder }, PolicyOwner::scope, PolicyOwner::name,
    )
    fun name(scope: PolicyScope): String {
        val label = names[scope].orEmpty().ifBlank { "Недоступно" }
        return when (scope) {
            PolicyScope.Device -> "Всё устройство"
            is PolicyScope.Folder -> "Папка · $label"
            is PolicyScope.Profile -> {
                val folder = index[scope]?.folder?.let { names[it] }
                if (folder == null) "Конфиг · $label" else "Конфиг · $label  /  $folder"
            }
        }
    }
    val choices by lazy { scopes.map { it to name(it) } }

    /** A profile may enter its own tree or its containing folder. Never offer an absent owner. */
    fun childScopes(target: PolicyTarget): List<PolicyScope> {
        val scope = when (target) {
            is PolicyTarget.Profile -> PolicyScope.Profile(target.id)
            is PolicyTarget.Folder -> PolicyScope.Folder(target.id)
            else -> return emptyList()
        }
        if (scope !in available) return emptyList()
        val row = index[scope] ?: return emptyList()
        return listOfNotNull(scope, row.folder?.takeIf { it in available })
    }

    fun targets(
        policy: NetworkPolicy,
        owner: PolicyScope,
        rules: PolicyLinkRules,
        allowChannels: Boolean = true,
    ): List<Pair<PolicyTarget, String>> = buildList {
        add(PolicyTarget.Direct to "Напрямую")
        add(PolicyTarget.Block to "Блокировать трафик")
        if (owner != PolicyScope.Device) add(PolicyTarget.CurrentExit to "Выход этой схемы")
        rows.forEach { row ->
            if (row.scope !in available) return@forEach
            val linked = row.suggestedTree.takeIf(rules::mayEnter)
            when (val scope = row.scope) {
                PolicyScope.Device -> Unit
                is PolicyScope.Folder -> add(PolicyTarget.Folder(scope.id, routeScope = linked) to name(scope))
                is PolicyScope.Profile -> add(PolicyTarget.Profile(scope.id, routeScope = linked) to name(scope))
            }
        }
        if (allowChannels) {
            val available = policy.channels.filter { it.owner == owner && rules.mayUse(it.id) }
            val labels = DisplayNames.distinct(available.map { it.name })
            available.forEachIndexed { index, wire ->
                add(PolicyTarget.Channel(wire.id) to "Канал · ${labels[index]}")
            }
        }
    }

    companion object {
        fun library(bundle: TransferBundle, extra: List<PolicyScope> = emptyList()): PolicyOwners {
            val folders = PolicyMigration.folderIndex(bundle)
            val suggested = PolicyMigration.effectiveScopes(bundle, folders)
            return PolicyOwners(
                bundle.groups.map { PolicyOwner(PolicyScope.Folder(it.id), it.name) } +
                    bundle.profiles.map { profile ->
                        PolicyOwner(
                            PolicyScope.Profile(profile.id), profile.name, folders[profile.id]?.let { PolicyScope.Folder(it) },
                            suggested.getValue(profile.id)
                        )
                    },
                extra
            )
        }
    }
    fun nested(scope: PolicyScope) = index[scope]?.folder != null
}

@Composable
fun PolicyScopePicker(
    title: String,
    owners: PolicyOwners,
    selectedScope: PolicyScope?,
    dismiss: () -> Unit,
    select: (PolicyScope) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(owners, query) { owners.choices.filter { it.second.contains(query.trim(), true) } }
    val list = rememberLazyListState()
    LaunchedEffect(query, selectedScope) {
        val current = if (query.isBlank()) matches.indexOfFirst { it.first == selectedScope } else 0
        list.scrollToItem(current.coerceAtLeast(0))
    }
    InstrumentDialog(dismiss, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (owners.scopes.size > 6 || query.isNotEmpty()) {
                InstrumentSearch(
                    query, { query = it }, "Устройство, папка или конфиг", Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("expert_scope_search")
                )
            }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("expert_scope_list"),
                state = list, verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (matches.isEmpty()) item { Text("Нет подходящих схем", color = LightGuide.muted) }
                itemsIndexed(matches, key = { _, pair -> pair.first.toString() }) { _, (choice, label) ->
                    val current = choice == selectedScope
                    InstrumentKey(
                        { select(choice) },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .padding(start = if (owners.nested(choice)) 18.dp else 0.dp)
                            .semantics { selected = current }.testTag(
                                "expert_scope_" + when (choice) {
                                    PolicyScope.Device -> "device"
                                    is PolicyScope.Folder -> "folder_" + choice.id
                                    is PolicyScope.Profile -> "profile_" + choice.id
                                }
                            )
                    ) {
                        Text(if (current) "Открыто · $label" else label, Modifier.weight(1f))
                    }
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(dismiss) { Text("Назад") } })
}

/** Includes channel chains, compatibility defaults and inactive rules that would otherwise dangle. */
@Composable
fun PolicyChannelInputs(
    links: PolicyChannelLinks,
    owners: PolicyOwners,
    jump: ((PolicyChannelLinks.Input) -> Unit)? = null,
) {
    val rows = remember(links, owners) {
        links.inputs.mapIndexed { i, input ->
            val branch = input.branch
            val caption = when {
                branch?.otherwise == true -> "ИНАЧЕ"
                branch != null -> branch.title.ifBlank { "Без названия" }
                input.channel != null -> "Канал · ${input.channel?.name}"
                else -> "Остальной трафик"
            }
            RouteChannelSource(
                i.toString(), owners.name(input.owner) + "  ›  " + caption,
                branch?.conditions?.blocks.orEmpty().flatMap { it.displayValues() },
                when {
                    input.inactive -> "Ветка не выполняется"
                    input.protected -> "Прямой выход запрещён"
                    else -> null
                }
            )
        }
    }
    var detail by remember(links) { mutableStateOf<RouteChannelSource?>(null) }
    if (links.protected) {
        Text(
            "Одна из входящих веток защищена. Для канала закрыт прямой выход, в том числе при сбое.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    RouteChannelSources(rows, { key ->
        val ix = key.toInt()
        if (jump != null) jump(links.inputs[ix]) else detail = rows[ix]
    }, emptyMessage = "У канала пока нет входящих связей.", searchLabel = "Правило, канал или условие")
    detail?.let { row ->
        InstrumentDialog({ detail = null }, title = { Text("Откуда приходит трафик") }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(row.path)
                row.inactive?.let { Text(it, color = LightGuide.warning) }
                row.tokens.forEach { Text(it, color = LightGuide.muted) }
            }
        }, confirmButton = { InstrumentAuxKey({ detail = null }) { Text("Назад") } })
    }
}

@Composable
fun RemovePolicyChannel(name: String, close: () -> Unit, available: Boolean, remove: () -> Unit) {
    val decision = rememberDialogDecision(name to available)
    val cancel = decision.once(close)
    key(decision) {
        InstrumentDialog(cancel, title = { Text("Удалить канал?") }, scroll = rememberScrollState(), text = {
            Text(
                if (available) {
                    "Канал «$name» исчезнет из черновика. Конфиги и папки сохранятся."
                } else {
                    "Канал «$name» или его связи изменились. Закройте окно и проверьте входящие связи."
                }
            )
        }, confirmButton = {
            InstrumentAuxKey({
                if (available &&
                    decision.close()
                ) {
                    remove()
                }
            }, Modifier.testTag("expert_channel_delete_confirm"), enabled = available) {
                Text("Удалить", color = LightGuide.problem)
            }
        }, dismissButton = { InstrumentAuxKey(cancel, Modifier.testTag("expert_channel_delete_cancel")) { Text("Отмена") } })
    }
}

/** The title-bar close, Back/Esc, outside click and Cancel all go through this path. */
@Composable
fun rememberExpertDismiss(modified: Boolean, pending: Boolean, dismiss: () -> Unit): () -> Unit {
    var requested by remember { mutableStateOf(false) }
    val pendingNow by rememberUpdatedState(pending)
    val changedNow by rememberUpdatedState(modified)
    val closeNow by rememberUpdatedState(dismiss)
    if (requested) {
        val decision = rememberDialogDecision(pending)
        val stay = decision.once { requested = false }
        InstrumentDialog(stay, title = { Text("Закрыть без сохранения?") }, scroll = rememberScrollState(), text = {
            Text("Изменения в этом окне будут потеряны. Остальной черновик сохранится.")
        }, confirmButton = {
            InstrumentCommand(stay, Modifier.testTag("expert_edit_stay")) { Text("Остаться") }
        }, dismissButton = {
            key(decision) {
                InstrumentAuxKey(
                    {
                        if (!pendingNow && decision.close()) {
                            requested = false
                            closeNow()
                        }
                    },
                    Modifier.testTag("expert_edit_discard"), enabled = !pending
                ) { Text("Не сохранять", color = LightGuide.problem) }
            }
        })
    }
    return remember {
        {
            if (!pendingNow) {
                if (changedNow) requested = true else closeNow()
            }
        }
    }
}
