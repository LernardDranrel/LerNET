package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import app.lernet.config.model.DnsPolicy
import app.lernet.desktop.expert.ExpertSubscriptionUpdate
import app.lernet.engine.compile.ConfigNotes
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.EditorPathReview
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfileConflict
import app.lernet.engine.compile.ProfileEditSource
import app.lernet.engine.compile.ProfileOutbounds
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.ProfileProblem
import app.lernet.engine.compile.ProfileSelection
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.text.EditorWords
import app.lernet.engine.text.SettingsWords
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.EffectiveConfigPanel
import app.lernet.ui.controls.GroupLegend
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.ProfileCertificate
import app.lernet.ui.controls.ProfileChanges
import app.lernet.ui.controls.ProfileConflictDialog
import app.lernet.ui.controls.ProfileDirectory
import app.lernet.ui.controls.ProfileDnsChoices
import app.lernet.ui.controls.ProfileExitChooser
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.ProfileInactiveIssue
import app.lernet.ui.controls.ProfileJsonPanel
import app.lernet.ui.controls.ProfileNameAndMode
import app.lernet.ui.controls.ProfilePathDialog
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProfileTransport
import app.lernet.ui.controls.SubscriptionPreview
import app.lernet.ui.controls.profileReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val editorMuted = LightGuide.muted

@Composable
fun DesktopProfileEditor(
    profile: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    onClose: () -> Unit,
) = DesktopProfileEditor(profile, saved, controller, onClose, embedded = false)

private class DesktopEditorSource(val profile: StoredProfile, val combined: ProfileSelection? = null)

private class DesktopEditorConflict(val latest: StoredProfile?, val review: ProfileConflict)

