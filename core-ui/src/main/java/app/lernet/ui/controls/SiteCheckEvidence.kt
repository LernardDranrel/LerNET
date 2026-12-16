package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.site.SiteCheckState
import app.lernet.engine.site.SiteMeasurement
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun SiteStatusDisplay(state: SiteCheckState, hasRecent: Boolean) {
    val display = siteDisplay(state, hasRecent)
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 111.dp * scale).phosphorDisplay().padding(11.dp)
            .testTag("site_status_lcd").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.CenterStart
    ) {
        val showTrace = maxWidth >= 440.dp * scale && state.measured != null
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    display.source, color = LightGuide.muted, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SiteLamp(display.ink)
                    Text(
                        display.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        color = display.ink, modifier = Modifier.testTag("site_status_title")
                    )
                }
                Text(
                    display.help, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            if (showTrace) {
                SiteTraceDisplay(state.measured, Modifier.weight(.64f))
            }
        }
    }
}

@Composable
private fun SiteTraceDisplay(measured: SiteMeasurement?, modifier: Modifier) {
    val shape = InstrumentShapes.small
    Column(
        modifier.clip(shape).background(LightGuide.well).border(1.dp, LightGuide.rim, shape).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("CONNECT", "TLS", "HTTP").forEach { label ->
                Text(label, color = LightGuide.muted, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
        repeat(measured?.exits?.size ?: 0) { index ->
            val channel = if (index == 0) "A" else "B"
            val id = measured?.exits?.getOrNull(index)?.id
            val reading = measured?.readings?.get(id)
            val live = measured?.takeIf { id != null && it.readings.size == index }?.liveStage
            SiteTraceChannel(channel, reading, live)
        }
    }
}

@Composable
private fun SiteTraceChannel(channel: String, reading: SiteReading?, liveStage: SiteProbeStage?) {
    val color = if (liveStage != null) {
        LightGuide.warning
    } else {
        when (reading?.outcome) {
            SiteProbeOutcome.REPLY -> if ((reading.statusCode ?: 0) >= 400) LightGuide.warning else LightGuide.success
            SiteProbeOutcome.ERROR, SiteProbeOutcome.TIMEOUT -> LightGuide.warning
            else -> LightGuide.accent
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(channel, color = LightGuide.muted, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.weight(1f).height(14.dp)) {
            val begin = Offset(3.dp.toPx(), center.y)
            val stageStops = listOf(.17f, .5f, .83f).map { Offset(it * size.width, center.y) }
            drawLine(LightGuide.rim, begin, Offset(size.width - begin.x, center.y), 1.dp.toPx(), StrokeCap.Round)
            val reached = (reading?.reached ?: liveStage)?.ordinal
            if (reached != null) drawLine(color, begin, stageStops[reached], 1.dp.toPx(), StrokeCap.Round)
            stageStops.forEachIndexed { index, contact ->
                drawCircle(if (reached != null && index <= reached) color else LightGuide.rim, 2.5.dp.toPx(), contact)
            }
        }
    }
}

internal fun siteObservedResponse(record: SiteObservation): String = when {
    record.route == SiteRoute.BLOCK -> "Путь заблокирован"
    record.download > 0 -> "Получены данные"
    record.open == true -> "Соединение открыто"
    record.open == null -> "Наблюдение закончилось до ответа"
    record.upload > 0 -> "Входящих данных нет"
    else -> "Данных о передаче нет"
}

@Composable
internal fun SiteEvidenceRail(record: SiteObservation?, selected: SiteEvidenceStage, onSelect: (SiteEvidenceStage) -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(InstrumentShapes.small).instrumentDesk().border(
            1.dp, LightGuide.rim,
            InstrumentShapes.small
        ).padding(5.dp)
    ) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val count = if (maxWidth >= 500.dp * scale) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "Из журнала соединений", Modifier.padding(start = 4.dp), color = LightGuide.muted,
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold
            )
            SiteEvidenceStage.entries.chunked(count).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { stage ->
                        EvidenceKey(record, stage, selected, scale, Modifier.weight(1f), onSelect)
                    }
                }
            }
        }
    }
}

