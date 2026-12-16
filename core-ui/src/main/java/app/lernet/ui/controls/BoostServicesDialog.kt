package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostProbeIndex
import app.lernet.engine.boost.BoostServiceReading

internal class BoostCatalogue(
    val index: BoostProbeIndex,
    val setup: BoostSetup,
    val fingerprints: Map<String, String?>,
    val activity: BoostActivity?,
    val automaticOnly: Boolean,
)

@Composable
internal fun CurrentBoostPath(path: BoostProbeIndex.LivePath?, names: Map<String, String>) {
    val live = path?.status ?: return
    val phase = live.phase
    val message = if (live.waiting) "Ждём проверки" else boostPhaseText(phase)
    val profile = live.profileId?.let { names[it] ?: "Выход вне папки" }
    val direction = if (phase == BoostPhase.RESERVE &&
        live.previousCountry != null &&
        live.country != null &&
        live.country != live.previousCountry
    ) {
        " · ${live.previousCountry} → ${live.country}"
    } else {
        ""
    }
    val prefix = when {
        profile == null -> ""
        phase == BoostPhase.SWITCH_ERROR -> "Последний выход · $profile · "
        else -> "Сейчас · $profile · "
    }
    val color = when (phase) {
        BoostPhase.BLOCKED, BoostPhase.SWITCH_ERROR -> LightGuide.problem
        BoostPhase.DEGRADED, BoostPhase.NO_RESERVE -> LightGuide.warning
        else -> LightGuide.accent
    }
    Text("$prefix$message$direction", style = MaterialTheme.typography.bodySmall, color = color)
}

/** Compare services in the existing picker. Only choosing a row changes the parent report. */
@Composable
internal fun BoostServicesDialog(
    catalogue: BoostCatalogue,
    initialNetwork: BoostNetwork?,
    chosen: String?,
    close: () -> Unit,
    pick: (String, BoostNetwork?) -> Unit,
) {
    val index = catalogue.index
    val setup = catalogue.setup
    val fingerprints = catalogue.fingerprints
    val automaticOnly = catalogue.automaticOnly
    val activity = catalogue.activity
    var network by remember { mutableStateOf(initialNetwork) }
    var chooseSource by remember { mutableStateOf(false) }
    var failures by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    if (chooseSource) {
        ChoiceSheet(
            "Исходная сеть", listOf("" to "Все сети") + index.networks.map { it.id to it.label },
            { chooseSource = false }, chosen = network?.id.orEmpty()
        ) { key ->
            network = index.networks.firstOrNull { it.id == key }
            chooseSource = false
        }
        return
    }
    val source = index.networks.firstOrNull { it.id == network?.id } ?: network
    val paths = remember(index, activity, source?.id) { index.livePaths(activity, source?.id) }
    val allRows = remember(index, source, setup.members, fingerprints) { index.services(source?.id, setup.members, fingerprints) }
    val rows = if (automaticOnly) allRows.filter { paths[it.key]?.automatic == true } else allRows
    val failed = rows.count { it.hasFailures }
    val visible = remember(rows, failures, search) {
        val query = search.trim()
        rows.filter { (!failures || it.hasFailures) && it.label.contains(query, ignoreCase = true) }
    }
    LaunchedEffect(search, failures, source?.id) { list.scrollToItem(0) }
    val filter: @Composable () -> Unit = {
        InstrumentSearch(
            search, { search = it }, if (automaticOnly) "Найти домен" else "Найти сервис",
            Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("choice_search")
        )
    }
    val title = if (automaticOnly) "Найденные домены" else "Сервисы и выходы"
    InstrumentDialog(close, title = { Text(title) }, text = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val searchable = rows.size > 6 || search.isNotEmpty()
            val fixed = maxHeight >= 145.dp * LocalDensity.current.fontScale
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (searchable && fixed) filter()
                DialogList(
                    Modifier.fillMaxWidth().heightIn(max = 490.dp).testTag("choice_list"),
                    state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (searchable && !fixed) item("search") { filter() }
                    item("scope") {
                        Text("HTTPS · последние 24 часа", style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
                        if (!automaticOnly && (index.networks.size > 1 || source != null)) {
                            InstrumentAuxKey(
                                { chooseSource = true },
                                Modifier.fillMaxWidth().testTag("boost_services_network")
                            ) {
                                Text(source?.label ?: "Все сети")
                            }
                        }
                        if (failed > 0 || failures) {
                            InstrumentCheckLine(
                                "Только со сбоями · $failed", failures,
                                modifier = Modifier.testTag("boost_services_failures")
                            ) { failures = it }
                        }
                    }
                    if (visible.isEmpty()) {
                        item("none") {
                            Text(
                                when {
                                    search.isNotBlank() -> "Совпадений нет"
                                    failures -> "Здесь нет сервисов со сбоями."
                                    automaticOnly -> "В текущем подключении нет найденных доменов."
                                    else -> "Нет сервисов."
                                },
                                style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted
                            )
                        }
                    }
                    items(visible, key = { it.key }) { row ->
                        ServiceKey(row, row.key == chosen, paths[row.key], setup.names) { pick(row.key, source) }
                    }
                    if (visible.any { it.mostReplies != null }) {
                        item("basis") {
                            Text(
                                "Сравниваем долю ответов в одной сети при пяти и более проверках каждого выхода.",
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                            )
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("boost_services_back")) { Text("Назад") }
    })
}

@Composable
private fun ServiceKey(
    row: BoostServiceReading,
    current: Boolean,
    path: BoostProbeIndex.LivePath?,
    names: Map<String, String>,
    pick: () -> Unit,
) {
    val key = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("choice:" + row.key).semantics { selected = current }
    InstrumentKey(pick, key) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val title = if (row.attempts == 0) row.label else "${row.label} · проверок ${row.attempts}"
            Text(if (current) "Выбрано · $title" else title, style = MaterialTheme.typography.titleSmall)
            CurrentBoostPath(path, names)
            if (row.attempts > 0) ServiceProportions(row)
            val best = row.mostReplies
            val note = when {
                row.previous -> "Прежний адрес"
                row.attempts == 0 && path == null -> "В этом интервале пока нет проверок."
                row.splitNetworks -> "Выберите одну сеть для сравнения выходов."
                best != null -> "Выше доля ответов у «${best.label}» · ${best.counts.replies} из ${best.counts.attempts}"
                else -> null
            }
            if (note != null) {
                Text(
                    note, style = MaterialTheme.typography.bodySmall,
                    color = if (best != null) LightGuide.accent else LightGuide.muted
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceProportions(row: BoostServiceReading) {
    val replies = LightGuide.accent
    val timeouts = LightGuide.warning
    val errors = LightGuide.problem
    Canvas(Modifier.fillMaxWidth().height(5.dp)) {
        val width = size.width / row.attempts
        val good = width * row.replies
        val slow = width * row.timeouts
        if (row.replies > 0) drawRect(replies, size = Size(good, size.height))
        if (row.timeouts > 0) drawRect(timeouts, Offset(good, 0f), Size(slow, size.height))
        if (row.errors > 0) drawRect(errors, Offset(good + slow, 0f), Size(width * row.errors, size.height))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val style = MaterialTheme.typography.bodySmall
        Text("Ответы · ${row.replies}", style = style, color = if (row.replies == 0) LightGuide.ink else replies)
        if (row.timeouts > 0) Text("Таймауты · ${row.timeouts}", style = style, color = timeouts)
        if (row.errors > 0) Text("Ошибки · ${row.errors}", style = style, color = errors)
    }
}
