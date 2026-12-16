package app.lernet.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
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
import app.lernet.ui.components.PanelCard
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.EffectiveConfigPanel
import app.lernet.ui.controls.HostOptions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.NumberPresentation
import app.lernet.ui.controls.ProfileCertificate
import app.lernet.ui.controls.ProfileChanges
import app.lernet.ui.controls.ProfileDirectory
import app.lernet.ui.controls.ProfileDnsChoices
import app.lernet.ui.controls.ProfileExitChooser
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.ProfileJsonPanel
import app.lernet.ui.controls.ProfileNameAndMode
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProfileTransport
import app.lernet.ui.controls.SubscriptionPreview
import app.lernet.ui.controls.TransportActions
import app.lernet.ui.controls.TransportProtocol
import app.lernet.ui.controls.TransportValues
import app.lernet.ui.controls.profileReading
import app.lernet.ui.layout.rememberCompactMetrics
import app.lernet.ui.nav.LocalWorkspaceSpace
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton

@Composable
internal fun ConfigBody(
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
            SubscriptionSummary(state, onIntent, copyOffered)
            return@Column
        }
        when (page) {
            ProfileProperty.DETAILS -> ProfileSettings(state, onIntent, byId, open, onOpenRoutes)
            ProfileProperty.SERVER -> key(state.exits?.source?.outboundId) {
                ServerSettings(state, onIntent, byId[TruthFieldId.REALITY])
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
private fun SubscriptionSummary(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit, copyOffered: Boolean) {
    state.assembleError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    ProfileChanges(state.changes, state.exits) { part, id -> onIntent(ConfigEditorIntent.Restore(part, id)) }
    SubscriptionCard(state, onIntent, copyOffered)
    ProfileCertificate(state.exits?.source, state.certificate)
    if (state.exits?.multiple != true) {
        val address = RequestEndpoint.format(state.server, state.port.toIntOrNull() ?: 0)
        Text(address, style = MaterialTheme.typography.bodyMedium)
    }
    if (state.fields.isNotEmpty()) EffectiveConfigPanel(state.fields)
}

@Composable
private fun ProfileSettings(
    state: ConfigEditorUiState,
    onIntent: (ConfigEditorIntent) -> Unit,
    byId: Map<TruthFieldId, FieldView>,
    open: (ProfileProperty) -> Unit,
    onOpenRoutes: () -> Unit,
) {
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

@Composable
private fun ServerSettings(state: ConfigEditorUiState, onIntent: (ConfigEditorIntent) -> Unit, reality: FieldView?) {
    NodeCard(state, onIntent)
    ProfileTransport(
        TransportProtocol(
            state.protocol,
            hasTls = state.hasTls,
            transport = state.transportType,
            reality = state.reality || reality?.effectiveValue == OwnedOutbound.REALITY_PRESENT,
            imported = state.exits?.source?.owned,
        ),
        values = TransportValues(
            sni = state.sni,
            fingerprint = state.fingerprint,
            path = state.path,
            mode = state.mode,
            utlsDisabled = state.utlsDisabled,
        ),
        actions = TransportActions(
            setSni = { onIntent(ConfigEditorIntent.Sni(it)) },
            setFingerprint = { onIntent(ConfigEditorIntent.Fingerprint(it)) },
            setPath = { onIntent(ConfigEditorIntent.Path(it)) },
            setMode = { onIntent(ConfigEditorIntent.Mode(it)) },
        ),
    )
    ProfileCertificate(state.exits?.source, state.certificate) {
        onIntent(ConfigEditorIntent.Certificate(it))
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
            stringResource(R.string.cfg_server),
            state.server,
            { onIntent(ConfigEditorIntent.Server(it)) },
            options = HostOptions(
                error = if (state.fieldError == ProfilePart.SERVER) stringResource(R.string.cfg_server_error) else null,
            ),
        )
        InstrumentNumberField(
            stringResource(R.string.cfg_port),
            state.port,
            { onIntent(ConfigEditorIntent.Port(it)) },
            NumberFormatSpec(1..65535),
            presentation = NumberPresentation(
                error = if (state.fieldError == ProfilePart.PORT) stringResource(R.string.cfg_port_error) else null,
            ),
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
