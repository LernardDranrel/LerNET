package app.lernet.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.transfer.InvalidScheme
import app.lernet.config.transfer.RouteScheme
import app.lernet.config.transfer.SchemeIssue
import app.lernet.desktop.expert.BoardChannel
import app.lernet.desktop.expert.BranchListChannel
import app.lernet.desktop.expert.BranchRuleInspector
import app.lernet.desktop.expert.DesktopBranchWorkspace
import app.lernet.desktop.expert.DesktopRuleBranches
import app.lernet.desktop.expert.ExpertSelect
import app.lernet.desktop.expert.InspectorValue
import app.lernet.desktop.expert.MapButton
import app.lernet.desktop.expert.RuleInspector
import app.lernet.engine.text.RouteWords
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionCodec
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteStep
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.VpnEntryRules
import app.lernet.routing.policy.vpnBranchTarget
import app.lernet.routing.policy.vpnOwnerScope
import app.lernet.ui.controls.ConditionCircuit
import app.lernet.ui.controls.ConnectionNetworkEditor
import app.lernet.ui.controls.DetachedBranches
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NamedConnectionField
import app.lernet.ui.controls.PcbProbeCatalog
import app.lernet.ui.controls.PriorityArrows
import app.lernet.ui.controls.RouteChannelSource
import app.lernet.ui.controls.RouteChannelSources
import app.lernet.ui.controls.RouteCountryEditor
import app.lernet.ui.controls.RouteHistoryKeys
import app.lernet.ui.controls.RouteOutcomeDialog
import app.lernet.ui.controls.RouteOwnerChoice
import app.lernet.ui.controls.RouteOwnerDirectory
import app.lernet.ui.controls.RouteOwnerPicker
import app.lernet.ui.controls.RouteParent
import app.lernet.ui.controls.RouteParentPicker
import app.lernet.ui.controls.RoutePatternEditor
import app.lernet.ui.controls.RouteSchemeDialog
import app.lernet.ui.controls.RouteValueEditor
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.controls.rememberSchemeFiles
import app.lernet.ui.controls.routeHistoryShortcuts
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val routeBorder = LightGuide.outline
private val routeText = LightGuide.ink
private val routeMuted = LightGuide.muted
private val routeBlue = LightGuide.accent
private val routeRed = LightGuide.problem
private val routeAmber = LightGuide.warning
private val routeCard = LightGuide.panel

