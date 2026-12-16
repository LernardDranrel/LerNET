package app.lernet.ui.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.ConfigNotes
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.OwnedOutbound
import app.lernet.engine.compile.ProfilePart
import app.lernet.engine.compile.TruthFieldId
import app.lernet.engine.site.RequestEndpoint
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.components.PanelCard
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.CompactLabel
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.EffectiveConfigPanel
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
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
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.profileReading
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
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
    fun destinationFor(problem: ProfilePart?): ProfileProperty = when (problem) {
        ProfilePart.DNS -> ProfileProperty.DNS
        ProfilePart.EXTENSIONS -> ProfileProperty.EXTENSIONS
        ProfilePart.NAME, ProfilePart.RUN_MODE -> ProfileProperty.DETAILS
        ProfilePart.OUTBOUND, ProfilePart.SOURCE -> ProfileProperty.PREVIEW
        null -> page
        else -> ProfileProperty.SERVER
    }
    LaunchedEffect(state.fieldError) { if (state.subscriptionUrl == null) page = destinationFor(state.fieldError) }
    ProfileInactiveIssue(state.exits, state.inactiveIssue, { onIntent(ConfigEditorIntent.DismissInactiveIssue) }, {
        onIntent(ConfigEditorIntent.SelectExit(it))
        page = ProfileProperty.SERVER
    }, { part, id -> onIntent(ConfigEditorIntent.Restore(part, id)) })
    state.pathReview?.let { shown ->
        val close = { onIntent(ConfigEditorIntent.DismissPathReview(shown)) }
        ProfilePathDialog(shown, state.fields, !state.busy && !state.previewPending, close) {
            close()
            page = ProfileProperty.PREVIEW
        }
    }
    state.review?.let { review ->
        ProfileConflictDialog(
            review,
            stay = { onIntent(ConfigEditorIntent.Answer.Stay(review)) },
            reload = { onIntent(ConfigEditorIntent.Answer.Reload(review)) },
            combine = { choices ->
                onIntent(ConfigEditorIntent.Answer.Combine(review, choices))
                page = ProfileProperty.DETAILS
            }
        )
    }
    pendingExit?.let { destination ->
        InstrumentDialog(
            onDismissRequest = { pendingExit = null },
            title = { Text(stringResource(R.string.cfg_unsaved_title)) },
            scroll = rememberScrollState(), text = { Text(stringResource(R.string.cfg_unsaved_body)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    pendingExit = null
                    if (destination == ConfigExit.BACK) {
                        onBack()
                    } else {
                        onIntent(ConfigEditorIntent.Reload)
                        onOpenRoutes()
                    }
                }, modifier = Modifier.testTag("profile_discard")) { Text(stringResource(R.string.routes_leave)) }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { pendingExit = null }, modifier = Modifier.testTag("profile_stay")) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    val snackbar = remember { SnackbarHostState() }
    val saved = stringResource(R.string.cfg_saved)
    val saveFailed = stringResource(R.string.cfg_save_failed)
    val copied = stringResource(R.string.cfg_subscription_copied)
    val copyFailed = stringResource(R.string.cfg_subscription_copy_failed)
    val openCopy = stringResource(R.string.cfg_open_copy)
    val open by rememberUpdatedState(onOpenCopy)
    val canOpen by rememberUpdatedState(state.canUseSubscription)
    LaunchedEffect(state.canUseSubscription) {
        if (!state.canUseSubscription) snackbar.currentSnackbarData?.takeIf { it.visuals.actionLabel != null }?.dismiss()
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
    if (state.confirmProfileDns) {
        ProfileDnsDialog(onIntent)
    }
    val metrics = rememberCompactMetrics()
    val space = LocalWorkspaceSpace.current
    val hasCommand = !state.loading && !state.missing && (state.dirty || state.saving)
    val commit: @Composable (Modifier) -> Unit = { button ->
        InstrumentCommand(
            onClick = {
                if (state.subscriptionUrl == null) page = destinationFor(state.previewIssue)
                onIntent(ConfigEditorIntent.Save)
            },
            enabled = !state.busy &&
                (state.subscriptionUrl == null || !state.previewPending && state.previewIssue == null),
            modifier = button.testTag("profile_save"),
        ) {
            val issue = state.previewIssue
            val label = when {
                state.saving -> stringResource(R.string.saving)
                state.subscriptionUrl != null && state.previewPending -> stringResource(R.string.cfg_checking_exit)
                state.subscriptionUrl != null && issue != null -> stringResource(R.string.cfg_invalid_exit)
                state.subscriptionUrl != null -> stringResource(R.string.cfg_save_exit)
                issue == ProfilePart.OUTBOUND -> stringResource(R.string.cfg_check_assembly)
                issue != null -> stringResource(R.string.cfg_check_field, issue.title)
                else -> stringResource(R.string.cfg_save)
            }
            if (space.short) {
                CompactLabel(
                    label,
                    when {
                        state.saving || state.subscriptionUrl != null && state.previewPending -> "Ждём…"
                        issue != null -> "Проверить"
                        else -> stringResource(R.string.cfg_save)
                    }
                )
            } else {
                Text(label)
            }
        }
    }
    Scaffold(
        modifier = Modifier.instrumentDesk(), containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = { InstrumentMessages(snackbar) },
        topBar = {
            val title = if (page == ProfileProperty.DETAILS) state.profileName.ifBlank { page.title } else page.title
            if (space.short) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    InstrumentIconKey(back, Modifier.size(48.dp), enabled = !state.busy) {
                        Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back))
                    }
                    Box(Modifier.weight(1f)) {
                        CompactLabel(
                            title,
                            when (page) {
                                ProfileProperty.DETAILS -> "Кассета"
                                ProfileProperty.DNS -> "DNS"
                                ProfileProperty.PREVIEW -> "Сборка"
                                ProfileProperty.EXTENSIONS -> "Свойства"
                                ProfileProperty.SERVER -> "Сервер"
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    if (hasCommand) commit(Modifier.widthIn(min = 108.dp, max = 196.dp).heightIn(min = 48.dp))
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = metrics.gutter, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    InstrumentIconKey(back, enabled = !state.busy) { Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back)) }
                    InstrumentHeading(title, if (page == ProfileProperty.DETAILS) "Конфиг" else state.profileName)
                }
            }
        },
        bottomBar = {
            if (hasCommand && !space.short) {
                val gap = if (space.footer) 6.dp else rememberThumbZoneBottomPadding()
                commit(Modifier.padding(horizontal = metrics.gutter).padding(bottom = gap).lernetPrimaryAction())
            }
        },
    ) { padding ->
        when {
            state.loading -> Column(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { CircularProgressIndicator() }
            state.missing -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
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
                    InstrumentKey({ onIntent(ConfigEditorIntent.Reload) }, Modifier.fillMaxWidth().testTag("profile_retry")) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }
            else -> key(page) {
                ConfigBody(
                    state, page, { page = it }, onIntent, { requestExit(ConfigExit.ROUTES) },
                    copyOffered = snackbar.currentSnackbarData?.visuals?.actionLabel != null,
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }
}

private enum class ConfigExit { BACK, ROUTES }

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

@Composable
private fun ConfigBody(
    state: ConfigEditorUiState,
    page: ProfileProperty,
    open: (ProfileProperty) -> Unit,
    onIntent: (ConfigEditorIntent) -> Unit,
    onOpenRoutes: () -> Unit,
    copyOffered: Boolean,
    modifier: Modifier = Modifier,
) {
    val metrics = rememberCompactMetrics()
    val byId = state.fields.associateBy { it.id }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("profile_body")
            .padding(horizontal = metrics.gutter, vertical = if (LocalWorkspaceSpace.current.short) 5.dp else metrics.gutter),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        if (state.loadFailed) Text(stringResource(R.string.cfg_load_failed), color = MaterialTheme.colorScheme.error)
        if (state.subscriptionUrl != null && page == ProfileProperty.PREVIEW) {
            SubscriptionPreview(
                requireNotNull(state.exits).active.number, state.fields, state.previewPending,
                state.assembleError == null && state.engineJson.isNotBlank()
            )
            return@Column
        }
        if (state.subscriptionUrl != null || page == ProfileProperty.DETAILS || page == ProfileProperty.SERVER) {
            ProfileExitChooser(
                state.exits, state.server, state.port,
                !state.busy, state.subscriptionUrl != null
            ) {
                onIntent(ConfigEditorIntent.SelectExit(it))
            }
        }
        if (state.subscriptionUrl != null) {
            state.assembleError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            ProfileChanges(state.changes, state.exits) { part, id -> onIntent(ConfigEditorIntent.Restore(part, id)) }
            SubscriptionCard(state, onIntent, copyOffered)
            ProfileCertificate(state.exits?.source, state.certificate)
            if (state.exits?.multiple != true) {
                val address = RequestEndpoint.format(state.server, state.port.toIntOrNull() ?: 0)
                Text(address, style = MaterialTheme.typography.bodyMedium)
            }
            if (state.fields.isNotEmpty()) EffectiveConfigPanel(state.fields)
            return@Column
        }
        when (page) {
            ProfileProperty.DETAILS -> {
                ProfileChanges(state.changes, state.exits) { part, id -> onIntent(ConfigEditorIntent.Restore(part, id)) }
                ProfileDirectory(open) { part ->
                    profileReading(
                        part, state.server, state.dnsPolicy.name, state.dnsServers.size,
                        state.assembleError == null && state.engineJson.isNotBlank(), state.extensions, state.previewPending
                    )
                }
                PanelCard {
                    ProfileNameAndMode(
                        state.profileName, { onIntent(ConfigEditorIntent.Name(it)) },
                        state.modeOverride, { onIntent(ConfigEditorIntent.OverrideMode(it)) }, state.defaultMode.name
                    )
                }
                RoutesCard(byId[TruthFieldId.ROUTE_PREFIX], !state.busy, onOpenRoutes)
                LocalDefaultsCard(byId)
            }
            ProfileProperty.SERVER -> key(state.exits?.source?.outboundId) {
                NodeCard(state, onIntent)
                ProfileTransport(
                    state.protocol, state.hasTls, state.transportType,
                    state.sni, { onIntent(ConfigEditorIntent.Sni(it)) },
                    state.fingerprint, { onIntent(ConfigEditorIntent.Fingerprint(it)) },
                    state.path, { onIntent(ConfigEditorIntent.Path(it)) },
                    state.mode, { onIntent(ConfigEditorIntent.Mode(it)) },
                    state.reality || byId[TruthFieldId.REALITY]?.effectiveValue == OwnedOutbound.REALITY_PRESENT,
                    state.exits?.source?.owned, state.utlsDisabled
                )
                ProfileCertificate(state.exits?.source, state.certificate) {
                    onIntent(ConfigEditorIntent.Certificate(it))
                }
            }
            ProfileProperty.DNS -> DnsCard(state, onIntent, byId[TruthFieldId.DNS])
            ProfileProperty.PREVIEW -> {
                EffectiveConfigPanel(state.fields)
                EngineCard(state)
            }
            ProfileProperty.EXTENSIONS -> ProfileExtensionsEditor(state.extensions) { onIntent(ConfigEditorIntent.Extensions(it)) }
        }
    }
}

@Composable
private fun SubscriptionCard(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit, copyOffered: Boolean) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_subscription), stringResource(R.string.cfg_subscription_why))
        state.subscriptionNote?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (state.dirty) Text(stringResource(R.string.cfg_selection_pending), color = MaterialTheme.colorScheme.tertiary)
        InstrumentKey(
            onClick = { onIntent(ConfigEditorIntent.RefreshSubscription) },
            enabled = state.canUseSubscription,
            modifier = Modifier.fillMaxWidth().lernetButton().testTag("cfg-subscription-refresh"),
        ) {
            Text(
                stringResource(
                    if (state.subscriptionWork == EditorSubscriptionWork.REFRESH) {
                        R.string.cfg_subscription_busy
                    } else {
                        R.string.expert_subscription_refresh
                    }
                )
            )
        }
        InstrumentKey(
            onClick = { onIntent(ConfigEditorIntent.CopySubscription) },
            enabled = state.canUseSubscription && !copyOffered,
            modifier = Modifier.fillMaxWidth().lernetButton().testTag("cfg-subscription-copy"),
        ) {
            Text(
                stringResource(
                    if (state.subscriptionWork == EditorSubscriptionWork.COPY) {
                        R.string.cfg_copying
                    } else {
                        R.string.expert_subscription_copy
                    }
                )
            )
        }
    }
}

