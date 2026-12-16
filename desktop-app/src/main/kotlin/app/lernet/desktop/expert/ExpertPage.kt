@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.lernet.desktop.expert

internal enum class ExpertPage(val title: String) {
    OVERVIEW("Пульт"),
    ROUTES("Схема"),
    EXITS("Выходы"),
    PREVIEW("Проверка пути"),
    EVENTS("Диагностика"),
    PROTECTION("Защита и DNS"),
    APP_SETTINGS("Настройки приложения"),
}

/** Supplementary workspaces open from the panel they belong to. */
internal val ExpertNavPages = listOf(ExpertPage.OVERVIEW, ExpertPage.ROUTES, ExpertPage.EVENTS)
