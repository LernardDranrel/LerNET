package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.ui.controls.ExpertLifecycleValues
import app.lernet.ui.controls.HealthValueField

/** Form units are seconds; policy and native protocol units remain exact integer milliseconds. */
internal fun healthSecondsToMillis(raw: String): Long? = ExpertLifecycleValues.milliseconds(raw, 60_000)
internal fun healthSeconds(milliseconds: Long): String = ExpertLifecycleValues.seconds(milliseconds)

internal fun healthFormSettings(minimum: String, maximum: String, timeout: String, failures: String): PolicyHealthSettings? {
    val min = healthSecondsToMillis(minimum) ?: return null
    val max = healthSecondsToMillis(maximum) ?: return null
    val active = healthSecondsToMillis(timeout) ?: return null
    val count = failures.trim().takeIf { it.matches(Regex("[0-9]{1,6}")) }?.toIntOrNull()
    return count?.let { PolicyHealthSettings(min, max, active, it) }?.takeIf { it.isValid() }
}

@Composable
internal fun ExpertHealthSettings(state: ExpertUiState, onIntent: (ExpertIntent) -> Unit, onDismiss: () -> Unit) {
    val editor = rememberExpertEditorState(state)
    val original = editor.draft.health
    val form = remember { HealthForm(original) }
    var pending by remember { mutableStateOf<ExpertDraftSubmission?>(null) }
    val settings = form.settings
    val changedElsewhere = state.healthEditorChanged(editor, settings)
    var failure by remember { mutableStateOf<String?>(null) }
    WatchExpertWrite(pending, state) { error ->
        pending = null
        failure = error
        if (error == null) onDismiss()
    }
    fun save() {
        val chosen = settings ?: return
        val updated = editor.draft.copy(health = chosen)
        if (updated == state.draft && state.error == null && failure == null) {
            onDismiss()
        } else {
            failure = null
            val submission = ExpertDraftSubmission.capture(updated, editor)
            pending = submission
            onIntent(submission.intent())
        }
    }
    val readOnly = pending != null || state.busy
    RouteEditorModal(
        "Проверки связи",
        onDismiss,
        RouteCommit(
            ::save,
            canSave = settings != null && !changedElsewhere && !readOnly,
            saveText = "Сохранить в черновик",
            modified = settings != original,
            pending = pending != null,
        ),
    ) {
        ExpertMessage(
            "Проверяем живой путь",
            "Проверки идут через активный выход. После нескольких неудач подряд LerNET восстанавливает его, " +
                "а папка с автосменой может выбрать другой доступный конфиг. Одна неудача не означает, что сеть умерла.",
        )
        if (pending != null) {
            ExpertMessage("Записываем черновик", "Окно закроется после подтверждения записи. Активная сеть не меняется.")
        }
        (failure ?: state.error)?.let { ExpertMessage("Изменение не подтверждено", it, error = true) }
        if (changedElsewhere) {
            ExpertMessage(
                "Настройки изменились вне этого окна",
                "Закрой и открой окно снова, чтобы редактировать актуальный черновик.", warning = true,
            )
        }
        form.Fields(readOnly)
        HealthNotes(settings != null)
    }
}

private class HealthForm(original: PolicyHealthSettings) {
    var minimum by mutableStateOf(healthSeconds(original.minimumIntervalMs))
    var maximum by mutableStateOf(healthSeconds(original.maximumIntervalMs))
    var timeout by mutableStateOf(healthSeconds(original.activeTimeoutMs))
    var failures by mutableStateOf(original.failedChecksBeforeRecovery.toString())
    val settings get() = healthFormSettings(minimum, maximum, timeout, failures)
}

@Composable
private fun HealthForm.Fields(readOnly: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthValueField("Минимальный интервал, секунды", minimum, 60, true, !readOnly) { minimum = it }
        HealthValueField("Максимальный интервал, секунды", maximum, 60, true, !readOnly) { maximum = it }
        Text(
            "Следующая проверка получает случайную задержку в этом диапазоне. Оба значения: 1–60 секунд; " +
                "максимум не меньше минимума. Можно указать дробь, например 3,5.",
            color = ExpertColors.muted,
        )
        HealthValueField("Ожидание ответа активной проверки, секунды", timeout, 15, true, !readOnly) { timeout = it }
        Text(
            "1–15 секунд. Это время ожидания ответа, а не интервал между проверками. Большое значение " +
                "терпимее к медленной сети, но увеличивает время обнаружения обрыва.",
            color = ExpertColors.muted,
        )
        HealthValueField("Неудачных проверок подряд до восстановления", failures, 10, false, !readOnly) { failures = it }
        Text("От 1 до 10. Успешный ответ сбрасывает счётчик неудач.", color = ExpertColors.muted)
    }
}

@Composable
private fun HealthNotes(valid: Boolean) {
    if (!valid) {
        ExpertMessage(
            "Проверь значения",
            "Интервал: 1–60 секунд, максимум не меньше минимума. Ожидание: 1–15 секунд. " +
                "Число неудач: целое от 1 до 10. Для секунд допускается до трёх знаков после запятой.",
            error = true,
        )
    }
    ExpertMessage(
        "Сохранение и применение — отдельно",
        "Кнопка запишет значения в черновик. Затем сохрани схему и примени её к работающей сети. " +
            "Ручные проверки сервера и кандидатов используют отдельный длинный бюджет 30–45 секунд. " +
            "Случайный интервал не гарантирует незаметность туннеля для сети.",
    )
}

private fun ExpertUiState.healthEditorChanged(editor: ExpertUiState, settings: PolicyHealthSettings?): Boolean =
    selectedTemplateId != editor.selectedTemplateId ||
        saved.revision != editor.draft.revision ||
        draft.health != editor.draft.health &&
        draft.health != settings
