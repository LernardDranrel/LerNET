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
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.text.EditorWords
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.ProfileProperty
import kotlinx.coroutines.delay

@Composable
fun DesktopProfileEditor(
    profile: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    onClose: () -> Unit,
) = DesktopProfileEditor(profile, saved, controller, DesktopProfileActions(onClose), embedded = false)

/** The workspace and the standalone window share both the draft and the same approval path. */
@Composable
internal fun DesktopProfileEditor(
    source: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    actions: DesktopProfileActions,
    embedded: Boolean,
    startPage: ProfileProperty = ProfileProperty.DETAILS,
) {
    var revision by remember(source.id) { mutableStateOf(DesktopEditorSource(source)) }
    val profile = revision.profile
    val baseline = remember(revision) {
        runCatching { profile.editorOutbounds(saved.defaultDnsPolicy) }.getOrNull()
    }
    if (baseline == null) {
        MissingProfile(actions.onClose)
        return
    }
    val scope = rememberCoroutineScope()
    val callbacks = rememberUpdatedState(actions)
    val page = rememberSaveable(source.id) { mutableStateOf(startPage) }
    val copy = remember(profile.id) { SubscriptionCopyState() }
    val form = remember(revision, controller) {
        DesktopProfileForm(revision, baseline, controller, callbacks, scope, copy, page) { revision = it }
    }
    val latest = saved.profiles.firstOrNull { it.id == profile.id }
    val inspection = form.rememberInspection(saved)
    LaunchedEffect(form.changed) {
        if (form.changed) copy.receipt = null
        callbacks.value.onDirty(form.changed)
    }
    LaunchedEffect(latest, form.changed) {
        if (form.readOnly && !form.changed && latest != null && latest != profile) {
            revision = DesktopEditorSource(latest)
        }
    }
    if (embedded) {
        form.EditorContent(inspection, latest != null)
    } else {
        DialogWindow(
            onCloseRequest = form::requestClose, title = "Конфиг · " + profile.name,
            state = rememberDialogState(size = DesktopWindowSize.EDITOR.initial())
        ) {
            LaunchedEffect(window) { WindowsTitleBar.dark(window) }
            form.EditorContent(inspection, latest != null)
        }
    }
}

@Composable
private fun MissingProfile(onClose: () -> Unit) {
    InstrumentDialog(onClose, title = { Text("Кассета недоступна") }, scroll = rememberScrollState(), text = {
        Text(
            "Не нашли выбранный выход. Проверьте исходную конфигурацию и импортируйте её заново.",
            Modifier.testTag("profile_missing")
        )
    }, confirmButton = { InstrumentAuxKey(onClose, Modifier.testTag("profile_close_missing")) { Text("Закрыть") } })
}

/** Retire a pending Save synchronously, including another input event in the same frame. */
@Composable
private fun DesktopProfileForm.rememberInspection(saved: StoredState): DesktopProfileReview {
    val captured = selection
    val request = remember(this, saved, captured) { Any() }
    val current = rememberUpdatedState(request)
    var review by remember(request) { mutableStateOf<ProfileDraftReview?>(null) }
    LaunchedEffect(request) {
        review = ProfileDraftReview.inspect(saved, profile, captured.exits, captured.draft, controller.assembly::previewDraft)
    }
    return DesktopProfileReview(saved, review) { request === current.value && selection === captured }
}

@Composable
private fun DesktopProfileForm.EditorContent(inspection: DesktopProfileReview, available: Boolean) {
    MaterialTheme(colorScheme = desktopColors, typography = desktopTypography, shapes = InstrumentShapes) {
        ProfileDialogs(inspection)
        Surface(color = LightGuide.background, contentColor = desktopColors.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(if (maxWidth < 480.dp || maxHeight < 500.dp) 9.dp else 22.dp)) {
                    Header(inspection.pending)
                    key(page, baseline) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PropertyPage(inspection, available)
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    Problems(inspection)
                    Commands(inspection)
                }
            }
        }
    }
}

@Composable
private fun DesktopProfileForm.Header(pending: Boolean) {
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
            parent = if (page == ProfileProperty.DETAILS) page.title else label,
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
}

@Composable
private fun DesktopProfileForm.Problems(inspection: DesktopProfileReview) {
    val issue = inspection.issue
    val problem = inspection.review?.problem
    if (error != null) {
        Text(
            error.orEmpty(),
            Modifier.fillMaxWidth().heightIn(max = 90.dp)
                .verticalScroll(rememberScrollState()).testTag("profile_error"),
            color = LightGuide.problem
        )
    }
    if (!readOnly && changed && !inspection.pending && inspection.preview?.isValid != true) {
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
}

@Composable
private fun DesktopProfileForm.Commands(inspection: DesktopProfileReview) {
    val copyId = copy.receipt?.takeIf { readOnly && !changed }
    // A copy may have committed one frame before the parent publishes the new library.
    val copyAvailable = copyId != null && controller.state.collectAsState().value.saved.profiles.any {
        it.id == copyId && it.subscriptionUrl.isNullOrBlank()
    }
    if (copyId != null) CopyReceipt(copyId, copyAvailable)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InstrumentAuxKey(
            ::requestClose, Modifier.weight(1f).testTag("profile_cancel")
        ) { Text(if (changed) "Отмена" else "Закрыть") }
        if (!readOnly || changed) {
            InstrumentCommand(
                { save(inspection) }, Modifier.weight(1f).testTag("profile_save"),
                enabled = changed && inspection.preview?.isValid == true
            ) {
                Text(
                    when {
                        inspection.pending && changed -> "Проверка…"
                        readOnly -> "Сохранить выбор"
                        else -> EditorWords.SAVE
                    }
                )
            }
        } else if (copyId != null && copyAvailable) {
            InstrumentCommand(
                { openCopy(copyId, inspection) }, Modifier.weight(1f).testTag("message_action"), enabled = !copy.busy
            ) { Text("Открыть копию") }
        }
    }
}

@Composable
private fun DesktopProfileForm.CopyReceipt(copyId: String, copyAvailable: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (copyAvailable) "Копия в общем списке" else "Копия больше недоступна", Modifier.weight(1f))
        InstrumentIconKey(
            { if (copy.receipt == copyId) copy.receipt = null },
            Modifier.size(44.dp).testTag("message_close")
        ) {
            KeyIcon(KeyGlyph.Close, Modifier.size(18.dp), description = "Скрыть сообщение")
        }
    }
}

private fun ProfilePart?.editorPage() = when (this) {
    ProfilePart.NAME, ProfilePart.RUN_MODE -> ProfileProperty.DETAILS
    ProfilePart.DNS -> ProfileProperty.DNS
    ProfilePart.EXTENSIONS -> ProfileProperty.EXTENSIONS
    null, ProfilePart.OUTBOUND, ProfilePart.SOURCE -> ProfileProperty.PREVIEW
    else -> ProfileProperty.SERVER
}
