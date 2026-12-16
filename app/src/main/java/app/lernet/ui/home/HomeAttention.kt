package app.lernet.ui.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.ConnectionCause
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.TunnelProbeSchedule
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.components.PanelCard
import app.lernet.ui.components.copyUserText
import app.lernet.ui.controls.ConsoleLink
import app.lernet.ui.controls.FailoverNotice
import app.lernet.ui.controls.FailoverPanel
import app.lernet.ui.controls.InstrumentAction
import app.lernet.ui.controls.InstrumentActions
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentLamp
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.status.silenceBanner
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.lernetButton
import app.lernet.vpn.expert.AndroidVpnLockdown

/** Order is the priority shown on the front panel. The rest are available under «Ещё». */
@Composable
internal fun HomeDisplay.HomeAttention(
    link: ConsoleLink?,
    navigation: HomeNavigation,
    onIntent: (HomeIntent) -> Unit,
    stop: () -> Unit,
    saveJournal: (Boolean) -> Unit,
    crash: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    val onOpenDrawer = navigation.library.onChooseSource
    val attention = buildList<@Composable ColumnScope.() -> Unit> {
        if (link is ConsoleLink.Problem) {
            add {
                FailedCard(
                    cause = snapshot.cause,
                    onRetry = { onIntent(HomeIntent.ToggleConnect) },
                    onProfiles = onOpenDrawer,
                    onShareLogs = { saveJournal(false) },
                )
            }
        }
        attempts?.takeIf { expertControl == null }?.let { report ->
            add {
                FailoverReportCard(
                    report,
                    groupName = report.groupName ?: state.groups.firstOrNull { state.activeProfile?.id in it.profileIds }?.name,
                    boundary = failoverBoundary(liveMode, state.reportedLockdown),
                    onOtherFolder = onOpenDrawer,
                    onTurnOff = stop,
                )
            }
        }
        if (expertControl == null && partial) add { ChannelWaitCard(navigation.onOpenDiag) }
        if (expertControl == null && snapshot.banner != null) add { FailoverBannerCard(state, onIntent) }
        if (crash != null) add { crash() }
        if (state.skippedRules.isNotEmpty()) add { SkippedConditionsCard(state.skippedRules) }
        if (state.showLockdownHint) {
            add {
                LockdownHintCard(
                    onOpenSettings = { openVpnSettings(context) },
                    onDismiss = { onIntent(HomeIntent.DismissLockdownHint) },
                )
            }
        }
        if (state.showNotificationHint) {
            add {
                NotificationHintCard(
                    onOpenSettings = { openNotificationSettings(context) },
                    onDismiss = { onIntent(HomeIntent.DismissNotificationHint) },
                )
            }
        }
        if (changedMode) {
            add { ChangeModeCard(onIntent) }
        } else if (canChangeMode && liveMode == RunMode.PROXY) {
            add { ProxyModeNote() }
        }
    }
    AttentionZone(attention, link?.target)
}

@Composable
private fun HomeDisplay.ChannelWaitCard(onOpenDiag: () -> Unit) {
    PanelCard {
        val detail = if (waits != null) {
            stringResource(
                R.string.channel_wait_detail, waits.delayed, waits.active,
                TunnelProbeSchedule.SILENCE_MS / 1_000
            )
        } else {
            silenceBanner(ChannelHealth.PIPE_SILENT, snapshot.pipeSilentCount, snapshot.pipeTunnelCount)
        }
        Text(detail, color = LightGuide.warning, style = MaterialTheme.typography.bodyMedium)
        InstrumentAuxKey(onOpenDiag, Modifier.fillMaxWidth().lernetButton().testTag("home_wait_open")) {
            Text(stringResource(R.string.channel_wait_action))
        }
    }
}

@Composable
private fun HomeDisplay.ChangeModeCard(onIntent: (HomeIntent) -> Unit) {
    PanelCard {
        Text(
            stringResource(if (liveMode == RunMode.PROXY) R.string.next_mode_vpn else R.string.next_mode_proxy),
            style = MaterialTheme.typography.bodyMedium
        )
        if (state.activeProfile?.id == snapshot.activeProfileId) {
            InstrumentAuxKey(
                { onIntent(HomeIntent.RequestModeApply) },
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_apply_mode")
            ) {
                Text(stringResource(R.string.apply_mode_now))
            }
        }
    }
}

