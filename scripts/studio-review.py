"""Build a local, offline review and an evidence index from Gradle results and original PNG files."""
import argparse
import base64
import csv
import hashlib
import json
import os
import re
import runpy
import shutil
import struct
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/LerNET-Studio"
SCRIPT = Path(__file__).resolve().parent
CATALOG = json.loads((SCRIPT / "studio-scenes.ru.json").read_text(encoding="utf-8"))
LEGACY = "1.5.1-studio.1"
SOURCES = {
    "app/build/reports/ui": "android",
    "desktop-app/build/ux-states": "windows",
    "desktop-app/build/reports/ui": "windows",
    **{f"desktop-app/build/{name}": f"windows/{name}" for name in (
        "expert-ui-review", "observation-previews", "light-guide-preview", "cassette-label-review")},
    "artifacts/LerNET-Studio/device": "android/device",
}
TESTS = {
    "core-engine-shared": "test", "core-routing": "test", "core-config-shared": "test",
    "core-engine": "testDebugUnitTest", "core-config": "testDebugUnitTest", "core-ui": "testDebugUnitTest",
    "desktop-app": "test", "app": "testDebugUnitTest",
}
FEATURES = [
    ("windows/win-connected-1024", "История под кнопкой питания", "Пульт",
     "Нажми на медные дорожки, чтобы вернуться к событию. На снимке Windows есть первый замер, на телефоне уже рассчитана скорость по двум точкам. В окне 1024 × 720 история видна без прокрутки."),
    ("android/states/phone-connected", "Трафик у кнопки питания", "Пульт",
     "Два измерения с интервалом в секунду дают скорость отправки и приёма. Нажми на дорожки, чтобы вернуться к событию или проверить паузу в данных."),
    ("android/audit/android-history-switch", "В какой момент сменился выход", "Пульт",
     "На пульте нажми на дорожки со скоростью. Выбери момент пальцем или клавишами. События помогают перейти прямо к смене выхода и потере сети."),
    ("windows/studio/history-wait", "Когда исчезла сеть", "Пульт",
     "Без входящих данных и без доступа к сети — разные ситуации. Здесь видна пауза до появления сети. Прочерк означает отсутствие измерения."),
    ("windows/studio/pulse-a", "Две медные дорожки", "Пульт",
     "Верхняя дорожка реагирует на отправку, нижняя на приём. Два кадра одной анимации разделены 190 мс. Импульс запускается по приращению счётчика."),
    ("windows/tape/radio-5", "Перемотай девять запросов", "Диагностика",
     "Передвинь ползунок с шестой записи на седьмую. Посмотри, как изменились выход и объём ответа. Каждый кадр получен при выборе отдельной записи в приложении Windows."),
    ("windows/light-guide-preview/radio-motion/00", "Как нажимается клавиша", "Оформление",
     "Потяни ползунок. Это кадры нажатия «Маршруты» в Compose. Соседние клавиши остаются на своих местах. Скорость просмотра выбираешь ты."),
    ("android/states/phone-hold-silent-full", "Связь под наблюдением", "Пульт",
     "Один тайм-аут не объясняет причину задержки. Пульт различает ожидание сети, проверку и подтверждённый сбой."),
    ("windows/win-error-1024", "Что делать после ошибки", "Пульт",
     "Нажатие на сообщение ведёт к объяснению и доступному действию. Высота пульта рассчитана и на узкое окно."),
    ("android/audit/android-settings-basic", "Десять групп настроек", "Настройки",
     "Поле в начале списка найдёт нужную группу по тому, что ты хочешь изменить. После возврата запрос сохраняется."),
    ("android/audit/android-settings-search", "Найти по смыслу", "Настройки",
     "Словарь учитывает назначение настроек и платформу. Поиск работает локально и не заглядывает в пароли и адреса подписок."),
    ("windows/workspace-1280-settings-runtime", "У какого режима приоритет", "Настройки",
     "В центре общие параметры, справа выбранная кассета и действующий для неё при следующем запуске режим. Индивидуальная настройка может изменить общий выбор."),
    ("windows/workspace-690-settings-proxy", "Адрес отдельно от пароля", "Настройки",
     "Скопировать адрес и передать строку авторизации — два отдельных действия. Показанный пароль снова скрывается через 12 секунд."),
    ("android/audit/android-settings-advanced", "Ввод без справочника", "Настройки",
     "IPv4 можно набрать по частям или вставить строкой. Для ограниченных значений есть шаг, диапазон и пояснения у места ошибки."),
    ("android/audit/android-import-check", "Посмотреть перед сохранением", "Кассеты",
     "Совпадения в списке можно убрать и вернуть до сохранения. Само распознавание ссылки не запускает загрузку подписки."),
    ("windows/studio/compare-fields", "Сравнить две кассеты", "Кассеты",
     "Открой действия кассеты и выбери сравнение. Сначала видны различия по выбранным параметрам. Совпадение этих полей не доказывает тождество файлов."),
    ("android/audit/android-subscription-details", "Проверить расписание", "Кассеты",
     "Карточка показывает источник и параметры обновления без секретного пути ссылки и без сетевого запроса."),
    ("android/audit/android-editor-extensions", "Заметка на кассете", "Кассеты",
     "Заметка и дополнительные свойства сохраняются в черновике. При экспорте они видны получателю. Изменять JSON вручную можно отдельно."),
    ("android/audit/android-dns-primary", "Основной DNS профиля", "Кассеты",
     "Назначь основной сервер, сохранив ссылки из отдельных правил. Пустое поле порта означает наследование. Собственное значение не должно меняться при смене типа."),
    ("windows/workspace-1280-editor", "Свойства кассеты", "Кассеты",
     "Отдельные страницы для сервера, параметров соединения, DNS, дополнительных свойств и проверки итоговой конфигурации."),
    ("android/audit/android-series-change", "Какие адреса поменяли путь", "Схема",
     "Открой «Тест пути» на плате. Вставь до 32 адресов по одному на строку. После правки правил повтори тест, оставь изменения и открой нужный путь прямо на плате."),
    ("windows/studio/route-delta", "Повторить на той же плате", "Схема",
     "Для сравнения учитываются адрес, порт, страна и выбранная сеть. Тест использует правила черновика и не подключается к указанным сайтам."),
    ("windows/studio/summary-apps", "Куда ушёл трафик", "Диагностика",
     "Сводка использует текущую выборку журнала. Переключись между приложениями, адресами и выходами. Полосы сравнивают объёмы за время жизни соединений."),
    ("android/audit/android-summary-drill", "От цифры к соединению", "Диагностика",
     "Открой строку сводки и выбери соединение. Новые записи не двигают строки под пальцем. Отправка без входящих сама по себе не доказывает отказ."),
    ("windows/win-journal-rows", "Лента и сводка рядом", "Диагностика",
     "Лента связи показывает последовательность запросов. Сводка позволяет разложить ту же выборку по объёму и источникам."),
    ("android/audit/android-tape-focus", "Лента связи", "Диагностика",
     "Выбери одно соединение и сравни соседние обращения к тому же адресу. Просмотр истории не требует отправки запроса."),
    ("windows/studio/site-offline-1050", "Сведения о сайте без замера", "Диагностика",
     "Открой сайт из истории. Сохранённые сведения о соединении доступны до запуска нового измерения. Ввод адреса сам по себе не отправляет запросов."),
    ("android/audit/android-trace-invalid", "Исправить вставленную трассу", "Сеть",
     "Если не удалось найти переходы, введённый текст остаётся в поле. Можно поправить только ошибочную часть и открыть карту."),
    ("windows/studio/trace-inbox", "О чём говорят звёздочки", "Сеть",
     "В разделе «От выхода VPN» раскрой пример. Пропущенный ответ промежуточного узла не означает разрыв всей связи. После импорта над картой появится число переходов и ответов."),
    ("windows/studio/path-now", "Почему выбран этот маршрут", "Сеть",
     "В таблице маршрутов подставь IP из снимка. Сначала учитывается самый точный префикс, затем сумма метрик. Можно посмотреть альтернативы и предыдущий снимок."),
    ("android/android-network-route-lookup", "Путь по данным Android", "Сеть",
     "В разделе «Путь» открой маршруты. Здесь видны совпадения в доступных сетях. Скрытые метрики и системные правила не позволяют предсказать выбор ОС."),
    ("windows/observation-previews/network-560", "Адаптеры и DNS", "Сеть",
     "В узком окне имя, значение и справка следуют друг за другом. Отключённый адаптер не показывается как основной источник параметров."),
    ("android/android-expert/01-pult", "Пульт Эксперта", "Эксперт",
     "Нажми на показание, чтобы перейти к выходам, соединениям или защите. Подтверждение защиты требует доступных сведений системы."),
    ("android/android-expert/04-events", "До первого соединения", "Эксперт",
     "Пока журнал пуст, можно разобрать пример без запуска VPN. Для рабочих соединений доступны разбор пути и сводка."),
    ("windows/expert-ui-review/health-editor", "Проверки связи", "Эксперт",
     "Дробные интервалы принимают точку и запятую. Подпись и допустимый диапазон остаются рядом с редактируемым значением."),
    ("android/quick/android-verified-replacement", "Быстрая смена кассеты", "Быстрый доступ",
     "Быстрый пульт разделяет выбранную кассету и подтверждённый рабочий выход. На снимке показано состояние после подтверждения."),
    ("android/device/overview", "Первый запуск на Android 13", "Эмулятор",
     "Кадр из установленного APK. Библиотека пуста. Открыть демо «Ленты связи» можно сразу. Для просмотра не нужны конфиг и разрешение на VPN."),
    ("android/device/tape-focus", "Три попытки без ответа", "Эмулятор",
     "Демонстрационные данные. Кнопка «Только этот адрес» оставила девять записей из 48. Смотрим шестую. На ней видны три попытки без ответа через Стокгольм."),
    ("android/device/tape-next", "Следующая запись через пять секунд", "Эмулятор",
     "В демо следующий запрос к radio.example прошёл через Хельсинки. Получено 191,8 КБ. Чтобы вернуться назад, проведи по шкале или нажми «Раньше»."),
    ("android/device/search-wide-large", "После поворота телефона", "Эмулятор",
     "Открыли настройку из поиска, вернулись, повернули экран, увеличили размер текста до 130 %. Запрос DNS и результат сохранились."),
    ("android/device/defaults-large", "Четыре барабана IPv4", "Эмулятор",
     "На экране шириной 360 dp при системном шрифте 130 % остаются доступны все четыре октета. Каждый можно изменить отдельно. Рядом есть обычный ввод строкой."),
    ("android/device/journal-summary", "Сводка трёх соединений", "Эмулятор",
     "Отладочный пример журнала. По 64 байта на каждую из трёх программ. Вверху можно перейти от программ к адресам и выходам для той же выборки."),
    ("android/device/journal-detail", "Что известно об одном запросе", "Эмулятор",
     "Выбрали адрес 203.0.113.50 в сводке, затем открыли запись. Известны направление и объём. Сведений о правиле нет. Измерение можно запустить отдельно."),
    ("android/device/home-atlas", "В гнезде появилась кассета", "Эмулятор",
     "После добавления учебных ссылок Atlas и Orion на пульте выбрана последняя кассета. Она уже в гнезде, питание выключено, замеров ещё нет."),
    ("android/device/compare-atlas", "Разница в одном порте", "Эмулятор",
     "У двух учебных кассет разные порты и разные идентификаторы доступа. Сравнение показывает только различие портов. Данные доступа в таблицу не попадают."),
    ("android/device/scheme-error", "Опечатка в третьей строке", "Эмулятор",
     "При проверке списка задали порт 65536. У поля появилась подсказка с номером строки и допустимым диапазоном. Остальные адреса сохранились."),
    ("android/device/scheme-results", "Первый тест на плате", "Эмулятор",
     "После исправления порта проверены три адреса. В первой серии сравнивать пока не с чем. Каждый результат можно открыть на плате."),
    ("android/device/scheme-path", "От адреса к дорожкам", "Эмулятор",
     "Выбрали mail.example с портом 443. На плате видны сработавшая ветка и выход. Это расчёт по правилам Orion в авиарежиме. VPN выключен."),
    ("android/device/scheme-repeat", "Те же три адреса", "Эмулятор",
     "При повторном открытии теста список сохранился. Правила не меняли, и для всех трёх адресов результат совпал с предыдущей проверкой."),
]
DEVICE_NAMES = {
    "settings-normal": "Все настройки после возврата",
    "settings-cleared": "Сброс поиска с крупным шрифтом",
    "search": "Ввод DNS с экранной клавиатуры",
    "defaults": "Прямой DNS-сервер и MTU",
    "dns-options": "Выбор способа отправки DNS",
    "drum": "Последний октет после жеста",
    "restored": "Последний октет после обратного жеста",
    "search-return": "Возврат к запросу DNS",
    "search-wide": "Поиск в альбомной ориентации",
    "search-large": "Поиск с крупным шрифтом",
    "defaults-end": "Что применится при подключении",
    "tape": "Полная лента из 48 записей",
    "tape-drag": "Перемотка к более раннему соединению",
    "journal": "После принудительной остановки приложения",
    "journal-sample": "Три тестовые записи журнала",
    "journal-sites": "Та же выборка по адресам",
    "journal-list": "Записи одного адреса",
    "cassette-link": "Учебная ссылка на локальный адрес",
    "cassette-check": "Распознавание ссылки до сохранения",
    "cassette-save": "Формат и подтверждение импорта",
    "cassette-atlas": "Первый конфиг сохранён",
    "library": "Две учебные кассеты",
    "library-actions": "Действия с кассетой Orion",
    "compare-pick": "Выбор второй кассеты",
    "compare-flip": "А и Б поменялись местами",
    "compare-all": "Все сравниваемые поля",
    "compare-scroll": "Таблица после прокрутки",
    "scheme": "Плата для кассеты Orion",
    "scheme-menu": "Команды схемы",
    "scheme-input": "Локальный тест черновика",
    "scheme-corrected": "Исправлен последний символ",
    "scheme-recall": "Возврат к введённому списку",
}
AREAS = [
    ("Boost", "boost"), ("Журнал", "journal-|history-|tape-|summary-|flow-"),
    ("Эмулятор", "device/"), ("Быстрый доступ", "quick/|edge-|quick-"),
    ("Настройки", "settings|proxy-detail|defaults|permission"), ("Сеть", "network|observation|trace|site-|dns-record|finding|route-lookup"),
    ("Схема", "pcb|rule|branch|scheme|schema|series|route-|else-|map-|board|patch"),
    ("Кассеты", "drawer|cassette|library|folder|config|editor|profile|extension|compare|import|subscription|dns-|boost|service|transport|address-draft"),
    ("Диагностика", "diag|journal|tape|summary|activity|events"), ("Эксперт", "expert|template|protection"),
    ("Пульт", "win-|states/|history|pulse|pult|home|lever|switch|console")
]


