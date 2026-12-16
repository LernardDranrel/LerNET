package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.model.FolderRemoval
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.RouteConditionsEditor
import app.lernet.desktop.RouteEditorModal
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.routing.policy.normalized
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.DestinationEdit
import app.lernet.ui.controls.DestinationRedirectEditor
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.LightGuideKey
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.controls.PolicyChannelInputs
import app.lernet.ui.controls.PolicyParentField
import app.lernet.ui.controls.RemoveLibraryFolder
import app.lernet.ui.controls.RemovePolicyChannel
import app.lernet.ui.controls.portId
import app.lernet.ui.controls.rememberExitTiming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ExpertModal(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    canSave: Boolean,
    saveText: String = "Готово",
    showCancel: Boolean = true,
    modified: Boolean = false,
    pending: Boolean = false,
    content: @Composable () -> Unit,
) = RouteEditorModal(title, onDismiss, onSave, canSave, saveText, showCancel, modified, pending, content)

@Composable
internal fun ExpertRuleEditor(
    original: PolicyNode,
    tree: PolicyTree,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    onSave: (PolicyNode) -> Unit,
) {
    val otherwise = PolicyOtherwise.isOtherwise(original)
    val structural = tree.nodes.any { it.parentId == original.id && it.enabled && !it.detached }
    var title by rememberSaveable(original.id) { mutableStateOf(original.title) }
    var parentId by rememberSaveable(original.id) { mutableStateOf(original.parentId) }
    var conditions by rememberSaveable(original.id, stateSaver = routeEditorStateSaver<RuleConditions>()) {
        mutableStateOf(original.conditions)
    }
    var target by rememberSaveable(original.id, stateSaver = routeEditorStateSaver<PolicyTarget>()) { mutableStateOf(original.target) }
    var protected by rememberSaveable(original.id) { mutableStateOf(original.protected) }
    var enabled by rememberSaveable(original.id) { mutableStateOf(original.enabled) }
    var detached by rememberSaveable(original.id) { mutableStateOf(original.detached) }
    var rewrite by rememberSaveable(original.id) { mutableStateOf(original.redirect != null) }
    var address by rememberSaveable(original.id) { mutableStateOf(original.redirect?.address.orEmpty()) }
    var port by rememberSaveable(original.id) { mutableStateOf(original.redirect?.port?.toString().orEmpty()) }
    val links = remember(state.draft, tree.scope) { PolicyLinkRules(state.draft, tree.scope) }
    val inheritedProtection = links.protected || ExpertPolicyEditing.inheritedProtection(tree, parentId)
    val effectiveProtection = protected || inheritedProtection
    val redirect = DestinationEdit(rewrite, address, port)
    val errors = RouteCompiler.validateConditions(original.id, conditions).map { it.message } + buildList {
        if (!otherwise && conditions.blocks.isEmpty() &&
            (original.conditions.blocks.isNotEmpty() || tree.nodes.none { it.id == original.id })
        ) {
            add("Добавь условие. Для оставшегося трафика используй ветку ИНАЧЕ.")
        }
        redirect.error?.let { add(it) }
        if (effectiveProtection && (target == PolicyTarget.Direct || targetFallback(target) == UnavailableFallback.DIRECT)) {
            add("Защищённая ветка не может иметь прямой выход или прямой запасной путь.")
        }
        if (structural &&
            (target is PolicyTarget.Profile || target is PolicyTarget.Folder || target is PolicyTarget.Channel)
        ) {
            add("Ветка с детьми задаёт условия. Привязку к физическому выходу задай в конечной ветке.")
        }
    }
    val branch = original.copy(
        title = title, parentId = parentId, conditions = conditions, target = target,
        protected = protected, enabled = enabled, detached = detached
    )
    val modified = branch != original || rewrite != (original.redirect != null) ||
        address != original.redirect?.address.orEmpty() || port != original.redirect?.port?.toString().orEmpty()
    fun save() {
        if (!pending) onSave(branch.copy(title = title.trim(), redirect = redirect.redirect()))
    }
    ExpertModal(
        if (otherwise) "Ветка ИНАЧЕ" else "Правило", onDismiss, ::save,
        errors.isEmpty() && !pending && !state.busy, modified = modified, pending = pending
    ) {
        EditorPersistenceNotice(state, pending)
        InstrumentField(
            title,
            { title = it },
            Modifier.fillMaxWidth().testTag("expert_rule_title"),
            label = { Text("Название") },
            singleLine = true
        )
        PolicyParentField(tree, branch, !pending) { edited ->
            if (!pending) {
                parentId = edited.parentId
                detached = edited.detached
                protected = edited.protected
                target = edited.target
            }
        }
        ExpertPolicyEditing.inactiveReason(branch, tree, state)?.let {
            ExpertMessage("Ветка не выполняется на Windows", it, warning = true)
            if (effectiveProtection) {
                ExpertMessage(
                    "Защита этой ветки здесь не действует",
                    "Неактивная ветка не проверяет трафик. Если причина — условие Android, добавь отдельную защищённую ветку " +
                        "с программой Windows. Исходное правило сохранится для Android.",
                    warning = true
                )
            }
        }
        if (otherwise) {
            ExpertMessage(
                "Оставшийся трафик этой развилки",
                "Эта ветка выбирается после остальных условий на том же уровне. " +
                    "Добавь дочерние правила, чтобы продолжить проверку оставшегося трафика."
            )
            if (original.parentId != null && tree.nodes.none { it.id == original.id }) {
                ExpertMessage(
                    "Новый последний путь этой развилки",
                    "После её дочерних условий оставшийся трафик получит выбранный выход. " +
                        "Он больше не будет проверяться следующими внешними ветками.",
                    warning = true,
                )
            }
        } else {
            RouteConditionsEditor(
                conditions, { conditions = it }, ConditionKind.entries,
                exactProgramByDefault = true,
                destination = if (structural) "Дочерние правила" else ExpertPolicyEditing.targetName(target, state)
            )
        }
        HorizontalDivider(color = ExpertColors.border)
        if (inheritedProtection) {
            ExpertMessage(
                "Прямой выход запрещён входящей веткой",
                "Изменить ограничение можно в её настройках."
            )
        }
        if (structural) {
            ExpertMessage(
                "Путь задаётся в дочерних ветках",
                "Это развилка. Выбери выход в конечных правилах или в её дочерней ветке ИНАЧЕ."
            )
        } else {
            ExpertTargetEditor(target, tree.scope, state, effectiveProtection, links = links) { if (!pending) target = it }
        }
        if (conditions.blocks.any { it.kind == ConditionKind.DOMAIN }) DomainRecognitionQualification()
        ExpertToggle(
            "Только через VPN/прокси для всей ветки",
            "Прямой выход запрещён для этой ветки и всех вложенных правил. Ограничение также учитывается при обработке DNS.",
            effectiveProtection, enabled = !inheritedProtection && !pending
        ) {
            protected = it
            if (it) target = PolicyEditing.protectedTarget(target)
        }
        DestinationRedirectEditor(redirect, { draft ->
            if (!pending) {
                rewrite = draft.enabled
                address = draft.address
                port = draft.port
            }
        }, editable = !pending)
        if (!otherwise) {
            ExpertToggle(
                "Ветка включена", "Выключенная ветка сохраняется в схеме и не участвует в выборе пути.",
                enabled, enabled = !pending
            ) { enabled = it }
        }
        if (errors.isNotEmpty()) ExpertMessage("Проверь правило", errors.joinToString("\n"), error = true)
    }
}

