package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.config.net.LocalProxyAccess

/** Saved preferences and observations are deliberately separate. Never infer a live listener from the run mode. */
data class SettingEffects(
    val proxy: Boolean,
    val localAddress: String?,
    val customLogin: Boolean,
    val dns: String,
    val mtu: Int,
    val bypass: Int,
    val journalMb: Int,
    val logLevel: String,
    val edge: Boolean,
    val scale: Int,
    val reduced: Boolean,
    val version: String,
    val attempts: Int? = null,
    val watchdogSeconds: Long? = null,
    val maxPauseSeconds: Long? = null,
    val guard: Boolean? = null,
    val strict: Boolean? = null,
    val boot: Boolean? = null,
    val probeHost: String? = null,
    val profileOverrides: Int? = null,
    val overlayAllowed: Boolean = true,
    val startupStatus: String? = null,
) {
    private val windows get() = guard != null

    fun readings(panel: SettingPanel?): List<InspectorReading> {
        fun state(value: Boolean?) = if (value == true) "Включено" else "Выключено"
        fun value(label: String, reading: String) = InspectorReading(label, reading, LightGuide.phosphor)
        val mode = value("Общий режим", if (proxy) "Прокси" else "VPN")
        val address = value("Прокси сейчас", localAddress ?: "Не запущен")
        val policy = value(
            "DNS",
            when (dns) {
                "UNDERLAY" -> "Сеть"
                "PROFILE" -> "Из конфига"
                else -> "Туннель"
            }
        )
        val apps = value("Мимо VPN", if (bypass > 0) "Исключений · " + bypass else "Без исключений")
        val font = value("Масштаб", scale.toString() + " %")
        val animation = value("Движение", if (reduced) "Сокращено" else "Обычное")
        val build = value("Версия", version)
        return when (panel) {
            null -> listOf(mode, address, policy, apps, font, build)
            SettingPanel.RUNTIME -> listOfNotNull(
                mode, if (proxy) address else apps,
                profileOverrides?.let { value("Свой режим", "Конфигов · " + it) }
            )
            SettingPanel.PROXY -> listOfNotNull(
                value("Прокси сейчас", if (localAddress == null) "Не запущен" else "Запущен"),
                value("Логин при следующем запуске", if (customLogin) "Свой" else "Случайный"),
                if (localAddress == null) {
                    value("Адрес после запуска", LocalProxyAccess.HOST + ":" + LocalProxyAccess.USER_PORT)
                } else {
                    null
                }
            )
            SettingPanel.DEFAULTS -> listOf(policy, value("MTU", mtu.toString() + " Б"), mode)
            SettingPanel.PROTECTION -> if (windows) {
                listOf(
                    value("При остановке VPN", state(guard)),
                    value("Строгий маршрут", state(strict))
                )
            } else {
                listOf(mode, value("Защитой управляет", "Android"))
            }
            SettingPanel.APPS -> listOf(mode, apps)
            SettingPanel.RECOVERY -> listOfNotNull(
                probeHost?.let { value("Сайт проверки", it) }, attempts?.let { value("Попытки", it.toString()) },
                watchdogSeconds?.let { value("Ожидание", "$it с") }, maxPauseSeconds?.let { value("Пауза до", "$it с") },
                if (windows) value("При потере сети", "Ждать возврата") else null,
            )
            SettingPanel.LOGGING -> listOf(
                value("Предел", journalMb.toString() + " МБ"),
                value(
                    "Уровень",
                    when (logLevel) {
                        "debug" -> "Отладка"
                        "info" -> "Инфо"
                        "warn" -> "Предупреждения"
                        "error" -> "Ошибки"
                        else -> logLevel
                    }
                )
            )
            SettingPanel.INTEGRATION -> listOf(
                if (windows) {
                    value("Запуск", startupStatus ?: if (boot == true) "Автоматически" else "Вручную")
                } else {
                    value("Вернуть VPN после перезагрузки", if (boot == null) "Нет данных" else state(boot))
                },
                value("Сигнал у края", if (edge && !overlayAllowed) "Нет разрешения" else state(edge)),
            )
            SettingPanel.APPEARANCE -> listOf(font, animation)
            SettingPanel.UPDATES -> listOf(value("Платформа", if (windows) "Windows" else "Android"), build)
        }
    }

    fun next(panel: SettingPanel): Pair<SettingPanel, String>? = when (panel) {
        SettingPanel.RUNTIME -> if (proxy) {
            SettingPanel.PROXY to "Настроить вход для программ"
        } else {
            SettingPanel.APPS to "Выбрать приложения и исключения"
        }
        SettingPanel.PROXY -> SettingPanel.RUNTIME to "Выбрать общий режим"
        SettingPanel.DEFAULTS -> SettingPanel.RECOVERY to "Проверка соединения после запуска"
        SettingPanel.PROTECTION -> SettingPanel.RECOVERY to "Что делать после разрыва"
        SettingPanel.RECOVERY -> SettingPanel.LOGGING to "Подробности проверки в журнале"
        SettingPanel.LOGGING -> SettingPanel.RECOVERY to "Как проверяется соединение"
        SettingPanel.INTEGRATION -> SettingPanel.APPEARANCE to "Настроить экран и движение"
        SettingPanel.APPEARANCE -> SettingPanel.INTEGRATION to "Настроить быстрый доступ"
        SettingPanel.UPDATES -> SettingPanel.LOGGING to "Журнал для разбора ошибки"
        SettingPanel.APPS -> null
    }
}

