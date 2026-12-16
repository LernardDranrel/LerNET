package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostInstallation
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostServiceStatus
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.BoostInventoryReplay
import app.lernet.review.BoostVersionReplay
import app.lernet.review.BoostWatchReplay
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.boostSignal
import com.google.common.truth.Truth.assertThat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBoostGraphTest : HomeRenderFixture() {
    @Test fun graphOpensOnTheLastDayAfterTwoHoursOfQuiet() {
        val replay = BoostWatchReplay()
        replay.runQuarterHour()
        replay.waitTwoHours()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            assertThat(texts(scene)).contains("24 ч · 6 из 6 с ответом")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
            shot(scene, "windows-boost-extended")
            clickTag(scene, "boost-traffic")
            assertThat(texts(scene)).containsAtLeast("С ответом · 6", "Минут с данными · 136 из 1440")
            shot(scene, "windows-boost-extended-day")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(21f))
            settle(scene)
            clickTag(scene, "boost_minute_open")
            assertThat(texts(scene)).contains("За интервал с ответом · 6   Без ответа · 0")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).contains("Берлин")
            shot(scene, "windows-boost-minutes-day-125")
            clickTag(scene, "boost_minutes_issues")
            assertThat(texts(scene)).containsAtLeast("Перерыв в наблюдении", "Часть замеров пропущена из-за нагрузки")
            assertThat(texts(scene)).doesNotContain("Берлин")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
            shot(scene, "windows-boost-minutes-gaps-125")
            clickTag(scene, "boost_minutes_back")
            assertThat(texts(scene)).contains("С ответом · 6")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun graphInspectionTellsQuietMinutesFromMissingSamples() {
        val replay = BoostWatchReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "boost-traffic")
            fun select(index: Int, expected: String) {
                check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(index.toFloat()))
                settle(scene)
                assertThat(texts(scene).joinToString()).contains(expected)
            }
            check(!nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(Float.NaN))
            assertThat(texts(scene)).contains("Минут с данными · 1 из 60")
            select(11, "Счётчик работал")
            assertThat(texts(scene)).contains("Минут с данными · 1 из 5")
            shot(scene, "windows-boost-quiet-125")
            replay.runQuarterHour()
            settle(scene)
            assertThat(texts(scene)).contains("С ответом · 0")
            clickTag(scene, "boost_volume_live")
            assertThat(texts(scene)).contains("С ответом · 6")
            assertThat(texts(scene)).contains("Минут с данными · 16 из 60")
            select(3, "наблюдений нет")
            select(8, "Счётчик работал")
            assertThat(texts(scene)).contains("Минут с данными · 1 из 5")
            select(9, "был перерыв")
            shot(scene, "windows-boost-gap-125")
            select(10, "нагрузки")
            shot(scene, "windows-boost-limit-125")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test
    fun aFolderExplainsWhichSavedCassettesCanActuallyEnterBoost() {
        val replay = BoostInventoryReplay()
        val scene = ImageComposeScene(520, 926, Density(1f, 1.15f), content = theme { replay.Dialog() })
        fun awaitText(text: String) {
            val until = System.nanoTime() + 4_000_000_000L
            while (texts(scene).none { it.contains(text) } && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene).joinToString()).contains(text)
        }
        try {
            settle(scene)
            awaitText("Подходят для Boost · 2 из 5")
            clickTag(scene, "boost_inventory")
            assertThat(texts(scene)).containsAtLeast(
                "Лиссабон", "Не выбран выход", "Зависит от другого выхода", "Этот тип выхода не подходит для Boost",
            )
            assertThat(texts(scene).joinToString()).doesNotContain("private")
            assertThat(texts(scene).joinToString()).doesNotContain("secret-other-hop")
            shot(scene, "windows-boost-candidates")
            clickTag(scene, "boost_inventory_back")
            replay.addReserve()
            awaitText("Подходят для Boost · 3 из 5")
            assertThat(texts(scene)).contains("Переподключить папку")
            shot(scene, "windows-boost-added-reserve")
            replay.replacePrimary()
            awaitText("Основной выход изменился")
            assertThat(texts(scene)).doesNotContain("Переподключить папку")
            assertThat(texts(scene).joinToString()).doesNotContain("Выход изменён или удалён из папки")
            shot(scene, "windows-boost-different-primary")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun anOpenReportStopsCreditingTheRunningExitImmediatelyAfterStop() {
        val replay = BoostVersionReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.15f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "folder-boost-statistics")
            assertThat(texts(scene)).containsAtLeast("Берлин", "93 мс")
            val previous = "Берлин · прежняя версия 1"
            assertThat(texts(scene)).doesNotContain(previous)
            replay.stopBeforeFinalEvent()
            val until = System.nanoTime() + 4_000_000_000L
            while (previous !in texts(scene) && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene)).containsAtLeast("Нет подключения", previous, "93 мс")
            clickTag(scene, "boost-traffic")
            assertThat(texts(scene)).containsAtLeast(previous, "С ответом · 3")
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun aSelectedGraphColumnRetainsItsExitNameWhenTheSubscriptionReplacesIt() {
        val replay = BoostVersionReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.15f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "folder-boost-statistics")
            clickTag(scene, "boost-traffic")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(11f))
            settle(scene)
            replay.replace()
            settle(scene)
            shot(scene, "windows-boost-revision-held")
            assertThat(texts(scene)).containsAtLeast("С ответом · 3", "Берлин", "С ответом · 3   Без ответа · 0")
            assertThat(texts(scene)).doesNotContain("Берлин · прежняя версия 1")
            clickTag(scene, "boost_minute_open")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).containsAtLeast("Берлин", "За интервал с ответом · 3   Без ответа · 0")
            assertThat(texts(scene)).doesNotContain("Берлин · прежняя версия 1")
            clickTag(scene, "boost_minutes_back")
            clickTag(scene, "boost_volume_live")
            shot(scene, "windows-boost-revisions")
            assertThat(texts(scene)).containsAtLeast(
                "С ответом · 9", "Берлин", "Берлин · прежняя версия 1",
                "С ответом · 6   Без ответа · 0", "С ответом · 3   Без ответа · 0"
            )
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(11f))
            settle(scene)
            assertThat(texts(scene)).containsAtLeast("С ответом · 9", "Берлин", "Берлин · прежняя версия 1")
            clickTag(scene, "boost_minute_open")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).containsAtLeast("Берлин", "Берлин · прежняя версия 1", "За интервал с ответом · 9   Без ответа · 0")
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
            shot(scene, "windows-boost-minutes-revisions")
            clickTag(scene, "boost_minutes_back")
            clickTag(scene, "boost_volume_back")
            shot(scene, "windows-boost-table-revisions")
            assertThat(texts(scene)).containsAtLeast("Берлин", "Берлин · прежняя версия 1", "93 мс", "26 мс")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun notificationAndDashboardUseTheSameServicePriorityEvenWithHealthyTraffic() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val ids = setOf("nl", "de")
        val activity = BoostActivity(
            "work", BoostNetwork.identify("wire", "PRIVATE"), traffic = BoostTrafficCounts(120, 120),
            installed = BoostInstallation(emptyList(), true, policy.boost.preferSameCountry, emptyMap(), ids),
        )
        val session = BoostSession("work", VpnStatus.ONLINE)
        val states = linkedMapOf<String, BoostServiceStatus>()
        fun add(phase: BoostPhase, label: String, notification: String) {
            states["PRIVATE-$phase"] = BoostServiceStatus("PRIVATE", phase)
            for (ordered in listOf(states.toMap(), states.entries.reversed().associate { it.toPair() })) {
                val current = activity.copy(services = ordered)
                val display = boostSignal("work", ids, policy, session, current)
                assertThat(display.label).isEqualTo(label)
                assertThat(display.opensReport).isTrue()
                assertThat(current.summary()).isEqualTo("Boost · $notification")
                assertThat(current.serviceSummary.description).isEqualTo(notification)
                assertThat(display.spoken).doesNotContain("PRIVATE")
            }
        }
        add(BoostPhase.RESERVE, "на резерве · 1", "на резерве 1")
        add(BoostPhase.DEGRADED, "проверка", "проверяем выходы")
        add(BoostPhase.NO_RESERVE, "нет резерва", "нет рабочего резерва")
        add(BoostPhase.BLOCKED, "нет выхода", "часть сервисов заблокирована")
        add(BoostPhase.SWITCH_ERROR, "сбой смены", "не удалось сменить выход")
    }

    @Test fun boostNeverUsesAnOldCounterAsProofOfAnotherSession() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val ids = setOf("nl", "de")
        val activity = BoostActivity(
            "work", BoostNetwork.identify("wire", "Линия"), traffic = BoostTrafficCounts(120, 118),
            installed = BoostInstallation(emptyList(), true, policy.boost.preferSameCountry, emptyMap(), ids)
        )
        fun reading(
            status: VpnStatus = VpnStatus.ONLINE,
            value: BoostActivity = activity
        ) = boostSignal(
            "work", ids, policy,
            BoostSession("work", status), value
        )
        assertThat(reading().spoken).isEqualTo("С ответом 118 из 120")
        assertThat(reading(value = activity.copy(folderId = "other")).label).isEqualTo("не запущен")
        assertThat(reading(VpnStatus.WAITING_NETWORK).label).isEqualTo("ждём сеть")
        for (status in listOf(VpnStatus.OFF, VpnStatus.FAILED, VpnStatus.WAITING_NETWORK)) {
            val disconnected = reading(status)
            assertThat(disconnected.opensReport).isTrue()
            assertThat(disconnected.label).isEqualTo(if (status == VpnStatus.WAITING_NETWORK) "ждём сеть" else "при старте")
            assertThat(disconnected.spoken).doesNotContain("118")
        }
        assertThat(reading(VpnStatus.STARTING).opensReport).isFalse()
        assertThat(reading(value = activity.copy(pauseReason = "пауза")).label).isEqualTo("пауза")
        assertThat(reading(value = activity.copy(services = mapOf("a" to BoostServiceStatus("de", BoostPhase.RESERVE)))).label)
            .isEqualTo("на резерве · 1")
        assertThat(reading(value = activity.copy(installed = activity.installed!!.copy(memberIds = setOf("nl")))).label)
            .isEqualTo("есть правки")
    }
}