/** The workspace hosts the editor in its center. The standalone window uses the same content. */
@Composable
internal fun DesktopProfileEditor(
    source: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    onClose: () -> Unit,
    embedded: Boolean,
    startPage: ProfileProperty = ProfileProperty.DETAILS,
    onOpenCopy: ((String) -> Unit)? = null,
    onDirty: (Boolean) -> Unit = {},
) {
    var revision by remember(source.id) { mutableStateOf(DesktopEditorSource(source)) }
    val profile = revision.profile
    val baseline = remember(revision) {
        runCatching { profile.editorOutbounds(saved.defaultDnsPolicy) }.getOrNull()
    }
    if (baseline == null) {
        InstrumentDialog(onClose, title = { Text("Кассета недоступна") }, scroll = rememberScrollState(), text = {
            Text(
                "Не нашли выбранный выход. Проверьте исходную конфигурацию и импортируйте её заново.",
                Modifier.testTag("profile_missing")
            )
        }, confirmButton = { InstrumentAuxKey(onClose, Modifier.testTag("profile_close_missing")) { Text("Закрыть") } })
        return
    }
    var exits by remember(revision) { mutableStateOf(revision.combined?.exits ?: baseline) }
    val original = exits.source.owned
    var edit by remember(revision) { mutableStateOf(revision.combined?.draft ?: baseline.initial.draft) }
    fun choose(selection: ProfileSelection) {
        exits = selection.exits
        edit = selection.draft
    }
    var page by rememberSaveable(source.id) { mutableStateOf(startPage) }
    val changes = remember(edit, exits) { exits.changes(edit) }
    val latestProfile = saved.profiles.firstOrNull { it.id == profile.id }
    // Forget the previous result synchronously. Invalid or pending edits cannot reuse its Save action.
    val request = remember(profile, saved, exits, edit) { Any() }
    val activeRequest = rememberUpdatedState(request)
    var review by remember(request) { mutableStateOf<ProfileDraftReview?>(null) }
    LaunchedEffect(request) {
        review = ProfileDraftReview.inspect(saved, profile, exits, edit, controller::previewDraft)
    }
    val pending = review == null
    val problem = review?.problem
    val issue = problem?.part
    val candidate = review?.candidate
    val preview = review?.preview
    val fields = review?.fields.orEmpty()
    val changed = changes.isNotEmpty()
    val readOnly = !profile.subscriptionUrl.isNullOrBlank()
    val scope = rememberCoroutineScope()
    var refreshing by remember(profile.id) { mutableStateOf(false) }
    var copying by remember(profile.id) { mutableStateOf(false) }
    var receipt by remember(profile.id) { mutableStateOf<String?>(null) }
    val subscriptionBusy = refreshing || copying
    LaunchedEffect(changed) {
        if (changed) receipt = null
        onDirty(changed)
    }
    LaunchedEffect(latestProfile, changed) {
        if (readOnly && !changed && latestProfile != null && latestProfile != profile) {
            revision = DesktopEditorSource(latestProfile)
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    var askDns by remember { mutableStateOf(false) }
    var inactive by remember(exits, edit) { mutableStateOf<ProfileProblem?>(null) }
    var conflict by remember(revision) { mutableStateOf<DesktopEditorConflict?>(null) }
    var error by remember(edit, exits) { mutableStateOf<String?>(null) }
    var pathReview by remember(revision) { mutableStateOf<EditorPathReview?>(null) }
    val createCopy: () -> Unit = {
        val expected = profile
        if (!copying && !refreshing && receipt == null && request === activeRequest.value && exits.changes(edit).isEmpty()) {
            copying = true
            error = null
            scope.launch {
                try {
                    receipt = withContext(Dispatchers.IO) { controller.duplicateReviewedProfile(expected) }
                    if (receipt == null) error = controller.state.value.message.ifBlank { "Не удалось создать копию" }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = "Не удалось создать копию"
                } finally {
                    copying = false
                }
            }
        }
    }
    val requestClose = { if (changed) confirmDiscard = true else onClose() }
    val save: () -> Unit = {
        if (request === activeRequest.value &&
            candidate != null &&
            changed &&
            preview?.isValid == true &&
            conflict == null &&
            pathReview == null
        ) {
            error = null
            when (controller.saveEditedProfile(profile, candidate, preview)) {
                ProfileWrite.SAVED -> onClose()
                ProfileWrite.PATH_CHANGED -> pathReview = EditorPathReview(
                    saved.pathChanges(controller.state.value.saved, candidate), fields
                )
                ProfileWrite.PROFILE_CHANGED -> {
                    val snapshot = controller.state.value.saved
                    val latest = snapshot.profiles.firstOrNull { it.id == profile.id }
                    val newer = runCatching { latest?.editorOutbounds(snapshot.defaultDnsPolicy) }.getOrNull()
                    val same = !readOnly &&
                        latest != null &&
                        latest.subscriptionUrl.isNullOrBlank() &&
                        latest.source == profile.source &&
                        latest.groupId == profile.groupId
                    conflict = DesktopEditorConflict(
                        latest, ProfileConflict(ProfileSelection(exits, edit), newer, same)
                    )
                }
                ProfileWrite.FAILED -> error = controller.state.value.message.ifBlank { "Не удалось записать изменения" }
            }
        }
    }
    val content: @Composable () -> Unit = {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography, shapes = InstrumentShapes) {
            ProfileInactiveIssue(exits, inactive, { inactive = null }, {
                choose(exits.select(it, edit))
                page = ProfileProperty.SERVER
            }, { part, id -> choose(exits.restore(part, edit, id)) })
            if (confirmDiscard) {
                InstrumentDialog(
                    { confirmDiscard = false },
                    title = { Text("Выйти из редактора?") },
                    scroll = rememberScrollState(),
                    text = { Text("Изменения профиля ещё не сохранены.") },
                    confirmButton = {
                        InstrumentCommand(
                            {
                                confirmDiscard = false
                                onClose()
                            },
                            Modifier.testTag("profile_discard")
                        ) { Text("Выйти без сохранения") }
                    },
                    dismissButton = {
                        InstrumentAuxKey(
                            { confirmDiscard = false },
                            Modifier.testTag("profile_stay")
                        ) { Text("Продолжить правку") }
                    }
                )
            }
            pathReview?.let { shown ->
                val latest = controller.state.collectAsState().value.saved
                ProfilePathDialog(
                    shown, fields, !pending && saved == latest,
                    close = { if (pathReview === shown) pathReview = null },
                    inspect = {
                        if (pathReview === shown) {
                            pathReview = null
                            page = ProfileProperty.PREVIEW
                        }
                    }
                )
            }
            conflict?.let { offer ->
                fun resolve(update: () -> Unit) {
                    if (conflict !== offer) return
                    conflict = null
                    update()
                }
                ProfileConflictDialog(
                    offer.review,
                    stay = { resolve {} },
                    reload = {
                        resolve {
                            val latest = controller.state.value.saved.profiles.firstOrNull { it.id == profile.id }
                            if (latest?.selectedOutbound == null) {
                                onClose()
                            } else {
                                revision = DesktopEditorSource(latest)
                                page = ProfileProperty.DETAILS
                            }
                        }
                    },
                    combine = { choices ->
                        offer.review.combine(choices)?.let { merged ->
                            resolve {
                                revision = DesktopEditorSource(requireNotNull(offer.latest), merged)
                                page = ProfileProperty.DETAILS
                            }
                        }
                    },
                )
            }
            if (askDns) {
                InstrumentDialog(
                    { askDns = false }, title = { Text("DNS из конфига") },
                    scroll = rememberScrollState(), text = { Text(EditorWords.DNS_PROFILE_WARNING) },
                    dismissButton = { InstrumentAuxKey({ askDns = false }, Modifier.testTag("profile_dns_cancel")) { Text("Отмена") } },
                    confirmButton = {
                        InstrumentCommand({
                            askDns = false
                            edit = edit.copy(dnsPolicy = DnsPolicy.PROFILE, dnsRows = edit.dnsRows.ifEmpty { DnsDraft.add(emptyList()) })
                        }, Modifier.testTag("profile_dns_confirm")) { Text("Использовать") }
                    }
                )
            }
            Surface(color = LightGuide.background, contentColor = desktopColors.onSurface) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(if (maxWidth < 480.dp || maxHeight < 500.dp) 9.dp else 22.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InstrumentIconKey(
                                { if (page == ProfileProperty.DETAILS) requestClose() else page = ProfileProperty.DETAILS },
                                Modifier.semantics {
                                    contentDescription = if (page == ProfileProperty.DETAILS) "Закрыть редактор" else "К свойствам кассеты"
                                }
                            ) {
                                Text("‹", style = MaterialTheme.typography.titleLarge)
                            }
                            val label = edit.name.ifBlank { profile.name }
                            InstrumentHeading(
                                if (page == ProfileProperty.DETAILS) label else page.title,
                                if (page == ProfileProperty.DETAILS) page.title else label
                            )
                        }
                        Box(Modifier.fillMaxWidth().height(9.dp), contentAlignment = Alignment.Center) {
                            if (pending) {
                                var visible by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) {
                                    delay(180)
                                    visible = true
                                }
                                Box(Modifier.fillMaxWidth().testTag("profile_pending")) {
                                    if (visible) LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                            }
                        }
                        key(page, baseline) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (latestProfile == null) {
                                    Text(
                                        "Кассета удалена из библиотеки. Сохранить изменения в неё не получится.",
                                        color = LightGuide.problem
                                    )
                                }
                                if (readOnly && page == ProfileProperty.PREVIEW) {
                                    SubscriptionPreview(exits.active.number, fields, pending, preview?.isValid == true)
                                    return@Column
                                }
                                if (readOnly || page == ProfileProperty.SERVER || page == ProfileProperty.DETAILS) {
                                    ProfileExitChooser(
                                        exits,
                                        edit.server,
                                        edit.port,
                                        latestProfile != null && !subscriptionBusy,
                                        readOnly
                                    ) {
                                        choose(exits.select(it, edit))
                                    }
                                }
                                if (readOnly) {
                                    ProfileChanges(changes, exits) { part, id -> choose(exits.restore(part, edit, id)) }
                                    InstrumentPlate {
                                        GroupLegend("Кассета подписки")
                                        Text("Параметры задаёт поставщик. Чтобы изменить их, создайте независимую копию.")
                                        if (changed) {
                                            Text(
                                                "Сохраните выбор выхода или верните прежний, чтобы обновить или скопировать кассету.",
                                                color = LightGuide.warning
                                            )
                                        }
                                        ExpertSubscriptionUpdate(
                                            profile.id, !changed && latestProfile != null && !copying,
                                            onRefreshing = { refreshing = it },
                                        ) {
                                            val url = requireNotNull(profile.subscriptionUrl)
                                            withContext(Dispatchers.IO) { controller.refreshSubscriptionNow(url) }
                                        }
                                        InstrumentKey(
                                            createCopy, Modifier.fillMaxWidth().testTag("cfg-subscription-copy"),
                                            enabled = !changed && latestProfile != null && !subscriptionBusy && receipt == null
                                        ) {
                                            if (copying) {
                                                Text("Копируем…", Modifier.testTag("profile_copying"))
                                            } else {
                                                Text("Создать копию")
                                            }
                                        }
                                    }
                                    ProfileCertificate(exits.source, edit.certificate)
                                    if (pending) {
                                        Text("Проверяем выход…", color = editorMuted)
                                    } else if (preview?.isValid == true) {
                                        EffectiveConfigPanel(fields)
                                    } else {
                                        Text(
                                            issue?.let { "Проверьте поле «" + it.title + "» в копии кассеты" }
                                                ?: preview?.errors?.joinToString("\n") ?: "Невозможно собрать конфигурацию",
                                            color = LightGuide.problem
                                        )
                                    }
                                } else {
                                    when (page) {
                                        ProfileProperty.DETAILS -> {
                                            ProfileChanges(changes, exits) { part, id -> choose(exits.restore(part, edit, id)) }
                                            ProfileDirectory({ page = it }) { part ->
                                                profileReading(
                                                    part, edit.server, edit.dnsPolicy.name, edit.dnsRows.size,
                                                    preview?.isValid == true, edit.extensions, pending
                                                )
                                            }
                                            InstrumentPlate {
                                                ProfileNameAndMode(
                                                    edit.name, { edit = edit.copy(name = it) }, edit.modeOverride,
                                                    { edit = edit.copy(modeOverride = it) }, saved.mode
                                                )
                                            }
                                            InstrumentPlate {
                                                GroupLegend(EditorWords.ADVANCED)
                                                Text(EditorWords.ADVANCED_HELP, color = editorMuted, fontSize = 12.sp)
                                                Text(
                                                    "MTU " + saved.tunMtu + " " + SettingsWords.BYTES + " · " + SettingsWords.XHTTP_TITLE +
                                                        " · " +
                                                        (
                                                            if (saved.xmuxChannels == XhttpMode.SINGLE_CHANNEL) {
                                                                SettingsWords.XHTTP_SINGLE.lowercase()
                                                            } else {
                                                                saved.xmuxChannels.toString()
                                                            }
                                                            ) + " · " + SettingsWords.LOG_LEVEL.lowercase() + " · " +
                                                        when (saved.logLevel) {
                                                            "info" -> SettingsWords.LOG_INFO
                                                            "debug" -> SettingsWords.LOG_DEBUG
                                                            else -> SettingsWords.LOG_WARN
                                                        }.lowercase(),
                                                    color = editorMuted, fontSize = 12.sp
                                                )
                                            }
                                        }
                                        ProfileProperty.DNS -> {
                                            InstrumentPlate {
                                                GroupLegend(EditorWords.DNS)
                                                Text(EditorWords.DNS_WHY, color = editorMuted, fontSize = 12.sp)
                                                ProfileDnsChoices(edit.dnsPolicy, baseline.initial.draft.dnsRows, edit.dnsRows) { value ->
                                                    if (value == DnsPolicy.PROFILE) {
                                                        askDns = true
                                                    } else {
                                                        edit = edit.copy(dnsPolicy = value, dnsRows = baseline.initial.draft.dnsRows)
                                                    }
                                                }
                                                preview?.userChanges?.takeIf { it.isNotEmpty() }?.let { notes ->
                                                    Text(ConfigNotes.HEADER, color = LightGuide.warning, fontSize = 12.sp)
                                                    notes.forEach { Text("• $it", color = editorMuted, fontSize = 12.sp) }
                                                }
                                            }
                                            if (edit.dnsPolicy == DnsPolicy.PROFILE) {
                                                DnsServersEditor(edit.dnsRows) {
                                                    edit = edit.copy(dnsRows = it)
                                                }
                                            }
                                        }
                                        ProfileProperty.EXTENSIONS -> ProfileExtensionsEditor(edit.extensions) {
                                            edit =
                                                edit.copy(extensions = it)
                                        }
                                        ProfileProperty.SERVER -> key(exits.source.outboundId) {
                                            InstrumentPlate {
                                                GroupLegend(EditorWords.NODE)
                                                Text(EditorWords.NODE_WHY, color = editorMuted, fontSize = 12.sp)
                                                NetworkHostField(EditorWords.SERVER, edit.server, { edit = edit.copy(server = it) })
                                                InstrumentNumberField(
                                                    EditorWords.PORT, edit.port, { edit = edit.copy(port = it) }, 1..65535,
                                                    error = EditorWords.PORT_ERROR.takeIf { issue == ProfilePart.PORT }
                                                )
                                            }
                                            ProfileTransport(
                                                original.protocol, original.hasTls, original.transportType,
                                                edit.sni, { edit = edit.copy(sni = it) }, edit.fingerprint, {
                                                    edit = edit.copy(fingerprint = it ?: original.fingerprint, utlsDisabled = it == null)
                                                },
                                                edit.path, { edit = edit.copy(path = it) }, edit.mode, { edit = edit.copy(mode = it) },
                                                original.reality == OwnedOutbound.REALITY_PRESENT, original, edit.utlsDisabled
                                            )
                                            ProfileCertificate(exits.source, edit.certificate) { edit = edit.copy(certificate = it) }
                                        }
                                        ProfileProperty.PREVIEW -> {
                                            if (pending) Text("Проверяем параметры…", color = editorMuted)
                                            if (preview?.isValid == true) {
                                                EffectiveConfigPanel(fields)
                                                ProfileJsonPanel(review?.fullJson.orEmpty(), LocalUserCopy.current)
                                            } else if (!pending) {
                                                Text(
                                                    issue?.let { "Проверьте поле «" + it.title + "»" }
                                                        ?: preview?.errors?.joinToString("\n") ?: "Невозможно собрать конфигурацию",
                                                    color = LightGuide.problem
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        if (error != null) {
                            Text(
                                error.orEmpty(),
                                Modifier.fillMaxWidth().heightIn(max = 90.dp)
                                    .verticalScroll(rememberScrollState()).testTag("profile_error"),
                                color = LightGuide.problem
                            )
                        }
                        if (!readOnly && changed && !pending && preview?.isValid != true) {
                            InstrumentAuxKey({
                                if (problem != null && problem.outboundId != exits.source.outboundId) {
                                    inactive = problem
                                } else {
                                    page = issue.editorPage()
                                }
                            }, Modifier.fillMaxWidth().testTag("profile_problem")) {
                                Text(issue?.let { "Проверить · " + it.title } ?: "Проверить сборку", color = LightGuide.problem)
                            }
                        }
                        val copyId = receipt?.takeIf { readOnly && !changed }
                        // The confirmation may arrive one frame before the parent publishes the new library.
                        val copyAvailable = copyId != null &&
                            controller.state.collectAsState().value.saved.profiles.any {
                                it.id == copyId && it.subscriptionUrl.isNullOrBlank()
                            }
                        if (copyId != null) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (copyAvailable) "Копия в общем списке" else "Копия больше недоступна", Modifier.weight(1f))
                                InstrumentIconKey(
                                    { if (receipt == copyId) receipt = null },
                                    Modifier.size(44.dp).testTag("message_close")
                                ) {
                                    KeyIcon(KeyGlyph.Close, Modifier.size(18.dp), description = "Скрыть сообщение")
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InstrumentAuxKey(
                                requestClose,
                                Modifier.weight(1f).testTag("profile_cancel")
                            ) { Text(if (changed) "Отмена" else "Закрыть") }
                            if (!readOnly || changed) {
                                InstrumentCommand(
                                    save, Modifier.weight(1f).testTag("profile_save"),
                                    enabled = changed && preview?.isValid == true
                                ) {
                                    Text(
                                        if (pending && changed) {
                                            "Проверка…"
                                        } else if (readOnly) {
                                            "Сохранить выбор"
                                        } else {
                                            EditorWords.SAVE
                                        }
                                    )
                                }
                            } else if (copyAvailable) {
                                InstrumentCommand({
                                    if (request === activeRequest.value && receipt == copyId && exits.changes(edit).isEmpty()) {
                                        val target = controller.state.value.saved.profiles.singleOrNull {
                                            it.id == copyId && it.subscriptionUrl.isNullOrBlank()
                                        }
                                        receipt = null
                                        if (target == null) {
                                            error = "Копия больше недоступна"
                                        } else if (onOpenCopy != null) {
                                            onOpenCopy(target.id)
                                        } else {
                                            revision = DesktopEditorSource(target)
                                            page = ProfileProperty.DETAILS
                                        }
                                    }
                                }, Modifier.weight(1f).testTag("message_action"), enabled = !subscriptionBusy) {
                                    Text("Открыть копию")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (embedded) {
        content()
    } else {
        DialogWindow(
            onCloseRequest = requestClose, title = "Конфиг · " + profile.name,
            state = rememberDialogState(size = DesktopWindowSize.EDITOR.initial())
        ) {
            LaunchedEffect(window) { WindowsTitleBar.dark(window) }
            content()
        }
    }
}

private fun StoredProfile.editorOutbounds(defaultDnsPolicy: String): ProfileOutbounds? {
    val outbound = selectedOutbound ?: return null
    val policy = DnsPolicy.fromStorage(if (dnsPolicy == "SYSTEM") defaultDnsPolicy else dnsPolicy)
    return ProfileOutbounds(
        ProfileEditSource(
            name, outbound.id, outbound.singBoxJson, dnsJson, policy,
            extensionsJson, modeOverride
        ),
        outbounds.map(StoredOutbound::model)
    )
}

private fun ProfilePart?.editorPage() = when (this) {
    ProfilePart.NAME, ProfilePart.RUN_MODE -> ProfileProperty.DETAILS
    ProfilePart.DNS -> ProfileProperty.DNS
    ProfilePart.EXTENSIONS -> ProfileProperty.EXTENSIONS
    null, ProfilePart.OUTBOUND, ProfilePart.SOURCE -> ProfileProperty.PREVIEW
    else -> ProfileProperty.SERVER
}
