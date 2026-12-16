package app.lernet.ui.importcfg

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.config.parse.FieldError
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.components.InstrumentPageBar
import app.lernet.ui.controls.ArchiveReviewDialog
import app.lernet.ui.controls.DiscardImportDraft
import app.lernet.ui.controls.EmptyCassetteSlot
import app.lernet.ui.controls.ImportDestination
import app.lernet.ui.controls.ImportInput
import app.lernet.ui.controls.ImportModeKeys
import app.lernet.ui.controls.ImportName
import app.lernet.ui.controls.ImportReadout
import app.lernet.ui.controls.ImportSourceKeys
import app.lernet.ui.controls.ImportTapGuard
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetPrimaryAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    state: ImportUiState,
    onIntent: (ImportIntent) -> Unit,
    onBack: () -> Unit,
    onOpenRoutes: (String) -> Unit,
    folders: List<Pair<String, String>> = emptyList(),
    dnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val busyExitMessage = stringResource(R.string.import_busy_exit)
    var confirmLeave by remember { mutableStateOf(false) }
    val hasDraft = state.busy || state.reading || state.input.isNotBlank() || state.displayName.isNotBlank()
    val requestBack: () -> Unit = {
        when {
            state.cancelDownload != null -> onIntent(state.cancelDownload)
            state.reading -> onIntent(state.actions.cancelRead)
            state.busy -> scope.launch { snackbar.showSnackbar(busyExitMessage) }
            hasDraft -> confirmLeave = true
            else -> onBack()
        }
    }
    BackHandler(enabled = hasDraft) { requestBack() }
    state.archiveReview?.let { review ->
        key(review) {
            ArchiveReviewDialog(review, dismiss = { onIntent(state.actions.cancelArchive) }) { links, _ ->
                onIntent(ImportIntent.AcceptArchive(review, links))
            }
        }
    }
    if (confirmLeave && !state.busy && !state.reading) {
        key(state.actions) {
            DiscardImportDraft(
                stringResource(R.string.import_unsaved_title), stringResource(R.string.import_unsaved_body),
                stringResource(R.string.cancel), stringResource(R.string.routes_leave), { confirmLeave = false },
            ) {
                confirmLeave = false
                onBack()
            }
        }
    }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = { InstrumentMessages(snackbar) },
        topBar = { ImportTopBar(requestBack) },
    ) { padding ->
        ImportForm(
            state = state,
            folders = folders,
            dnsPolicy = dnsPolicy,
            onIntent = onIntent,
            onOpenRoutes = onOpenRoutes,
            modifier = Modifier.padding(padding),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportTopBar(onBack: () -> Unit) {
    InstrumentPageBar(
        title = { Text(stringResource(R.string.import_title)) },
        navigationIcon = {
            InstrumentIconKey(onClick = onBack) {
                Icon(LerNetSymbols.arrowBack(), contentDescription = stringResource(R.string.back))
            }
        },

    )
}

@Composable
private fun ImportSubmitBar(state: ImportUiState, destinationValid: Boolean, onIntent: (ImportIntent) -> Unit, taps: ImportTapGuard) {
    val bottomGap = rememberThumbZoneBottomPadding()
    val keys = Modifier
        .padding(start = LerNetDimens.screenPadding, end = LerNetDimens.screenPadding, top = LerNetDimens.screenPadding)
        .padding(bottom = bottomGap)
        .lernetPrimaryAction()
    state.cancelDownload?.let { cancel ->
        InstrumentAuxKey({ onIntent(cancel) }, keys.testTag("import_cancel_download")) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(LerNetDimens.itemGap))
            Text(stringResource(R.string.import_cancel_download))
        }
        return
    }
    val archive = state.inspection?.takeIf { it.archive }
    val label = when {
        state.busy -> stringResource(R.string.importing)
        state.checking -> stringResource(R.string.import_checking)
        archive != null -> stringResource(R.string.archive_preview)
        state.plan?.needsDownload == true -> stringResource(R.string.import_download)
        else -> stringResource(R.string.import_action)
    }
    key(state.actions) {
        InstrumentCommand(
            onClick = { onIntent(state.actions.submit) },
            enabled = state.canSubmit && destinationValid,
            modifier = keys.then(taps.submit).testTag("import_submit").semantics { contentDescription = label },
        ) {
            if (state.busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(LerNetDimens.itemGap))
            }
            Text(label)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportForm(
    state: ImportUiState,
    folders: List<Pair<String, String>>,
    dnsPolicy: DnsPolicy,
    onIntent: (ImportIntent) -> Unit,
    onOpenRoutes: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val metrics = rememberCompactMetrics()
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    LaunchedEffect(state.done) {
        if (state.done) {
            focus.clearFocus()
            scroll.scrollTo(0)
        }
    }
    val taps = remember { ImportTapGuard() }
    BoxWithConstraints(modifier.then(taps.surface).fillMaxWidth().imePadding()) {
        val maxErrorHeight = minOf(88.dp, maxHeight * .35f)
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(scroll)
                    .padding(metrics.gutter),
                verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
            ) {
                val enabled = !state.busy && !state.reading
                val destinationValid = !state.usesDestination ||
                    state.destinationId == null ||
                    folders.any { it.first == state.destinationId }
                if (state.done) ImportReceipt(state, onOpenRoutes)
                InstrumentPlate(fasteners = true) {
                    ImportDestination(state.plan, state.destinationId, folders, enabled) {
                        onIntent(ImportIntent.SetDestination(it))
                    }
                    if (state.input.isEmpty()) {
                        Text(
                            stringResource(R.string.import_hint),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.inspection?.archive == true) {
                        InstrumentAuxKey({ onIntent(ImportIntent.SetInput("")) }, Modifier.fillMaxWidth(), enabled) {
                            Text(stringResource(R.string.archive_clear))
                        }
                    } else {
                        ImportInput(
                            state.input, !state.busy, state.concealed,
                            state.errors.any { it.field != "folder" }, state.effectiveMode, { onIntent(ImportIntent.SetInput(it)) }
                        )
                    }
                    ImportSourceButtons(state, onIntent)
                }
                ImportReadout(
                    state.inspection, state.input, enabled, dnsPolicy,
                    progress = state.cancelDownload?.progress,
                    discard = if (state.inspection?.remote == true && state.plan?.ready != null) {
                        { onIntent(state.actions.discard) }
                    } else {
                        null
                    }
                ) {
                    onIntent(ImportIntent.SetInput(it, conceal = state.concealed))
                }
                if (state.inspection?.archive != true) {
                    ImportModeKeys(state.modeOverride, enabled) { onIntent(ImportIntent.SetMode(it)) }
                    ImportName(state.plan, state.displayName, enabled) { onIntent(ImportIntent.SetDisplayName(it)) }
                }
                if (!state.reading) ImportSubmitBar(state, destinationValid, onIntent, taps)
            }
            if (!state.done && state.errors.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = maxErrorHeight).verticalScroll(rememberScrollState())
                        .testTag("import_error").semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = metrics.gutter, vertical = 6.dp)
                ) {
                    ImportErrors(state)
                }
            }
        }
    }
}

