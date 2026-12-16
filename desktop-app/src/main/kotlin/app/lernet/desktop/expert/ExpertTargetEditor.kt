package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.LightGuideKey
import app.lernet.ui.controls.PatchBayDialog
import app.lernet.ui.controls.PolicyOwners
import app.lernet.ui.controls.portId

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
    Restriction(target, protected)
    when (target) {
        is PolicyTarget.Profile -> {
            ProfileRoute(target, directory, links, protected, onChange)
        }
        is PolicyTarget.Folder -> {
            FolderRoute(target, directory, links, protected, onChange)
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
    ChildRoute(target, protected, onChange)
}

@Composable
private fun Restriction(target: PolicyTarget, protected: Boolean) {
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
}

@Composable
private fun ProfileRoute(
    target: PolicyTarget.Profile,
    directory: PolicyOwners,
    links: PolicyLinkRules,
    protected: Boolean,
    onChange: (PolicyTarget) -> Unit,
) {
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

@Composable
private fun FolderRoute(
    target: PolicyTarget.Folder,
    directory: PolicyOwners,
    links: PolicyLinkRules,
    protected: Boolean,
    onChange: (PolicyTarget) -> Unit,
) {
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

@Composable
private fun ChildRoute(target: PolicyTarget, protected: Boolean, onChange: (PolicyTarget) -> Unit) {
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

internal fun targetFallback(target: PolicyTarget): UnavailableFallback? = when (target) {
    is PolicyTarget.Profile -> target.fallback
    is PolicyTarget.Folder -> target.fallback
    PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit, is PolicyTarget.Channel -> null
}
