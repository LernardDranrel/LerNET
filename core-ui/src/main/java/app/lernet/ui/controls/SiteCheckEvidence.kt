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
import app.lernet.engine.site.SiteCheckPhase
import app.lernet.engine.site.SiteCheckState
import app.lernet.engine.site.SiteCheckUnavailable
import app.lernet.engine.site.SiteMeasurement
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.TrafficUnits
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class SiteEvidenceStage(val label: String) { DNS("DNS"), RULE("Правило"), EXIT("Выход"), RESPONSE("Ответ") }

private data class SiteDisplay(val source: String, val title: String, val help: String, val ink: Color = LightGuide.phosphor)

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

private fun siteDisplay(state: SiteCheckState, hasRecent: Boolean): SiteDisplay {
    val run = state.measured
    val record = state.observation
    if (state.invalid) {
        return SiteDisplay(
            "ПРОВЕРКА АДРЕСА", "Не удалось прочитать адрес",
            "Проверьте имя сайта и уберите лишние пробелы. Запрос не отправлен.", LightGuide.warning
        )
    }
    if (state.draft.isNotBlank() && state.draft != state.address?.host) {
        return SiteDisplay(
            "НОВЫЙ АДРЕС", "Подтвердите адрес",
            "Нажмите стрелку справа. Из ссылки возьмём только имя сайта. Запрос к сайту запускается отдельно.", LightGuide.muted
        )
    }
    if (run != null) {
        val source = "HTTPS · ${siteTime(run.startedAtMs)}"
        return when {
            run.phase == SiteCheckPhase.RUNNING -> SiteDisplay(
                source, "Проверяем выход ${if (run.readings.isEmpty()) "A" else "B"}",
                when (run.liveStage) {
                    SiteProbeStage.CONNECT -> "Прокси принял CONNECT. Устанавливаем TLS."
                    SiteProbeStage.TLS -> "TLS установлен. Ждём HTTP-ответ."
                    else -> "Открываем соединение с сайтом."
                },
                LightGuide.warning
            )
            run.phase == SiteCheckPhase.CONTEXT_CHANGED -> SiteDisplay(
                source, "Сеть или сеанс изменились",
                "Замер остановлен. Доступные результаты относятся к прежнему подключению.", LightGuide.warning
            )
            state.pastMeasurement -> SiteDisplay(
                source, "Результат прошлого замера",
                if (state.session == null) {
                    "${run.context.network.label}. Сейчас нет связи с VPN."
                } else {
                    "${run.context.network.label}. Для повтора откройте текущие выходы."
                },
                LightGuide.muted
            )
            run.phase == SiteCheckPhase.STOPPED -> SiteDisplay(source, "Проверка остановлена", "Можно повторить замер.", LightGuide.muted)
            else -> siteResultDisplay(source, run)
        }
    }
    val restriction = state.restriction
    val source = when {
        restriction in setOf(SiteCheckUnavailable.DIRECT, SiteCheckUnavailable.BLOCK) &&
            record?.route !in setOf(SiteRoute.DIRECT, SiteRoute.BLOCK) -> "РАСЧЁТ · ТЕКУЩАЯ СХЕМА"
        record != null -> record.startedAtMs?.let { "ЖУРНАЛ · ${siteTime(it)}" } ?: "ЖУРНАЛ · ВРЕМЯ НЕИЗВЕСТНО"
        else -> "ПРОВЕРКА ОДНОГО АДРЕСА"
    }
    return when (restriction) {
        SiteCheckUnavailable.NO_TARGET -> SiteDisplay(
            source, "Выберите сайт",
            if (hasRecent) {
                "Введите адрес или выберите соединение ниже."
            } else {
                "Введите домен или вставьте ссылку."
            },
            LightGuide.muted
        )
        SiteCheckUnavailable.ADDRESS_WITHOUT_DOMAIN ->
            SiteDisplay(source, "Нужно имя сайта", "Проверка HTTPS доступна для доменного имени.", LightGuide.muted)
        SiteCheckUnavailable.LOCAL_NAME ->
            SiteDisplay(source, "Локальное имя", "Для этого адреса доступны сведения из журнала.", LightGuide.muted)
        SiteCheckUnavailable.DIRECT ->
            SiteDisplay(source, "Маршрут напрямую", "Контрольный запрос через VPN для этого пути недоступен.", LightGuide.muted)
        SiteCheckUnavailable.BLOCK ->
            SiteDisplay(source, "Путь заблокирован", "Контрольный запрос через VPN для этого пути недоступен.", LightGuide.problem)
        else -> {
            val help = when (restriction) {
                SiteCheckUnavailable.NOT_CONNECTED -> "Для нового замера нужен активный сеанс VPN."
                SiteCheckUnavailable.PROBE_NOT_READY -> "Контрольные выходы недоступны в этом сеансе VPN."
                SiteCheckUnavailable.POLICY_UNKNOWN -> "Требуются дополнительные данные, чтобы проверить разрешение правила."
                else -> "Перед замером ядро проверит действующие правила."
            }
            SiteDisplay(
                source, record?.let(::siteObservedResponse) ?: "Данные по адресу ещё не записаны", help,
                when {
                    record == null -> LightGuide.muted
                    record.download > 0 -> LightGuide.success
                    record.open == false -> LightGuide.warning
                    record.open == null -> LightGuide.muted
                    else -> LightGuide.phosphor
                }
            )
        }
    }
}

