package app.lernet.engine.policy

import app.lernet.config.redact.SecretRedactor

/** Native errors are finite codes; provider text must not appear in status or user-facing logs. */
fun expertNativeFailureExplanation(code: String): String =
    knownExpertNativeFailureExplanation(code) ?: SecretRedactor.redact(code).take(160)

private val nativeFailures = mapOf(
    "https_probe_failed" to "Не удалось выполнить HTTPS-проверку через VPN/прокси. Причина недоступности пока не определена.",
    "https_probe_certificate_failed" to "HTTPS-проверка не смогла подтвердить сертификат. Это не означает, что TUN выключен.",
    "https_probe_dns_failed" to "Не удалось разрешить имя при HTTPS-проверке VPN/прокси.",
    "https_probe_timeout" to "Истекло время ожидания HTTPS-проверки через VPN/прокси.",
    "folder_has_no_healthy_exit" to "Ни один конфиг папки не прошёл проверку доступности. Проверь подключения в папке.",
    "system_route_ipv4_unavailable" to "Не найден прямой маршрут IPv4 вне нашего TUN.",
    "system_route_ipv6_unavailable" to "Не найден прямой маршрут IPv6 вне нашего TUN. Возможности VPN-выходов проверяются отдельно.",
    "system_route_manager_unavailable" to "Сведения о физических интерфейсах пока недоступны.",
    "system_route_snapshot_failed" to "Windows не позволила прочитать маршруты. Отсутствие маршрута не подтверждено.",
    "system_route_bind_failed" to "Windows отклонила привязку соединения к выбранному интерфейсу.",
    "ingress_not_ready" to "Собственный TUN ещё не подтвердил готовность.",
    "ingress_ready_timeout" to "Ожидание готовности TUN превысило 5 секунд.",
    "tun_identity_unavailable" to "Не удалось подтвердить собственный адаптер TUN. Выпуск новых соединений приостановлен.",
    "tun_identity_changed" to "Собственный адаптер TUN исчез или изменил идентичность. Выпуск новых соединений приостановлен.",
    "expert_route_snapshot_failed" to "Не удалось прочитать действующие маршруты Windows; безопасный захват не подтверждён.",
    "expert_route_capture_collision" to "Чужой маршрут имеет равный приоритет с TUN. Для этого адреса захват не гарантирован.",
    "expert_route_capture_not_proven" to "Маршруты Windows не подтверждают, что нужный трафик попадёт в собственный TUN.",
    "expert_capture_route_update_failed" to "После изменения сети не удалось восстановить маршруты перехвата TUN.",
    "expert_underlay_reset_failed" to "Не удалось обновить исходную сеть. TUN сохранён; состояние проверяется повторно.",
    "expert_status_unavailable" to "Нет ответа от ядра. TUN не отключаем; повторяем проверку.",
    "expert_underlay_unavailable" to "Нет доступной сети. TUN остаётся включённым; ждём восстановления подключения.",
    "expert_underlay_binding_invalid" to "Выбранный сетевой интерфейс изменился или отключён; прежняя привязка недействительна.",
    "expert_underlay_must_be_physical" to "Для подключения к серверу требуется доступный физический сетевой интерфейс.",
    "expert_connected_network_snapshot_failed" to "Не удалось прочитать подключённые сети; безопасный путь не подтверждён.",
    "exit_stop_failed" to "Закрытие старого выхода не подтверждено. Повторный запуск этого транспорта запрещён.",
    "generation_stop_failed" to "Закрытие ресурсов прежней версии схемы не подтверждено. Требуется остановка режима.",
    "expert_cleanup_pending" to "Прежний выход ещё освобождает ресурсы. Завершение очистки пока не подтверждено.",
    "generation_cleanup_unconfirmed" to "Прежняя версия не освободила ресурсы. Новая схема не применена; останови режим.",
    "exit_network_changed" to "Сеть изменилась во время ожидания выхода. Запрос нужно повторить по новому пути.",
)

internal fun knownExpertNativeFailureExplanation(code: String): String? = nativeFailures[code]