@Composable
internal fun ExpertTargetEditor(
    target: PolicyTarget,
    scope: PolicyScope,
    state: ExpertUiState,
    protected: Boolean,
    allowChannels: Boolean = true,
    links: PolicyLinkRules = remember(state.draft, scope) { PolicyLinkRules(state.draft, scope) },
    onChange: (PolicyTarget) -> Unit,
) {
    val directory = rememberPolicyOwners(state)
    val options = remember(directory, state.draft.channels, scope, links, allowChannels) {
        directory.targets(state.draft, scope, links, allowChannels)
    }
    val key = portId(target)
    val selected = remember(options, key) { options.firstOrNull { portId(it.first) == key } }
    var patching by remember(options, target, protected) { mutableStateOf(false) }
    Text("Куда направить", color = ExpertColors.muted, fontSize = 12.sp)
    LightGuideKey(
        selected?.second ?: "Выбрать выход", { patching = true },
        Modifier.fillMaxWidth().testTag("expert_target")
    )
    if (patching) {
        PatchBayDialog(
            "Куда направить", options, selected?.first,
            { !protected || it != PolicyTarget.Direct }, { patching = false }
        ) { value ->
            patching = false
            if (portId(value) != key) onChange(value)
        }
    }
    if (target == PolicyTarget.Direct) {
        Text(
            if (protected) {
                "Прямой выход противоречит запрету этой ветки. Выбери VPN/прокси или блокировку."
            } else {
                "Трафик проходит через туннель и выходит через обычную сеть устройства, без выбранного VPN/прокси."
            },
            color = if (protected) ExpertColors.red else ExpertColors.muted, fontSize = 12.sp,
        )
    }
    if (protected && target == PolicyTarget.Block) {
        Text(
            "Сейчас выбран запрет всего трафика этой ветки. Чтобы разрешить соединения, выбери конфиг, папку или канал с VPN/прокси.",
            color = ExpertColors.muted, fontSize = 12.sp,
        )
    }
    when (target) {
        is PolicyTarget.Profile -> {
            val owners = directory.childScopes(target)
            val scopeOptions = buildList<Pair<PolicyScope?, String>> {
                add(null to "Только выход, без дочерней схемы")
                owners.filter(links::mayEnter).forEach { add(it to directory.name(it)) }
            }
            ExpertSelect("Дочерняя схема", scopeOptions, target.routeScope, tag = "expert_subtree") {
                if (it != target.routeScope) onChange(target.copy(routeScope = it))
            }
            if (scopeOptions.size <= owners.size) {
                Text(
                    "Схемы с обратной ссылкой скрыты, чтобы не замкнуть путь.",
                    color = ExpertColors.muted, fontSize = 12.sp
                )
            }
            FallbackSelector(target.fallback, protected) { onChange(target.copy(fallback = it)) }
        }
        is PolicyTarget.Folder -> {
            val folder = PolicyScope.Folder(target.id)
            val allowed = folder in directory.childScopes(target) && links.mayEnter(folder)
            ExpertToggle(
                "Использовать дерево папки",
                if (allowed) {
                    "Совпавший трафик продолжит путь по собственной схеме этой папки."
                } else {
                    "Нельзя направить трафик обратно в эту схему. Получится цикл."
                },
                target.routeScope != null, tag = "expert_subtree_folder", enabled = allowed || target.routeScope != null,
            ) {
                onChange(target.copy(routeScope = if (it) PolicyScope.Folder(target.id) else null))
            }
            FallbackSelector(target.fallback, protected) { onChange(target.copy(fallback = it)) }
        }
        is PolicyTarget.Channel -> {
            val linked = state.draft.channels.firstOrNull { it.id == target.id }
            Text(
                "Все ветки, которые ссылаются на этот канал, делят один выход и его настройки сна. " +
                    "Текущая цель: ${linked?.let { ExpertPolicyEditing.targetName(it.target, state) } ?: "канал удалён"}.",
                color = ExpertColors.muted, fontSize = 13.sp
            )
        }
        PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> Unit
    }
    val childScope = when (target) {
        is PolicyTarget.Profile -> target.routeScope
        is PolicyTarget.Folder -> target.routeScope
        else -> null
    }
    if (childScope != null) {
        Text(
            if (protected) {
                "Запрет прямого выхода действует и в этом дереве. Правила «Напрямую» внутри него вызовут конфликт. " +
                    "Измени эти правила или используй VPN/прокси без дочернего дерева."
            } else {
                "Трафик сначала проверяется по этому дереву. Его правила могут направить соединение напрямую, заблокировать или " +
                    "передать выбранному VPN/прокси."
            },
            color = ExpertColors.muted, fontSize = 12.sp,
        )
        InstrumentAuxKey({
            when (target) {
                is PolicyTarget.Profile -> onChange(target.copy(routeScope = null))
                is PolicyTarget.Folder -> onChange(target.copy(routeScope = null))
                else -> Unit
            }
        }, Modifier.testTag("expert_subtree_clear")) { Text("Использовать только VPN/прокси") }
    }
}