private fun siteResultDisplay(source: String, run: SiteMeasurement): SiteDisplay {
    val main = run.readings[run.exits.first().id]?.outcome
    val reserve = run.exits.getOrNull(1)?.let { run.readings[it.id]?.outcome }
    val httpCodes = run.readings.values.mapNotNull(SiteReading::statusCode).distinct()
    val httpErrors = httpCodes.filter { it >= 400 }
    val redirect = httpCodes.singleOrNull()?.takeIf { it in listOf(301, 302, 303, 307, 308) }
    val allOk = run.exits.all { exit -> run.readings[exit.id]?.statusCode?.let { it in 200..299 } == true }
    val responseTone = if (allOk) LightGuide.success else LightGuide.warning
    val failures = run.exits.mapIndexedNotNull { index, exit ->
        val reading = run.readings[exit.id] ?: return@mapIndexedNotNull null
        if (reading.outcome != SiteProbeOutcome.ERROR && reading.outcome != SiteProbeOutcome.TIMEOUT) return@mapIndexedNotNull null
        val label = if (index == 0) "A" else "B"
        "$label · ${siteSocketReadout(reading)}"
    }
    val help = when {
        failures.isNotEmpty() -> failures.joinToString("\n")
        httpErrors.size > 1 -> "Получены ответы HTTP ${httpErrors.joinToString(" и ")}."
        httpErrors.size == 1 -> httpErrorHint(httpErrors.single())
        redirect != null -> "HTTP $redirect · сервер предложил другой адрес. Переход не выполнялся."
        SiteProbeOutcome.DEFERRED in listOf(main, reserve) -> "Достигнут лимит запросов. Можно повторить позже."
        else -> "Ответ на запрос HEAD. Содержимое страницы не загружалось."
    }
    return when {
        main == SiteProbeOutcome.REPLY && reserve == SiteProbeOutcome.REPLY ->
            SiteDisplay(source, "Ответили оба выхода", help, responseTone)
        main == SiteProbeOutcome.REPLY -> SiteDisplay(source, "Основной выход ответил", help, responseTone)
        reserve == SiteProbeOutcome.REPLY -> SiteDisplay(source, "Через резерв есть ответ", help, responseTone)
        SiteProbeOutcome.DEFERRED in listOf(main, reserve) -> SiteDisplay(source, "Лимит контрольных запросов", help, LightGuide.warning)
        else -> SiteDisplay(source, "Ответ HTTPS не получен", help, LightGuide.warning)
    }
}

private fun httpErrorHint(code: Int): String {
    val detail = when (code) {
        401 -> "сервер требует авторизацию"
        403 -> "доступ запрещён"
        405, 501 -> "сервер отклонил запрос HEAD"
        429 -> "сервер ограничил частоту запросов"
        in 500..599 -> "ошибка сервера"
        else -> "сервер отклонил запрос"
    }
    return "HTTP $code · $detail."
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
                        val detail = when (stage) {
                            SiteEvidenceStage.DNS -> if (record?.address?.isDomainName == true) "Имя известно" else "Нет записи"
                            SiteEvidenceStage.RULE -> record?.rule ?: "Нет записи"
                            SiteEvidenceStage.EXIT -> record?.let(::siteRecordPath) ?: "Нет записи"
                            SiteEvidenceStage.RESPONSE -> when {
                                record == null -> "Нет записи"
                                record.route == SiteRoute.BLOCK -> "Запрещено"
                                record.download > 0 -> "Есть данные"
                                record.open == null -> "Итог неизвестен"
                                record.open == false && record.upload > 0 -> "Без данных"
                                else -> siteObservedResponse(record)
                            }
                        }
                        val ink = if (detail == "Нет записи") {
                            LightGuide.muted
                        } else if (stage == SiteEvidenceStage.RESPONSE &&
                            record?.download == 0L
                        ) {
                            LightGuide.warning
                        } else {
                            LightGuide.phosphor
                        }
                        val picked = stage == selected
                        Column(
                            Modifier.weight(1f).heightIn(min = 49.dp * scale).clip(InstrumentShapes.small)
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
                                detail, color = ink, style = MaterialTheme.typography.labelSmall,
                                minLines = if (scale >= 1.3f) 2 else 1, maxLines = if (scale >= 1.3f) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SiteEvidenceDetails(state: SiteCheckState, stage: SiteEvidenceStage, onOpenRules: (() -> Unit)?, showTitle: Boolean) {
    val row = state.observation
    InstrumentPlate {
        if (showTitle) Text(stage.label, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        val detail = when (stage) {
            SiteEvidenceStage.DNS ->
                if (row?.address?.isDomainName == true) {
                    "В записи указано имя ${row.address.host}. Ответ DNS этому потоку не сопоставлен."
                } else {
                    "В журнале нет связанной записи об имени сайта."
                }
            SiteEvidenceStage.RULE -> row?.rule ?: "Ядро не передало метку правила для этой строки."
            SiteEvidenceStage.EXIT -> row?.let(::siteRecordPath) ?: "Ядро не передало имя выхода для этой строки."
            SiteEvidenceStage.RESPONSE -> row?.let {
                "${siteObservedResponse(it)}. Отправлено ${TrafficUnits.bytes(it.upload)}, получено ${TrafficUnits.bytes(it.download)}."
            } ?: "Запись соединения не выбрана."
        }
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
internal fun SiteLamp(glow: Color, modifier: Modifier = Modifier.size(9.dp)) {
    Canvas(modifier) {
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
