package app.lernet.ui.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.compile.ProfilePart
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.components.PanelCard
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.ProfileConflictDialog
import app.lernet.ui.controls.ProfileInactiveIssue
import app.lernet.ui.controls.ProfilePathDialog
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.theme.lernetPrimaryAction
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigEditorScreen(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    onBack: () -> Unit,
    onOpenRoutes: () -> Unit,
    events: SharedFlow<ConfigEditorEvent>,
    onOpenCopy: ((String) -> Unit)? = null,
) {
    var page by rememberSaveable { mutableStateOf(ProfileProperty.DETAILS) }
    var pendingExit by remember { mutableStateOf<ConfigExit?>(null) }
    val requestExit: (ConfigExit) -> Unit = { destination ->
        if (state.busy) {
            Unit
        } else if (state.dirty) {
            pendingExit = destination
        } else {
            when (destination) {
                ConfigExit.BACK -> onBack()
                ConfigExit.ROUTES -> onOpenRoutes()
            }
        }
    }
    val back: () -> Unit = {
        if (!state.busy) {
            if (page != ProfileProperty.DETAILS) page = ProfileProperty.DETAILS else requestExit(ConfigExit.BACK)
        }
    }
    BackHandler(enabled = page != ProfileProperty.DETAILS || state.busy || state.dirty, onBack = back)
    LaunchedEffect(state.fieldError) {
        if (state.subscriptionUrl == null) page = page.destinationFor(state.fieldError)
    }
    EditorReviews(state, onIntent) { page = it }
    pendingExit?.let { destination ->
        DiscardProfile(
            destination, onIntent, onBack, onOpenRoutes,
            dismiss = { pendingExit = null },
        )
    }
    val snackbar = remember { SnackbarHostState() }
    EditorMessages(snackbar, events, onOpenCopy, state.canUseSubscription)
    val commit: @Composable (Modifier) -> Unit = { button ->
        ProfileSaveCommand(state, button) {
            if (state.subscriptionUrl == null) page = page.destinationFor(state.previewIssue)
            onIntent(ConfigEditorIntent.Save)
        }
    }
    ConfigFrame(state, page, snackbar, back, commit) { modifier ->
        if (state.loading || state.missing) {
            MissingProfile(state, modifier) { onIntent(ConfigEditorIntent.Reload) }
        } else {
            key(page) {
                ConfigBody(
                    state, page, { page = it }, onIntent, { requestExit(ConfigExit.ROUTES) },
                    copyOffered = snackbar.currentSnackbarData?.visuals?.actionLabel != null,
                    modifier = modifier,
                )
            }
        }
    }
}

private fun ProfileProperty.destinationFor(problem: ProfilePart?): ProfileProperty = when (problem) {
    ProfilePart.DNS -> ProfileProperty.DNS
    ProfilePart.EXTENSIONS -> ProfileProperty.EXTENSIONS
    ProfilePart.NAME, ProfilePart.RUN_MODE -> ProfileProperty.DETAILS
    ProfilePart.OUTBOUND, ProfilePart.SOURCE -> ProfileProperty.PREVIEW
    null -> this
    else -> ProfileProperty.SERVER
}

@Composable
private fun EditorReviews(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    open: (ProfileProperty) -> Unit,
) {
    ProfileInactiveIssue(state.exits, state.inactiveIssue, { onIntent(ConfigEditorIntent.DismissInactiveIssue) }, {
        onIntent(ConfigEditorIntent.SelectExit(it))
        open(ProfileProperty.SERVER)
    }, { part, id -> onIntent(ConfigEditorIntent.Restore(part, id)) })
    state.pathReview?.let { shown ->
        val close = { onIntent(ConfigEditorIntent.DismissPathReview(shown)) }
        ProfilePathDialog(shown, state.fields, !state.busy && !state.previewPending, close) {
            close()
            open(ProfileProperty.PREVIEW)
        }
    }
    state.review?.let { review ->
        ProfileConflictDialog(
            review,
            stay = { onIntent(ConfigEditorIntent.Answer.Stay(review)) },
            reload = { onIntent(ConfigEditorIntent.Answer.Reload(review)) },
            combine = { choices ->
                onIntent(ConfigEditorIntent.Answer.Combine(review, choices))
                open(ProfileProperty.DETAILS)
            }
        )
    }
    if (state.confirmProfileDns) ProfileDnsDialog(onIntent)
}

private enum class ConfigExit { BACK, ROUTES }

