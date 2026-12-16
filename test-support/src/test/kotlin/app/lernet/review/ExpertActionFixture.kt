package app.lernet.review

import app.lernet.engine.policy.ExpertReason
import app.lernet.engine.policy.ExpertReasonLevel
import java.time.LocalDateTime
import java.time.ZoneId

/** The clock was corrected backwards just before the most recent event. */
fun expertActionFixture(): List<ExpertReason> {
    val now = LocalDateTime.of(2026, 12, 14, 14, 8, 3).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val prior = (1L..16L).map { sequence ->
        ExpertReason(sequence, now - (20 - sequence) * 90_000, ExpertReasonLevel.INFO, "Применена схема №$sequence.")
    }
    return prior + listOf(
        ExpertReason(17, now - 63_000, ExpertReasonLevel.ERROR, "Выход «Север» недоступен. Проверка HTTPS завершилась по тайм-ауту."),
        ExpertReason(18, now + 5_000, ExpertReasonLevel.WARNING, "Две проверки подряд без ответа. Проверяем резерв папки «База»."),
        ExpertReason(19, now, ExpertReasonLevel.INFO, "Выбран выход «Запад». Проверка HTTPS прошла за 48 мс."),
    )
}
