package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.routing.RouteTree
import app.lernet.ui.controls.DetachedBranches
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RouteOwnerPicker
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.SchemeTarget
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberSchemeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DesktopRouteEditor.RouteDialogs(session: TunnelSnapshot) {
    if (transferOpen) SchemeTransfer()
    if (ownerMenu) RouteOwnerPicker(directory, activeOwner, { chooseOwner(it) }, { ownerMenu = false }, allowPersonal = true)
    if (detachedOpen) Detached()
    if (discardDraft) {
        DiscardRouteChanges(
            "Сбросить весь черновик?",
            "Вернётся сохранённая схема «${directory.name(owner)}». Правки правил и положения веток будут потеряны.",
            stay = { discardDraft = false }, discard = {
                discardDraft = false
                controller.routes.clear(activeOwner)
                draft = controller.routes.get(activeOwner)
                selectedId = null
                selectedChannel = null
                draftError = null
            },
        )
    }
    ReviewWire()
    ReviewRule()
    DeleteRule()
    Restart(session)
    SwitchOwner()
}

@Composable
private fun DesktopRouteEditor.SchemeTransfer() {
    RouteSchemeDialog(
        SchemeTarget(
            activeOwner,
            title = directory.label(owner),
            sources = directory.sources(),
            expert = false,
        ),
        read = { id ->
            val current = draft
            withContext(Dispatchers.Default) {
                val source = if (id == activeOwner) {
                    current
                } else {
                    val rules = saved.rules.filter { it.profileId == id }
                    val points = VpnRuleLayout.read(saved, id)
                    DesktopRouteDraft(rules, rules, points, points, VpnRuleLayout.extras(saved, id))
                }
                RouteScheme.vpn(
                    directory.label(requireNotNull(directory[id])),
                    source.rules.map { it.toTransferRule() }, VpnRuleLayout.archive(source)
                )
            }
        },
        apply = { document ->
            val original = draft
            val next = withContext(Dispatchers.Default) {
                val (rules, board) = document.forVpnOwner(activeOwner)
                VpnRuleLayout.import(original, rules.map { it.toStoredRule() }, board)
            }
            if (original != draft) throw InvalidScheme(SchemeIssue.CHANGED)
            draft = next
            controller.routes.keep(activeOwner, draft)
        },
        close = { transferOpen = false },
    ) { rememberSchemeFiles(it) }
}

@Composable
private fun DesktopRouteEditor.Detached() {
    val rows = remember(graph.rules) {
        graph.rules.map { rule ->
            RouteParent(
                rule.id, rule.parentId, rule.sortIndex, displayTitle(rule), DesktopRouteTree.isElse(rule),
                rule.shownConditions(), enabled = rule.enabled
            )
        }
    }
    val parents = remember(graph.rules) { graph.rules.mapNotNullTo(mutableSetOf()) { it.parentId } }
    DetachedBranches(rows, selected?.id, outcome = { id ->
        if (id in parents) "Вложенные правила" else actionLabelDesktop(graph.byId.getValue(id))
    }, attach = { id, parent, replace ->
        detachedOpen = false
        if (applyEdit(DesktopRouteTree.place(graph.rules, id, parent, replace))) {
            selectedId = id
            selectedChannel = null
        }
    }, edit = { id ->
        detachedOpen = false
        creatingOtherwise = false
        editing = graph.byId[id]
    }, remove = { id ->
        detachedOpen = false
        deleting = graph.byId[id]
    }, close = { detachedOpen = false })
}

@Composable
private fun DesktopRouteEditor.ReviewWire() {
    wiring?.let { change ->
        WireChangeDialog(change, { if (wiring === change) wiring = null }) {
            if (wiring === change) {
                wiring = null
                val current = controller.routes.get(activeOwner)
                if (current != draft) {
                    draftError = "Схема изменилась. Выберите соединение ещё раз."
                } else {
                    applyEdit(change.edit(current, graph.named.keys), change.unplug)
                }
            }
        }
    }
}

@Composable
private fun DesktopRouteEditor.ReviewRule() {
    editing?.let { edit ->
        val working = remember(graph.rules, copyChildren) { graph.rules + copyChildren }
        val close: () -> Unit = {
            editing = null
            creatingOtherwise = false
            copyChildren = emptyList()
        }
        RouteRuleEditor(
            draft = edit,
            rules = working,
            newOtherwise = creatingOtherwise,
            extraChannels = graph.sockets,
            onClose = close,
            onReplace = if (edit !in working) {
                null
            } else {
                { terminal, keep ->
                    if (applyEdit(DesktopRouteTree.replaceFork(working, edit, terminal, keep))) {
                        selectedId = edit.id
                        selectedChannel = null
                        close()
                    }
                }
            },
            onSave = {
                val unplug = edit.pipeName.takeIf { previous -> previous.isNotBlank() && it.pipeName.isBlank() }.orEmpty()
                if (applyEdit(DesktopRouteTree.save(working, it), unplug)) {
                    selectedId = it.id
                    selectedChannel = null
                    close()
                }
            },
        )
    }
}