@Composable
fun DesktopRoutes(
    saved: StoredState,
    controller: DesktopController,
    preferredOwnerId: String? = null,
    onShowing: (String?, Int, Boolean) -> Unit = { _, _, _ -> }
) {
    val directory = remember(saved.groups, saved.profiles) {
        RouteOwnerDirectory(
            saved.groups.map { RouteOwnerChoice("grp_${it.id}", it.name, folder = true) } +
                saved.profiles.map { profile ->
                    RouteOwnerChoice(
                        profile.id, profile.name, routingOwner = profile.groupId?.let { "grp_$it" } ?: profile.id,
                        editable = !SubscriptionFolders.owned(profile.subscriptionUrl)
                    )
                }
        )
    }
    fun effective(id: String?) = id?.let { directory[it] }?.routingOwner?.takeIf { directory[it]?.editable == true }
    // A failover can change the active member while the user is editing another scheme.
    var ownerId by rememberSaveable(preferredOwnerId) {
        mutableStateOf(
            effective(preferredOwnerId)
                ?: effective(saved.selectedProfileId) ?: directory.primary.firstOrNull()?.id
        )
    }
    val owner = ownerId?.let { directory[it] }?.takeIf { it.editable } ?: directory.primary.firstOrNull()
    if (owner == null) {
        SideEffect { onShowing(null, 0, false) }
        RouteEmpty("Здесь будут правила", "Создайте папку или добавьте кассету в библиотеку, чтобы собрать первую схему.")
        return
    }
    val activeOwner = owner.id
    val ownerGroup = directory[owner.routingOwner]?.takeIf { owner.routingOwner != owner.id && it.folder }
    var draft by remember(activeOwner) { mutableStateOf(controller.routeDraft(activeOwner)) }
    var transferOpen by remember(activeOwner) { mutableStateOf(false) }
    if (transferOpen) {
        RouteSchemeDialog(activeOwner, directory.label(owner), directory.sources(), false, read = { id ->
            val current = draft
            withContext(Dispatchers.Default) {
                val source = if (id == activeOwner) {
                    current
                } else {
                    val rules = saved.rules.filter { it.profileId == id }
                    val points = VpnRuleLayout.read(saved, id)
                    DesktopController.RuleDraft(rules, rules, points, points, VpnRuleLayout.extras(saved, id))
                }
                RouteScheme.vpn(
                    directory.label(requireNotNull(directory[id])),
                    source.rules.map { it.toTransferRule() }, VpnRuleLayout.archive(source)
                )
            }
        }, apply = { document ->
            val original = draft
            val next = withContext(Dispatchers.Default) {
                val (rules, board) = document.forVpnOwner(activeOwner)
                VpnRuleLayout.import(original, rules.map { it.toStoredRule() }, board)
            }
            if (original != draft) throw InvalidScheme(SchemeIssue.CHANGED)
            draft = next
            controller.keepRuleDraft(activeOwner, draft)
        }, close = { transferOpen = false }) { rememberSchemeFiles(it) }
    }
    val rules = draft.rules
    val dirty = draft.dirty
    SideEffect { onShowing(directory.label(owner), rules.size, dirty) }
    fun keep(next: DesktopController.RuleDraft) {
        draft = next
        controller.keepRuleDraft(activeOwner, next)
    }
    LaunchedEffect(activeOwner, saved) {
        if (!draft.dirty) draft = controller.routeDraft(activeOwner)
    }
    val byId = remember(rules) { rules.associateBy { it.id } }
    val attached = remember(rules) { RouteTree.keepAttached(rules, StoredRule::id, StoredRule::parentId) }
    val waiting = remember(rules) { rules.count { it.parentId == RouteTree.ORPHAN } }
    val sockets = remember(draft.layout, draft.extras) { VpnRuleLayout.channels(draft) }
    val named = remember(rules, activeOwner, sockets) {
        namedChannelSources(rules, activeOwner).toMutableMap().apply {
            sockets.forEach { name -> putIfAbsent(name, emptyList()) }
        }
    }
    val nodes = remember(attached) { attached.map { it.asBranch() } }
    val tree = remember(activeOwner, nodes, draft.layout) { PolicyTree(vpnOwnerScope(activeOwner), nodes, positions = draft.layout) }
    val branches = remember(nodes) { DesktopRuleBranches(tree) }
    val inactive = remember(rules) { DesktopRouteTree.platformInactiveIds(rules) }
    var selectedId by rememberSaveable(activeOwner) { mutableStateOf(branches.children[null]?.firstOrNull()?.id) }
    var creatingOtherwise by rememberSaveable(activeOwner) { mutableStateOf(false) }
    var selectedChannel by rememberSaveable(activeOwner) { mutableStateOf<String?>(null) }
    var editing by rememberSaveable(activeOwner, stateSaver = routeEditorStateSaver<StoredRule?>()) { mutableStateOf<StoredRule?>(null) }
    var copyChildren by rememberSaveable(activeOwner, stateSaver = routeEditorStateSaver<List<StoredRule>>()) {
        mutableStateOf(emptyList<StoredRule>())
    }
    var deleting by remember(activeOwner) { mutableStateOf<StoredRule?>(null) }
    var discardDraft by rememberSaveable(activeOwner) { mutableStateOf(false) }
    var detachedOpen by rememberSaveable(activeOwner) { mutableStateOf(false) }
    var ownerMenu by remember(activeOwner) { mutableStateOf(false) }
    var pendingOwner by remember(activeOwner) { mutableStateOf<RouteOwnerChoice?>(null) }
    var draftError by remember(activeOwner) { mutableStateOf<String?>(null) }
    var apply by remember { mutableStateOf<WindowsRouteApply?>(null) }
    var wiring by remember(activeOwner) { mutableStateOf<DesktopWireChange?>(null) }
    fun applyEdit(edit: DesktopRouteTree.Edit, unplug: String = ""): Boolean {
        if (edit.error != null) {
            draftError = edit.error
            return false
        }
        val removed = (rules.map { it.id } - edit.rules.mapTo(mutableSetOf()) { it.id })
            .map(PolicyCanvasKeys::node)
        val next = draft.copy(rules = edit.rules, layout = draft.layout - removed.toSet())
        keep(if (unplug.isBlank()) next else VpnRuleLayout.keepingSocket(next, unplug))
        draftError = null
        return true
    }
    fun saveDraft(): Boolean {
        if (!dirty) return true
        if (!controller.commitRuleDraft(activeOwner, draft)) {
            draftError = controller.state.value.message.ifBlank { "Не удалось сохранить черновик. Повторите попытку." }
            return false
        }
        val updated = draft.rules != draft.baseline
        controller.clearRuleDraft(activeOwner)
        draft = controller.routeDraft(activeOwner)
        if (updated) apply = controller.offerSavedRoutes(activeOwner, draft.rules)
        draftError = null
        return true
    }
    fun chooseOwner(id: String) {
        ownerMenu = false
        val choice = directory[id]?.takeIf { it.editable } ?: return
        if (id != activeOwner) {
            if (dirty) pendingOwner = choice else ownerId = id
        }
    }
    val selected = byId[selectedId]?.takeIf { it.id in branches.byId }
    LaunchedEffect(named, selectedChannel) {
        if (selectedChannel != null && selectedChannel !in named) {
            selectedChannel = null
        }
    }
    val session by controller.tunnel.state.collectAsState()
    var previewProblem by remember(activeOwner, rules, saved, session.attemptId, session.status) { mutableStateOf<String?>(null) }
    LaunchedEffect(activeOwner, rules, saved, session.attemptId, session.status) {
        previewProblem = withContext(Dispatchers.Default) {
            try {
                controller.routePreview(saved, activeOwner, rules)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                "Сборка схемы не завершилась. Проверьте конфиг и условия правил."
            }
        }
    }

    fun add(parent: String?) {
        creatingOtherwise = false
        editing = newRule(activeOwner, parent, rules)
    }
    fun editRoot() {
        val existing = rules.firstOrNull { it.parentId == null && DesktopRouteTree.isElse(it) }
        creatingOtherwise = existing == null
        editing = existing ?: newRule(activeOwner, null, rules).copy(title = "Иначе")
    }
    fun inactiveReason(node: PolicyNode): String? {
        if (node.id in inactive) return "Неактивно в Windows"
        val ancestor = branches.path(node.id).firstOrNull { it.detached || !it.enabled } ?: return null
        return when {
            ancestor.detached -> "Ветка отсоединена"
            ancestor.id == node.id -> "Ветка выключена"
            else -> "Родительская ветка выключена"
        }
    }
    if (ownerMenu) RouteOwnerPicker(directory, activeOwner, { chooseOwner(it) }, { ownerMenu = false }, allowPersonal = true)
    if (detachedOpen) {
        val rows = remember(rules) {
            rules.map { rule ->
                RouteParent(
                    rule.id, rule.parentId, rule.sortIndex, displayTitle(rule), DesktopRouteTree.isElse(rule),
                    rule.shownConditions(), enabled = rule.enabled
                )
            }
        }
        val parents = remember(rules) { rules.mapNotNullTo(mutableSetOf()) { it.parentId } }
        DetachedBranches(rows, selected?.id, outcome = { id ->
            if (id in parents) "Вложенные правила" else actionLabelDesktop(byId.getValue(id))
        }, attach = { id, parent, replace ->
            detachedOpen = false
            if (applyEdit(DesktopRouteTree.place(rules, id, parent, replace))) {
                selectedId = id
                selectedChannel = null
            }
        }, edit = { id ->
            detachedOpen = false
            creatingOtherwise = false
            editing = byId[id]
        }, remove = { id ->
            detachedOpen = false
            deleting = byId[id]
        }, close = { detachedOpen = false })
    }
    val ownerPicker: @Composable () -> Unit = {
        InstrumentKey({ ownerMenu = true }, Modifier.widthIn(max = 170.dp).testTag("routes_owner")) {
            Text(directory.name(owner), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" ▾", color = routeMuted)
        }
    }
    if (discardDraft) {
        DiscardRouteChanges(
            "Сбросить весь черновик?",
            "Вернётся сохранённая схема «${directory.name(owner)}». Правки правил и положения веток будут потеряны.",
            stay = { discardDraft = false }, discard = {
                discardDraft = false
                controller.clearRuleDraft(activeOwner)
                draft = controller.routeDraft(activeOwner)
                selectedId = null
                selectedChannel = null
                draftError = null
            },
        )
    }
    val blocked = ownerMenu ||
        discardDraft ||
        detachedOpen ||
        editing != null ||
        deleting != null ||
        pendingOwner != null ||
        transferOpen ||
        apply != null ||
        wiring != null
    val steps = remember(activeOwner, draft, saved) { controller.routeSteps(activeOwner, draft) }
    fun step(direction: RouteStep) {
        if (blocked) return
        val next = controller.stepRoutes(activeOwner, draft, direction) ?: return
        draft = next
        selectedId = selectedId?.takeIf { id -> next.rules.any { it.id == id } }
        selectedChannel = null
        draftError = null
    }
    Column(Modifier.fillMaxSize().routeHistoryShortcuts(steps, !blocked, { step(it) })) {
        if (waiting > 0) {
            InstrumentAuxKey(
                { detachedOpen = true },
                Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag("detached_open")
            ) {
                Text("Вне схемы · $waiting")
            }
        }
        if (dirty || steps.available) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val commands: @Composable (Modifier) -> Unit = { width ->
                    Row(width, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MapButton(
                            "Сбросить", { discardDraft = true }, enabled = dirty && !blocked,
                            modifier = Modifier.weight(1f).testTag("routes_reset")
                        )
                        MapButton(
                            "Сохранить", { saveDraft() }, primary = true, enabled = dirty && !blocked,
                            modifier = Modifier.weight(1f).testTag("routes_save")
                        )
                    }
                }
                val status: @Composable (Modifier) -> Unit = { width ->
                    Row(width, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (steps.available) RouteHistoryKeys(steps, !blocked, compact = true, change = { step(it) })
                        Text(
                            if (dirty) "Есть несохранённые изменения" else "Как в сохранённой схеме",
                            Modifier.weight(1f), color = routeMuted, fontSize = 13.sp
                        )
                    }
                }
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                if (maxWidth < 556.dp * scale) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        status(Modifier.fillMaxWidth())
                        commands(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        status(Modifier.weight(1f))
                        commands(Modifier.width(214.dp * scale))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (draftError != null) {
            Text(draftError.orEmpty(), color = routeRed, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
        }
        if (ownerGroup != null) {
            Surface(color = Color(0xFF302B1D), shape = RoundedCornerShape(10.dp)) {
                Text(
                    "Сейчас действуют правила «${directory.name(ownerGroup)}». Личные правила заработают после выхода из папки.",
                    color = LightGuide.warning, modifier = Modifier.padding(10.dp), fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        previewProblem?.let { error ->
            Surface(color = Color(0xFF402B30), shape = RoundedCornerShape(10.dp)) {
                Text(error, color = routeRed, modifier = Modifier.padding(10.dp), fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
        }
        DesktopBranchWorkspace(
            tree, branches, selectedId, {
                selectedId = it?.id
                selectedChannel = null
            },
            targetName = { actionLabelDesktop(byId.getValue(it.id)) },
            inactiveReason = { inactiveReason(it) },
            canAdd = { true }, add = { add(it?.id) },
            move = { key, point -> keep(draft.copy(layout = draft.layout + (key to point))) },
            arrange = { keep(draft.copy(layout = emptyMap())) }, modifier = Modifier.fillMaxSize(),
            overlayOpen = blocked,
            wireTools = DesktopWireTools(draft, named.keys) { change ->
                if (!blocked && wiring == null) wiring = change
            },
            edit = { node ->
                creatingOtherwise = false
                if (node == null) editRoot() else editing = byId[node.id]
            },
            delete = { node -> deleting = byId[node.id] },
            canDelete = { node -> !node.otherwise || branches.children[node.parentId].orEmpty().size == 1 },
            scopePicker = ownerPicker,
            menuItems = { close ->
                InstrumentMenuItem(text = { Text("Перенос схемы…") }, onClick = {
                    close()
                    transferOpen = true
                })
            },
            reorder = { node, delta -> applyEdit(DesktopRouteTree.move(rules, node.id, delta)) },
            listExtras = { select ->
                named.forEach { (channel, sources) ->
                    item(key = PolicyCanvasKeys.channel(channel)) {
                        BranchListChannel(
                            channel,
                            sources.take(3).joinToString { displayTitle(it) } +
                                if (sources.size > 3) " · ещё " + (sources.size - 3) else "",
                            actionLabelDesktop("PROXY")
                        ) {
                            select(null)
                            selectedChannel = channel
                        }
                    }
                }
            },
            channels = named.map { (name, sources) ->
                BoardChannel(name, name, actionLabelDesktop("PROXY"), sources.map { it.id })
            },
            selectedChannel = selectedChannel,
            openChannel = {
                selectedId = null
                selectedChannel = it
            },
            compilePacket = {
                BoardPacketPreview.vpn(
                    DesktopRouteTree.executableRules(rules, "else-$activeOwner"), tree.scope, RoutePlatform.WINDOWS,
                )
            },
            catalog = remember(tree, saved.bypassApps) {
                PcbProbeCatalog(
                    tree,
                    vpn = VpnEntryRules(
                        RoutePlatform.WINDOWS, saved.bypassApps,
                    )
                )
            },
            inspector = { panel, dismissal, focus, go ->
                val channel = selectedChannel
                val node = branches.byId[selectedId]
                if (channel != null) {
                    RuleInspector(channel, "Выбранный канал", panel, dismissal.selection) {
                        val sources = named[channel].orEmpty()
                        InspectorValue("Источников", sources.size.toString())
                        val rows = remember(sources, branches, inactive) {
                            sources.map { source ->
                                val branch = branches.byId.getValue(source.id)
                                RouteChannelSource(
                                    source.id, branches.path(source.id).joinToString("  ›  ") { it.title },
                                    branch.conditions.blocks.flatMap { it.displayValues() }, inactiveReason(branch)
                                )
                            }
                        }
                        RouteChannelSources(rows, {
                            selectedChannel = null
                            selectedId = it
                        })
                        if (rows.isEmpty()) {
                            InstrumentAuxKey({
                                if (selectedChannel == channel &&
                                    channel in VpnRuleLayout.channels(draft) &&
                                    controller.routeDraft(activeOwner) == draft &&
                                    !blocked
                                ) {
                                    val next = VpnRuleLayout.withoutSocket(draft, channel)
                                    if (next != draft) {
                                        keep(next)
                                        selectedChannel = null
                                        dismissal.drawer?.invoke()
                                    }
                                }
                            }, Modifier.fillMaxWidth().testTag("channel_unused_delete")) {
                                Text("Удалить пустой канал")
                            }
                        }
                    }
                } else {
                    val otherwise = rules.firstOrNull { it.parentId == null && DesktopRouteTree.isElse(it) }
                    val status = when {
                        selected == null -> null
                        selected.id in inactive -> DesktopRouteTree.platformNote(selected, rules)
                        else -> node?.let(::inactiveReason)
                    }
                    BranchRuleInspector(
                        node, branches, panel, dismissal, focus, go, status,
                        destination = selected?.let(::actionLabelDesktop)
                            ?: otherwise?.let(::actionLabelDesktop) ?: actionLabelDesktop("PROXY"),
                        onEdit = {
                            creatingOtherwise = false
                            if (selected == null) editRoot() else editing = selected
                        },
                        onAdd = { add(selected?.id) },
                    ) {
                        if (selected != null) {
                            val peers = DesktopRouteTree.siblings(rules, activeOwner, selected.parentId).filterNot(DesktopRouteTree::isElse)
                            val index = peers.indexOfFirst { it.id == selected.id }
                            PriorityArrows(
                                index > 0, index >= 0 && index < peers.lastIndex,
                                { applyEdit(DesktopRouteTree.move(rules, selected.id, -1)) },
                                { applyEdit(DesktopRouteTree.move(rules, selected.id, 1)) }
                            )
                            var more by remember { mutableStateOf(false) }
                            Box {
                                MapButton("Действия ▾", { more = true })
                                InstrumentMenu(more, { more = false }) {
                                    if (!DesktopRouteTree.isElse(selected)) {
                                        InstrumentMenuItem(
                                            text = { Text(if (selected.enabled) "Выключить ветку" else "Включить ветку") },
                                            enabled = selected.id !in inactive, onClick = {
                                                more = false
                                                applyEdit(DesktopRouteTree.save(rules, selected.copy(enabled = !selected.enabled)))
                                            }
                                        )
                                        InstrumentMenuItem(
                                            text = { Text("Отсоединить ветку") },
                                            modifier = Modifier.testTag("route_detach"), onClick = {
                                                more = false
                                                if (applyEdit(DesktopRouteTree.detach(rules, selected.id))) {
                                                    selectedId = null
                                                    dismissal.drawer?.invoke()
                                                }
                                            }
                                        )
                                        InstrumentMenuItem(text = { Text("Дублировать ветку") }, onClick = {
                                            more = false
                                            DesktopRouteTree.duplicate(rules, selected.id)?.let { copy ->
                                                creatingOtherwise = false
                                                copyChildren = copy.children
                                                editing = copy.root
                                            }
                                        })
                                    }
                                    InstrumentMenuItem(
                                        text = { Text("Удалить", color = routeRed) },
                                        enabled = !DesktopRouteTree.isElse(selected) || peers.isEmpty(),
                                        onClick = {
                                            more = false
                                            deleting = selected
                                            dismissal.drawer?.invoke()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )
    }
    wiring?.let { change ->
        WireChangeDialog(change, { if (wiring === change) wiring = null }) {
            if (wiring === change) {
                wiring = null
                val current = controller.routeDraft(activeOwner)
                if (current != draft) {
                    draftError = "Схема изменилась. Выберите соединение ещё раз."
                } else {
                    applyEdit(change.edit(current, named.keys), change.unplug)
                }
            }
        }
    }
    editing?.let { edit ->
        val working = remember(rules, copyChildren) { rules + copyChildren }
        val close: () -> Unit = {
            editing = null
            creatingOtherwise = false
            copyChildren = emptyList()
        }
        RouteRuleEditor(
            draft = edit,
            rules = working,
            newOtherwise = creatingOtherwise,
            extraChannels = sockets,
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
    deleting?.let { rule ->
        val descendants = descendants(rules, rule.id)
        val decision = rememberDialogDecision(rule to rules)
        val cancel = decision.once { deleting = null }
        InstrumentDialog(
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
            },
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
                        if (applyEdit(DesktopRouteTree.delete(rules, rule.id))) selectedId = null
                    }
                }, Modifier.testTag("routes_delete_confirm")) { Text("Удалить") }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = cancel, Modifier.testTag("routes_delete_cancel")) { Text("Отмена") }
            },
        )
    }
    apply?.let { request ->
        val ui by controller.state.collectAsState()
        SavedRoutesDialog(
            request, saved, session, waitingForNetwork = ui.waitingForNetwork,
            changingConnection = ui.changingConnection, onApply = {
                apply = null
                if (!controller.applySavedRoutes(request)) {
                    draftError = "Схема сохранена. Подключение или конфиг изменились. Проверьте источник на пульте."
                }
            }, onDismiss = { apply = null }
        )
    }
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
                            controller.clearRuleDraft(activeOwner)
                            pendingOwner = null
                            ownerId = target.id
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
                        ownerId = target.id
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

private fun StoredRule.shownConditions(): RuleConditions {
    val decoded = ConditionCodec.decode(blocksJson, RuleMatch(apps, domains, domainSuffixes, cidrs, countries, processes))
    return if (blocksJson.isBlank()) {
        decoded.copy(join = MatchJoin.entries.firstOrNull { it.name.equals(join, true) } ?: decoded.join)
    } else {
        decoded
    }
}

internal fun StoredRule.asBranch() = PolicyNode(
    id = id, parentId = parentId, sortIndex = sortIndex, title = displayTitle(this), enabled = enabled,
    conditions = shownConditions(), otherwise = DesktopRouteTree.isElse(this), detached = parentId == RouteTree.ORPHAN,
    target = vpnBranchTarget(action, pipeName),
)

private fun newRule(profileId: String, parentId: String?, rules: List<StoredRule>): StoredRule = StoredRule(
    id = UUID.randomUUID().toString(), profileId = profileId, parentId = parentId,
    sortIndex = DesktopRouteTree.siblings(rules, profileId, parentId).count { !DesktopRouteTree.isElse(it) },
)

private fun descendants(rules: List<StoredRule>, id: String) =
    RouteTree.descendants(rules, id, StoredRule::id, StoredRule::parentId)

private fun orderedTree(rules: List<StoredRule>, profileId: String): List<Pair<StoredRule, Int>> {
    val children = rules.filter { it.profileId == profileId }
        .sortedWith(compareBy<StoredRule> { it.sortIndex }.thenBy { it.id }).groupBy { it.parentId }
    val out = mutableListOf<Pair<StoredRule, Int>>()
    val visited = mutableSetOf<String>()
    val pending = ArrayDeque<Pair<StoredRule, Int>>()
    children[null].orEmpty().asReversed().forEach { pending.addLast(it to 0) }
    while (pending.isNotEmpty()) {
        val entry = pending.removeLast()
        if (!visited.add(entry.first.id)) continue
        out += entry
        children[entry.first.id].orEmpty().asReversed().forEach { pending.addLast(it to entry.second + 1) }
    }
    return out
}

internal fun namedChannelSources(rules: List<StoredRule>, profileId: String): Map<String, List<StoredRule>> {
    val attached = orderedTree(rules, profileId).map { it.first }
    val parents = attached.mapNotNull { it.parentId }.toSet()
    return attached.filter { it.action.equals("PROXY", true) && it.pipeName.isNotBlank() && it.id !in parents }
        .groupBy { it.pipeName }
}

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
    val wasElse = newOtherwise || rules.firstOrNull { it.id == draft.id }?.let(DesktopRouteTree::isElse) == true
    var title by rememberSaveable(draft.id) { mutableStateOf(draft.title) }
    var parentId by rememberSaveable(draft.id) { mutableStateOf(draft.parentId) }
    var priority by rememberSaveable(draft.id) { mutableIntStateOf(draft.sortIndex) }
    var conditions by rememberSaveable(draft.id, stateSaver = routeEditorStateSaver<RuleConditions>()) {
        mutableStateOf(
            draft.shownConditions()
        )
    }
    var action by rememberSaveable(draft.id) { mutableStateOf(draft.action.uppercase()) }
    var namedPipe by rememberSaveable(draft.id) { mutableStateOf(draft.pipeName.isNotBlank()) }
    var pipeName by rememberSaveable(draft.id) { mutableStateOf(draft.pipeName) }
    val currentRule = draft.copy(parentId = parentId, blocksJson = ConditionCodec.encode(conditions))
    val platformNote = DesktopRouteTree.platformNote(currentRule, rules.filterNot { it.id == draft.id } + currentRule)
    val hasChildren = rules.any { it.parentId == draft.id }
    var terminal by rememberSaveable(draft.id) { mutableStateOf(false) }
    val replacing = terminal && hasChildren && onReplace != null
    val branching = hasChildren && !replacing
    var pending by remember(draft, rules) { mutableStateOf<StoredRule?>(null) }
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
    RouteEditorModal(
        if (wasElse) "Ветка ИНАЧЕ" else "Правило", onClose, ::save, valid, "В черновик",
        modified = modified, pending = pending != null
    ) {
        InstrumentField(
            title,
            { title = it },
            label = { Text("Название") },
            modifier = Modifier.fillMaxWidth().testTag("route_title"),
            singleLine = true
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
                outcomes, action, { actionLabelDesktop(it) }, { action = it },
                tag = { "route_outcome_" + it.lowercase() }
            )
            if (action == "BLOCK") {
                Text(BASIC_BLOCK_EXPERT_ONLY, color = routeAmber, fontSize = 12.sp)
            }
            if (action == "PROXY") {
                InstrumentTabs(
                    listOf(false, true), namedPipe, { if (it) "Другой канал" else "Основной канал" },
                    { namedPipe = it }, tag = { if (it) "route_mode_NAMED" else "route_mode_AUTO" }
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
    pending?.let { next ->
        val count = if (replacing) descendants(rules, draft.id).size else 0
        RouteOutcomeDialog(
            displayTitle(draft), actionLabelDesktop(next), count,
            draft.pipeName, dismiss = { pending = null }
        ) { keep ->
            pending = null
            if (replacing) onReplace(next, keep) else onSave(next)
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
private fun actionLabelDesktop(action: String) = when (action.uppercase()) {
    "DIRECT" -> RouteWords.DIRECT
    "BLOCK" -> RouteWords.BLOCK
    else -> RouteWords.VIA
}
internal fun actionLabelDesktop(rule: StoredRule): String =
    if (rule.action.equals("PROXY", true) && rule.pipeName.isNotBlank()) "Канал · ${rule.pipeName}" else actionLabelDesktop(rule.action)
internal fun displayTitle(rule: StoredRule): String = rule.title.ifBlank {
    if (DesktopRouteTree.isElse(rule)) "Иначе" else "Правило ${rule.sortIndex + 1}"
}

@Composable
private fun RouteEmpty(title: String, description: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = routeText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(description, color = routeMuted, fontSize = 13.sp)
        }
    }
}

internal const val BASIC_BLOCK_EXPERT_ONLY =
    "Это правило запрета создано в прошлой версии и продолжает действовать: эти адреса закрыты. Новые запреты можно добавить только " +
        "в режиме Эксперт."

/** Basic-mode actions; «Запретить» is listed only for an old ban rule being edited. */
internal fun basicDesktopActions(legacyBlock: Boolean): List<String> =
    if (legacyBlock) listOf("PROXY", "DIRECT", "BLOCK") else listOf("PROXY", "DIRECT")