# Names stay searchable by their original test keys. Prefer a description of the task in the list.
SCENES = {
    "expert": "Эксперт", "header": "Заголовок с крупным шрифтом",
    "activity": "Активность сеанса", "address-draft": "Замена адреса без сохранения",
    "advanced-interface-details": "Свойства интерфейса", "advanced-interface-list": "Список интерфейсов",
    "checking": "Проверка соединения", "offline": "Нет сети", "ready": "Готово к работе",
    "starting": "Запуск", "stopfailed": "Не удалось остановить", "stopping": "Остановка",
    "timeout": "Истекло время ожидания", "permission": "Разрешение на подключение",
    "foldersource": "Папка в качестве источника",
    "adapters": "Сетевые адаптеры", "apps": "Программы", "dns": "Серверы DNS", "events": "События",
    "filters": "Фильтры", "folder-form": "Свойства папки", "folder-policy": "Правила папки",
    "platform-limits": "Что разрешает система", "profile-actions": "Действия с кассетой",
    "profile-name": "Название кассеты", "routes": "Маршруты", "switch-profile": "Смена кассеты",
    "system": "Система", "targets": "Назначения", "vpn": "Пульт VPN",
    "boost-auto": "Автоматическое ускорение", "boost-narrow": "Ускорение на узком экране",
    "boost-report": "Отчёт об ускорении", "boost-consent": "Согласие на ускорение",
    "boost-enabled": "Ускорение включено", "boost-folder-menu": "Ускорение в папке",
    "boost-off": "Ускорение выключено", "boost-statistics": "Статистика ускорения",
    "branch-deep-path": "Путь во вложенной ветке", "branch-editor": "Редактирование ветки",
    "branch-full-condition": "Подробные условия", "branch-list": "Ветки списком",
    "branch-map": "Карта веток", "branch-search": "Поиск по веткам", "budget-wait": "Пауза между проверками",
    "cassette": "Кассета", "cassette-label": "Этикетка кассеты", "cassette-assembled": "Собранная кассета",
    "cassette-cutaway": "Кассета в разрезе", "compact-controls": "Компактные органы управления",
    "controls": "Набор элементов управления", "compare-all": "Сравнение всех видимых полей",
    "compare-choice": "Выбор второй кассеты", "compare-profiles": "Сравнение кассет",
    "config-editor": "Редактор кассеты", "connected": "Соединение установлено", "connecting": "Идёт подключение",
    "corporate-editor": "Редактор рабочей сети", "corporate-transport-only": "Транспорт рабочей сети",
    "deleted-bar": "Сообщение об удалении", "denied-consent": "Нет разрешения",
    "diag-details": "Сведения о запросе", "diag-empty": "Журнал пока пуст",
    "diag-empty-filtered": "Нет запросов по фильтру", "diag-filter-direct": "Только прямые подключения",
    "diag-rows": "Журнал соединений", "dialog-at-large-type": "Диалог с крупным шрифтом",
    "dns-form": "Настройка DNS", "dns-invalid": "Ошибка в адресе DNS", "dns-system": "Системный DNS",
    "dns-record": "Запись DNS", "drawer": "Боковая панель", "drawer-subscription": "Подписка в библиотеке",
    "edge-dark": "Тёмное оформление панели", "edge-light": "Светлое оформление панели",
    "editor-config-preview": "Итоговый конфиг", "editor-dns-editor": "Редактор DNS",
    "editor-extensions": "Дополнительные свойства", "editor-fingerprint": "Отпечаток клиента",
    "editor-profile-edit": "Редактирование профиля", "else-legend": "Обозначения ветки «Иначе»",
    "error-bar": "Сообщение об ошибке", "error-explained": "Подробности ошибки",
    "error": "Ошибка подключения", "error-timeout": "Ошибка по времени ожидания", "exits": "Выходы",
    "corporate-unavailable": "Рабочая сеть недоступна", "external-edit": "Изменение внешнего выхода",
    "external-editor": "Редактор внешнего выхода", "graph": "Связи на схеме",
    "health-editor": "Параметры проверки связи", "library-readiness": "Готовность библиотеки",
    "library-total": "Вся библиотека", "live-frame": "Движение на пульте", "overview": "Общий вид пульта",
    "reduced-frame": "Уменьшение движения", "rule-editor": "Редактор правила", "safety": "Защита",
    "schema-compact": "Компактная схема", "template-switch": "Смена шаблона",
    "configs": "Конфиги", "configs-table": "Таблица конфигов", "configs-channels": "Каналы в конфигах",
    "configs-subscription": "Конфиги подписки", "pult": "Пульт", "rules": "Правила",
    "schema": "Схема", "splash": "Открытие режима", "extension-add": "Новое свойство",
    "external-editor-write-failed": "Ошибка записи внешнего выхода", "finding-sheet": "Карточка наблюдения",
    "folder-countries": "Страны в папке", "health-editor-write-failed": "Ошибка сохранения параметров связи",
    "history-latest": "Последнее событие", "history-live": "Сеанс в реальном времени",
    "history-switch": "Смена выхода в истории", "history-wait": "Пауза в ожидании сети",
    "hold-jammed": "Ожидание после сбоя", "hold-silent": "Выход не отвечает",
    "holding": "Ожидание восстановления", "import": "Импорт конфигурации", "journal": "Журнал",
    "library": "Библиотека", "inspector": "Сведения о сеансе", "network": "Обзор сети",
    "picker-far-folder": "Выбор папки в длинном списке", "reopened-folder": "Повторное открытие папки",
    "map-collapsed": "Свёрнутая карта", "map-expanded": "Развёрнутая карта",
    "map-search-focus": "Фокус в поиске на карте", "home": "Главный экран",
    "home-all-configs-down": "Все кассеты недоступны", "all-configs-down": "Все кассеты недоступны",
    "subscription-config-copy": "Копия конфига подписки", "network-all": "Полный сетевой отчёт",
    "network-changes": "Изменения сети", "network-dns-explanation": "Как читать сведения о DNS",
    "network-editor": "Редактор условия сети", "network-export": "Экспорт сведений о сети",
    "network-index": "Оглавление отчёта", "network-large-type-last": "Конец отчёта с крупным шрифтом",
    "network-adapters-guide": "Справка об адаптерах", "network-comparison": "Сравнение снимков",
    "network-dns-guide": "Справка о DNS", "network-dns-record": "Сведения о записи DNS",
    "network-explanation": "Пояснение к отчёту", "network-menu": "Меню отчёта",
    "network-routes": "Таблица маршрутов", "network-overview": "Сводка по сети",
    "network-simulation": "Проверка выбора сети", "network-simulation-office": "Проверка офисной сети",
    "network-unusual": "Необычные значения", "no-configs": "Пустая библиотека",
    "no-reply": "Нет ответа", "off": "Питание выключено", "overview-narrow": "Пульт в узком окне",
    "overview-return": "Возврат на пульт", "patch-panel": "Панель соединений",
    "path-before": "Маршрут в предыдущем снимке", "inspector-tested-failure": "Сбой при проверке",
    "off-tested": "Замеры при отключённом VPN", "proxy-connected": "Прокси подключён",
    "strips-hold": "Показания во время ожидания", "preview": "Проверка пути", "protection": "Защита",
    "pulse-b": "Движение импульсов через 190 мс", "pult-device-rules": "Правила устройства на пульте",
    "quick-library": "Быстрый выбор кассеты", "route-first": "Первый тест списка",
    "routing-board": "Плата маршрутов", "rules-list": "Правила списком", "rules-schema": "Правила на плате",
    "saved-pending-apply-large-text": "Сохранено до применения", "series-first": "Первая серия адресов",
    "settings": "Настройки", "settings-advanced": "Дополнительные настройки", "settings-proxy": "Локальный прокси",
    "settings-proxy-detail": "Реквизиты локального прокси", "settings-protection": "Параметры защиты",
    "settings-search-empty": "Поиск без результатов", "site-invalid": "Ошибка в адресе сайта",
    "site-offline": "Сведения о сайте", "summary-addresses": "Сводка по адресам",
    "summary-drill": "Переход к отдельному соединению", "summary-exits": "Сводка по выходам",
    "switch-off": "Выключатель в положении «Выкл.»", "switch-on": "Выключатель в положении «Вкл.»",
    "tape-demo": "Демо ленты", "tape-journal": "Записи ленты", "tape-reply": "Ответ в ленте",
    "tape-short": "Короткая лента", "tape-short-lower": "Подробности короткой ленты",
    "template-work-selected": "Выбран рабочий шаблон", "trace-inbox": "Импорт трассы",
    "trace-invalid": "Исправление трассы", "trace-map": "Карта трассы", "trace-open": "Загруженная трасса",
    "transport-off": "Транспорт отключён", "transport-on": "Транспорт включён",
    "vpn-branch-expanded": "Развёрнутая ветка", "vpn-branch-home": "Главная ветка",
    "vpn-branch-list": "Ветки VPN", "vpn-branch-map": "Карта веток VPN",
    "vpn-scheme-copy": "Копия схемы", "vpn-scheme-transfer": "Перенос схемы",
    "subscription-configs": "Кассеты подписки", "vpn-sidebar-subscription": "Подписка в боковой панели",
    "home-holding": "Пульт в ожидании сети", "workspace-fail-one-banner": "Сообщение о сбое",
    "workspace-library": "Библиотека и рабочая область", "workspace-overview": "Обзор рабочего пространства",
    "workspace-panels": "Рабочие панели", "workspace-scaled-guard": "Защита при увеличенном масштабе",
    "workspace-settings": "Параметры приложения", "workspace-service": "Служебные параметры",
    "demo": "Лента до подключения", "drag": "Перемотка ленты", "focus": "Один адрес в ленте",
    "reply": "Ответ от узла",
}