@Composable
private fun FallbackSelector(current: UnavailableFallback, protected: Boolean, onChange: (UnavailableFallback) -> Unit) {
    if (protected) {
        if (current == UnavailableFallback.BLOCK) {
            Text("Если подключение недоступно, трафик будет заблокирован.", color = ExpertColors.muted, fontSize = 12.sp)
        } else {
            Text("Сохранённый прямой запасной путь противоречит запрету этой ветки.", color = ExpertColors.red, fontSize = 12.sp)
            InstrumentAuxKey(
                { onChange(UnavailableFallback.BLOCK) },
                Modifier.testTag("expert_fallback_fix")
            ) { Text("Заменить прямой запасной путь блокировкой") }
        }
        return
    }
    ExpertSelect(
        "Если подключение недоступно",
        listOf(UnavailableFallback.BLOCK to "Блокировать трафик", UnavailableFallback.DIRECT to "Разрешить напрямую"),
        current, tag = "expert_fallback", onChange = onChange,
    )
    if (current == UnavailableFallback.DIRECT) {
        Text(
            "При отказе подключения трафик пойдёт через обычную сеть устройства, без выбранного VPN/прокси.",
            color = ExpertColors.muted, fontSize = 12.sp,
        )
    }
}

@Composable
internal fun ExpertChannelEditor(
    original: PolicyChannel,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    onSave: (PolicyChannel) -> Unit,
    onDelete: () -> Unit,
    pending: Boolean = false,
    current: NetworkPolicy = state.draft,
) {
    var name by remember(original.id) { mutableStateOf(original.name) }
    var target by remember(original.id) { mutableStateOf(original.target) }
    val timing = rememberExitTiming(original.lifecycle, original.id)
    val links = remember(current, original.id) { PolicyChannelLinks(current, original.id) }
    val removable = !pending && !state.busy && links.inputs.isEmpty() && current.revision == state.draft.revision &&
        current.channels.singleOrNull { it.id == original.id } == original
    val owners = rememberPolicyOwners(state)
    val existing = state.draft.channels.any { it.id == original.id }
    var deleting by remember(original.id) { mutableStateOf(false) }
    val modified = name != original.name || target != original.target || timing.modified
    val direct = links.protected && (target == PolicyTarget.Direct || targetFallback(target) == UnavailableFallback.DIRECT)
    ExpertModal(
        "Общий канал", onDismiss,
        { timing.value()?.let { onSave(original.copy(name = name.trim(), target = target, lifecycle = it)) } },
        canSave = name.isNotBlank() && timing.value() != null && !pending && !state.busy && !direct,
        modified = modified, pending = pending,
    ) {
        EditorPersistenceNotice(state, pending)
        Text(owners.name(original.owner), color = ExpertColors.muted, fontSize = 13.sp)
        InstrumentField(
            name,
            { name = it },
            Modifier.fillMaxWidth().testTag("expert_channel_name"),
            label = { Text("Название канала") },
            singleLine = true
        )
        ExpertMessage(
            "Один физический выход",
            "Канал связан с ветками по идентификатору. Переименование не создаёт новое соединение и не разрывает связи."
        )
        if (existing) {
            Text("Входящие связи", color = ExpertColors.text, fontWeight = FontWeight.Medium)
            PolicyChannelInputs(links, owners)
        }
        ExpertTargetEditor(target, original.owner, state, links.protected, links = links.rules) { if (!pending) target = it }
        ExitTimingEditor(timing, enabled = !pending)
        if (existing && links.inputs.isEmpty()) {
            InstrumentAuxKey({ deleting = true }, Modifier.testTag("expert_channel_delete"), enabled = removable) {
                Text("Удалить неиспользуемый канал", color = ExpertColors.red)
            }
        } else if (links.inputs.isNotEmpty()) {
            Text(
                "Для удаления сначала переведите все входящие ветки и пути по умолчанию на другую цель.",
                color = ExpertColors.muted, fontSize = 12.sp
            )
        }
    }
    if (deleting) {
        RemovePolicyChannel(original.name, { deleting = false }, removable) {
            deleting = false
            if (removable) onDelete()
        }
    }
}

