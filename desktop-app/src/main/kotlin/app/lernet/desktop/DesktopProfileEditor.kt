package app.lernet.desktop

import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.InstrumentPlate
import app.lernet.ui.controls.InstrumentShapes
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentRadio

import app.lernet.ui.controls.LightGuide

import androidx.compose.runtime.saveable.rememberSaveable
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProfileDirectory
import app.lernet.ui.controls.InstrumentHeading
import app.lernet.engine.text.EditorWords
import app.lernet.engine.text.SettingsWords
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.OutboundPatch
import app.lernet.engine.compile.TlsHandshake
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

private val editorMuted = LightGuide.muted
private val editorWarning = LightGuide.warning

@Composable
fun DesktopProfileEditor(
    profile: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    onClose: () -> Unit,
) = DesktopProfileEditor(profile, saved, controller, onClose, embedded = false)

/** The workspace hosts the editor in its center. The standalone window uses the same content. */
@Composable
internal fun DesktopProfileEditor(
    source: StoredProfile,
    saved: StoredState,
    controller: DesktopController,
    onClose: () -> Unit,
    embedded: Boolean,
    startPage: ProfileProperty = ProfileProperty.DETAILS,
    onDirty: (Boolean) -> Unit = {},
) {
    val profile = remember(source.id) { source }
    val outbound = profile.selectedOutbound ?: return
    val original = remember(profile.id) { OutboundPatch.read(outbound.singBoxJson) }
    val originalDns = remember(profile.id) { DnsDraft.read(profile.dnsJson).ifEmpty { listOf(DnsServerDraft(0,"udp","dns-profile","","")) } }
    var dnsRows by remember(profile.id) { mutableStateOf(originalDns) }
    var extensions by rememberSaveable(profile.id) { mutableStateOf(profile.extensionsJson ?: "{}") }
    val metadata = remember(extensions) { runCatching { app.lernet.config.model.ProfileExtensions.stored(extensions) } }
    var page by rememberSaveable(profile.id) { mutableStateOf(startPage) }
    var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
    var server by rememberSaveable(profile.id) { mutableStateOf(original.server) }
    var port by rememberSaveable(profile.id) { mutableStateOf(original.port) }
    var sni by rememberSaveable(profile.id) { mutableStateOf(original.sni) }
    var path by rememberSaveable(profile.id) { mutableStateOf(original.path) }
    var transportMode by rememberSaveable(profile.id) { mutableStateOf(original.mode) }
    var fingerprint by rememberSaveable(profile.id) { mutableStateOf(original.fingerprint) }
    var runMode by rememberSaveable(profile.id) { mutableStateOf(profile.modeOverride ?: "SYSTEM") }
    // Each config has its own DNS choice (as on Android); a legacy «SYSTEM» shows as the global value.
    var dnsPolicy by rememberSaveable(profile.id) { mutableStateOf(profile.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy) }
    var xhttpModeOpen by remember { mutableStateOf(false) }

    val parsedPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
    val effectiveDnsPolicy = if (dnsPolicy == "SYSTEM") saved.defaultDnsPolicy else dnsPolicy
    val dnsValid = effectiveDnsPolicy != "PROFILE" || dnsRows.all { !DnsDraft.needsAddress(it) || it.server.isNotBlank() }
    val valid = name.isNotBlank() && server.isNotBlank() && parsedPort != null && dnsValid && metadata.isSuccess
    val candidate = remember(
        name, server, port, sni, path, transportMode, fingerprint, runMode, dnsPolicy, dnsRows, metadata, saved.defaultDnsPolicy,
    ) {
        // Only a fingerprint changed here is written; an untouched profile keeps its TLS block as is.
        val changedFingerprint = fingerprint.takeIf { it != original.fingerprint }
        val patched = if (parsedPort != null) {
            OutboundPatch.write(outbound.singBoxJson, server, parsedPort, sni, path, transportMode, changedFingerprint)
        } else {
            outbound.singBoxJson
        }
        val dns = if (effectiveDnsPolicy == "PROFILE") DnsDraft.write(profile.dnsJson, dnsRows) else profile.dnsJson
        profile.copy(
            name = name.trim(),
            outbounds = profile.outbounds.map { if (it.id == profile.selectedOutboundId) it.copy(singBoxJson = patched) else it },
            dnsJson = dns,
            extensionsJson = metadata.getOrNull(),
            dnsPolicy = dnsPolicy,
            modeOverride = runMode.takeUnless { it == "SYSTEM" },
        )
    }
    val preview = remember(candidate, saved.rules, saved.mode, saved.tunMtu, saved.xmuxChannels, saved.directDnsServer) {
        if (valid) runCatching { controller.preview(profile.id, candidate) }.getOrNull() else null
    }

    val changed = name != profile.name || server != original.server || port != original.port || sni != original.sni ||
        path != original.path || transportMode != original.mode || fingerprint != original.fingerprint || dnsRows != originalDns ||
        runMode != (profile.modeOverride ?: "SYSTEM") || dnsPolicy != (profile.dnsPolicy.takeUnless { it == "SYSTEM" } ?: saved.defaultDnsPolicy) ||
        extensions != (profile.extensionsJson ?: "{}")
    LaunchedEffect(changed) { onDirty(changed) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestClose = { if (changed) confirmDiscard = true else onClose() }
    val content: @Composable () -> Unit = {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography, shapes = InstrumentShapes) {
            if (confirmDiscard) InstrumentDialog({ confirmDiscard = false },
                title = { Text("Выйти из редактора?") }, text = { Text("Изменения профиля ещё не сохранены.") },
                confirmButton = { InstrumentCommand({ confirmDiscard = false; onClose() }) { Text("Выйти") } },
                dismissButton = { InstrumentAuxKey({ confirmDiscard = false }) { Text("Продолжить правку") } })
            Surface(color = LightGuide.background, contentColor = desktopColors.onSurface) {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentAuxKey({ if (page == ProfileProperty.DETAILS) requestClose() else page = ProfileProperty.DETAILS }) { Text("‹") }
                        InstrumentHeading(if (page == ProfileProperty.DETAILS) profile.name else page.title,
                            if (page == ProfileProperty.DETAILS) page.title else profile.name)
                    }
                    Spacer(Modifier.height(9.dp))
                    androidx.compose.runtime.key(page) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (page) {
                            ProfileProperty.DETAILS -> {
                                ProfileDirectory({ page = it }) { part -> when (part) {
                                    ProfileProperty.SERVER -> server
                                    ProfileProperty.DNS -> dnsRows.size.toString()
                                    else -> ""
                                } }
                                Text(EditorWords.LOCAL_HELP, color = editorMuted, fontSize = 12.sp)
                                InstrumentField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Название конфига") }, singleLine = true)
                                Text(SettingsWords.MODE, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    listOf("SYSTEM" to "Как для всех", "FULL_VPN" to SettingsWords.MODE_VPN, "PROXY" to SettingsWords.MODE_PROXY).forEach { (value, label) ->
                                        InstrumentChoice(runMode == value, onClick = { runMode = value }, label = { Text(label) })
                                    }
                                }
                                if (runMode == "SYSTEM") Text("Сейчас для всех: ${if (saved.mode == "PROXY") "прокси" else "полный VPN"}", color = editorWarning, fontSize = 12.sp)
                                HorizontalDivider()
                                HorizontalDivider()
                                Text(EditorWords.ADVANCED, fontWeight = FontWeight.SemiBold)
                                Text(EditorWords.ADVANCED_HELP, color = editorMuted, fontSize = 12.sp)
                                Text("MTU ${saved.tunMtu} ${SettingsWords.BYTES} · ${SettingsWords.XHTTP_TITLE}: " +
                                    (if (saved.xmuxChannels == app.lernet.engine.compile.XhttpMode.SINGLE_CHANNEL) SettingsWords.XHTTP_SINGLE.lowercase()
                                    else saved.xmuxChannels.toString()) + " · ${SettingsWords.LOG_LEVEL.lowercase()}: " + when (saved.logLevel) {
                                        "info" -> SettingsWords.LOG_INFO
                                        "debug" -> SettingsWords.LOG_DEBUG
                                        else -> SettingsWords.LOG_WARN
                                    }.lowercase(),
                                    color = editorMuted,
                                    fontSize = 12.sp,
                                )
                            }
                            ProfileProperty.DNS -> {
                                Text(EditorWords.DNS, fontWeight = FontWeight.SemiBold)
                                Text(EditorWords.DNS_WHY, color = editorMuted, fontSize = 12.sp)
                                // The phone's three choices, word for word.
                                listOf("TUNNEL" to SettingsWords.DNS_TUNNEL, "UNDERLAY" to SettingsWords.DNS_DIRECT,
                                    "PROFILE" to SettingsWords.DNS_PROFILE).forEach { (value, label) ->
                                    Row(Modifier.clickable { dnsPolicy = value }, verticalAlignment = Alignment.CenterVertically) {
                                        InstrumentRadio(dnsPolicy == value, onClick = { dnsPolicy = value })
                                        Text(label, fontSize = 14.sp)
                                    }
                                }
                                preview?.userChanges?.takeIf { it.isNotEmpty() }?.let { changes ->
                                    Text(app.lernet.engine.compile.ConfigNotes.HEADER, color = editorWarning, fontSize = 12.sp)
                                    changes.forEach { Text("• $it", color = editorMuted, fontSize = 12.sp) }
                                }
                                if (effectiveDnsPolicy == "PROFILE") {
                                    dnsRows.forEachIndexed { index, entry ->
                                        androidx.compose.runtime.key(entry.index) {
                                            var typeMenu by remember { mutableStateOf(false) }
                                            fun change(next: DnsServerDraft) { dnsRows = dnsRows.toMutableList().also { it[index] = next } }
                                            InstrumentPlate {
                                                Text(entry.tag.ifBlank { "Сервер " + (index + 1) }, fontWeight = FontWeight.SemiBold)
                                                Box {
                                                    InstrumentKey({ typeMenu = true }) { Text(EditorWords.DNS_TYPE + " · " + entry.type.uppercase()) }
                                                    InstrumentMenu(typeMenu, { typeMenu = false }) {
                                                        (listOf("udp","tcp","tls","https","quic","h3","local") + entry.type).distinct().forEach { type ->
                                                            InstrumentMenuItem({ Text(type) }, { change(entry.copy(type = type)); typeMenu = false })
                                                        }
                                                    }
                                                }
                                                if (DnsDraft.needsAddress(entry) || entry.server.isNotBlank())
                                                    NetworkHostField(EditorWords.DNS_ADDRESS, entry.server, { change(entry.copy(server = it)) })
                                            }
                                        }
                                    }
                                }
                            }
                            ProfileProperty.EXTENSIONS -> ProfileExtensionsEditor(extensions) { extensions = it }
                            ProfileProperty.SERVER -> {
                                Text(EditorWords.REMOTE_HELP, color = editorMuted, fontSize = 12.sp) // muted, as on the phone (it is not a warning)
                                Text(EditorWords.NODE, fontWeight = FontWeight.SemiBold)
                                Text(EditorWords.NODE_WHY, color = editorMuted, fontSize = 12.sp)
                                NetworkHostField(EditorWords.SERVER, server, { server = it },
                                    EditorWords.SERVER_ERROR.takeIf { server.isBlank() })
                                InstrumentNumberField(EditorWords.PORT, port, { port = it }, 1..65535,
                                    error = EditorWords.PORT_ERROR.takeIf { parsedPort == null })
                                Text(EditorWords.DISGUISE, fontWeight = FontWeight.SemiBold)
                                Text(EditorWords.DISGUISE_WHY, color = editorMuted, fontSize = 12.sp)
                                InstrumentField(sni, { sni = it }, modifier = Modifier.fillMaxWidth(), label = { Text(EditorWords.SNI) }, singleLine = true)
                                if (original.hasTls) FingerprintChoice(fingerprint) { fingerprint = it }
                                if (original.hasTransport) {
                                    InstrumentField(path, { path = it }, modifier = Modifier.fillMaxWidth(), label = { Text(EditorWords.PATH) }, singleLine = true)
                                    if (original.transportType in listOf("xhttp", "splithttp")) {
                                        Box {
                                            InstrumentKey(onClick = { xhttpModeOpen = true }) { Text("${EditorWords.MODE}: ${transportMode.ifBlank { EditorWords.SYSTEM_DEFINED }}") }
                                            InstrumentMenu(xhttpModeOpen, onDismissRequest = { xhttpModeOpen = false }) {
                                                (listOf("", "auto", "packet-up", "stream-up", "stream-one") + transportMode).distinct().forEach { value ->
                                                    InstrumentMenuItem(text = { Text(value.ifBlank { EditorWords.SYSTEM_DEFINED }) }, onClick = { transportMode = value; xhttpModeOpen = false })
                                                }
                                            }
                                        }
                                        Text(EditorWords.MODE_HELP, color = editorMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                            ProfileProperty.PREVIEW -> {
                                Row {
                                    Text(EditorWords.ENGINE, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    InstrumentAuxKey(onClick = {
                                        preview?.json?.let { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) }
                                    }, enabled = preview?.isValid == true) { Text(EditorWords.COPY_JSON) }
                                }
                                Text(EditorWords.JSON_SECRET, color = editorMuted, fontSize = 12.sp)
                                if (preview?.isValid == true) {
                                    SelectionContainer { Text(preview.json, fontFamily = FontFamily.Monospace, color = editorMuted, fontSize = 12.sp) }
                                } else Text(preview?.errors?.joinToString("; ") ?: "Заполните адрес и порт сервера", color = desktopColors.error)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    }
                    if (valid && preview?.isValid == false) Text(preview.errors.take(2).joinToString("; "), color = desktopColors.error, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        InstrumentAuxKey(onClick = requestClose) { Text("Отмена") }
                        Spacer(Modifier.width(8.dp))
                        InstrumentCommand(onClick = { if (controller.updateProfile(candidate, profile)) onClose() }, enabled = valid && preview?.isValid == true) { Text(EditorWords.SAVE) }
                    }
                }
            }
        }
    }
    if (embedded) {
        content()
    } else {
        DialogWindow(onCloseRequest = requestClose, title = "Конфиг · ${profile.name}", state = rememberDialogState(size = DpSize(860.dp, 760.dp))) {
            LaunchedEffect(window) { WindowsTitleBar.dark(window) }
            content()
        }
    }
}

/** uTLS fingerprint as written in the profile: «chrome» from an old import stays until changed here. */
@Composable
private fun FingerprintChoice(value: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val defaultLabel = EditorWords.fingerprintDefault(TlsHandshake.DEFAULT_FINGERPRINT)
    Box {
        InstrumentKey(onClick = { open = true }) { Text("${EditorWords.FINGERPRINT}: ${value.ifBlank { defaultLabel }}") }
        InstrumentMenu(open, onDismissRequest = { open = false }) {
            (TlsHandshake.CHOICES + value).distinct().forEach { choice ->
                InstrumentMenuItem(
                    text = { Text(choice.ifBlank { defaultLabel }) },
                    onClick = {
                        onSelect(choice)
                        open = false
                    },
                )
            }
        }
    }
    Text(
        EditorWords.FINGERPRINT_HELP,
        color = editorMuted,
        fontSize = 12.sp,
    )
}