SCENES.update(CATALOG["titles"])


def scene_title(key, width, height):
    name = key.rsplit("/", 1)[-1].lower().replace('atlas-profile-', 'atlas-')
    if "workspace-" in name:
        for original in ("События", "Маршруты", "Конфиги", "Пульт", "Схема", "Выходы", "Проверка пути", "Диагностика", "Защита и DNS"):
            if name.endswith("-" + str(java_hash(original))):
                return f"{original} · {width} × {height}"
    if scale := re.fullmatch(r"(?:android-)?(cassette-label|else-legend)-(\d+)", name):
        return f"{SCENES[scale[1]]} · {scale[2]} %"
    name = re.sub(r"^(?:(?:android|windows|win|phone|main|mobile|basic|atlas|expert|visual|v\d+|audit\d+|\d+)-)+", "", name)
    if "/radio-motion/" in key:
        return "Шкала · кадр " + name
    if motion := re.fullmatch(r"(all|radio|edge)-(\d+)", name):
        label = {"all": "Все адреса", "radio": "Один адрес", "edge": "Быстрая панель"}[motion[1]]
        return label + " · " + motion[2]
    if cassette := re.fullmatch(r"cassette-(folder|profile)-(seated|travel|leaving)", name):
        label = "Папка" if cassette[1] == "folder" else "Конфиг"
        phase = {"seated": "в гнезде", "travel": "в движении", "leaving": "извлечение"}[cassette[2]]
        return label + " · " + phase
    name = re.sub(r"^(workspace|network)-\d+-", r"\1-", name)
    name = re.sub(r"(-\d+|-wide|-full)+$", "", name)
    if name.startswith("header-"):
        name = "header"
    label = SCENES.get(name)
    if label is None:
        return name.replace("-", " ")
    qualifier = ""
    if "expert-visual-" in key or "atlas-expert-" in key or "/android-expert/" in key:
        qualifier = "Эксперт · "
    elif "basic-v2-" in key:
        qualifier = "Обычный режим · "
    elif "/observation-previews/" in key and name == "events":
        qualifier = "Сеть · "
    elif name == "drawer":
        qualifier = "Пульт · " if "phone-" in key else "Библиотека · "
    return qualifier + label + f" · {width} × {height}"


