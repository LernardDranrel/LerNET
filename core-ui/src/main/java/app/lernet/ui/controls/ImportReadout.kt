package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DnsPolicy
import app.lernet.config.net.SourceProgress
import app.lernet.config.parse.ImportInspection
import app.lernet.engine.text.TrafficUnits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportReadout(
    inspection: ImportInspection?,
    value: String,
    enabled: Boolean,
    dnsPolicy: DnsPolicy = DnsPolicy.DEFAULT,
    discard: (() -> Unit)? = null,
    progress: SourceProgress? = null,
    change: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(value)
    val canChange by rememberUpdatedState(enabled)
    var removing by remember { mutableStateOf(false) }
    var beforeRemoval by remember { mutableStateOf<Pair<String, String>?>(null) }
    val undo = beforeRemoval?.takeIf { it.second == value }
    LaunchedEffect(value) { if (undo == null) beforeRemoval = null }
    if (inspection == null && undo == null) return
    Column(
        Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("import_readout"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (inspection != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ink = if (inspection.warning) LightGuide.warning else LightGuide.phosphor
                InstrumentLamp(ink)
                Text(
                    inspection.kind, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = ink,
                    style = MaterialTheme.typography.titleSmall
                )
            }
            if (progress != null) {
                DownloadReadings(progress, inspection.warning)
            } else {
                Text(inspection.detail, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            }
            if (inspection.certificates.isNotEmpty()) CertificateChangesButton(inspection.certificates)
            if (inspection.adding > 0) {
                Text(
                    when (dnsPolicy) {
                        DnsPolicy.TUNNEL -> "DNS новых кассет · через туннель"
                        DnsPolicy.UNDERLAY -> "DNS новых кассет · сеть устройства вне туннеля"
                        DnsPolicy.PROFILE -> if (inspection.addingDns == inspection.adding) {
                            "DNS новых кассет · из конфига"
                        } else {
                            "DNS из конфига выбран, но раздел DNS есть не везде."
                        }
                    },
                    color = if (dnsPolicy == DnsPolicy.UNDERLAY ||
                        (
                            dnsPolicy == DnsPolicy.PROFILE &&
                                inspection.addingDns != inspection.adding
                            )
                    ) {
                        LightGuide.warning
                    } else {
                        LightGuide.muted
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (discard != null) {
                InstrumentAuxKey(
                    discard, Modifier.fillMaxWidth().testTag("import_discard_response"),
                    enabled = enabled
                ) { Text("Сбросить просмотр") }
            }
            if (inspection.repeated > 0) {
                InstrumentAuxKey({
                    fun replace(clean: String) {
                        if (latest != value || !canChange) return
                        beforeRemoval = value to clean
                        change(clean)
                    }
                    if (value.length < 16_384) {
                        replace(ImportInspection.withoutRepeatedLinks(value))
                    } else {
                        removing = true
                        scope.launch {
                            try {
                                replace(withContext(Dispatchers.Default) { ImportInspection.withoutRepeatedLinks(value) })
                            } finally {
                                removing = false
                            }
                        }
                    }
                }, Modifier.fillMaxWidth().testTag("import_unique"), enabled = enabled && !removing) {
                    Text(if (removing) "Проверка строк…" else "Убрать точные повторы")
                }
            }
        }
        if (undo != null) {
            InstrumentAuxKey({
                beforeRemoval = null
                change(undo.first)
            }, Modifier.fillMaxWidth().testTag("import_undo_unique"), enabled = enabled) { Text("Вернуть повторы") }
        }
    }
}

@Composable
private fun DownloadReadings(progress: SourceProgress, unencrypted: Boolean) {
    val stage by progress.stage.collectAsState()
    val line = when (val reading = stage) {
        SourceProgress.Stage.Waiting -> "Ожидаем ответ источника…"
        SourceProgress.Stage.Inspecting -> "Ответ получен. Проверяем данные…"
        is SourceProgress.Stage.Receiving -> {
            val size = TrafficUnits.bytes(reading.bytes)
            val limit = reading.total?.let { " из ${TrafficUnits.bytes(it)}" }.orEmpty()
            "Получено $size$limit"
        }
    }
    Text(line, Modifier.testTag("import_progress"), color = LightGuide.phosphor, style = MaterialTheme.typography.bodyMedium)
    if (unencrypted) Text("HTTP без шифрования", color = LightGuide.warning, style = MaterialTheme.typography.bodySmall)
    Text(
        "На загрузку даём минуту. Если прервать, адрес останется в черновике.",
        color = LightGuide.muted,
        style = MaterialTheme.typography.bodySmall,
    )
}
