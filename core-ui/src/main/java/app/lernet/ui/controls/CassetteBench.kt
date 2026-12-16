package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

class CassetteDetails(
    val name: String,
    val protocol: String,
    val location: String,
    val measurement: String,
    val probing: Boolean,
    val displayName: String = name,
    val measurementDetail: String? = null,
)

/** Only local cassettes can change their contents or position. */
class LocalCassetteActions(
    val rules: () -> Unit,
    val rename: (String) -> Unit,
    val move: () -> Unit,
    val remove: () -> Unit,
    val order: ShelfOrder,
)

class CassetteActions(
    val close: () -> Unit,
    val probe: () -> Unit,
    val copy: () -> Unit,
    val open: () -> Unit,
    val compare: (() -> Unit)?,
    val select: (() -> Unit)?,
    val local: LocalCassetteActions?,
) {
    internal fun launch(action: () -> Unit) {
        close()
        action()
    }
}

@Composable
fun CassetteBench(details: CassetteDetails, actions: CassetteActions) {
    var naming by remember(details.name) { mutableStateOf(false) }
    val local = actions.local
    if (naming && local != null) {
        NameplateDialog("Имя конфига", details.name, "Сохранить", { naming = false }) {
            local.rename(it)
            naming = false
        }
        return
    }
    InstrumentDialog(
        onDismissRequest = actions.close,
        title = { details.Title() },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InstrumentJackRow(
                    if (local == null) "Папка" else "Переместить", "", details.location,
                    { local?.let { actions.launch(it.move) } },
                    Modifier.testTag("library_move_profile"), enabled = local != null,
                )
                details.Measurement(actions.probe)
                actions.Settings()
                actions.Library { naming = true }
            }
        },
        confirmButton = {
            val select = actions.select
            if (select != null) {
                InstrumentCommand({ actions.launch(select) }, Modifier.fillMaxWidth()) { Text("На пульт") }
            } else {
                InstrumentAuxKey(actions.close, Modifier.fillMaxWidth()) { Text("Закрыть") }
            }
        },
        dismissButton = if (actions.select == null) null else ({ InstrumentAuxKey(actions.close) { Text("Закрыть") } }),
    )
}

@Composable
private fun CassetteDetails.Title() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        LibraryMediaGlyph(false)
        Column(Modifier.weight(1f)) {
            Text(displayName)
            if (protocol.isNotBlank()) Text(protocol, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
        }
    }
}

@Composable
private fun CassetteDetails.Measurement(probe: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(LightGuide.well, InstrumentShapes.small)
            .border(1.dp, LightGuide.rim, InstrumentShapes.small).clickable(
                enabled = !probing, role = Role.Button,
                onClickLabel = "Проверить связь", onClick = probe
            ).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text("ПРОВЕРКА СВЯЗИ", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            Text(if (probing) "Измерение…" else measurement, color = LightGuide.phosphor)
            if (!probing && !measurementDetail.isNullOrBlank() && measurementDetail != measurement) {
                Text(measurementDetail, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            }
        }
        Text(
            "Проверить связь",
            Modifier.align(Alignment.End),
            style = MaterialTheme.typography.labelMedium,
            color = LightGuide.accent
        )
    }
}

@Composable
private fun CassetteActions.Settings() {
    GroupLegend("Настройка")
    compare?.let {
        InstrumentJackRow("Сравнить с другим", "Выход и настройки", "А / Б", { launch(it) }, Modifier.testTag("profile_compare"))
    }
    if (local == null) {
        InstrumentJackRow(
            "Параметры кассеты", "Выход и подписка", "", { launch(open) },
            Modifier.testTag("library_subscription_profile")
        )
    } else {
        InstrumentJackRow(
            "Изменить конфиг", "Сервер и транспорт", "", { launch(open) },
            Modifier.testTag("library_profile_edit")
        )
        InstrumentJackRow("Правила", "Порядок и выходы", "", { launch(local.rules) })
    }
}

@Composable
private fun CassetteActions.Library(startRename: () -> Unit) {
    var copying by remember { mutableStateOf(false) }
    GroupLegend("Библиотека")
    if (local != null) InstrumentJackRow("Переименовать", "", "", startRename)
    InstrumentJackRow(if (local == null) "Скопировать себе" else "Создать копию", "", "", {
        if (!copying) {
            copying = true
            launch(copy)
        }
    }, Modifier.testTag("library_profile_copy"), enabled = !copying)
    if (local != null) {
        local.order.Keys(close)
        InstrumentAuxKey({ launch(local.remove) }) { Text("Удалить конфиг", color = LightGuide.problem) }
    }
}