def write_csv(name, header, rows):
    with (OUT / "audit" / name).open("w", newline="", encoding="utf-8-sig") as stream:
        writer = csv.writer(stream, delimiter=";")
        writer.writerow(header.split())
        writer.writerows(rows)


def tests(draft, windows, android, root=ROOT):
    rows = []
    summary = {}
    rerun = {"desktop-app": windows, "app": android}
    for module, task in TESTS.items():
        path = root / module / "build/test-results" / task
        for file in sorted(path.glob("TEST-*.xml")):
            if not draft and module in rerun and file.stat().st_mtime < rerun[module]:
                raise SystemExit(f"Older result from a previous application run: {file}")
            suite = ET.parse(file).getroot()
            for tc in suite.findall("testcase"):
                state = "skipped" if tc.find("skipped") is not None else (
                    "failed" if tc.find("failure") is not None or tc.find("error") is not None else "passed")
                rows.append([module, suite.attrib.get("timestamp"), tc.get("classname"), tc.get("name"), state])
        summary[module] = {state: sum(r[0] == module and r[-1] == state for r in rows) for state in ("passed", "failed", "skipped")}
    if not draft and any(v["failed"] or not v["passed"] for v in summary.values()):
        raise SystemExit(f"Unverified test result: {summary}")
    if not draft:
        write_csv("tests.csv", "module time suite test status", rows)
        (OUT / "audit/tests.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(summary)
    return {state: sum(v[state] for v in summary.values()) for state in ("passed", "failed", "skipped")}


def info(path):
    raw = path.read_bytes()
    if not raw.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError(path)
    return (*struct.unpack(">II", raw[16:24]), hashlib.sha256(raw).hexdigest())


def java_hash(title):
    value = 0
    for char in title:
        value = (value * 31 + ord(char)) & 0xFFFFFFFF
    return value - 2**32 if value >= 2**31 else value


def illustrations(group, page, value):
    if group == "SettingPanel":
        yield "android/audit/android-settings-" + value
        for width in (690, 1280):
            yield f"windows/workspace-{width}-settings-{value}"
    elif group == "ProfileProperty":
        yield "android/audit/android-" + ("config-editor" if page == "DETAILS" else "editor-" + value)
        for width in (690, 1280):
            yield f"windows/workspace-{width}-" + ("editor" if page == "DETAILS" else value)
    elif group == "Dest":
        yield "android/" + {
            "Home": "states/phone-connected-full", "Expert": "android-expert/01-pult",
            "Import": "audit/android-import", "Settings": "audit/android-settings-basic",
            "Diag": "audit/android-diag-rows", "Network": "android-network-overview",
            "Trace": "audit/android-trace-inbox", "SiteCheck": "audit/android-site-offline",
            "Apps": "audit/android-settings-vpn-apps", "Routes": "audit/android-rules-schema",
            "Config": "audit/android-config-editor",
        }[page]
    elif group == "Tab":
        yield "windows/" + {
            "PROFILES": "win-connected-wide", "ROUTES": "win-rules", "DIAGNOSTICS": "win-journal-rows",
            "NETWORK": "observation-previews/network-1240", "TRACE": "studio/trace-inbox",
            "SITE": "studio/site-offline-1050", "SETTINGS": "workspace-1280-settings",
        }[page]
    elif group == "ExpertSection":
        yield "android/android-expert-" + {
            "OVERVIEW": "v2-pult", "SCHEMA": "v2-schema", "SIMULATION": "v2-rules",
            "EXITS": "v2-configs", "JOURNAL": "v2-events", "SAFETY": "safety",
        }[page]
    elif group == "ExpertPage":
        if page == "APP_SETTINGS":
            yield "windows/expert-ui-review/workspace-settings"
        else:
            for width in (1040, 1440):
                yield f"windows/expert-ui-review/workspace-{width}-{java_hash(value)}"
    elif group == "ObservationPage":
        if page == "ALL":
            yield "windows/observation-previews/network-all"
        else:
            for width in ((560, 1240) if page == "CHANGES" else (560, 780, 1240)):
                suffix = {"OVERVIEW": "", "CHANGES": "-comparison"}.get(page, "-section-" + page)
                yield f"windows/observation-previews/network-{width}{suffix}"
    else:
        raise ValueError(group)


def page_titles():
    controls = ROOT / "core-ui/src/main/java/app/lernet/ui/controls"
    titles = {}
    for group, basename in (("SettingPanel", "SettingsDirectory"), ("ProfileProperty", "ProfileProperties")):
        content = (controls / f"{basename}.kt").read_text(encoding="utf-8-sig")
        for page, title in re.findall(r'^\s*([A-Z_]+)\("[^"]+", "([^"]+)"', content, re.M):
            titles[(group, page)] = title
    labels = ET.parse(ROOT / "app/src/main/res/values/expert_mode.xml").getroot()
    for node in labels.findall("string"):
        key = node.get("name", "")
        if key.startswith("expert_section_"):
            titles[("ExpertSection", key.removeprefix("expert_section_").upper())] = node.text
    words = ROOT / "core-engine-shared/src/main/kotlin/app/lernet/engine/text/NetworkWords.kt"
    for name, title in re.findall(r'const val ([A-Z_]+) = "([^"]+)"', words.read_text(encoding="utf-8-sig")):
        titles[("ObservationPage", name)] = title
    for page, title in dict(Home="Пульт", Expert="Эксперт", Import="Импорт", Settings="Настройки",
                            Diag="Журнал соединений", Network="Сеть", Trace="Трасса", SiteCheck="Проверка сайта",
                            Apps="Программы через VPN", Routes="Схема", Config="Свойства профиля").items():
        titles[("Dest", page)] = title
    return titles


def panels(images):
    titles = page_titles()
    category = {"SettingPanel": "Настройки", "ProfileProperty": "Кассеты", "ExpertPage": "Эксперт",
                "ExpertSection": "Эксперт", "ObservationPage": "Сеть"}
    lookup = {item["key"]: item for item in images}
    rows = []
    with (OUT / "audit/navigation.csv").open("r", encoding="utf-8-sig") as file:
        routes = list(csv.DictReader(file, delimiter=";"))
    for route in routes:
        group, page = route["group"], route["page"]
        title = titles.get((group, page), route["value"])
        keys = list(illustrations(group, page, route["value"]))
        for key in keys:
            shot = lookup.get(key)
            if not shot:
                raise SystemExit(f"Render required for {group}.{page}: {key}")
            if not shot["tip"]:
                shot["title"] = title + " · " + str(shot["width"]) + " × " + str(shot["height"])
                shot["area"] = category.get(group, shot["area"])
            rows.append([group, page, title, route["path"], route["line"], shot["platform"], shot["width"], shot["height"],
                         shot["image"], shot["old"]])
    write_csv("panels.csv", "group page title path line platform width height after before", rows)
    print("screens by entry point", len(routes), "references", len(rows))


def file_hash(file):
    with file.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def build_inputs():
    """Fingerprint project inputs independently of the Gradle cache and checked-out branch name."""
    files = [ROOT / name for name in (
        "settings.gradle.kts", "build.gradle.kts", "gradle/libs.versions.toml",
        "gradle/wrapper/gradle-wrapper.properties", "gradle.properties",
        "scripts/package-studio.py", "scripts/verify-studio-windows.py", "scripts/verify-studio-android.py",
        "scripts/StudioTransfer.java", "scripts/StudioLinkCases.java", "scripts/StudioWindowsTests.java",
        "tools/build-hop-asn.py",
        "scripts/ui-inventory.py", "scripts/ui-trace.py",
        "scripts/ui-trace/UiMarks.java", "scripts/ui-trace/UiCalls.java",
    )]
    files.extend((ROOT / "tools/native").glob("*.py"))
    files.extend(p for p in (ROOT / "native/windows-protection").rglob("*")
                 if p.is_file() and p.suffix in (".go", ".mod", ".sum"))
    for name in TESTS:
        files.append(ROOT / name / "build.gradle.kts")
        files.extend(p for p in (ROOT / name / "src").rglob("*") if p.is_file())
    for name in ("test-support/src", "native/overlay", "core-engine/libs", "packaging/windows"):
        files.extend(p for p in (ROOT / name).rglob("*") if p.is_file() and "__pycache__" not in p.parts)
    code = hashlib.sha256()
    for path in sorted(files):
        if not path.resolve().is_relative_to(ROOT):
            raise SystemExit(f"Unexpected build input: {path.name}")
        code.update(path.relative_to(ROOT).as_posix().encode("utf-8"))
        code.update(bytes.fromhex(file_hash(path)))
    return code.hexdigest()


def result_files(root):
    for module, task in TESTS.items():
        yield from sorted((root / module / "build/test-results" / task).glob("TEST-*.xml"))


def evidence_index(root):
    results = {}
    for path in [root / "frames.csv", *result_files(root)]:
        if path.is_symlink() or not path.resolve().is_relative_to(root.resolve()):
            raise SystemExit("Unexpected result path")
        results[path.relative_to(root).as_posix()] = file_hash(path)
    return {"build_inputs": build_inputs(), "results": results}


def snapshot(out, since):
    """Save only PNGs and test results generated after the specified run began."""
    if not since or not 0 < since < float("inf"):
        raise SystemExit("Pass --since with the start of the test run in Unix seconds")
    files = [p for p in result_files(ROOT) if p.stat().st_mtime >= since]
    frames = sorted(p for prefix in SOURCES if prefix.startswith(("app/", "desktop-app/"))
                    for p in (ROOT / prefix).rglob("*.png") if p.stat().st_mtime >= since)
    if not files or not frames:
        raise SystemExit("No fresh XML/PNG evidence for that time")
    dest = out.resolve()
    if any(dest.is_relative_to(ROOT / module / "build") for module in TESTS):
        raise SystemExit("Use a new folder outside Gradle build directories")
    dest.mkdir(parents=True, exist_ok=False)
    rows = []
    for path in files + frames:
        if path.is_symlink() or not path.resolve().is_relative_to(ROOT):
            raise SystemExit("Unexpected test output path")
        relative = path.relative_to(ROOT)
        copy = dest / relative
        copy.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, copy)
        digest = file_hash(copy)
        if file_hash(path) != digest:
            raise SystemExit(f"Test output changed while copying {relative}")
        if path.suffix == ".png":
            rows.append((relative.as_posix(), digest))
    with (dest / "frames.csv").open("w", newline="", encoding="utf-8-sig") as file:
        writer = csv.writer(file)
        writer.writerow(["path", "sha256"])
        writer.writerows(rows)
    index = evidence_index(dest)
    (dest / "evidence.json").write_text(json.dumps(index, indent=2), encoding="utf-8")
    print("XML", len(files), "frames", len(rows), "build inputs", index["build_inputs"])


