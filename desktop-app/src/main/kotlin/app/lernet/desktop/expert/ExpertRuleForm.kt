package app.lernet.desktop.expert

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteConditionsEditor
import app.lernet.desktop.RouteEditorModal
import app.lernet.desktop.routeEditorStateSaver
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyLinkRules
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.UnavailableFallback
import app.lernet.ui.controls.DestinationEdit
import app.lernet.ui.controls.DestinationRedirectEditor
import app.lernet.ui.controls.FieldContent
import app.lernet.ui.controls.FieldInput
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.PolicyParentField

private class ExpertRuleFields(
    val title: MutableState<String>,
    val parentId: MutableState<String?>,
    val conditions: MutableState<RuleConditions>,
    val target: MutableState<PolicyTarget>,
    val protected: MutableState<Boolean>,
    val enabled: MutableState<Boolean>,
    val detached: MutableState<Boolean>,
)
private class RedirectFields(
    val rewrite: MutableState<Boolean>,
    val address: MutableState<String>,
    val port: MutableState<String>,
)

@Composable
internal fun ExpertRuleEditor(
    original: PolicyNode,
    tree: PolicyTree,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    onSave: (PolicyNode) -> Unit,
) {
    val fields = ExpertRuleFields(
        title = rememberSaveable(original.id) { mutableStateOf(original.title) },
        parentId = rememberSaveable(original.id) { mutableStateOf(original.parentId) },
        conditions = rememberSaveable(original.id, stateSaver = routeEditorStateSaver<RuleConditions>()) {
            mutableStateOf(original.conditions)
        },
        target = rememberSaveable(original.id, stateSaver = routeEditorStateSaver<PolicyTarget>()) { mutableStateOf(original.target) },
        protected = rememberSaveable(original.id) { mutableStateOf(original.protected) },
        enabled = rememberSaveable(original.id) { mutableStateOf(original.enabled) },
        detached = rememberSaveable(original.id) { mutableStateOf(original.detached) },
    )
    val redirect = RedirectFields(
        rewrite = rememberSaveable(original.id) { mutableStateOf(original.redirect != null) },
        address = rememberSaveable(original.id) { mutableStateOf(original.redirect?.address.orEmpty()) },
        port = rememberSaveable(original.id) { mutableStateOf(original.redirect?.port?.toString().orEmpty()) },
    )
    val links = remember(state.draft, tree.scope) { PolicyLinkRules(state.draft, tree.scope) }
    val form = ExpertRuleForm(original, tree, state, pending, links, fields, redirect)
    form.Editor(onDismiss, onSave)
}

private class ExpertRuleForm(
    val original: PolicyNode,
    val tree: PolicyTree,
    val state: ExpertUiState,
    val pending: Boolean,
    val links: PolicyLinkRules,
    fields: ExpertRuleFields,
    redirection: RedirectFields,
) {
    var title by fields.title
    var parentId by fields.parentId
    var conditions by fields.conditions
    var target by fields.target
    var protected by fields.protected
    var enabled by fields.enabled
    var detached by fields.detached
    var rewrite by redirection.rewrite
    var address by redirection.address
    var port by redirection.port
    val otherwise = PolicyOtherwise.isOtherwise(original)
    val structural = tree.nodes.any { it.parentId == original.id && it.enabled && !it.detached }
    val inheritedProtection = links.protected || ExpertPolicyEditing.inheritedProtection(tree, parentId)
    val effectiveProtection = protected || inheritedProtection
    val redirect = DestinationEdit(rewrite, address, port)
    val branch = original.copy(
        title = title, parentId = parentId, conditions = conditions, target = target,
        protected = protected, enabled = enabled, detached = detached
    )
    val modified = branch != original ||
        rewrite != (original.redirect != null) ||
        address != original.redirect?.address.orEmpty() ||
        port != original.redirect?.port?.toString().orEmpty()
    val errors = RouteCompiler.validateConditions(original.id, conditions).map { it.message } + buildList {
        if (!otherwise &&
            conditions.blocks.isEmpty() &&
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
}

@Composable
private fun ExpertRuleForm.Editor(onDismiss: () -> Unit, onSave: (PolicyNode) -> Unit) {
    fun save() {
        if (!pending) onSave(branch.copy(title = title.trim(), redirect = redirect.redirect()))
    }
    RouteEditorModal(
        if (otherwise) "Ветка ИНАЧЕ" else "Правило",
        onDismiss,
        RouteCommit(
            ::save,
            canSave = errors.isEmpty() && !pending && !state.busy,
            modified = modified,
            pending = pending,
        ),
    ) {
        EditorPersistenceNotice(state, pending)
        RuleName()
        RuleConditions()
        RuleDestination()
        if (errors.isNotEmpty()) ExpertMessage("Проверь правило", errors.joinToString("\n"), error = true)
    }
}

@Composable
private fun ExpertRuleForm.RuleName() {
    InstrumentField(
        title,
        { title = it },
        Modifier.fillMaxWidth().testTag("expert_rule_title"),
        input = FieldInput(singleLine = true),
        content = FieldContent(label = { Text("Название") }),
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
}

@Composable
private fun ExpertRuleForm.RuleConditions() {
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
}

@Composable
private fun ExpertRuleForm.RuleDestination() {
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
}
