package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.text.StatusWords

/** The normal cassette remains inspectable while only the expert panel can operate the tunnel. */
class ExpertControl(
    val status: PultStatus,
    waitingForNetwork: Boolean,
    private val appliedRevision: Long?,
    val open: () -> Unit,
) {
    val title = when (status) {
        PultStatus.WORKING -> "Своя схема работает"
        PultStatus.HOLDING -> StatusWords.EXPERT_FAULT
        PultStatus.CHECKING -> if (waitingForNetwork) StatusWords.EXPERT_WAIT else StatusWords.EXPERT_CHECK
        PultStatus.APPLYING -> StatusWords.EXPERT_APPLY
        PultStatus.STARTING -> "Запускаем свою схему…"
        PultStatus.STOPPING -> "Останавливаем свою схему…"
        PultStatus.PROBLEM -> "Состояние туннеля не подтверждено"
        PultStatus.OFF -> error("An idle scheme cannot own the VPN controls")
    }

    fun readings() = listOf(
        InspectorReading("Сеанс", title, status.signal()),
        InspectorReading("Ревизия схемы", appliedRevision?.toString() ?: "Применение не подтверждено"),
    )
}

internal fun PultStatus.signal() = when (this) {
    PultStatus.WORKING -> LightGuide.success
    PultStatus.OFF -> LightGuide.muted
    PultStatus.PROBLEM, PultStatus.HOLDING -> LightGuide.problem
    else -> LightGuide.warning
}

@Composable
fun ExpertControlPanel(
    control: ExpertControl,
    modifier: Modifier = Modifier,
    sourceControl: (@Composable (Modifier) -> Unit)? = null,
    source: (@Composable () -> Unit)? = null,
) {
    val lamp = control.status.signal()
    val hint = when (control.status) {
        PultStatus.STOPPING -> "Дождитесь остановки схемы."
        PultStatus.PROBLEM -> "Проверьте туннель на пульте Эксперта."
        else -> "Для обычного подключения сначала остановите схему."
    }
    Column(
        modifier.fillMaxWidth().testTag("home-expert-control").instrumentPlate(fasteners = true).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val console: @Composable (Modifier) -> Unit = { width ->
            Column(width, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Column(
                    Modifier.fillMaxWidth().phosphorDisplay().padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentLamp(lamp)
                        Text(
                            control.title, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.titleLarge, color = lamp
                        )
                    }
                    Text(hint, color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                }
                InstrumentCommand(control.open, Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("open-expert-console")) {
                    KeyIcon(KeyGlyph.Branch, Modifier.size(18.dp), description = null)
                    Text("К пульту Эксперта", Modifier.padding(start = 9.dp))
                }
            }
        }
        if (source == null) {
            console(Modifier.fillMaxWidth())
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val bay: @Composable (Modifier) -> Unit = { width ->
                    CassetteSourceBay(width, "ИСТОЧНИК", "ОБЫЧНЫЙ РЕЖИМ", sourceControl, source)
                }
                if (maxWidth >= 566.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        console(Modifier.weight(1f))
                        bay(Modifier.weight(1.15f))
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        console(Modifier.fillMaxWidth())
                        bay(Modifier.widthIn(max = 530.dp).fillMaxWidth())
                    }
                }
            }
        }
    }
}