def check_run(folder, trace):
    saved = json.loads((folder / "evidence.json").read_text(encoding="utf-8"))
    if saved != evidence_index(folder):
        raise SystemExit("The test results or project inputs changed after the snapshot")
    return runpy.run_path(str(SCRIPT / "ui-trace.py"))["verify"](trace)


def receipt(folder):
    """Use sealed frame indexes instead of timestamps when the source is a saved test run."""
    with (folder / "frames.csv").open("r", encoding="utf-8-sig") as file:
        result = {}
        for row in csv.DictReader(file):
            name = row["path"]
            candidate = checked_file(folder / name, folder).resolve()
            if (not candidate.is_relative_to(folder.resolve()) or name in result or
                    not any(name.startswith(prefix + "/") for prefix in SOURCES)):
                raise SystemExit(f"Unexpected frame in {folder}: {name}")
            if info(candidate)[2] != row["sha256"]:
                raise SystemExit(f"Frame no longer matches its receipt: {name}")
            result[name] = candidate
    return result


def comparison_frames(frames):
    """Old Windows settings images enumerated processes on the host. Include only synthetic scenes."""
    return {name: path for name, path in frames.items()
            if not re.fullmatch(r"workspace-\d+-settings-vpn-apps\.png", path.name)}


def gather(since, target, draft, packaged=None, device=False, evidence=None, baseline=None):
    root = evidence or ROOT
    accepted = receipt(root) if evidence else None
    prior = comparison_frames(receipt(baseline)) if baseline else {}
    highlights = CATALOG["highlights"] + FEATURES if evidence else FEATURES
    selected = {k: (i, title, group, desc) for i, (k, title, group, desc) in enumerate(highlights)}
    if not device:
        selected = {k: v for k, v in selected.items() if not k.startswith("android/device/")}
    records, images, seen = [], [], set()
    for folder, dest in SOURCES.items():
        if dest == "android/device" and not device:
            continue
        for path in sorted((root / folder).rglob("*.png")):
            relative = path.relative_to(root).as_posix()
            if accepted is not None and relative not in accepted:
                continue
            key = dest + "/" + path.relative_to(root / folder).with_suffix("").as_posix()
            if key in seen:
                raise ValueError(key)
            seen.add(key)
            android = key.startswith("android/")
            if not evidence and not draft and path.stat().st_mtime < since[android]:
                continue
            from_package = False
            if packaged and not android:
                delivered = packaged / path.relative_to(root / "desktop-app/build")
                if delivered.is_file() and (evidence or delivered.stat().st_mtime >= (since[False] or 0)):
                    checked_file(delivered, packaged)
                    if info(path)[:2] != info(delivered)[:2]:
                        raise SystemExit(f"Unexpected size in the Windows package: {key}")
                    path, from_package = delivered, True
            w, h, digest = info(path)
            before = OUT / "before" / (key + ".png")
            if relative in prior:
                before.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(prior[relative], before)
            old = info(before) if before.exists() else None
            filename = target / "after" / (key + ".png")
            filename.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, filename)
            area = next((name for name, pattern in AREAS if re.search(pattern, key.lower())), "Оформление")
            name = scene_title(key, w, h)
            if "/device/" in key:
                name = DEVICE_NAMES.get(path.stem, name)
            index, title, area, description = selected.get(key, (1000, name, area, ""))
            stamp = datetime.fromtimestamp(path.stat().st_mtime).isoformat(timespec="seconds")
            platform = "Android" if android else "Windows"
            item = dict(key=key, title=title, area=area, platform=platform, tip=description, width=w, height=h, rank=index,
                        image="after/" + key + ".png", old="", device="/device/" in key, packaged=from_package)
            if old:
                item["old"] = os.path.relpath(before, target).replace("\\", "/")
                item["oldsize"] = f"{old[0]} × {old[1]}"
            images.append(item)
            records.append([platform, area, key, w, h, stamp, digest, old[2] if old else "",
                            "same" if old and old[2] == digest else "changed" if old else "new",
                            "packaged-windows/" + path.relative_to(packaged).as_posix() if from_package else relative])
    if accepted is not None and len(accepted) != len(records):
        raise SystemExit("Some accepted frames were not matched to an application")
    print("screens",len(records),"paired",sum(bool(i["old"]) for i in images))
    missing = sorted(selected.keys() - {i["key"] for i in images})
    print("unavailable highlights", missing)
    if not draft and missing:
        raise SystemExit("Missing a selected screen from the accepted run")
    if not draft:
        panels(images)
        for item, row in zip(images, records, strict=True):
            row[1] = item["area"]
            row.append(item["title"])
        write_csv("screens.csv", "platform area key width height file_time_local sha256 before_sha256 comparison source title", records)
    return sorted(images, key=lambda x: (x["rank"], x["area"], x["key"]))