@Composable
private fun EvidenceKey(
    record: SiteObservation?,
    stage: SiteEvidenceStage,
    selected: SiteEvidenceStage,
    scale: Float,
    modifier: Modifier,
    onSelect: (SiteEvidenceStage) -> Unit,
) {
    val detail = stage.summary(record)
    val ink = when {
        detail == null -> LightGuide.muted
        stage == SiteEvidenceStage.RESPONSE && record?.download == 0L -> LightGuide.warning
        else -> LightGuide.phosphor
    }
    val picked = stage == selected
    Column(
        modifier.heightIn(min = 49.dp * scale).clip(InstrumentShapes.small)
            .selectable(picked, role = Role.Tab) { onSelect(stage) }
            .background(
                Brush.verticalGradient(
                    listOf(if (picked) LightGuide.selection else LightGuide.elevated, LightGuide.surface)
                )
            )
            .border(1.dp, if (picked) LightGuide.bevel else LightGuide.rim, InstrumentShapes.small)
            .padding(horizontal = 7.dp, vertical = 5.dp).testTag("site_fact_${stage.name.lowercase()}"),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SiteLamp(ink, Modifier.size(7.dp))
            Text(
                stage.label,
                color = LightGuide.ink,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            detail ?: "Нет записи", color = ink, style = MaterialTheme.typography.labelSmall,
            minLines = if (scale >= 1.3f) 2 else 1, maxLines = if (scale >= 1.3f) 2 else 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun SiteEvidenceDetails(state: SiteCheckState, stage: SiteEvidenceStage, onOpenRules: (() -> Unit)?, showTitle: Boolean) {
    val row = state.observation
    InstrumentPlate {
        if (showTitle) Text(stage.label, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        val detail = stage.description(row)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = LightGuide.muted)
        row?.let {
            val label = listOfNotNull(
                it.startedAtMs?.let { time -> "Начало · ${siteTime(time)}" }, it.transport,
                it.port?.let { port -> "порт $port" }
            ).joinToString(" · ")
            if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
        }
        if (stage == SiteEvidenceStage.RULE && state.address?.httpsUrl != null && state.session != null && !state.enteringAddress) {
            PrintedDivider()
            SitePolicyReading(state, onOpenRules)
        }
    }
}

@Composable
internal fun SitePolicyReading(state: SiteCheckState, onOpenRules: (() -> Unit)?) {
    val estimate = remember(state.session, state.address) { state.address?.let { state.session?.route(it) } }
    Text("Расчёт действующей схемы", style = MaterialTheme.typography.labelMedium, color = LightGuide.accent)
    Text(
        when (estimate) {
            SiteRoute.VPN -> "HTTPS через VPN разрешён."
            SiteRoute.DIRECT -> "Правило направляет HTTPS напрямую."
            SiteRoute.BLOCK -> "Схема запрещает HTTPS."
            else -> "Недостаточно данных для расчёта."
        },
        style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink
    )
    Text("Запрос LerNET · TCP · порт 443", style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    if (onOpenRules != null) {
        InstrumentAuxKey(onOpenRules, Modifier.heightIn(min = 44.dp).testTag("site_open_rules")) {
            Text("Открыть правила")
        }
    }
}

@Composable
internal fun SiteLamp(glow: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(9.dp)) {
        drawCircle(glow.copy(alpha = .24f), size.minDimension * .5f)
        drawCircle(glow, size.minDimension * .32f)
        drawCircle(Color.White.copy(alpha = .52f), size.minDimension * .10f, center.copy(x = center.x - size.width * .1f))
    }
}

internal fun siteRecordPath(row: SiteObservation) = when (row.route) {
    SiteRoute.DIRECT -> "Напрямую"
    SiteRoute.BLOCK -> "Путь заблокирован"
    SiteRoute.UNKNOWN -> "Выход неизвестен"
    SiteRoute.VPN -> row.observedExit ?: row.exit ?: "Через VPN"
}

private val siteClock = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")
internal fun siteTime(at: Long): String = siteClock.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