@Composable
private fun NodeCard(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_node), stringResource(R.string.cfg_node_why))
        NetworkHostField(
            stringResource(R.string.cfg_server), state.server,
            { onIntent(ConfigEditorIntent.Server(it)) },
            if (state.fieldError == ProfilePart.SERVER) stringResource(R.string.cfg_server_error) else null
        )
        InstrumentNumberField(
            stringResource(R.string.cfg_port), state.port,
            { onIntent(ConfigEditorIntent.Port(it)) }, 1..65535,
            error = if (state.fieldError == ProfilePart.PORT) stringResource(R.string.cfg_port_error) else null
        )
    }
}

@Composable
private fun DnsCard(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    dns: FieldView?,
) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_dns), stringResource(R.string.cfg_dns_why))
        if (dns != null) {
            ConfigOverrideRow(dns, stringResource(R.string.cfg_dns_servers))
        }
        ProfileDnsChoices(state.dnsPolicy, state.exits?.initial?.draft?.dnsRows ?: state.dnsServers, state.dnsServers) { choice ->
            onIntent(
                when (choice) {
                    DnsPolicy.TUNNEL -> ConfigEditorIntent.TunnelDns
                    DnsPolicy.UNDERLAY -> ConfigEditorIntent.KeepSystemDns
                    DnsPolicy.PROFILE -> ConfigEditorIntent.RequestProfileDns
                }
            )
        }
        if (state.configChanges.isNotEmpty()) {
            Column(Modifier.testTag("config_dns_changes"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(ConfigNotes.HEADER, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                state.configChanges.forEach { change ->
                    Text("• $change", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (state.dnsPolicy == DnsPolicy.PROFILE) {
            DnsServersEditor(state.dnsServers) { onIntent(ConfigEditorIntent.DnsRows(it)) }
        }
    }
}

@Composable
private fun RoutesCard(prefix: FieldView?, enabled: Boolean, onOpenRoutes: () -> Unit) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_routes), stringResource(R.string.cfg_routes_why))
        if (prefix != null) {
            ConfigOverrideRow(prefix, stringResource(R.string.cfg_route_prefix))
        }
        InstrumentAuxKey(onClick = onOpenRoutes, enabled = enabled, modifier = Modifier.fillMaxWidth().lernetButton()) {
            Text(stringResource(R.string.cfg_routes_open))
        }
    }
}