def render_lab(target, template, cases, version, session=None):
    """The same controls without images, a video, a web server or a second set of decisions."""
    def part(begin, end):
        if template.count(begin) != 1 or template.count(end) != 1:
            raise ValueError(f"Missing unique offline lab marker {begin}")
        return template.split(begin, 1)[1].split(end, 1)[0].strip()

    head, _ = template.split("</head>", 1)
    head = head.replace("<title>LerNET · Студия</title>", "<title>LerNET · Опыты</title>")
    body = part("<!--lab-panel-->", "<!--/lab-panel-->")
    script = part("/*lab-logic*/", "/*/lab-logic*/")
    data = {"cases": cases}
    if session:
        data["session"] = session
    payload = json.dumps(data, ensure_ascii=False).replace("</", "<\\/")
    page = f"""{head}
<style>
#lab{{max-height:none;overflow:visible;margin:clamp(8px,3vw,32px) auto}}
#lab .top{{position:static;flex-wrap:wrap;border-radius:14px 14px 0 0}}
#lab h1{{font-size:20px;margin:0}}
#lab .build{{display:block;border:0;padding:0;white-space:normal}}
</style></head>
<body>
<main id="lab" aria-labelledby="labTitle">
<header class="top"><h1 id="labTitle">Что сделает LerNET?</h1><span class="build">{version}</span></header>
{body}
</main>
<script>
const data={payload};
const el=id=>document.getElementById(id);
{script}
el('lab').addEventListener('input',decide);
decide();
</script>
</body></html>"""
    (target / "LerNET-Lab.html").write_text(page, encoding="utf-8")


def render(target, images, tests, draft, version=LEGACY, clip_description=None, session=None):
    template = (SCRIPT / "studio-review.html").read_text(encoding="utf-8")
    template = template.replace("/*VERSION*/", version.replace("-studio.", " · studio."))
    checked_cases = runpy.run_path(str(SCRIPT / "verify-studio-windows.py"))["checked_cases"]
    try:
        cases = checked_cases(OUT / "audit/link-cases.csv", legacy=version == LEGACY)
    except ValueError as error:
        raise SystemExit(str(error)) from error
    render_lab(target, template, cases, version, session)
    pairs = [
        ("win-connected-1024", "states/phone-connected"), ("win-off-1024", "states/phone-off"),
        ("win-hold-silent-1024", "states/phone-hold-silent-full"), ("win-error-1024", "states/phone-error-timeout"),
        ("win-no-configs", "states/phone-no-configs"), ("workspace-1280-settings", "audit/android-settings-basic"),
        ("studio/trace-inbox", "audit/android-trace-inbox"), ("studio/trace-invalid", "audit/android-trace-invalid"),
        ("studio/trace-open", "audit/android-trace-open"), ("studio/site-offline-1050", "audit/android-site-offline"),
        ("studio/site-invalid-480", "audit/android-site-invalid"), ("studio/compare-fields", "audit/android-compare-profiles"),
        ("studio/history-switch", "audit/android-history-switch"), ("studio/history-wait", "audit/android-history-wait"),
        ("studio/path-now", "android-network-route-lookup"), ("studio/route-delta", "audit/android-series-change"),
        ("studio/summary-drill", "audit/android-summary-drill"), ("win-journal-rows", "audit/android-diag-rows"),
        ("win-import", "audit/android-import"), ("expert-ui-review/overview", "android-expert/01-pult"),
        ("expert-ui-review/health-editor", "android-expert-health-editor"),
        ("expert-ui-review/protection", "android-expert-safety"),
    ]
    pairs += CATALOG["pairs"]
    with (OUT / "audit/navigation.csv").open("r", encoding="utf-8-sig") as file:
        for row in csv.DictReader(file, delimiter=";"):
            if row["group"] in ("SettingPanel", "ProfileProperty"):
                mobile, _, wide = illustrations(row["group"], row["page"], row["value"])
                pairs.append((wide.removeprefix("windows/"), mobile.removeprefix("android/")))
    strips = {
        "windows/tape/radio-5": ("Запись", [f"windows/tape/radio-{j}" for j in range(9)]),
        "windows/light-guide-preview/radio-motion/00": (
            "Кадр", [f"windows/light-guide-preview/radio-motion/{j:02}" for j in range(12)]),
    }
    originals = {i["key"]: i for i in images}
    for compact in (False, True):
        group = [dict(i) for i in images if not compact or i["tip"] or i["device"] and "overview" in i["key"]]
        index = {i["key"]: i for i in group}
        for desktop, phone in pairs:
            left, right = "windows/" + desktop, "android/" + phone
            if left in index and right in index:
                index[left]["peer"], index[right]["peer"] = right, left
        for item in group:
            if item["key"] in strips:
                label, keys = strips[item["key"]]
                item["stripName"] = label
                item["initial"] = keys.index(item["key"])
                item["strip"] = []
                for k in keys:
                    frame = originals[k]
                    src = frame["image"]
                    if compact:
                        src = "data:image/png;base64," + base64.b64encode((target / src).read_bytes()).decode("ascii")
                    item["strip"].append([src, k])
            if item["key"] == "windows/studio/pulse-a" and (target / "after/windows/studio/pulse-b.png").exists():
                item["phase"] = "after/windows/studio/pulse-b.png"
            if compact:
                for key in ("image", "old", "phase"):
                    if item.get(key):
                        raw = (target / item[key]).read_bytes()
                        item[key] = "data:image/png;base64," + base64.b64encode(raw).decode("ascii")
        movie = target / "Android-demo.mp4"
        clip = ""
        if movie.exists() and any(i["device"] for i in group):
            clip = ("data:video/mp4;base64," + base64.b64encode(movie.read_bytes()).decode("ascii")
                    if compact else movie.name)
        data = dict(version=version, items=group, tests=tests, draft=draft, compact=compact,
                    cases=cases, session=session, clip=clip, clipDescription=clip_description)
        html = template.replace("/*DATA*/null", json.dumps(data, ensure_ascii=False).replace("</", "<\\/"))
        (target / ("LerNET-Studio.html" if compact else "index.html")).write_text(html, encoding="utf-8")


