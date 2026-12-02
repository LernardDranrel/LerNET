package app.lernet.ui.config

import app.lernet.ui.controls.InstrumentHeading
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentRadio

import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProfileDirectory
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.engine.compile.ConfigNotes
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.FieldView
import app.lernet.engine.compile.TlsHandshake
import app.lernet.engine.compile.TruthFieldId
import app.lernet.ui.components.PanelCard
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.layout.rememberThumbZoneBottomPadding
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
import app.lernet.ui.theme.lernetPrimaryAction
import kotlinx.coroutines.flow.SharedFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigEditorScreen(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    onBack: () -> Unit,
    onOpenRoutes: () -> Unit,
    events: SharedFlow<ConfigEditorEvent>,
) {
    var page by rememberSaveable { mutableStateOf(ProfileProperty.DETAILS) }
    var pendingExit by remember { mutableStateOf<ConfigExit?>(null) }
    val requestExit: (ConfigExit) -> Unit = { destination ->
        if (state.saving) {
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
    val back = { if (page != ProfileProperty.DETAILS) page = ProfileProperty.DETAILS else requestExit(ConfigExit.BACK) }
    BackHandler(enabled = page != ProfileProperty.DETAILS || state.saving || state.dirty, onBack = back)
    LaunchedEffect(state.fieldError) {
        when (state.fieldError) {
            ConfigFieldError.DNS -> page = ProfileProperty.DNS
            ConfigFieldError.EXTENSIONS -> page = ProfileProperty.EXTENSIONS
            ConfigFieldError.SERVER, ConfigFieldError.PORT -> page = ProfileProperty.SERVER
            null -> Unit
        }
    }
    pendingExit?.let { destination ->
        InstrumentDialog(
            onDismissRequest = { pendingExit = null },
            title = { Text(stringResource(R.string.cfg_unsaved_title)) },
            text = { Text(stringResource(R.string.cfg_unsaved_body)) },
            confirmButton = {
                InstrumentAuxKey(onClick = {
                    pendingExit = null
                    if (destination == ConfigExit.BACK) onBack() else onOpenRoutes()
                }) { Text(stringResource(R.string.routes_leave)) }
            },
            dismissButton = {
                InstrumentAuxKey(onClick = { pendingExit = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    val snackbar = remember { SnackbarHostState() }
    val saved = stringResource(R.string.cfg_saved)
    val saveFailed = stringResource(R.string.cfg_save_failed)
    val copied = stringResource(R.string.cfg_subscription_copied)
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                ConfigEditorEvent.Saved -> snackbar.showSnackbar(saved)
                ConfigEditorEvent.SaveFailed -> snackbar.showSnackbar(saveFailed)
                ConfigEditorEvent.Copied -> snackbar.showSnackbar(copied)
            }
        }
    }
    if (state.confirmProfileDns) {
        ProfileDnsDialog(onIntent)
    }
    val metrics = rememberCompactMetrics()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = metrics.gutter, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                InstrumentIconKey(back, enabled = !state.saving) { Icon(LerNetSymbols.arrowBack(), stringResource(R.string.back)) }
                InstrumentHeading(if (page == ProfileProperty.DETAILS) state.profileName.ifBlank { page.title } else page.title,
                    if (page == ProfileProperty.DETAILS) "Конфиг" else state.profileName)
            }
        },
        bottomBar = {
            if (!state.loading && !state.missing && state.subscriptionUrl == null) {
                InstrumentCommand(
                    onClick = { onIntent(ConfigEditorIntent.Save) },
                    enabled = !state.saving,
                    modifier = Modifier
                        .padding(horizontal = metrics.gutter)
                        .padding(bottom = rememberThumbZoneBottomPadding())
                        .lernetPrimaryAction(),
                ) {
                    Text(stringResource(if (state.saving) R.string.saving else R.string.cfg_save))
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> Column(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { CircularProgressIndicator() }
            state.missing -> Text(
                stringResource(R.string.cfg_missing),
                modifier = Modifier.padding(padding).padding(metrics.gutter),
            )
            else -> androidx.compose.runtime.key(page) {
                ConfigBody(state, page, { page = it }, onIntent, { requestExit(ConfigExit.ROUTES) }, Modifier.padding(padding))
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
        text = { Text(stringResource(R.string.cfg_dns_warning_body)) },
        confirmButton = {
            InstrumentAuxKey(onClick = { onIntent(ConfigEditorIntent.ConfirmProfileDns) }) {
                Text(stringResource(R.string.cfg_dns_warning_confirm))
            }
        },
        dismissButton = {
            InstrumentAuxKey(onClick = { onIntent(ConfigEditorIntent.DismissProfileDns) }) {
                Text(stringResource(R.string.cfg_keep_system))
            }
        },
    )
}

@Composable
private fun ConfigBody(
    state: ConfigEditorUiState, page: ProfileProperty, open: (ProfileProperty) -> Unit,
    onIntent: (ConfigEditorIntent) -> Unit,
    onOpenRoutes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val metrics = rememberCompactMetrics()
    val byId = state.fields.associateBy { it.id }
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(metrics.gutter),
        verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap),
    ) {
        if (state.subscriptionUrl != null) {
            SubscriptionCard(state, onIntent)
            Text("${state.server}:${state.port}", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        when (page) {
            ProfileProperty.DETAILS -> {
                ProfileDirectory(open) { part -> when (part) {
                    ProfileProperty.SERVER -> state.server
                    ProfileProperty.DNS -> state.dnsServers.size.toString()
                    else -> ""
                } }
                RoutesCard(byId[TruthFieldId.ROUTE_PREFIX], onOpenRoutes)
                LocalDefaultsCard(state, onIntent, byId)
            }
            ProfileProperty.SERVER -> {
                NodeCard(state, onIntent)
                DisguiseCard(state, onIntent, byId[TruthFieldId.REALITY])
            }
            ProfileProperty.DNS -> DnsCard(state, onIntent, byId[TruthFieldId.DNS])
            ProfileProperty.PREVIEW -> EngineCard(state, onIntent)
            ProfileProperty.EXTENSIONS -> ProfileExtensionsEditor(state.extensions) { onIntent(ConfigEditorIntent.Extensions(it)) }
        }
    }
}

@Composable
private fun SubscriptionCard(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_subscription), stringResource(R.string.cfg_subscription_why))
        state.subscriptionNote?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        InstrumentKey(
            onClick = { onIntent(ConfigEditorIntent.RefreshSubscription) },
            enabled = !state.subscriptionBusy && !state.saving,
            modifier = Modifier.lernetButton().testTag("cfg-subscription-refresh"),
        ) {
            Text(stringResource(if (state.subscriptionBusy) R.string.cfg_subscription_busy else R.string.expert_subscription_refresh))
        }
        InstrumentKey(
            onClick = { onIntent(ConfigEditorIntent.CopySubscription) },
            modifier = Modifier.lernetButton().testTag("cfg-subscription-copy"),
        ) {
            Text(stringResource(R.string.expert_subscription_copy))
        }
    }
}

@Composable
private fun NodeCard(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_node), stringResource(R.string.cfg_node_why))
        NetworkHostField(stringResource(R.string.cfg_server), state.server,
            { onIntent(ConfigEditorIntent.Server(it)) }, if (state.fieldError == ConfigFieldError.SERVER) stringResource(R.string.cfg_server_error) else null)
        InstrumentNumberField(stringResource(R.string.cfg_port), state.port,
            { onIntent(ConfigEditorIntent.Port(it)) }, 1..65535,
            error = if (state.fieldError == ConfigFieldError.PORT) stringResource(R.string.cfg_port_error) else null)
    }
}

