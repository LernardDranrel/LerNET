package app.lernet.desktop

import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.engine.RunMode
import app.lernet.engine.policy.TrafficBoundary
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

class SimpleRecoveryTest {
    @Test
    fun onlyTunPermissionGivesTheNetworkBack() {
        assertThat(SimpleRecovery.releasesGuard(TunnelFailure.TUN_PERMISSION)).isTrue()
        // Preflight error, core check failure, failed failover start: network stays closed.
        assertThat(SimpleRecovery.releasesGuard(null)).isFalse()
        assertThat(SimpleRecovery.releasesGuard(TunnelFailure.STOP_UNCONFIRMED)).isFalse()
        assertThat(SimpleRecovery.retries(true, TunnelFailure.STOP_UNCONFIRMED, false)).isFalse()
    }

    @Test fun requestedAttemptsIncludeTheInitialStartAndTheLimitNeverOverridesServerBudgetOrSilence() {
        assertThat(SimpleRecovery.exhausted(1, 1)).isTrue()
        assertThat(SimpleRecovery.exhausted(19, 20)).isFalse()
        assertThat(SimpleRecovery.exhausted(20, 20)).isTrue()
        assertThat(SimpleRecovery.pauseMs(1, attempts = 1, capSeconds = 5)).isAtLeast(45_000L)
        assertThat(SimpleRecovery.pauseMs(7, attempts = 9, capSeconds = 12)).isEqualTo(12_000L)
        assertThat(SimpleRecovery.pauseMs(3, attempts = 8, capSeconds = 5, budgetWaitMs = 62_000)).isEqualTo(62_000L)
        assertThat(SimpleRecovery.pauseMs(3, SimpleRecovery.ALL_SILENT_ROUNDS, attempts = 20, capSeconds = 5))
            .isAtLeast(48_000L)
    }

    @Test
    fun failedTunnelIsRetriedWhileWanted() {
        assertThat(SimpleRecovery.retries(desired = true, failure = null, swapped = false)).isTrue()
        assertThat(SimpleRecovery.retries(desired = false, failure = null, swapped = false)).isFalse()
        assertThat(SimpleRecovery.retries(desired = true, failure = null, swapped = true)).isFalse()
        assertThat(SimpleRecovery.retries(desired = true, failure = TunnelFailure.TUN_PERMISSION, swapped = false)).isFalse()
    }

    @Test
    fun quickTriesUseTheSharedBackoffThenRandomRecheckUpTo5Minutes() {
        repeat(300) {
            // Same pauses as Android: 5, 15, 30, 30 s (each up to a quarter longer, capped at 30 s), never 1–2 s.
            val steps = listOf(5_000L..6_250L, 15_000L..18_750L, 30_000L..30_000L, 30_000L..30_000L)
            for (attempt in 1..SimpleRecovery.QUICK_ATTEMPTS) {
                assertThat(SimpleRecovery.pauseMs(attempt)).isIn(
                    Range.closed(
                        steps[attempt - 1].first,
                        steps[
                            attempt -
                                1
                        ].last
                    )
                )
            }
            val recheck = SimpleRecovery.pauseMs(SimpleRecovery.QUICK_ATTEMPTS + 1 + it % 20)
            assertThat(recheck).isAtLeast(45_000L)
            assertThat(recheck).isAtMost(300_000L)
            assertThat(recheck % 1_000).isEqualTo(0L)
        }
    }

    @Test
    fun silentRoundsAndTheHandshakeBudgetStretchThePause() {
        assertThat(SimpleRecovery.pauseMs(1, budgetWaitMs = 52_000L)).isEqualTo(52_000L)
        val rare = SimpleRecovery.pauseMs(1, silentRounds = SimpleRecovery.ALL_SILENT_ROUNDS)
        assertThat(rare).isIn(Range.closed(4 * 60_000L, 6 * 60_000L))
    }

    @Test
    fun pausesAreNotAFixedRhythm() {
        val pauses = List(40) { SimpleRecovery.pauseMs(10) }
        assertThat(pauses.toSet().size).isGreaterThan(20)
        assertThat(List(40) { SimpleRecovery.pauseMs(1) }.toSet().size).isGreaterThan(20)
    }

    @Test
    fun protectionOnlyFollowsTheInstalledGuardForTheRunningMode() {
        val vpn = RunMode.FULL_VPN
        val missing = SimpleGuardStatus.Unavailable("adapter")
        assertThat(trafficBoundary(RunMode.PROXY, SimpleGuardStatus.Active)).isEqualTo(TrafficBoundary.PROXY)
        assertThat(trafficBoundary(vpn, missing)).isEqualTo(TrafficBoundary.WINDOWS_UNCONFIRMED)
        assertThat(trafficBoundary(vpn, missing.copy(networkClosed = true))).isEqualTo(TrafficBoundary.WINDOWS_CLOSED)
        assertThat(trafficBoundary(vpn, SimpleGuardStatus.Off)).isEqualTo(TrafficBoundary.WINDOWS_OFF)
        assertThat(trafficBoundary(vpn, SimpleGuardStatus.Closed)).isEqualTo(TrafficBoundary.WINDOWS_CLOSED)
        val active = trafficBoundary(vpn, SimpleGuardStatus.Active)
        assertThat(active).isEqualTo(TrafficBoundary.WINDOWS_ACTIVE)
        assertThat(SimpleRecovery.message(active, 7_200, "check failed"))
            .isEqualTo("Восстанавливаем VPN · защита Windows действует · повтор через 8 с · check failed")
        assertThat(SimpleRecovery.message(TrafficBoundary.WINDOWS_OFF, 1_000, "")).isEqualTo("VPN не работает · повтор через 1 с")
        assertThat(SimpleRecovery.message(TrafficBoundary.WINDOWS_CLOSED, 292_000, ""))
            .isEqualTo("Восстанавливаем VPN · доступ к сети ограничен · повтор через 4:52")
        assertThat(SimpleRecovery.message(TrafficBoundary.WINDOWS_UNCONFIRMED, 100, "")).contains("не подтверждена")
        assertThat(SimpleRecovery.message(TrafficBoundary.PROXY, 100, "")).startsWith("Прокси не работает")
    }

    @Test
    fun failoverSearchDoesNotBlockTheCallerAndRunsOneAtATime() {
        val gate = CountDownLatch(1)
        val done = CountDownLatch(1)
        val runner = FailoverRunner()
        val started = System.nanoTime()
        assertThat(
            runner.launch {
                gate.await()
                done.countDown()
            }
        ).isTrue()
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(500L)
        assertThat(runner.isRunning).isTrue()
        assertThat(runner.launch { error("must not run") }).isFalse()
        gate.countDown()
        assertThat(done.await(2, TimeUnit.SECONDS)).isTrue()
        repeat(50) { if (runner.isRunning) Thread.sleep(10) }
        assertThat(runner.isRunning).isFalse()
        assertThat(runner.launch { }).isTrue()
    }
}