@Composable
private fun LocalDefaultsCard(
    byId: Map<TruthFieldId, FieldView>,
) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_advanced), stringResource(R.string.cfg_local_defaults_help))
        // Режим XHTTP — у сервера (NodeCard), не в общих «Дополнительно» (решения 23.10 п.8).
        TruthLine(byId, TruthFieldId.XMUX, R.string.cfg_xmux)
        TruthLine(byId, TruthFieldId.TUN_STACK, R.string.cfg_tun_stack)
        TruthLine(byId, TruthFieldId.TUN_MTU, R.string.cfg_tun_mtu)
        TruthLine(byId, TruthFieldId.LOG_LEVEL, R.string.cfg_log)
    }
}

@Composable
private fun TruthLine(byId: Map<TruthFieldId, FieldView>, id: TruthFieldId, label: Int) {
    val field = byId[id] ?: return
    ConfigOverrideRow(field, stringResource(label))
}

@Composable
private fun EngineCard(state: ConfigEditorUiState) {
    val context = LocalContext.current
    if (state.previewPending) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    state.assembleError?.let { error ->
        Text(
            stringResource(R.string.cfg_assemble_error, error), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium
        )
        return
    }
    ProfileJsonPanel(state.fullEngineJson) { raw -> context.copyUserText(raw) }
}

@Composable
private fun SectionTitle(title: String, why: String) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
