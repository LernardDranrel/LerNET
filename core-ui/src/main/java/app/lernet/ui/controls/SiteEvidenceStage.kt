package app.lernet.ui.controls

import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.text.TrafficUnits

internal enum class SiteEvidenceStage(val label: String) { DNS("DNS"), RULE("Правило"), EXIT("Выход"), RESPONSE("Ответ") }

internal fun SiteEvidenceStage.summary(record: SiteObservation?): String? {
    if (record == null) return null
    return when (this) {
        SiteEvidenceStage.DNS -> "Имя известно".takeIf { record.address.isDomainName }
        SiteEvidenceStage.RULE -> record.rule
        SiteEvidenceStage.EXIT -> siteRecordPath(record)
        SiteEvidenceStage.RESPONSE -> when {
            record.route == SiteRoute.BLOCK -> "Запрещено"
            record.download > 0 -> "Есть данные"
            record.open == null -> "Итог неизвестен"
            record.open == false && record.upload > 0 -> "Без данных"
            else -> siteObservedResponse(record)
        }
    }
}

internal fun SiteEvidenceStage.description(row: SiteObservation?): String = when (this) {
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
