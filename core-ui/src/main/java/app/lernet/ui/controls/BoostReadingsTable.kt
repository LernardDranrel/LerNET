package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostProbeRow
import app.lernet.engine.boost.BoostProbeTable

private val headings = listOf("Ответы", "Сбои", "Отклик")
private val cellGap = 4.dp

private class Reading(val row: BoostProbeRow) {
    val note = when (row.counts.attempts) {
        0 -> "Нет замеров"
        in 1..4 -> "Мало данных"
        else -> null
    }
    val cells = with(row.counts) {
        if (attempts == 0) {
            listOf("—", "—", "—")
        } else {
            listOf("$replies / $attempts", (attempts - replies).toString(), medianMs?.let { "$it мс" } ?: "—")
        }
    }
}

private data class Columns(val widths: List<Dp>, val separateTitle: Boolean)

@Composable
internal fun BoostReadingsTable(table: BoostProbeTable) {
    val rows = remember(table) {
        val listed = if (table.rows.size > 12) table.rows.filter { it.counts.attempts > 0 }.take(5) else table.rows
        listed.map(::Reading)
    }
    if (rows.isEmpty()) {
        Text("Проверок пока нет", style = MaterialTheme.typography.titleSmall)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 220.dp * LocalDensity.current.fontScale || rows.any { it.row.counts.attempts >= 100 }) {
            null
        } else {
            readingColumns(rows, constraints.maxWidth)
        }
        Column(verticalArrangement = Arrangement.spacedBy(if (columns == null || columns.separateTitle) 12.dp else 8.dp)) {
            if (columns?.separateTitle == false) ReadingLine(columns)
            rows.forEach { item ->
                if (columns == null) BoostExitDetailsRow(item.row) else ReadingGroup(columns, item)
            }
        }
    }
}

/** Size from actual labels, including the version suffix. Never squeeze a server name into a strip of single words. */
@Composable
private fun readingColumns(rows: List<Reading>, width: Int): Columns? {
    val measure = rememberTextMeasurer(cacheSize = 32)
    val density = LocalDensity.current
    val style = MaterialTheme.typography
    return remember(rows, width, measure, density, style) {
        with(density) {
            val gap = cellGap.roundToPx()
            val values = headings.mapIndexed { i, caption ->
                val maxCell = rows.maxOf { measure.measure(it.cells[i], style.bodySmall).size.width }
                maxOf(maxCell, measure.measure(caption, style.labelMedium).size.width) + 1
            }
            val space = width - values.sum() - gap * (values.size - 1)
            if (space < 0) return@remember null
            val name = rows.maxOf {
                maxOf(
                    measure.measure(it.row.label, style.bodySmall).size.width,
                    measure.measure(it.note.orEmpty(), style.labelSmall).size.width,
                )
            }
            val minimum = maxOf(name, measure.measure("Конфиг", style.labelMedium).size.width) + gap + 1
            val separate = space < minimum
            val extra = if (separate) space / values.size else (space - minimum) / (values.size + 1)
            Columns(values.map { (it + extra).toDp() }, separate)
        }
    }
}

@Composable
private fun ReadingGroup(columns: Columns, item: Reading) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (columns.separateTitle) ReadingName(item)
        if (!columns.separateTitle || item.row.counts.attempts > 0) {
            if (columns.separateTitle) ReadingLine(columns)
            ReadingLine(columns, item)
        }
        BoostLastFailure(item.row)
    }
}

@Composable
private fun ReadingName(item: Reading, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(item.row.label, style = MaterialTheme.typography.bodySmall)
        item.note?.let { Text(it, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun ReadingLine(columns: Columns, item: Reading? = null) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(cellGap), Alignment.CenterVertically) {
        if (!columns.separateTitle) {
            if (item == null) {
                Text("Конфиг", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            } else {
                ReadingName(item, Modifier.weight(1f))
            }
        }
        columns.widths.forEachIndexed { index, width ->
            val modifier = Modifier.width(width)
            val heading = headings[index]
            if (item == null) {
                Text(heading, modifier, style = MaterialTheme.typography.labelMedium)
            } else {
                val value = item.cells[index]
                val count = item.row.counts
                val color = when {
                    index != 0 || count.attempts == 0 -> Color.Unspecified
                    count.replies == 0 -> LightGuide.problem
                    else -> LightGuide.accent
                }
                Text(
                    value, modifier.semantics { contentDescription = "$heading · $value" },
                    style = MaterialTheme.typography.bodySmall, color = color
                )
            }
        }
    }
}