@Composable
private fun ImportErrors(state: ImportUiState) {
    state.errors.forEach { error ->
        Text(importErrorText(error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun ImportReceipt(state: ImportUiState, onOpenRoutes: (String) -> Unit) {
    InstrumentPlate(Modifier.fillMaxWidth().testTag("import_receipt")) {
        Text(
            stringResource(R.string.import_saved, state.savedCount), style = MaterialTheme.typography.titleMedium,
            color = LightGuide.phosphor
        )
        state.firstSavedId?.let { id ->
            InstrumentKey({ onOpenRoutes(id) }, Modifier.fillMaxWidth().testTag("import_routes"), !state.busy) {
                Text(stringResource(R.string.open_routes))
            }
        }
        ImportErrors(state)
        ImportUnusedParts(state.unusedParts)
        state.skipped?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

internal fun ImportSources.Result.problem(picture: Boolean = false): Int? = when (this) {
    is ImportSources.Result.Text -> null
    ImportSources.Result.TooLarge -> R.string.import_file_too_large
    ImportSources.Result.PictureTooLarge -> R.string.import_picture_too_large
    ImportSources.Result.Unreadable -> if (picture) R.string.import_picture_unreadable else R.string.import_file_unreadable
    ImportSources.Result.NoQr -> R.string.import_qr_none
}

private val documentTypes get() = arrayOf("text/*", "application/json", "application/octet-stream")

@Composable
internal fun FirstConfigFile(receive: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<Int?>(null) }
    var reading by remember { mutableStateOf<Job?>(null) }
    var requested by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val accept = requested ?: receive
        requested = null
        if (uri != null) {
            reading?.cancel()
            reading = scope.launch {
                val result = withContext(Dispatchers.IO) {
                    ImportSources.readText(context.contentResolver, uri) { ensureActive() }
                }
                ensureActive()
                problem = result.problem()
                reading = null
                if (result is ImportSources.Result.Text) accept(result.value)
            }
        }
    }
    EmptyCassetteSlot(
        choose = {
            if (reading == null && requested == null) {
                problem = null
                requested = receive
                runCatching { picker.launch(documentTypes) }.onFailure {
                    requested = null
                    problem = R.string.import_picker_error
                }
            }
        }, error = problem?.let { stringResource(it) },
        cancelRead = reading?.let { job ->
            {
                if (reading === job) {
                    reading = null
                    job.cancel()
                }
            }
        }
    )
}

/** No automatic clipboard reads. A later manual edit cancels the outstanding file or QR result. */
@Composable
private fun ImportSourceButtons(state: ImportUiState, onIntent: (ImportIntent) -> Unit) {
    val context = LocalContext.current
    var problem by remember(state.input) { mutableStateOf<Int?>(null) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onIntent(ImportIntent.Read(uri, false))
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onIntent(ImportIntent.Read(uri, true))
    }
    if (state.reading) {
        Text(stringResource(R.string.import_reading), style = MaterialTheme.typography.bodySmall)
        InstrumentAuxKey({ onIntent(state.actions.cancelRead) }, Modifier.fillMaxWidth().testTag("import_cancel_read")) {
            Text(stringResource(R.string.import_cancel_read))
        }
    } else {
        ImportSourceKeys(!state.busy, paste = {
            val result = runCatching {
                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            }
            val text = result.getOrNull()
            problem = when {
                result.isFailure -> R.string.import_clip_error
                text.isNullOrBlank() -> R.string.import_clip_empty
                else -> {
                    onIntent(ImportIntent.SetInput(text, conceal = true))
                    null
                }
            }
        }, file = {
            problem = null
            runCatching { file.launch(documentTypes) }.onFailure { problem = R.string.import_picker_error }
        }, qr = {
            problem = null
            runCatching { picture.launch(arrayOf("image/*")) }.onFailure { problem = R.string.import_picker_error }
        })
    }
    if (state.input.isEmpty()) {
        Text(
            stringResource(R.string.import_sources_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    problem?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun importErrorText(error: FieldError): String {
    val field = when {
        error.field == "uuid" -> stringResource(R.string.import_field_uuid)
        error.field == "server" -> stringResource(R.string.import_field_server)
        error.field == "link" -> stringResource(R.string.import_field_link)
        error.field == "json" -> stringResource(R.string.import_field_json)
        error.field == "jsonUrl" -> stringResource(R.string.import_field_json_url)
        error.field == "subscription" -> stringResource(R.string.import_field_subscription)
        error.field == "subscriptionUrl" -> stringResource(R.string.import_field_subscription_url)
        error.field == "outbounds" -> stringResource(R.string.import_field_outbounds)
        error.field.startsWith("line[") && error.field.endsWith("]") -> {
            val index = error.field.removePrefix("line[").removeSuffix("]")
            stringResource(R.string.import_field_line, index)
        }
        else -> stringResource(R.string.import_source_prompt)
    }
    return stringResource(R.string.import_error_line, field, error.message)
}

@Composable
internal fun ImportUnusedParts(parts: List<String>) {
    if (parts.isEmpty()) return
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.testTag("import_unused_parts"),
    ) {
        Text(
            stringResource(R.string.import_unused_title),
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodyMedium,
        )
        parts.forEach { part ->
            Text("• $part", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
