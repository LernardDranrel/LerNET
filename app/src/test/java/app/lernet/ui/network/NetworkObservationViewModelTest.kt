package app.lernet.ui.network

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportContents
import app.lernet.ui.controls.IpCheckPath
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Fake connection and passive snapshot only; never starts LerNET or reaches a real network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class NetworkObservationViewModelTest {
    @Test fun theExitAddressExpiresWhenTheActivePolicyChanges() {
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.host == "api.ipify.org")
            calls.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("Fixture").body("8.8.8.8".toResponseBody()).build()
        }.build()
        AppTraffic.set(AppTraffic.Route.Direct)
        val handover = AppTraffic.Handover()
        val vm = NetworkObservationViewModel(
            RuntimeEnvironment.getApplication(), { NetworkSnapshot(platform = "Android", startedAt = 1) },
            { error("Unexpected direct connection") }, routedClient = client
        )
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            handover.begin()
            handover.ready()
            vm.checkExternalIp()
            await { !vm.state.value.checkingIp }
            assertThat(vm.state.value.ipSource).isEqualTo(IpCheckPath.POLICY)
            assertThat(vm.state.value.externalIp).isEqualTo("8.8.8.8")
            handover.revised()
            await { vm.state.value.externalIp == null }
            assertThat(vm.state.value.ipError).isEqualTo(AppTraffic.PATH_CHANGED)
            assertThat(vm.state.value.ipSource).isNull()
            assertThat(calls.get()).isEqualTo(1)
        } finally {
            store.clear()
            handover.finish()
        }
    }

    @Test fun rapidRouteChangeDuringConnectionCreationCannotSendOrAdoptAnOldResult() {
        val opening = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val connection = FakeConnection()
        AppTraffic.set(AppTraffic.Route.Direct)
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(platform = "Android", startedAt = 1)
        }, {
            opening.countDown()
            ready.await(3, TimeUnit.SECONDS)
            connection
        })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.checkExternalIp()
            await { opening.count == 0L }
            AppTraffic.set(AppTraffic.Route.Closed)
            AppTraffic.set(AppTraffic.Route.Direct)
            ready.countDown()
            connection.release.countDown()
            await { !vm.state.value.checkingIp && connection.disconnects.get() > 0 }
            assertThat(connection.started.count).isEqualTo(1L)
            assertThat(vm.state.value.externalIp).isNull()
            assertThat(vm.state.value.ipError).contains("Путь изменился")
        } finally {
            ready.countDown()
            store.clear()
            connection.release.countDown()
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun aClosingListenerCannotFallBackToAnExternalRequest() {
        val direct = AtomicInteger()
        AppTraffic.set(AppTraffic.Route.Closed)
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(platform = "Android", startedAt = 1)
        }, {
            direct.incrementAndGet()
            FakeConnection()
        })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.checkExternalIp()
            await { !vm.state.value.checkingIp }
            assertThat(direct.get()).isEqualTo(0)
            assertThat(vm.state.value.externalIp).isNull()
            assertThat(vm.state.value.ipError).isNotNull()
        } finally {
            store.clear()
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun changingPathsAfterTheReplyClearsOnlyTheOldAddress() {
        val connection = FakeConnection("8.8.8.8").apply { release.countDown() }
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(platform = "Android", startedAt = 1)
        }, { connection })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.checkExternalIp()
            await { !vm.state.value.checkingIp }
            assertThat(vm.state.value.externalIp).isEqualTo("8.8.8.8")
            assertThat(vm.state.value.origin?.number).isEqualTo(15169)
            assertThat(vm.state.value.origin?.source).isEqualTo("IPtoASN · 01.11.2026")
            AppTraffic.set(AppTraffic.Route.Closed)
            await { vm.state.value.externalIp == null }
            assertThat(vm.state.value.ipError).contains("Путь изменился")
            assertThat(vm.state.value.origin).isNull()
            assertThat(vm.state.value.snapshot).isNotNull()
        } finally {
            store.clear()
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun pinningTheFirstSnapshotSurvivesRefreshAndCanReturnToTheLastPair() {
        val sequence = AtomicInteger()
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(id = "s${sequence.incrementAndGet()}", platform = "Android", startedAt = 1)
        })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.toggleBaseline()
            repeat(2) {
                vm.refresh()
                await { !vm.state.value.collecting }
            }
            assertThat(vm.state.value.baseline?.id).isEqualTo("s1")
            assertThat(vm.state.value.snapshot?.id).isEqualTo("s3")
            vm.toggleBaseline()
            assertThat(vm.state.value.baseline?.id).isEqualTo("s2")
        } finally {
            store.clear()
        }
    }

    @Test fun refreshingCancelsTheOldIpRequestAndCannotAttachItsResultToTheNewSnapshot() {
        val connection = FakeConnection()
        val sequence = AtomicInteger()
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(id = "fake-${sequence.incrementAndGet()}", platform = "Android", startedAt = 1)
        }, { connection })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.checkExternalIp()
            await { connection.started.count == 0L }
            vm.refresh()
            await { !vm.state.value.collecting && !vm.state.value.checkingIp }
            assertThat(connection.disconnects.get()).isAtLeast(1)
            assertThat(vm.state.value.snapshot?.id).isEqualTo("fake-2")
            assertThat(vm.state.value.externalIp).isNull()
            assertThat(vm.state.value.ipError).isNull()
            assertThat(connection.useCaches).isFalse()
            assertThat(connection.instanceFollowRedirects).isFalse()
        } finally {
            store.clear()
            connection.release.countDown()
        }
    }

    @Test fun clearingWhileTheFactoryIsReturningCannotStartAnOrphanRequest() {
        val opening = CountDownLatch(1)
        val allowReturn = CountDownLatch(1)
        val connection = FakeConnection()
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            NetworkSnapshot(platform = "Android", startedAt = 1)
        }, {
            opening.countDown()
            check(allowReturn.await(3, TimeUnit.SECONDS))
            connection
        })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.checkExternalIp()
            await { opening.count == 0L }
            store.clear()
            allowReturn.countDown()
            await { connection.disconnects.get() > 0 }
            assertThat(connection.started.count).isEqualTo(1L)
            assertThat(vm.state.value.externalIp).isNull()
        } finally {
            allowReturn.countDown()
            store.clear()
            connection.release.countDown()
        }
    }

    @Test fun unexpectedRefreshFailureKeepsTheLastSnapshotAndDoesNotEscapeTheUiCoroutine() {
        val sequence = AtomicInteger()
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            if (sequence.incrementAndGet() > 1) error("private details must not leak into UI")
            NetworkSnapshot(id = "kept", platform = "Android", startedAt = 1)
        }, { error("IP check was not requested") })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.refresh()
            await { !vm.state.value.collecting }
            assertThat(vm.state.value.snapshot?.id).isEqualTo("kept")
            assertThat(vm.state.value.previous).isNull()
            assertThat(vm.state.value.notice).contains("Снимок не обновлён")
            assertThat(vm.state.value.notice).doesNotContain("private details")
        } finally {
            store.clear()
        }
    }

    @Test fun exportIsValidatedBeforePickingTheFileAndFrozenAcrossAReload() {
        val application = RuntimeEnvironment.getApplication()
        val sequence = AtomicInteger()
        val vm = NetworkObservationViewModel(application, {
            val number = sequence.incrementAndGet()
            NetworkSnapshot(
                id = "s$number", platform = "Android", startedAt = number.toLong(),
                sources = listOf(
                    ObservationSource("dns", "DNS $number", ""),
                    ObservationSource("connections", "Закрытые данные", "")
                )
            )
        }, { error("IP should not be requested") })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            val first = vm.state.value
            vm.refresh()
            await { vm.state.value.snapshot?.id == "s2" && !vm.state.value.collecting }
            fun refuseOutdated(review: NetworkObservationUiState) {
                vm.prepareExport(ReportContents(connections = true), review)
                assertThat(vm.state.value.preparingReport).isFalse()
                assertThat(vm.claimReport()).isNull()
                assertThat(vm.state.value.notice).contains("Проверьте состав отчёта")
            }
            refuseOutdated(first)
            val pair = vm.state.value
            vm.toggleBaseline()
            refuseOutdated(pair)
            vm.toggleBaseline()
            vm.prepareExport(ReportContents(connections = false))
            await { vm.state.value.reportReadyAt == 2L }
            assertThat(vm.claimReport()).isEqualTo(2L)
            assertThat(vm.claimReport()).isNull()
            vm.refresh()
            await { vm.state.value.snapshot?.id == "s3" }
            vm.prepareExport(ReportContents(connections = true))
            val uri = Uri.parse("content://fixture/snapshot")
            val bytes = ByteArrayOutputStream()
            Shadows.shadowOf(application.contentResolver).registerOutputStream(uri, bytes)
            vm.export(uri)
            await { !vm.state.value.writingReport }
            assertThat(vm.state.value.notice).contains("сохранён")
            val report = NetworkReportFile.read(bytes.toByteArray().inputStream())
            assertThat(report.id).isEqualTo("s2")
            assertThat(report.baseline?.id).isEqualTo("s1")
            assertThat(report.sources.single().title).isEqualTo("DNS 2")
            assertThat(report.baseline!!.sources.single().title).isEqualTo("DNS 1")
            vm.prepareExport(ReportContents())
            await { vm.state.value.reportReadyAt == 3L }
            vm.cancelExport()
            assertThat(vm.claimReport()).isNull()
            vm.export(uri)
            assertThat(vm.state.value.notice).contains("не записан")
        } finally {
            store.clear()
        }
    }

    @Test fun invalidExportDoesNotLaunchThePickerOrLeakPrivateEvidence() {
        val vm = NetworkObservationViewModel(RuntimeEnvironment.getApplication(), {
            val source = ObservationSource("dns", "private-fixture", "")
            NetworkSnapshot(platform = "Android", startedAt = 1, sources = listOf(source, source))
        })
        val store = ViewModelStore().apply { put("test", vm) }
        try {
            await { !vm.state.value.collecting }
            vm.prepareExport(ReportContents())
            await { !vm.state.value.preparingReport }
            assertThat(vm.claimReport()).isNull()
            assertThat(vm.state.value.notice).contains("Проверьте состав")
            assertThat(vm.state.value.notice).doesNotContain("private-fixture")
        } finally {
            store.clear()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        ShadowLooper.idleMainLooper()
        assertThat(condition()).isTrue()
    }

    private class FakeConnection(private val ip: String = "198.51.100.19") : HttpURLConnection(URL("https://example.invalid")) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val disconnects = AtomicInteger()
        override fun getResponseCode(): Int {
            started.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            return 200
        }
        override fun getInputStream() = ByteArrayInputStream(ip.toByteArray())
        override fun disconnect() {
            disconnects.incrementAndGet()
            release.countDown()
        }
        override fun usingProxy() = false
        override fun connect() = Unit
    }
}
