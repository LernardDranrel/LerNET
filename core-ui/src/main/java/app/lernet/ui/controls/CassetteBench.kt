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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Reuses the source itself as the target for renaming, its location for moving, and the meter for probing. */
@Composable
fun CassetteBench(name: String, protocol: String, location: String, measurement: String,
    probing: Boolean, close: () -> Unit, probe: () -> Unit, copy: () -> Unit,
    edit: (() -> Unit)?, rules: (() -> Unit)?, rename: ((String) -> Unit)?,
    move: (() -> Unit)?, remove: (() -> Unit)?, select: (() -> Unit)? = null,
    earlier: (() -> Unit)? = null, later: (() -> Unit)? = null) {
    var naming by remember(name) { mutableStateOf(false) }
    if (naming && rename != null) {
        NameplateDialog("Имя конфига", name, "Сохранить", { naming = false }) {
            rename(it)
            naming = false
        }
        return
    }
    InstrumentDialog(onDismissRequest = close, title = { Text("Действия с конфигом") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Column(Modifier.fillMaxWidth().instrumentPlate(true).padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xffe6dfc7), Color(0xffc7ba9a))), InstrumentShapes.extraSmall)
                    .then(if (rename != null) Modifier.clickable(role = Role.Button, onClickLabel = "Переименовать") { naming = true } else Modifier)
                    .padding(horizontal = 13.dp, vertical = 7.dp)) {
                    Text(protocol, style = MaterialTheme.typography.labelSmall, color = Color(0xff444a3e))
                    Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color(0xff25332c))
                }
                InstrumentJackRow("Папка", "", location, move ?: {}, enabled = move != null)
                Row(Modifier.fillMaxWidth().background(LightGuide.well, InstrumentShapes.small)
                    .border(1.dp, LightGuide.rim, InstrumentShapes.small).clickable(enabled = !probing, role = Role.Button,
                        onClickLabel = "Проверить связь", onClick = probe).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ДО СЕРВЕРА", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                        Text(if (probing) "Измерение…" else measurement, color = LightGuide.phosphor)
                    }
                    Text("Проверить связь", style = MaterialTheme.typography.labelMedium, color = LightGuide.accent)
                }
            }
            edit?.let { InstrumentJackRow("Изменить конфиг", "Сервер и транспорт", "", it) }
            rules?.let { InstrumentJackRow("Правила", "Порядок и выходы", "", it) }
            InstrumentJackRow(if (edit == null) "Скопировать себе" else "Создать копию", "", "", copy)
            if (earlier != null && later != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                InstrumentAuxKey(earlier, Modifier.weight(1f)) { Text("↑ Выше") }
                InstrumentAuxKey(later, Modifier.weight(1f)) { Text("↓ Ниже") }
            }
            remove?.let { InstrumentAuxKey(it) { Text("Удалить конфиг", color = LightGuide.problem) } }
        }
    }, confirmButton = {
        if (select != null) InstrumentCommand(select, Modifier.fillMaxWidth()) { Text("Выбрать для VPN") }
        else InstrumentAuxKey(close, Modifier.fillMaxWidth()) { Text("Закрыть") }
    }, dismissButton = if (select != null) ({ InstrumentAuxKey(close) { Text("Закрыть") } }) else null)
}