@Composable
internal fun ExpertSubscriptionUpdate(
    folderId: String,
    enabled: Boolean,
    onRefreshing: (Boolean) -> Unit = {},
    update: suspend () -> String,
) {
    var busy by remember(folderId) { mutableStateOf(false) }
    var result by remember(folderId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    InstrumentKey(onClick = {
        if (enabled && !busy) {
            busy = true
            onRefreshing(true)
            result = null
            scope.launch {
                try {
                    result = update()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    result = "Не удалось обновить список. Повторите попытку."
                } finally {
                    busy = false
                    onRefreshing(false)
                }
            }
        }
    }, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().testTag("expert_subscription_refresh_$folderId")) {
        Text(if (busy) "Обновляем список…" else "Обновить список")
    }
    result?.let { Text(it, color = ExpertColors.text, fontSize = 13.sp) }
}

@Composable
internal fun ExpertFolderEditor(
    folderId: String,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    onRename: ((String) -> Unit)? = null,
    onDelete: (suspend (FolderRemoval) -> String?)? = null,
    onRefresh: (suspend () -> String)? = null,
    onSave: (FolderPolicy) -> Unit,
) {
    val initial = remember(folderId) { state.draft.folderPolicies.firstOrNull { it.folderId == folderId } ?: FolderPolicy(folderId) }
    var policy by remember(folderId) { mutableStateOf(initial) }
    val timing = rememberExitTiming(policy.lifecycle, folderId)
    val folder = state.folders.firstOrNull { it.id == folderId }
    val subscription = SubscriptionFolders.owned(folder?.subscriptionUrl)
    var folderName by remember(folderId, folder?.name) { mutableStateOf(folder?.name.orEmpty()) }
    var confirmDelete by remember(folderId, folder, state.profiles) { mutableStateOf<FolderRemoval?>(null) }
    var removalError by remember(folderId) { mutableStateOf<String?>(null) }
    var removing by remember(folderId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val members = remember(state.profiles, folder, folderId) {
        val profiles = state.profiles.associateBy { it.id }
        folder?.members?.mapNotNull(profiles::get) ?: state.profiles.filter { it.folderId == folderId }
    }
    val namePending = subscription && onRename != null && folderName != folder?.name.orEmpty()
    val missingPreferred = policy.preferredProfileId != null && members.none { it.id == policy.preferredProfileId }
    val editable = !pending && !removing && !state.busy
    ExpertModal(
        "Политика папки", onDismiss, { timing.value()?.let { onSave(policy.copy(lifecycle = it)) } },
        editable && timing.value() != null && !namePending && !missingPreferred && folder != null,
        modified = policy != initial || timing.modified || namePending, pending = pending || removing
    ) {
        EditorPersistenceNotice(state, pending)
        if (folder == null) ExpertMessage("Папка недоступна", "Библиотека изменилась. Выберите папку заново.", warning = true)
        if (subscription && folder != null) {
            if (onRename != null) {
                InstrumentField(
                    folderName,
                    { folderName = it },
                    Modifier.fillMaxWidth().testTag("expert_subscription_name"), enabled = editable,
                    label = { Text("Название папки") },
                    singleLine = true,
                )
                val trimmed = folderName.trim()
                if (trimmed.isNotEmpty() && trimmed.none(Char::isISOControl) && trimmed != folder.name) {
                    val rename = onRename
                    InstrumentAuxKey(onClick = { rename(trimmed) }, enabled = editable) { Text("Переименовать") }
                }
                if (namePending) InstrumentAuxKey({ folderName = folder.name }, enabled = editable) { Text("Вернуть имя") }
            }
            if (onRefresh != null) ExpertSubscriptionUpdate(folderId, editable, update = onRefresh)
            if (onDelete != null) {
                InstrumentAuxKey(onClick = {
                    removalError = null
                    confirmDelete = FolderRemoval(
                        folder.id, folder.name, members.map { it.id }, folder.subscriptionUrl
                    )
                }, enabled = editable, modifier = Modifier.testTag("expert_subscription_delete")) {
                    Text(if (removing) "Удаляем подписку…" else "Удалить подписку", color = ExpertColors.red)
                }
                removalError?.let { Text(it, color = ExpertColors.red) }
            }
            Text(
                "Конфиги в этой папке приходят из подписки. Их нельзя менять или выносить. Можно скопировать себе.",
                color = ExpertColors.muted, fontSize = 13.sp,
            )
        }
        ExpertSelect(
            "Как выбирать конфиг",
            listOf(
                FolderSelection.PREFERRED to "Предпочтительный",
                FolderSelection.STABLE to "Самый стабильный",
                FolderSelection.LATENCY_AT_SELECTION to "Задержка при выборе",
            ),
            policy.selection.normalized(), enabled = editable, tag = "expert_folder_strategy",
        ) { policy = policy.copy(selection = it) }
        ExpertMessage(folderStrategyTitle(policy.selection), folderStrategyText(policy.selection))
        ExpertSelect(
            "Предпочтительный конфиг",
            listOf(null to "Первый доступный") + members.map {
                it.id to it.name
            },
            policy.preferredProfileId, enabled = editable, tag = "expert_folder_preferred_pick",
        ) {
            policy = policy.copy(preferredProfileId = it)
        }
        if (missingPreferred) {
            ExpertMessage(
                "Конфига больше нет в папке",
                "Выберите другой конфиг или «Первый доступный».", warning = true
            )
        }
        ExpertToggle(
            "Автоматическая смена",
            "Когда активный выход перестаёт передавать данные, выбирается доступный сосед. " +
                "Без этой опции повторяется текущий конфиг.",
            policy.autoSwap, enabled = editable,
        ) { policy = policy.copy(autoSwap = it) }
        ExpertMessage(
            "Измеряем весь путь",
            "Ответ TCP/TLS сервера ещё не доказывает, что туннель работает. Для выбора используется свежая проверка через выход."
        )
        if (members.isEmpty()) {
            ExpertMessage(
                "Папка пуста",
                "Пока сюда не добавлен конфиг, трафик будет использовать заданное правило отказа.", warning = true
            )
        }
        Text(
            "Здоровый текущий выход сохраняется. Добавление конфига не должно вызывать лишнее переключение действующих соединений.",
            color = ExpertColors.muted, fontSize = 13.sp
        )
        HorizontalDivider(color = ExpertColors.border)
        Text("Холодный старт и сон папки", color = ExpertColors.text, fontWeight = FontWeight.SemiBold)
        ExitTimingEditor(timing, enabled = editable)
        Text(
            "Эти настройки действуют для выхода папки. Если ветка использует отдельный канал, его настройки имеют приоритет.",
            color = ExpertColors.muted, fontSize = 12.sp
        )
    }
    val target = confirmDelete
    if (target != null && onDelete != null) {
        RemoveLibraryFolder(target, { confirmDelete = null }) {
            confirmDelete = null
            if (!removing) {
                removing = true
                scope.launch {
                    try {
                        removalError = onDelete(target)
                        if (removalError == null) onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        removalError = "Не удалось удалить подписку."
                    } finally {
                        removing = false
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpertProfileLifecycleEditor(
    profileId: String,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    onSave: (ProfileExitPolicy) -> Unit,
) {
    val policy = remember(profileId) {
        state.draft.profilePolicies.firstOrNull { it.profileId == profileId } ?: ProfileExitPolicy(profileId)
    }
    val timing = rememberExitTiming(policy.lifecycle, profileId)
    ExpertModal(
        "Холодный старт конфига", onDismiss, { timing.value()?.let { onSave(policy.copy(lifecycle = it)) } },
        timing.value() != null && !pending && !state.busy, modified = timing.modified, pending = pending
    ) {
        EditorPersistenceNotice(state, pending)
        Text(
            state.profiles.firstOrNull { it.id == profileId }?.name ?: "Конфиг недоступен", color = ExpertColors.text,
            fontWeight = FontWeight.SemiBold
        )
        ExitTimingEditor(timing, enabled = !pending)
        ExpertMessage(
            "Самостоятельный выход конфига",
            "Эти настройки действуют при прямом выборе кассеты. У папки и у канала свои настройки запуска."
        )
    }
}

@Composable
private fun EditorPersistenceNotice(state: ExpertUiState, pending: Boolean) {
    if (pending) ExpertMessage("Сохраняем черновик", "Окно закроется после подтверждения записи. Активная сеть не изменяется.")
    state.error?.let { ExpertMessage("Изменение не подтверждено", it, error = true) }
}

@Composable
internal fun <T> ExpertSelect(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    disabledOptions: Set<T> = emptySet(),
    enabled: Boolean = true,
    tag: String? = null,
    onChange: (T) -> Unit
) {
    // ChoiceSheet uses row indices for generic values. Never let a refresh
    // silently bind an open option to another network interface.
    var expanded by remember(options, selected, disabledOptions, enabled) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Box {
            InstrumentKey(
                onClick = { expanded = true }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).then(if (tag == null) Modifier else Modifier.testTag(tag))
            ) {
                Text(options.firstOrNull { it.first == selected }?.second ?: "Сохранённое значение недоступно", Modifier.weight(1f))
                Text("▾")
            }
            if (expanded && options.size > 6) {
                ChoiceSheet(
                    label, options.mapIndexed { i, option -> i.toString() to option.second },
                    { expanded = false }, enabled = { options[it.toInt()].first !in disabledOptions },
                    chosen = options.indexOfFirst { it.first == selected }.takeIf { it >= 0 }?.toString()
                ) { key ->
                    expanded = false
                    onChange(options[key.toInt()].first)
                }
            } else {
                InstrumentMenu(expanded, onDismissRequest = { expanded = false }) {
                    options.forEachIndexed { index, option ->
                        InstrumentMenuItem(
                            text = { Text(option.second) },
                            trailingIcon = { if (option.first == selected) Text("✓") },
                            modifier = Modifier.then(if (tag == null) Modifier else Modifier.testTag("$tag:$index")),
                            enabled = option.first !in disabledOptions, onClick = {
                                expanded = false
                                onChange(option.first)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpertToggle(
    title: String,
    explanation: String,
    value: Boolean,
    enabled: Boolean = true,
    tag: String? = null,
    onChange: (Boolean) -> Unit
) {
    InstrumentToggleRow(
        value, onChange, Modifier.fillMaxWidth().then(if (tag == null) Modifier else Modifier.testTag(tag)),
        enabled, gap = 12.dp, padding = PaddingValues(vertical = 4.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = ExpertColors.text, fontWeight = FontWeight.Medium)
            Text(explanation, color = ExpertColors.muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

private fun targetFallback(target: PolicyTarget): UnavailableFallback? = when (target) {
    is PolicyTarget.Profile -> target.fallback
    is PolicyTarget.Folder -> target.fallback
    PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel -> null
}

internal fun folderStrategyTitle(selection: FolderSelection): String = when (selection.normalized()) {
    FolderSelection.PREFERRED -> "Предпочтительный"
    FolderSelection.LATENCY_AT_SELECTION -> "Задержка при выборе"
    FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> "Самый стабильный"
}

internal fun folderStrategyText(selection: FolderSelection): String = when (selection.normalized()) {
    FolderSelection.PREFERRED -> "Работает выбранный конфиг. Соседи — только если он перестал отвечать."
    FolderSelection.LATENCY_AT_SELECTION -> "Среди проверенных выходов выбирается самый быстрый. Работающий выход сохраняется до сбоя."
    FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY ->
        "Рабочий выход не меняется. После сбоя берётся тот, у кого меньше всего сбоев за последние 30 минут."
}