def checked_file(path, directory):
    # Verify the path before reading, including aliases through a parent directory.
    if (path.is_symlink() or not path.is_file() or
            path.resolve() != directory.resolve() / path.relative_to(directory)):
        raise SystemExit(f"Unexpected evidence path: {path.name}")
    return path


def checked_frames(directory):
    frames = {}
    for folder, dirs, names in os.walk(directory, followlinks=False):
        for name in dirs:
            child = Path(folder) / name
            if child.is_symlink() or getattr(child, "is_junction", lambda: False)():
                raise SystemExit(f"Unexpected directory in Windows evidence: {name}")
        for name in names:
            if name.lower().endswith(".png"):
                path = checked_file(Path(folder) / name, directory)
                frames[path.relative_to(directory).as_posix()] = file_hash(path)
    return frames


def verified_packages(directory, version):
    wanted = {f"LerNET-Android-{version}.apk", f"LerNET-Windows-{version}.zip"}
    files = {}
    for line in checked_file(directory / "SHA256SUMS.txt", directory).read_text(encoding="utf-8-sig").splitlines():
        digest, name = line.split("  ", 1)
        if name not in wanted or name in files:
            raise SystemExit("Unexpected candidate file")
        with checked_file(directory / name, directory).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
                raise SystemExit(f"Package no longer matches the manifest: {name}")
        files[name] = digest
    if files.keys() != wanted:
        raise SystemExit("Both packages are required")
    return files


def windows_methods(record, results=None):
    """Match the exact set of desktop tests with the independent Gradle run."""
    verifier = runpy.run_path(str(SCRIPT / "verify-studio-windows.py"))
    expected = [verifier["suite_names"](group) for group in verifier["SUITES"]]
    groups = record["groups"]
    guest = verifier["GUEST_ONLY"]
    if [g["classes"] for g in groups] != expected or record.get("guest_only") != guest:
        raise SystemExit("Packaged Windows suite or guest list changed")
    methods = set()
    for group in groups:
        try:
            names = verifier["checked_methods"](group["classes"], group.get("methods"))
        except ValueError as exc:
            raise SystemExit(str(exc)) from exc
        count = group["tests"]
        if type(count) is not int or count != len(names) or methods.intersection(names):
            raise SystemExit("Invalid packaged Windows test count")
        methods.update(names)
    if results is not None:
        with results.open(encoding="utf-8-sig", newline="") as file:
            rows = [(r["suite"] + "#" + r["test"], r["status"])
                    for r in csv.DictReader(file, delimiter=";") if r["module"] == "desktop-app"]
        expected_states = {name: "passed" for name in methods} | {name: "skipped" for name in guest}
        if len(rows) != len(expected_states) or dict(rows) != expected_states:
            raise SystemExit("Windows package test methods and Gradle results differ")
    return len(methods)


def windows_evidence(folder, zip_hash, cases, version, results=None):
    """Only credit delivered-library frames reproduced from the exact published ZIP."""
    record = json.loads(checked_file(folder / "packaged.json", folder).read_text(encoding="utf-8"))
    if (not zip_hash or record["zip_sha256"] != zip_hash or record["version"] != version or
            record["startup"] != "ready" or record["loopback"] is not True or
            record["cases_sha256"] != file_hash(cases)):
        raise SystemExit("Packaged Windows run, health scenarios or ZIP differ")
    frames = checked_frames(folder)
    if not frames or record["frames"] != frames:
        raise SystemExit("Packaged Windows test output changed or incomplete")
    return windows_methods(record, results)


def installed_tests(log, stamp):
    """Publish only method names and outcomes. Keep raw emulator output private."""
    if file_hash(checked_file(log, log.parent)) != stamp:
        raise SystemExit("Changed Android test output")
    return android_results(log.read_text(encoding="utf-8-sig"))


def android_results(text):
    completed = []
    pending = total = None
    attrs = {}
    for line in text.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            name, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            attrs[name] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = line.split()[-1]
            name = attrs.get("class", ""), attrs.get("test", "")
            if (not re.fullmatch(r"app\.lernet\.[\w.]+", name[0]) or not re.fullmatch(r"[\w ]+", name[1]) or
                    attrs.get("id") != "AndroidJUnitRunner" or attrs.get("current") != str(len(completed) + 1) or
                    not attrs.get("numtests", "").isdecimal() or total not in (None, attrs["numtests"])):
                raise SystemExit("Unexpected Android result or incomplete sequence")
            total = attrs["numtests"]
            if status == "1" and pending is None:
                pending = name
            elif status == "0" and pending == name:
                completed.append((*name, "passed"))
                pending = None
            else:
                raise SystemExit("Android instrumentation reported a failure, skip or unmatched result")
            attrs = {}
    if (pending or attrs or not completed or total != str(len(completed)) or len(completed) != len(set(completed)) or
            not re.search(rf"^OK \({len(completed)} tests?\)$", text, re.MULTILINE) or
            not text.rstrip().endswith("INSTRUMENTATION_CODE: -1")):
        raise SystemExit("Incomplete Android test run")
    return completed


def android_evidence(index, directory, apk_hash, version):
    """Match the recorded guest, all methods and the exact gallery for this run before crediting any of them."""
    stamp = index.get("instrumentation_sha256")
    if not stamp or not apk_hash or index.get("installed_sha256") != apk_hash:
        raise SystemExit("Device captures require the installation and instrumentation hashes")
    receipt_path = checked_file(directory / "android-run.json", directory)
    run = json.loads(receipt_path.read_text(encoding="utf-8"))
    rows = installed_tests(directory / "instrumentation.log", stamp)
    suite = runpy.run_path(str(SCRIPT / "verify-studio-android.py"))
    if (run.get("installed_sha256") != apk_hash or run.get("version") != version or
            run.get("instrumentation_sha256") != stamp or run.get("tests") != len(rows) or
            run.get("abi") != "x86_64" or run.get("api") != 33 or
            not re.fullmatch(r"[a-f0-9]{64}", run.get("runner_sha256", "")) or
            not suite["verified_captures"](index, run) or
            {(name, method) for name, method, _ in rows} != suite["expected_tests"]()):
        raise SystemExit("Device test run does not match the candidate")
    ticks = None
    if event := run.get("boost_session"):
        ticks = suite["session_ticks"](directory / "boost-session.log", event["log_sha256"], event["pace"])
    return run, rows, ticks


