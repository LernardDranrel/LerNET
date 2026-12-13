package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** The shelf opens a single service panel; each operation has its own visible control. */
@Composable
fun CassetteBench(name: String, protocol: String, location: String, measurement: String,
    probing: Boolean, close: () -> Unit, probe: () -> Unit, copy: () -> Unit,
    edit: (() -> Unit)?, rules: (() -> Unit)?, rename: ((String) -> Unit)?,
    move: (() -> Unit)?, remove: (() -> Unit)?, select: (() -> Unit)? = null,
    earlier: (() -> Unit)? = null, later: (() -> Unit)? = null, measurementDetail: String? = null,
    compare: (() -> Unit)? = null) {
    var naming by remember(name) { mutableStateOf(false) }
    if (naming && rename != null) {
        NameplateDialog("Имя конфига", name, "Сохранить", { naming = false }) {
            rename(it)
            naming = false
        }
        return
    }
    InstrumentDialog(onDismissRequest = close, title = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            LibraryMediaGlyph(false)
            Column(Modifier.weight(1f)) {
                Text(name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (protocol.isNotBlank()) Text(protocol, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            }
        }
    }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InstrumentJackRow("Папка", "", location, move ?: {}, enabled = move != null)
            Row(Modifier.fillMaxWidth().background(LightGuide.well, InstrumentShapes.small)
                .border(1.dp, LightGuide.rim, InstrumentShapes.small).clickable(enabled = !probing, role = Role.Button,
                    onClickLabel = "Проверить связь", onClick = probe).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ПРОВЕРКА СВЯЗИ", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                    Text(if (probing) "Измерение…" else measurement, color = LightGuide.phosphor)
                    if (!probing && !measurementDetail.isNullOrBlank() && measurementDetail != measurement) {
                        Text(measurementDetail, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                    }
                }
                Text("Проверить связь", style = MaterialTheme.typography.labelMedium, color = LightGuide.accent)
            }
            GroupLegend("Настройка")
            compare?.let { InstrumentJackRow("Сравнить с другим", "Выход и настройки", "А / Б", it,
                Modifier.testTag("profile_compare")) }
            edit?.let { InstrumentJackRow("Изменить конфиг", "Сервер и транспорт", "", it) }
            rules?.let { InstrumentJackRow("Правила", "Порядок и выходы", "", it) }
            GroupLegend("Библиотека")
            if (rename != null) InstrumentJackRow("Переименовать", "", "", { naming = true })
            InstrumentJackRow(if (edit == null) "Скопировать себе" else "Создать копию", "", "", copy)
            if (earlier != null || later != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                InstrumentAuxKey({ earlier?.invoke() }, Modifier.weight(1f), enabled = earlier != null) { Text("↑ Выше") }
                InstrumentAuxKey({ later?.invoke() }, Modifier.weight(1f), enabled = later != null) { Text("↓ Ниже") }
            }
            remove?.let { InstrumentAuxKey(it) { Text("Удалить конфиг", color = LightGuide.problem) } }
        }
    }, confirmButton = {
        if (select != null) InstrumentCommand(select, Modifier.fillMaxWidth()) { Text("Выбрать для VPN") }
        else InstrumentAuxKey(close, Modifier.fillMaxWidth()) { Text("Закрыть") }
    }, dismissButton = if (select != null) ({ InstrumentAuxKey(close) { Text("Закрыть") } }) else null)
}