/** A recessed pair of contacts for saved values. The third contact wraps at large print. */
@Composable
fun ApplicationStrip(panel: SettingPanel, effects: SettingEffects, open: (SettingPanel) -> Unit) {
    val readings = effects.readings(panel)
    val legend = when (panel) {
        SettingPanel.RUNTIME, SettingPanel.PROTECTION, SettingPanel.DEFAULTS, SettingPanel.APPS -> "При следующем подключении"
        SettingPanel.PROXY -> "Доступ на этом устройстве"
        SettingPanel.RECOVERY -> "Если связь прервётся"
        SettingPanel.LOGGING -> "Что сохраняется на устройстве"
        SettingPanel.APPEARANCE -> "Сейчас на экране"
        SettingPanel.INTEGRATION -> "Вне окна LerNET"
        SettingPanel.UPDATES -> "Установленная сборка"
    }
    InstrumentPlate(Modifier.testTag("effect_" + panel.screenId), fasteners = true) {
        Text(legend, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth().phosphorDisplay().padding(horizontal = 10.dp, vertical = 11.dp)) {
            val wide = maxWidth >= 148.dp * readings.size * LocalDensity.current.fontScale.coerceAtLeast(.95f)
            val stacked = maxWidth < 270.dp * LocalDensity.current.fontScale
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    readings.forEach { item ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ContactLabel(item.label)
                            Text(item.value, color = item.tone, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    readings.forEach { item ->
                        if (stacked) {
                            ContactLabel(item.label)
                            Text(item.value, Modifier.padding(start = 16.dp), color = item.tone)
                        } else {
                            Row(
                                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ContactLabel(item.label, Modifier.weight(1f))
                                Text(item.value, Modifier.weight(1f), color = item.tone, style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }
            }
        }
        effects.next(panel)?.let { (next, purpose) ->
            InstrumentJackRow(purpose, "", "", { open(next) }, Modifier.testTag("effect_open_" + next.screenId))
        }
    }
}

@Composable
private fun ContactLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.drawBehind {
            val pin = Offset(4.dp.toPx(), center.y)
            drawCircle(LightGuide.rim, 4.dp.toPx(), pin)
            drawCircle(LightGuide.well, 3.dp.toPx(), pin)
            drawCircle(LightGuide.accent, 1.6f.dp.toPx(), pin)
        }.padding(start = 16.dp),
        style = MaterialTheme.typography.labelMedium, color = LightGuide.muted
    )
}