def device_frames(source, target, apk_hash, index=None):
    if index is None:
        index = json.loads(checked_file(source, source.parent).read_text(encoding="utf-8-sig"))
    if not apk_hash or index["installed_sha256"] != apk_hash:
        raise SystemExit("The Android installation and the package differ")
    frames = []
    audit_rows = []
    if not index["frames"]:
        raise SystemExit("Missing device captures")
    for row in index["frames"]:
        name = row["file"]
        if not re.fullmatch(r"[a-z0-9_-]+\.png", name):
            raise SystemExit("Unexpected device filename")
        src = checked_file(source.parent / name, source.parent)
        width, height, digest = info(src)
        if width < 1 or height < 1 or digest != row["sha256"] or not row.get("title", "").strip():
            raise SystemExit(f"Changed device capture: {name}")
        key = "android/device/" + src.stem
        dest = target / ("after/" + key + ".png")
        dest.parent.mkdir(parents=True, exist_ok=True)
        if dest.exists():
            raise SystemExit(f"Duplicate device capture: {key}")
        shutil.copyfile(src, dest)
        frames.append(dict(key=key, width=width, height=height, title=row["title"], area="Эмулятор",
                           tip=row.get("tip", ""), platform="Android", image="after/" + key + ".png",
                           rank=1000, old="", device=True, packaged=False))
        audit_rows.append(["Android", "Эмулятор", key, width, height,
                           datetime.fromtimestamp(src.stat().st_mtime).isoformat(timespec="seconds"),
                           digest, "", "new", "android/device/" + name, row["title"]])
    listing = target / "audit/screens.csv"
    if listing.exists():
        with listing.open("a", encoding="utf-8", newline="") as stream:
            csv.writer(stream, delimiter=";").writerows(audit_rows)
    if clip := index.get("clip_sha256"):
        if not index.get("clip_description") or (source.parent / "Android-demo.mp4").is_symlink():
            raise SystemExit("A device recording needs its actual description and a local MP4")
        with (source.parent / "Android-demo.mp4").open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != clip:
                raise SystemExit("Changed Android demo recording")
        shutil.copyfile(source.parent / "Android-demo.mp4", target / "Android-demo.mp4")
    shutil.copyfile(source, target / "audit/device.json")
    return frames


def verified_review(args):
    global OUT
    if not args.out or not args.trace or not args.cases or not args.version:
        raise SystemExit("Use --evidence with --out, --trace, --cases and --version.")
    if not re.fullmatch(r"\d+\.\d+\.\d+-studio\.\d+", args.version):
        raise SystemExit("Expected N.N.N-studio.N")
    if not args.draft and not args.packages:
        raise SystemExit("Pass --packages to verify both candidate files.")
    if args.device:
        raise SystemExit("Use --device-index to identify the installed candidate.")
    coverage = None if args.draft else check_run(args.evidence, args.trace)
    packages = verified_packages(args.packages, args.version) if args.packages else {}
    OUT = args.out.resolve()
    OUT.mkdir(parents=True, exist_ok=False)
    audit = OUT / "audit"
    audit.mkdir()
    for name in ("fields.csv", "controls.csv", "navigation.csv", "visits.csv", "review.csv", "sources.sha256"):
        shutil.copyfile(checked_file(args.trace / name, args.trace), audit / name)
    shutil.copyfile(args.cases, audit / "link-cases.csv")
    if not args.draft:
        shutil.copyfile(args.evidence / "evidence.json", audit / "evidence.json")
    if packages:
        shutil.copyfile(args.packages / "SHA256SUMS.txt", audit / "SHA256SUMS.txt")
    checks = tests(args.draft, 0, 0, args.evidence)
    if coverage:
        checks["coverage"] = coverage
        (audit / "coverage.json").write_text(json.dumps(coverage, indent=2), encoding="utf-8")
        shutil.copyfile(checked_file(args.trace / "candidates.csv", args.trace), audit / "candidates.csv")
    if args.packaged_windows and not args.draft:
        checks["packaged"] = windows_evidence(
            args.packaged_windows, packages.get(f"LerNET-Windows-{args.version}.zip"), args.cases, args.version,
            audit / "tests.csv")
        shutil.copyfile(args.packaged_windows / "packaged.json", audit / "packaged.json")
    images = gather({True: 0, False: 0}, OUT, args.draft, args.packaged_windows,
                    evidence=args.evidence, baseline=args.baseline)
    if checks.get("packaged") and not any(i["packaged"] for i in images):
        raise SystemExit("No Windows test frames matched the delivered application")
    clip_description = None
    session = None
    if args.device_index:
        apk_hash = packages.get(f"LerNET-Android-{args.version}.apk")
        index = json.loads(checked_file(args.device_index, args.device_index.parent).read_text(encoding="utf-8-sig"))
        if not args.draft or index.get("instrumentation_sha256"):
            run, rows, session = android_evidence(index, args.device_index.parent, apk_hash, args.version)
            (audit / "android-run.json").write_text(json.dumps(run, indent=2), encoding="utf-8")
            write_csv("device-tests.csv", "suite test status", rows)
            if session:
                write_csv("boost-session.csv", "tick elapsed_ms evaluated replied probes", session)
                checks["boost_session"] = run["boost_session"]["pace"]
            checks["installed"] = len(rows)
        captures = device_frames(args.device_index, OUT, apk_hash, index)
        # Keep the first curated scenario as the landing page on both phone and desktop.
        insert = next((i for i, shot in enumerate(images) if not shot["tip"]), len(images))
        images[insert:insert] = captures
        clip_description = index.get("clip_description")
    render(OUT, images, checks, args.draft, args.version, clip_description, session)
    print("Device captures", sum(item["device"] for item in images),
          "packaged Windows renders", sum(item["packaged"] for item in images))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--draft", action="store_true")
    parser.add_argument("--android", type=float)
    parser.add_argument("--windows", type=float)
    parser.add_argument("--packaged-windows", type=Path, help="Build directory from the isolated packaged-classpath render")
    parser.add_argument("--device", action="store_true", help="Include screenshots from the installed Studio APK")
    parser.add_argument("--snapshot", type=Path, help="Copy only fresh test results to this new directory and exit")
    parser.add_argument("--since", type=float, help="Beginning of the Gradle run in Unix seconds")
    parser.add_argument("--version")
    parser.add_argument("--out", type=Path, help="New offline review directory")
    parser.add_argument("--evidence", type=Path, help="Sealed Gradle test results and frames.csv")
    parser.add_argument("--baseline", type=Path, help="Prior original PNGs with frames.csv")
    parser.add_argument("--trace", type=Path, help="UI inventory and observation reports")
    parser.add_argument("--cases", type=Path, help="Offline CSV from StudioLinkCases.java")
    parser.add_argument("--packages", type=Path, help="Studio APK, Windows ZIP and SHA256SUMS.txt")
    parser.add_argument("--device-index", type=Path, help="Curated PNGs from the verified installed APK")
    args = parser.parse_args()
    if args.snapshot:
        if any(value for name, value in vars(args).items() if name not in ("snapshot", "since")):
            parser.error("Use --snapshot and --since separately from review options")
        snapshot(args.snapshot, args.since)
        return
    if args.since is not None:
        parser.error("--since requires --snapshot")
    if args.evidence:
        verified_review(args)
        return
    if any((args.out, args.version, args.trace, args.cases, args.packages, args.device_index, args.baseline)):
        parser.error("--evidence is required for a versioned review")
    if not args.draft and not (args.android and args.windows):
        raise SystemExit("Pass each platform's earliest accepted render time in Unix seconds.")
    target = ROOT / ".tmp/studio/gallery" if args.draft else OUT
    target.mkdir(parents=True, exist_ok=True)
    (OUT / "audit").mkdir(parents=True, exist_ok=True)
    result = tests(args.draft, args.windows, args.android)
    packaged = args.packaged_windows.resolve() if args.packaged_windows else None
    if args.device and not args.draft:
        with (OUT / "LerNET-Android-1.5.1-studio.1.apk").open("rb") as apk:
            installed = "Installed SHA-256 " + hashlib.file_digest(apk, "sha256").hexdigest()
        if installed not in (OUT / "audit/guest.txt").read_text(encoding="utf-8-sig").splitlines():
            raise SystemExit("Check the installed APK digest first")
    images = gather({True: args.android, False: args.windows}, target, args.draft, packaged, args.device)
    if packaged:
        print("packaged frames", sum(i["packaged"] for i in images))
    render(target, images, result, args.draft)


if __name__ == "__main__":
    main()