@Composable
private fun DisguiseCard(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    reality: FieldView?,
) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_disguise), stringResource(R.string.cfg_disguise_why))
        InstrumentField(
            value = state.sni,
            onValueChange = { onIntent(ConfigEditorIntent.Sni(it)) },
            label = { Text(stringResource(R.string.cfg_sni)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        if (reality != null) {
            ConfigOverrideRow(reality, stringResource(R.string.cfg_reality))
        }
        if (state.hasTls) {
            // Shown as written in the profile: «chrome» from an old import stays until changed here.
            val defaultLabel = stringResource(R.string.cfg_fingerprint_default, TlsHandshake.DEFAULT_FINGERPRINT)
            ChoiceField(
                label = stringResource(R.string.cfg_fingerprint),
                value = state.fingerprint,
                options = (TlsHandshake.CHOICES + state.fingerprint).distinct(),
                onSelect = { onIntent(ConfigEditorIntent.Fingerprint(it)) },
                hint = stringResource(R.string.cfg_fingerprint_help),
                blankLabel = defaultLabel,
            )
        }
        if (state.hasTransport) {
            InstrumentField(
                value = state.path,
                onValueChange = { onIntent(ConfigEditorIntent.Path(it)) },
                label = { Text(stringResource(R.string.cfg_path)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        // Как на Windows во вкладке «Удалённый сервер»: режим XHTTP у сервера, не в «Дополнительно».
        if (state.transportType == "xhttp" || state.transportType == "splithttp") {
            ChoiceField(
                label = stringResource(R.string.cfg_mode),
                value = state.mode,
                options = (listOf("", "auto", "packet-up", "stream-up", "stream-one", "stream-on") + state.mode).distinct(),
                onSelect = { onIntent(ConfigEditorIntent.Mode(it)) },
                hint = stringResource(R.string.cfg_mode_help),
            )
        }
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
        PolicyChoice(state.dnsPolicy, onIntent)
        if (state.configChanges.isNotEmpty()) {
            Column(Modifier.testTag("config_dns_changes"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(ConfigNotes.HEADER, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                state.configChanges.forEach { change ->
                    Text("• $change", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (state.dnsPolicy == DnsPolicy.PROFILE) {
            state.dnsServers.forEach { draft ->
                DnsEditor(draft, state.fieldError, onIntent)
            }
        }
    }
}

@Composable
private fun PolicyChoice(policy: DnsPolicy, onIntent: (ConfigEditorIntent) -> Unit) {
    RadioLine(
        selected = policy == DnsPolicy.TUNNEL,
        label = stringResource(R.string.cfg_dns_tunnel),
        onClick = { onIntent(ConfigEditorIntent.TunnelDns) },
    )
    RadioLine(
        selected = policy == DnsPolicy.UNDERLAY,
        label = stringResource(R.string.cfg_keep_system),
        onClick = { onIntent(ConfigEditorIntent.KeepSystemDns) },
    )
    RadioLine(
        selected = policy == DnsPolicy.PROFILE,
        label = stringResource(R.string.cfg_use_profile),
        onClick = { onIntent(ConfigEditorIntent.RequestProfileDns) },
    )
}

@Composable
private fun RadioLine(selected: Boolean, label: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        InstrumentRadio(selected = selected, onClick = onClick)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DnsEditor(
    draft: DnsServerDraft,
    fieldError: ConfigFieldError?,
    onIntent: (ConfigEditorIntent) -> Unit,
) {
    val title = draft.tag.ifBlank { stringResource(R.string.cfg_dns_servers) }
    Text(title, style = MaterialTheme.typography.labelLarge)
    ChoiceField(
        label = stringResource(R.string.cfg_dns_type),
        value = draft.type,
        options = (listOf("udp", "tcp", "tls", "https", "quic", "h3", "local") + draft.type).distinct(),
        onSelect = { onIntent(ConfigEditorIntent.DnsType(draft.index, it)) },
        hint = stringResource(R.string.cfg_dns_type_help),
    )
    if (DnsDraft.needsAddress(draft) || draft.server.isNotBlank())
        NetworkHostField(stringResource(R.string.cfg_dns_address), draft.server,
            { onIntent(ConfigEditorIntent.DnsServer(draft.index, it)) },
            if (fieldError == ConfigFieldError.DNS && draft.server.isBlank()) stringResource(R.string.cfg_dns_error) else null)
}

@Composable
private fun RoutesCard(prefix: FieldView?, onOpenRoutes: () -> Unit) {
    PanelCard {
        SectionTitle(stringResource(R.string.cfg_routes), stringResource(R.string.cfg_routes_why))
        if (prefix != null) {
            ConfigOverrideRow(prefix, stringResource(R.string.cfg_route_prefix))
        }
        InstrumentAuxKey(onClick = onOpenRoutes, modifier = Modifier.lernetButton()) {
            Text(stringResource(R.string.cfg_routes_open))
        }
    }
}

@Composable
private fun LocalDefaultsCard(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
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
private fun EngineCard(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit) {
    val clipboard = LocalClipboardManager.current
    PanelCard {
        Text(stringResource(R.string.cfg_engine), style = MaterialTheme.typography.titleMedium)
        state.assembleError?.let { error ->
            Text(
                stringResource(R.string.cfg_assemble_error, error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        InstrumentAuxKey(onClick = { onIntent(ConfigEditorIntent.ToggleEngine) }, modifier = Modifier.lernetButton()) {
            val label = if (state.showEngine) R.string.cfg_engine_hide else R.string.cfg_engine_show
            Text(stringResource(label))
        }
        InstrumentKey(
            onClick = { clipboard.setText(AnnotatedString(state.fullEngineJson)) },
            enabled = state.fullEngineJson.isNotBlank() && state.assembleError == null
        ) {
            Icon(LerNetSymbols.copy(), contentDescription = null)
            Text(stringResource(R.string.cfg_copy_json))
        }
        Text(
            stringResource(R.string.cfg_json_secret_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
        if (state.showEngine) {
            SelectionContainer {
                Text(
                    state.fullEngineJson.ifBlank { stringResource(R.string.cfg_unset) },
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun ChoiceField(
    label: String,
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    hint: String,
    blankLabel: String? = null,
) {
    val blank = blankLabel ?: stringResource(R.string.cfg_system_defined)
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            InstrumentKey(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(value.ifBlank { blank }, modifier = Modifier.weight(1f))
                Icon(LerNetSymbols.expandMore(), contentDescription = null)
            }
            InstrumentMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    InstrumentMenuItem(
                        text = { Text(option.ifBlank { blank }) },
                        onClick = {
                            onSelect(option)
                            expanded = false
                        }
                    )
                }
            }
        }
        Text(
            hint, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SectionTitle(title: String, why: String) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun errorText(actual: ConfigFieldError?, expected: ConfigFieldError, message: Int): (@Composable () -> Unit)? {
    if (actual != expected) return null
    return { Text(stringResource(message)) }
}