@Composable
private fun FailedCard(
    cause: ConnectionCause?,
    onRetry: () -> Unit,
    onProfiles: () -> Unit,
    onShareLogs: () -> Unit,
) {
    val context = LocalContext.current
    val detail = remember(cause) { cause?.technicalDetail() }
    var expanded by remember(cause) { mutableStateOf(false) }
    var copied by remember(cause) { mutableStateOf(false) }
    InstrumentPlate {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentLamp(LightGuide.problem)
            Text(
                cause?.titleRu() ?: stringResource(R.string.state_failed),
                color = LightGuide.problem, style = MaterialTheme.typography.titleMedium
            )
        }
        if (!detail.isNullOrBlank()) {
            InstrumentAuxKey(onClick = { expanded = !expanded }, modifier = Modifier.lernetButton().testTag("home_failed_details")) {
                Text(stringResource(if (expanded) R.string.hide_details else R.string.details))
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(LerNetDimens.itemGap)) {
                    Text(detail, style = MaterialTheme.typography.bodySmall)
                    InstrumentAuxKey(
                        onClick = {
                            copied = context.copyUserText(detail)
                            if (!copied) {
                                Toast.makeText(
                                    context, R.string.clipboard_write_failed, Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        modifier = Modifier.lernetButton().testTag("home_failed_copy"),
                    ) {
                        Icon(LerNetSymbols.copy(), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(if (copied) R.string.copied else R.string.copy))
                    }
                }
            }
        }
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.retry), onRetry, tag = "home_failed_retry", primary = true),
                InstrumentAction(stringResource(R.string.to_profiles), onProfiles, tag = "home_failed_library"),
            )
        )
        InstrumentAuxKey(onClick = onShareLogs, modifier = Modifier.fillMaxWidth().lernetButton()) {
            Text(stringResource(R.string.share_logs))
        }
    }
}

@Composable
private fun FailoverBannerCard(state: HomeUiState, onIntent: (HomeIntent) -> Unit) {
    val banner = state.snapshot.banner ?: return
    val verified = state.snapshot.vpnStatus == VpnStatus.ONLINE
    FailoverNotice(
        banner.fromName, banner.toName, banner.groupName, verified,
        writeWarning = if (banner.selectionWriteFailed) stringResource(R.string.home_backup_write_failed) else null
    ) { onIntent(HomeIntent.DismissBanner(banner)) }
}

@Composable
private fun LockdownHintCard(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    PanelCard {
        Text(stringResource(R.string.lockdown_hint_body), style = MaterialTheme.typography.bodyMedium)
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.lockdown_hint_open), onOpenSettings, tag = "home_lockdown_settings"),
                InstrumentAction(stringResource(R.string.dismiss), onDismiss, tag = "home_lockdown_dismiss"),
            )
        )
    }
}

@Composable
private fun NotificationHintCard(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    PanelCard {
        Text(stringResource(R.string.notification_hint_body), style = MaterialTheme.typography.bodyMedium)
        InstrumentActions(
            listOf(
                InstrumentAction(stringResource(R.string.notification_hint_open), onOpenSettings, tag = "home_notifications_settings"),
                InstrumentAction(stringResource(R.string.dismiss), onDismiss, tag = "home_notifications_dismiss"),
            )
        )
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    openSystemSettings(
        context, intent,
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
    )
}

private fun openVpnSettings(context: Context) {
    openSystemSettings(
        context, Intent(Settings.ACTION_VPN_SETTINGS),
        Intent(Settings.ACTION_WIRELESS_SETTINGS)
    )
}

private fun openSystemSettings(context: Context, vararg screens: Intent) {
    for (screen in screens) {
        try {
            context.startActivity(screen)
            return
        } catch (_: ActivityNotFoundException) {
            // Some devices provide only the parent page.
        } catch (_: SecurityException) {
            // A restricted profile may still have access to the parent page.
        }
    }
    Toast.makeText(context, R.string.home_system_settings_unavailable, Toast.LENGTH_LONG).show()
}

internal fun failoverBoundary(mode: RunMode, lockdown: AndroidVpnLockdown): TrafficBoundary = when {
    mode == RunMode.PROXY -> TrafficBoundary.PROXY
    lockdown == AndroidVpnLockdown.ENABLED -> TrafficBoundary.ANDROID_ON
    lockdown == AndroidVpnLockdown.DISABLED -> TrafficBoundary.ANDROID_OFF
    else -> TrafficBoundary.ANDROID_UNKNOWN
}

@Composable
private fun FailoverReportCard(
    report: FailoverReport,
    groupName: String?,
    boundary: TrafficBoundary,
    onOtherFolder: () -> Unit,
    onTurnOff: () -> Unit,
) {
    val proxy = boundary == TrafficBoundary.PROXY
    FailoverPanel(report.copy(groupName = groupName), boundary) {
        InstrumentKey(onClick = onOtherFolder, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.failover_other_folder))
        }
        InstrumentKey(onClick = onTurnOff, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (proxy) R.string.failover_turn_off_proxy else R.string.failover_turn_off))
        }
        if (!proxy) {
            Text(
                stringResource(R.string.failover_turn_off_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Mockup 10: a rule condition this platform cannot check is shown, not silently ignored. */
@Composable
private fun SkippedConditionsCard(rules: List<String>) {
    PanelCard(modifier = Modifier.testTag("skipped_conditions")) {
        Text(stringResource(R.string.skipped_conditions_title), style = MaterialTheme.typography.titleSmall)
        rules.take(5).forEach { title ->
            Text(stringResource(R.string.skipped_condition_android, title), style = MaterialTheme.typography.bodySmall)
        }
        if (rules.size > 5) Text("+${rules.size - 5}", style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(R.string.skipped_conditions_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProxyModeNote() {
    // In a quiet card, as on Windows: a bare line under the config looked like part of the config line.
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.home_proxy_mode_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("home_proxy_note"),
        )
    }
}