@Composable
private fun DesktopRouteEditor.DeleteRule() {
    deleting?.let { rule ->
        val descendants = descendants(graph.rules, rule.id)
        val decision = rememberDialogDecision(rule to graph.rules)
        val cancel = decision.once { deleting = null }
        InstrumentDialog(
            layout = DialogLayout(
                modifier = Modifier.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when (event.key) {
                            Key.Escape -> {
                                cancel()
                                true
                            }
                            else -> false
                        }
                    }
                }
            ),
            onDismissRequest = cancel,
            title = { Text("Удалить правило?") },
            scroll = rememberScrollState(), text = {
                Text(
                    when {
                        descendants.isNotEmpty() ->
                            "Будет удалена ветка «${displayTitle(rule)}». Вложенных правил вместе с «Иначе» · ${descendants.size}."
                        DesktopRouteTree.isElse(rule) && rule.parentId != null && rule.parentId != RouteTree.ORPHAN ->
                            "Действие «Иначе» вернётся в родительское правило."
                        else -> "Убрать «${displayTitle(rule)}» из черновика схемы?"
                    }
                )
            },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    if (deleting === rule && decision.close()) {
                        deleting = null
                        if (applyEdit(DesktopRouteTree.delete(graph.rules, rule.id))) selectedId = null
                    }
                }, Modifier.testTag("routes_delete_confirm")) { Text("Удалить") }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = cancel, Modifier.testTag("routes_delete_cancel")) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun DesktopRouteEditor.Restart(session: TunnelSnapshot) {
    apply?.let { request ->
        val ui by controller.state.collectAsState()
        SavedRoutesDialog(
            request, saved, session, waitingForNetwork = ui.waitingForNetwork,
            changingConnection = ui.changingConnection, onApply = {
                apply = null
                if (!controller.changes.applySavedRoutes(request)) {
                    draftError = "Схема сохранена. Подключение или конфиг изменились. Проверьте источник на пульте."
                }
            }, onDismiss = { apply = null }
        )
    }
}

@Composable
private fun DesktopRouteEditor.SwitchOwner() {
    pendingOwner?.let { target ->
        val fresh = directory[target.id] == target
        InstrumentDialog(
            onDismissRequest = { pendingOwner = null },
            title = { Text("Несохранённый черновик") },
            scroll = rememberScrollState(), text = {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        if (fresh) {
                            "Перейти к схеме «${directory.name(target)}»?"
                        } else {
                            "Выбранная схема изменилась. Выберите её ещё раз. Ваши правки остались в редакторе."
                        }
                    )
                    draftError?.let { Text(it, color = LightGuide.problem) }
                    if (fresh) {
                        InstrumentAuxKey({
                            controller.routes.clear(activeOwner)
                            pendingOwner = null
                            changeOwner(target.id)
                        }, Modifier.fillMaxWidth().testTag("routes_discard")) {
                            Text("Перейти без сохранения", color = LightGuide.problem)
                        }
                    }
                }
            },
            confirmButton = {
                InstrumentCommand({
                    if (saveDraft()) {
                        pendingOwner = null
                        changeOwner(target.id)
                    }
                }, Modifier.testTag("routes_save_and_leave"), enabled = fresh) { Text("Сохранить и перейти") }
            },
            dismissButton = { InstrumentKey({ pendingOwner = null }, Modifier.testTag("routes_stay")) { Text("Остаться") } },
        )
    }
}

@Composable
internal fun SavedRoutesDialog(
    request: WindowsRouteApply,
    current: StoredState,
    session: TunnelSnapshot,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
    waitingForNetwork: Boolean = false,
    changingConnection: Boolean = false,
) {
    val stale = changingConnection ||
        session.status != TunnelStatus.RUNNING ||
        session.attemptId != request.source.nativeAttempt ||
        current != request.saved
    val canRestart = request.ready && !stale && !waitingForNetwork
    InstrumentDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (canRestart) "Применить схему сейчас?" else "Схема сохранена") },
        scroll = rememberScrollState(), text = {
            Text(
                when {
                    stale ->
                        "Подключение или настройки изменились. Проверьте источник на пульте. " +
                            "Правила вступят в силу при следующем подключении."
                    waitingForNetwork ->
                        "Исходная сеть недоступна. LerNET продолжит текущий сеанс, когда сеть появится. " +
                            "Новые правила вступят в силу при следующем подключении."
                    canRestart ->
                        "Схема сохранена. LerNET переподключится к «${request.profileName}». " +
                            "Открытые соединения могут прерваться."
                    else ->
                        "У «${request.profileName}» изменились и другие параметры подключения. " +
                            "Чтобы применить их вместе со схемой, переподключитесь с пульта."
                }
            )
        },
        confirmButton = {
            if (canRestart) {
                InstrumentCommand(
                    onClick = onApply,
                    modifier = Modifier.testTag("routes_apply_now")
                ) { Text("Переподключиться") }
            } else {
                InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.testTag("routes_apply_close")) { Text("Понятно") }
            }
        },
        dismissButton = if (canRestart) {
            (
                {
                    InstrumentAuxKey(onClick = onDismiss, modifier = Modifier.testTag("routes_apply_later")) { Text("Позже") }
                }
                )
        } else {
            null
        },
    )
}