@Composable
private fun DiscardProfile(
    destination: ConfigExit,
    onIntent: (ConfigEditorIntent) -> Unit,
    onBack: () -> Unit,
    onOpenRoutes: () -> Unit,
    dismiss: () -> Unit,
) {
    InstrumentDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.cfg_unsaved_title)) },
        scroll = rememberScrollState(), text = { Text(stringResource(R.string.cfg_unsaved_body)) },
        confirmButton = {
            InstrumentAuxKey(onClick = {
                dismiss()
                if (destination == ConfigExit.BACK) {
                    onBack()
                } else {
                    onIntent(ConfigEditorIntent.Reload)
                    onOpenRoutes()
                }
            }, modifier = Modifier.testTag("profile_discard")) { Text(stringResource(R.string.routes_leave)) }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = dismiss, modifier = Modifier.testTag("profile_stay")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EditorMessages(
    snackbar: SnackbarHostState,
    events: SharedFlow<ConfigEditorEvent>,
    onOpenCopy: ((String) -> Unit)?,
    canUseSubscription: Boolean,
) {
    val saved = stringResource(R.string.cfg_saved)
    val saveFailed = stringResource(R.string.cfg_save_failed)
    val copied = stringResource(R.string.cfg_subscription_copied)
    val copyFailed = stringResource(R.string.cfg_subscription_copy_failed)
    val openCopy = stringResource(R.string.cfg_open_copy)
    val open by rememberUpdatedState(onOpenCopy)
    val canOpen by rememberUpdatedState(canUseSubscription)
    LaunchedEffect(canUseSubscription) {
        if (!canUseSubscription) snackbar.currentSnackbarData?.takeIf { it.visuals.actionLabel != null }?.dismiss()
    }
    LaunchedEffect(events) {
        // A previous save receipt must not delay the action for a newly created copy.
        events.collectLatest { event ->
            when (event) {
                ConfigEditorEvent.Saved -> snackbar.showSnackbar(saved)
                ConfigEditorEvent.SaveFailed -> snackbar.showSnackbar(saveFailed)
                ConfigEditorEvent.CopyFailed -> snackbar.showSnackbar(copyFailed)
                is ConfigEditorEvent.Copied -> {
                    val choice = snackbar.showSnackbar(copied, actionLabel = openCopy.takeIf { open != null })
                    if (choice == SnackbarResult.ActionPerformed && canOpen) open?.invoke(event.profileId)
                }
            }
        }
    }
}

@Composable
private fun ConfigFrame(
    state: ConfigEditorUiState,
    page: ProfileProperty,
    snackbar: SnackbarHostState,
    back: () -> Unit,
    commit: @Composable (Modifier) -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val metrics = rememberCompactMetrics()
    val space = LocalWorkspaceSpace.current
    val hasCommand = !state.loading && !state.missing && (state.dirty || state.saving)
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = { InstrumentMessages(snackbar) },
        topBar = { ConfigHeader(state, page, back, hasCommand, commit) },
        bottomBar = {
            if (hasCommand && !space.short) {
                val gap = if (space.footer) 6.dp else rememberThumbZoneBottomPadding()
                commit(Modifier.padding(horizontal = metrics.gutter).padding(bottom = gap).lernetPrimaryAction())
            }
        },
    ) { padding ->
        content(Modifier.padding(padding))
    }
}

@Composable
private fun MissingProfile(state: ConfigEditorUiState, modifier: Modifier, retry: () -> Unit) {
    val metrics = rememberCompactMetrics()
    if (state.loading) {
        Column(
            modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { CircularProgressIndicator() }
    } else {
        Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(metrics.gutter).testTag("profile_missing")
        ) {
            PanelCard {
                Text(
                    stringResource(if (state.loadFailed) R.string.cfg_load_failed else R.string.cfg_missing),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    state.subscriptionNote
                        ?: stringResource(if (state.loadFailed) R.string.cfg_retry_read else R.string.cfg_missing_body)
                )
                InstrumentKey(retry, Modifier.fillMaxWidth().testTag("profile_retry")) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}

@Composable
private fun ProfileDnsDialog(onIntent: (ConfigEditorIntent) -> Unit) {
    InstrumentDialog(
        onDismissRequest = { onIntent(ConfigEditorIntent.DismissProfileDns) },
        title = { Text(stringResource(R.string.cfg_dns_warning_title)) },
        scroll = rememberScrollState(),
        text = { Text(stringResource(R.string.cfg_dns_warning_body)) },
        confirmButton = {
            InstrumentCommand(
                onClick = { onIntent(ConfigEditorIntent.ConfirmProfileDns) },
                modifier = Modifier.testTag("profile_dns_confirm")
            ) {
                Text(stringResource(R.string.cfg_dns_warning_confirm))
            }
        },
        dismissButton = {
            InstrumentAuxKey(
                onClick = { onIntent(ConfigEditorIntent.DismissProfileDns) },
                modifier = Modifier.testTag("profile_dns_cancel")
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
