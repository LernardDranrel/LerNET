# Как найти нужный код LerNET

Начните с того, что видит человек. По строке в таблице можно дойти от экрана до места, где программа принимает решение. Границы модулей перечислены в [правилах проекта](../.codestyle.md#modules).

## От экрана к решению

| Что проверяем | Android | Windows |
| --- | --- | --- |
| На пульте выбрана одна кассета, а трафик идёт через другую | [`HomeProjection`](../app/src/main/java/app/lernet/ui/home/HomeProjection.kt) собирает показания. [`HomeLaunch`](../app/src/main/java/app/lernet/ui/home/HomeLaunch.kt) сверяет выбор перед запуском. | [`DesktopHome`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopHome.kt) собирает показания. [`DesktopSession`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopSession.kt) хранит данные работающего процесса и сети. |
| Запрос прав пришёл после смены источника | [`HomeLaunch`](../app/src/main/java/app/lernet/ui/home/HomeLaunch.kt) и [`ConnectionController`](../core-engine/src/main/java/app/lernet/engine/ConnectionController.kt). Регрессии в [`HomeConsentTest`](../app/src/test/java/app/lernet/ui/home/HomeConsentTest.kt) и [`QuickPanelActivityTest`](../app/src/test/java/app/lernet/vpn/QuickPanelActivityTest.kt). | [`DesktopController`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopController.kt) и [`DesktopLaunch`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopLaunch.kt) повторно проверяют условия запуска. |
| Папка не перешла на резерв | [`ConnectionPolicyMachine`](../core-engine/src/main/java/app/lernet/engine/policy/ConnectionPolicyMachine.kt), [`GroupFailoverPolicy`](../core-engine/src/main/java/app/lernet/engine/policy/GroupFailoverPolicy.kt) и [`ConnectionBackups`](../core-engine/src/main/java/app/lernet/engine/ConnectionBackups.kt). | [`DesktopRecovery`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopRecovery.kt) и [`DesktopBackups`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopBackups.kt). |
| В статистике Boost нет ответов | [`ConnectionBoostTraffic`](../core-engine/src/main/java/app/lernet/engine/ConnectionBoostTraffic.kt) принимает события подключений. | [`DesktopLiveTraffic`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopLiveTraffic.kt) принимает снимки от ядра. |
| Кассету перенесли в другую папку | [`DrawerDrag`](../app/src/main/java/app/lernet/ui/home/DrawerDrag.kt) определяет цель, [`ConfigRepository`](../core-config/src/main/java/app/lernet/config/repo/ConfigRepository.kt) предоставляет операции с библиотекой. | [`ShelfDrag`](../desktop-app/src/main/kotlin/app/lernet/desktop/ShelfDrag.kt) выбирает цель, [`DesktopShelf`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopShelf.kt) последовательно применяет изменения. |
| Изменили схему во время работы VPN | [`RouteDocuments`](../app/src/main/java/app/lernet/ui/routes/RouteDocuments.kt) сохраняет документ. [`RouteLiveApply`](../app/src/main/java/app/lernet/ui/routes/RouteLiveApply.kt) проверяет, можно ли предложить применение. | [`DesktopRouteDrafts`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopRouteDrafts.kt) подготавливает изменения. [`DesktopRouteWrite`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopRouteWrite.kt) сверяет затронутые части с сохранённой версией. |
| Изменился состав выходов в «Эксперте» | [`ExpertCoordinator`](../app/src/main/java/app/lernet/ui/expert/ExpertCoordinator.kt) | [`DesktopExpertController`](../desktop-app/src/main/kotlin/app/lernet/desktop/DesktopExpertController.kt) |

### Пульт и подключение

Выбор в библиотеке может относиться к следующему запуску. Чтобы показать текущий выход, смотрите на установленный сеанс. На Android [`ConnectionTransition`](../core-engine/src/main/java/app/lernet/engine/ConnectionTransition.kt) объединяет решение автомата со свежими наблюдениями. В Windows код, которому одновременно нужны сеанс и библиотека, сначала берёт блокировку сеанса, затем блокировку библиотеки. Для изменения только библиотеки достаточно второй.

При изменении поведения проверяйте оба порядка событий. Например, пользователь может остановить подключение до прихода ответа от резерва. Запоздалый результат не должен менять новый сеанс. Такой же принцип действует для запроса прав и перетаскивания. Примеры с реальными жестами находятся в [`LibraryDragAndDropTest`](../app/src/test/java/app/lernet/ui/home/LibraryDragAndDropTest.kt) и [`ConfigListDragTest`](../desktop-app/src/test/kotlin/app/lernet/desktop/ConfigListDragTest.kt).

### Boost и три разных источника данных

Если у папки видно «Проверено 2 из 2», это результат проверки кассет. Дальше идите от вопроса пользователя.

1. **Есть ли ответы приложений?** [`BoostTraffic`](../core-engine-shared/src/main/kotlin/app/lernet/engine/boost/BoostTraffic.kt) разбирает наблюдаемые соединения. Сначала проверьте принадлежность сеансу и выходу, известность домена, TCP и порт 443. Пропущенный снимок нельзя считать отказом сервиса.
2. **Почему исчез столбец на графике?** [`BoostTrafficHistory`](../core-engine-shared/src/main/kotlin/app/lernet/engine/boost/BoostTrafficHistory.kt) хранит агрегаты. Проверьте сеть, период и границу очистки истории. Имена посещённых доменов из обычного трафика не входят в эти агрегаты.
3. **Была ли активная проверка?** [`BoostRuntime`](../core-engine-shared/src/main/kotlin/app/lernet/engine/boost/BoostRuntime.kt) управляет проверками сервисов и переключением выхода. Успешная работа приложений может долго не требовать таких проверок. [`BoostFolderDialog`](../core-ui/src/main/java/app/lernet/ui/controls/BoostFolderDialog.kt) и [`BoostReport`](../core-ui/src/main/java/app/lernet/ui/controls/BoostReport.kt) показывают пользователю разные источники данных.

Тесты для разбора ошибки — [`BoostTrafficEvidenceTest`](../core-engine-shared/src/test/kotlin/app/lernet/engine/boost/BoostTrafficEvidenceTest.kt), [`ConnectionBoostTest`](../core-engine/src/test/java/app/lernet/engine/ConnectionBoostTest.kt), [`DesktopBoostPollTest`](../desktop-app/src/test/kotlin/app/lernet/desktop/DesktopBoostPollTest.kt), [`DesktopBoostReportTest`](../desktop-app/src/test/kotlin/app/lernet/desktop/DesktopBoostReportTest.kt). На изолированном Android события реального ядра проверяет [`BoostLoopbackTest`](../app/src/androidTest/java/app/lernet/engine/BoostLoopbackTest.kt).

### Схемы и правила

Общие правила компилирует [`RouteCompiler`](../core-routing/src/main/kotlin/app/lernet/routing/RouteCompiler.kt). [`ConfigAssembler`](../core-engine-shared/src/main/kotlin/app/lernet/engine/compile/ConfigAssembler.kt) готовит конфигурацию обычного подключения. В «Эксперте» состояние работающей схемы ведёт [`ExpertRuntimeController`](../core-engine-shared/src/main/kotlin/app/lernet/engine/policy/ExpertRuntimeController.kt). Оба клиента используют [`ExpertInventorySync`](../core-engine-shared/src/main/kotlin/app/lernet/engine/policy/ExpertInventorySync.kt) при изменении библиотеки. Автоматическое применение добавления требует подтверждённой версии и того же туннеля.

Для правки во время сеанса отдельно проверьте сохранённую схему и состояние, которое подтвердило ядро. Сбой второго шага не отменяет завершённую запись. Примеры — [`RouteLiveApplyTest`](../app/src/test/java/app/lernet/ui/routes/RouteLiveApplyTest.kt), [`DesktopRouteWriteTest`](../desktop-app/src/test/kotlin/app/lernet/desktop/DesktopRouteWriteTest.kt) и [`ExpertInventorySyncTest`](../core-engine-shared/src/test/kotlin/app/lernet/engine/policy/ExpertInventorySyncTest.kt).

## Проверка изменения

Подготовьте [JDK, Android SDK и Git LFS](../README.md#сборка-из-исходников). Для локальной проверки выберите модуль и имя теста. Кавычки сохраняют звёздочку в аргументе Gradle.

```powershell
.\build-local.ps1 ':core-engine-shared:test' '--tests' '*BoostTrafficEvidenceTest'
.\build-local.ps1 ':app:testDebugUnitTest' '--tests' '*RouteLiveApplyTest'
.\build-local.ps1 ':desktop-app:test' '--tests' '*DesktopRouteWriteTest'
```

Перед выпуском из корня проекта выполните команды ниже. Первая проверяет двоичные зависимости, вторая запускает проверки восьми модулей и собирает отладочный APK. Последняя проверяет вызовы JDK в уже собранных общих классах для Android API 26.

```powershell
python tools/native/check-artifacts.py --packaged
.\build-local.ps1 'quality' '--continue' '--no-parallel' '--max-workers=2'
python scripts/check-android-api.py
```

- Результаты тестов находятся в `<модуль>/build/test-results/`, отчёты detekt и Android Lint в `<модуль>/build/reports/`. Компиляция `androidTest` не запускает сценарии на устройстве.
- [Проверка ZIP Студии](../scripts/verify-studio-windows.py) запускает тесты отдельными группами. При переносе класса обновите `SUITES` и сопоставьте список с отчётами Gradle. Для четырёх тестов с ядром нужен отдельный стенд Windows.
- [Сборка релизных пакетов](../.github/workflows/test-packages.yml) проверяет настоящий TUN и переустановку Windows на временной машине. Используйте изолированный стенд для испытаний с изменением маршрутов, WFP и Android VpnService. Различия между каналами поставки описаны в [инструкции для Студии](plans/studio-build.md).
