package app.lernet.ui.controls

import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import app.lernet.engine.site.SiteCheckPhase
import app.lernet.engine.site.SiteCheckState
import app.lernet.engine.site.SiteCheckUnavailable
import app.lernet.engine.site.SiteMeasurement
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute

internal data class SiteDisplay(val source: String, val title: String, val help: String, val ink: Color = LightGuide.phosphor)

internal fun siteDisplay(state: SiteCheckState, hasRecent: Boolean): SiteDisplay {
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
    if (run != null) return measurementDisplay(state, run)
    val restriction = state.restriction
    val source = sourceLabel(restriction, record)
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
        else -> observationDisplay(source, record, restriction)
    }
}

private fun sourceLabel(restriction: SiteCheckUnavailable?, record: SiteObservation?): String = when {
    restriction in setOf(SiteCheckUnavailable.DIRECT, SiteCheckUnavailable.BLOCK) &&
        record?.route !in setOf(SiteRoute.DIRECT, SiteRoute.BLOCK) -> "РАСЧЁТ · ТЕКУЩАЯ СХЕМА"
    record != null -> record.startedAtMs?.let { "ЖУРНАЛ · ${siteTime(it)}" } ?: "ЖУРНАЛ · ВРЕМЯ НЕИЗВЕСТНО"
    else -> "ПРОВЕРКА ОДНОГО АДРЕСА"
}

private fun observationDisplay(source: String, record: SiteObservation?, restriction: SiteCheckUnavailable?): SiteDisplay {
    val help = when (restriction) {
        SiteCheckUnavailable.NOT_CONNECTED -> "Для нового замера нужен активный сеанс VPN."
        SiteCheckUnavailable.PROBE_NOT_READY -> "Контрольные выходы недоступны в этом сеансе VPN."
        SiteCheckUnavailable.POLICY_UNKNOWN -> "Требуются дополнительные данные, чтобы проверить разрешение правила."
        else -> "Перед замером ядро проверит действующие правила."
    }
    return SiteDisplay(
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

private fun measurementDisplay(state: SiteCheckState, run: SiteMeasurement): SiteDisplay {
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

private fun siteResultDisplay(source: String, run: SiteMeasurement): SiteDisplay {
    val main = run.readings[run.exits.first().id]?.outcome
    val reserve = run.exits.getOrNull(1)?.let { run.readings[it.id]?.outcome }
    val deferred = SiteProbeOutcome.DEFERRED in listOf(main, reserve)
    val allOk = run.exits.all { exit -> run.readings[exit.id]?.statusCode?.let { it in 200..299 } == true }
    val responseTone = if (allOk) LightGuide.success else LightGuide.warning
    val help = run.resultHint(deferred)
    return when {
        main == SiteProbeOutcome.REPLY && reserve == SiteProbeOutcome.REPLY ->
            SiteDisplay(source, "Ответили оба выхода", help, responseTone)
        main == SiteProbeOutcome.REPLY -> SiteDisplay(source, "Основной выход ответил", help, responseTone)
        reserve == SiteProbeOutcome.REPLY -> SiteDisplay(source, "Через резерв есть ответ", help, responseTone)
        deferred -> SiteDisplay(source, "Лимит контрольных запросов", help, LightGuide.warning)
        else -> SiteDisplay(source, "Ответ HTTPS не получен", help, LightGuide.warning)
    }
}

private fun SiteMeasurement.resultHint(deferred: Boolean): String {
    val httpCodes = readings.values.mapNotNull(SiteReading::statusCode).distinct()
    val httpErrors = httpCodes.filter { it >= 400 }
    val redirect = httpCodes.singleOrNull()?.takeIf { it in listOf(301, 302, 303, 307, 308) }
    val failures = exits.mapIndexedNotNull { index, exit ->
        val reading = readings[exit.id] ?: return@mapIndexedNotNull null
        if (reading.outcome != SiteProbeOutcome.ERROR && reading.outcome != SiteProbeOutcome.TIMEOUT) return@mapIndexedNotNull null
        val label = if (index == 0) "A" else "B"
        "$label · ${siteSocketReadout(reading)}"
    }
    return when {
        failures.isNotEmpty() -> failures.joinToString("\n")
        httpErrors.size > 1 -> "Получены ответы HTTP ${httpErrors.joinToString(" и ")}."
        httpErrors.size == 1 -> httpErrorHint(httpErrors.single())
        redirect != null -> "HTTP $redirect · сервер предложил другой адрес. Переход не выполнялся."
        deferred -> "Достигнут лимит запросов. Можно повторить позже."
        else -> "Ответ на запрос HEAD. Содержимое страницы не загружалось."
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
