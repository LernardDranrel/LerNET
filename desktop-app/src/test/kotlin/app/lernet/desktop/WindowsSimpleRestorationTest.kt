package app.lernet.desktop

import app.lernet.engine.RunMode
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Process doubles never execute the bundled core or touch the host network. */
class WindowsSimpleRestorationTest {
    @get:Rule val temporary = TemporaryFolder()

    private val saved = StoredState(
        profiles = listOf(StoredProfile("original", "Original", "test", emptyList(), "out")),
        selectedProfileId = "original",
        mode = RunMode.FULL_VPN.name,
    )
    private val launch = WindowsLaunchSnapshot(Path.of("exact-old-core.exe"), "exact old private configuration")
    private val connection = WindowsSimpleConnection(launch, "original", RunMode.FULL_VPN, saved, 12, 1)

    @Test
    fun failedExpertStartCanRestoreOnlyTheExactRunningSimpleLaunch() {
        val lease = requireNotNull(WindowsSimpleRestoreLease.capture(connection, launch, true, 12, 13, saved))
        assertThat(lease.connection.launch).isSameInstanceAs(launch)
        assertThat(lease.connection.mode).isEqualTo(RunMode.FULL_VPN)
        assertThat(lease.permitsRestore(13, saved, false)).isTrue()
        assertThat(launch.toString()).doesNotContain(launch.config)
    }

    @Test
    fun stoppedStartingReconnectingOrUnconfirmedSimpleCannotBecomeARestoreLease() {
        assertThat(WindowsSimpleRestoreLease.capture(connection, null, true, 12, 13, saved)).isNull()
        assertThat(WindowsSimpleRestoreLease.capture(connection, launch, false, 12, 13, saved)).isNull()
        val other = WindowsLaunchSnapshot(launch.executable, launch.config)
        assertThat(WindowsSimpleRestoreLease.capture(connection, other, true, 12, 13, saved)).isNull()
        assertThat(WindowsSimpleRestoreLease.capture(connection, launch, true, 14, 15, saved)).isNull()
    }

    @Test
    fun laterUserStopConnectOrModeIntentNeverResurrectsThePreviousTunnel() {
        val lease = requireNotNull(WindowsSimpleRestoreLease.capture(connection, launch, true, 12, 13, saved))
        assertThat(lease.permitsRestore(14, saved, false)).isFalse()
        assertThat(lease.permitsRestore(13, saved.copy(mode = RunMode.PROXY.name), false)).isFalse()
        assertThat(lease.permitsRestore(13, saved.copy(selectedProfileId = "another"), false)).isFalse()
        assertThat(lease.permitsRestore(13, saved.copy(profiles = emptyList()), false)).isFalse()
        assertThat(lease.permitsRestore(13, saved, true)).isFalse()
    }

    @Test
    fun changedProfileOrRoutingConfigurationIsNotSilentlyReplacedByTheOldSnapshot() {
        val lease = requireNotNull(WindowsSimpleRestoreLease.capture(connection, launch, true, 12, 13, saved))
        val edited = saved.copy(profiles = listOf(saved.profiles.single().copy(selectedOutboundId = "new-out")))
        assertThat(lease.permitsRestore(13, edited, false)).isFalse()
        assertThat(lease.permitsRestore(13, saved.copy(directDnsServer = "8.8.8.8"), false)).isFalse()
        assertThat(WindowsSimpleRestoreLease.capture(connection, launch, true, 12, 13, edited)).isNull()
    }

    @Test
    fun onlyAChangedExecutableRuleForTheRunningOwnerCanPromptAndStopsInvalidateTheQuestion() {
        val outbound = StoredOutbound("out", "proxy", "socks", """{"type":"socks","server":"127.0.0.1","server_port":1080}""")
        val profile = saved.profiles.single().copy(groupId = "work", outbounds = listOf(outbound))
        val root = StoredRule("r", "grp_work", sortIndex = 0, domains = listOf("private.example"), action = "BLOCK")
        val otherwise = StoredRule("rest", "grp_work", sortIndex = 1)
        val before = saved.copy(
            profiles = listOf(profile), groups = listOf(StoredGroup("work", "Офис")),
            selectedFolderId = "work", rules = listOf(root, otherwise)
        )
        val conn = WindowsSimpleConnection(launch, profile.id, RunMode.FULL_VPN, before, 12, 1)
        fun offer(after: StoredState) = WindowsRouteApply.offer(conn, after, root.profileId)
        assertThat(offer(before.copy(rules = listOf(root.copy(title = "Название"), otherwise)))).isNull()
        val inactive = StoredRule("android", root.profileId, sortIndex = 2, apps = listOf("org.other"), action = "BLOCK")
        assertThat(offer(before.copy(rules = before.rules + inactive))).isNull()
        val after = before.copy(rules = listOf(root.copy(enabled = false), otherwise), interfaceScale = 115)
        assertThat(WindowsRouteApply.offer(conn, after, profile.id)).isNull()
        val intent = requireNotNull(offer(after))
        assertThat(intent.ready).isTrue()
        assertThat(intent.canApply(conn, launch, 12, true, after)).isTrue()
        assertThat(intent.canApply(conn, launch, 13, true, after)).isFalse()
        assertThat(intent.canApply(conn, null, 12, true, after)).isFalse()
        assertThat(intent.canApply(conn, launch, 12, false, after)).isFalse()
        assertThat(intent.canApply(conn, launch, 12, true, before)).isFalse()
        assertThat(intent.canApply(conn, launch, 12, true, after.copy(mode = "PROXY"))).isFalse()
        val pending = after.copy(healthUrl = "https://check.example/path")
        val deferred = requireNotNull(offer(pending))
        assertThat(deferred.ready).isFalse()
        assertThat(deferred.canApply(conn, launch, 12, true, pending)).isFalse()
        assertThat(intent.toString()).doesNotContain("private.example")
    }

    @Test
    fun systemExpertProtectionRejectsSimpleConnectBeforeAnyEngineStarts() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-restriction-test")))
        try {
            controller.simpleModeRestriction = { "Системная защита Expert блокирует обычный VPN" }
            controller.connect()
            assertThat(controller.state.value.connectionError?.message).contains("Системная защита Expert")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.tunnel.hasOwnedProcess()).isFalse()
        } finally {
            controller.close()
        }
    }

    @Test
    fun unknownSystemProtectionFailsClosedBeforeSimpleConnect() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-restriction-error-test")))
        try {
            controller.simpleModeRestriction = { error("guard status unavailable") }
            controller.connect()
            assertThat(controller.state.value.connectionError?.message).contains("Не удалось проверить системную защиту")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.tunnel.hasOwnedProcess()).isFalse()
        } finally {
            controller.close()
        }
    }

    @Test
    fun diagnosticsAndCoreReaderRedactSecretsBeforeUiJournalAndTruncation() = runBlocking {
        val id = "11111111-2222-3333-4444-555555555555"
        val secret = "long-private-password".repeat(140)
        val raw = """{"uuid":"$id","password":"$secret"} vless://$id@example.invalid?pbk=private-key sid:abcd"""
        val directory = Files.createTempDirectory("lernet-log-redaction-test")
        val fake = FakeProcess(logInput = raw + "\n")
        val tunnel = WindowsBoxProcess(
            directory, { _, _ -> fake },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
        )
        try {
            tunnel.logDiagnostic(raw)
            val diagnostic = tunnel.state.value.logs.single()
            assertThat(diagnostic).doesNotContain(id)
            assertThat(diagnostic).doesNotContain("long-private-password")
            assertThat(diagnostic).doesNotContain("private-key")
            tunnel.start(launch)
            withTimeout(10_000) { tunnel.state.first { it.logs.isNotEmpty() } }
            check(fake.logReadCompleted.await(10, TimeUnit.SECONDS))
            val nativeLine = tunnel.state.value.logs.single()
            assertThat(nativeLine).doesNotContain(id)
            assertThat(nativeLine).doesNotContain("long-private-password")
            assertThat(nativeLine).doesNotContain("private-key")
            assertThat(nativeLine).doesNotContain("sid:abcd")
            val journal = Files.readString(directory.resolve("session.log"))
            assertThat(journal.lineSequence().filter { it.isNotBlank() }.count()).isEqualTo(2)
            assertThat(journal).doesNotContain(id)
            assertThat(journal).doesNotContain("long-private-password")
            assertThat(journal).doesNotContain("private-key")
        } finally {
            fake.exit()
            tunnel.stop(waitForExit = true)
        }
    }

    @Test fun multilineNativeSecretsNeverReachTheListenerTheDisplayOrTheSessionFile() {
        val raw = "before\n-----BEGIN PRIVATE KEY-----\nPRIVATE-KEY-PAYLOAD\n-----END PRIVATE KEY-----\n" +
            "\"credentials\": [\n\"PRIVATE-ARRAY\"\n]\n\"proxyPassword\":\n\"PRIVATE-PASSWORD\"\nafter\n"
        val fake = FakeProcess(logInput = raw)
        val directory = Files.createTempDirectory("lernet-stream-test")
        val tunnel = WindowsBoxProcess(
            directory, { _, _ -> fake },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0,
        )
        val delivered = mutableListOf<String>()
        tunnel.lineListener = { delivered += it }
        try {
            tunnel.start(launch)
            check(fake.logReadCompleted.await(10, TimeUnit.SECONDS))
            val journal = Files.readString(directory.resolve("session.log"))
            for (text in listOf(delivered.joinToString(), tunnel.state.value.logs.joinToString(), journal)) {
                assertThat(text).contains("before")
                assertThat(text).contains("after")
                assertThat(text).doesNotContain("PRIVATE-")
            }
        } finally {
            fake.exit()
            tunnel.stop(waitForExit = true)
        }
    }

    @Test
    fun closeRemovesThePrivateFileBeforeTheExitObserverCanRun() = runBlocking {
        val directory = temporary.newFolder("close-before-observer").toPath()
        val observer = CountDownLatch(1)
        val child = FakeProcess(allowExitNotification = observer)
        lateinit var active: Path
        val tunnel = WindowsBoxProcess(
            directory,
            { _, file ->
                active = file
                child
            },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" },
            readinessDelayMs = 0,
        )
        try {
            tunnel.start(launch)
            withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.RUNNING } }
            assertThat(Files.readString(active)).isEqualTo(launch.config)
            tunnel.close()
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(Files.exists(active)).isFalse()
        } finally {
            observer.countDown()
            tunnel.close()
        }
    }

    @Test
    fun stopDuringReadinessRemovesOnlyTheExitedChildsConfiguration() = runBlocking {
        val directory = temporary.newFolder("stop-before-ready").toPath()
        val created = CountDownLatch(1)
        val child = FakeProcess(terminateOnDestroy = false)
        val sentinel = Files.writeString(directory.resolve("other.json"), "different launch")
        lateinit var active: Path
        val tunnel = WindowsBoxProcess(
            directory,
            { _, file ->
                active = file
                created.countDown()
                child
            },
            { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" },
            readinessDelayMs = 250,
        )
        try {
            tunnel.start(launch)
            check(created.await(10, TimeUnit.SECONDS))
            assertThat(tunnel.stop(waitForExit = true)).isFalse()
            assertThat(tunnel.state.value.failure).isEqualTo(TunnelFailure.STOP_UNCONFIRMED)
            assertThat(Files.readString(active)).isEqualTo(launch.config)
            child.exit()
            withTimeout(10_000) {
                tunnel.state.first { it.status == TunnelStatus.STOPPED }
                while (Files.exists(active)) delay(10)
            }
            assertThat(Files.readString(sentinel)).isEqualTo("different launch")
            assertThat(tunnel.captureRunningLaunch()).isNull()
        } finally {
            child.exit()
            tunnel.close()
        }
    }

    @Test
    fun runningSnapshotRequiresALiveOwnedProcessAndConfirmedShutdown() = runBlocking {
        val fake = FakeProcess()
        val tunnel = fakeTunnel(fake)
        try {
            tunnel.start(launch)
            withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.RUNNING } }
            assertThat(tunnel.captureRunningLaunch()).isSameInstanceAs(launch)
            assertThat(tunnel.stop(waitForExit = true)).isTrue()
            assertThat(tunnel.captureRunningLaunch()).isNull()
            assertThat(tunnel.hasOwnedProcess()).isFalse()
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            fake.exit()
            tunnel.stop(waitForExit = true)
        }
    }

    @Test
    fun failedKillKeepsOwnershipAndPreventsAnotherTunFromStarting() = runBlocking {
        val fake = FakeProcess(terminateOnDestroy = false)
        val launches = AtomicInteger()
        val tunnel = WindowsBoxProcess(Files.createTempDirectory("lernet-fake-kill"), { _, _ ->
            launches.incrementAndGet()
            fake
        }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0)
        try {
            tunnel.start(launch)
            withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.RUNNING } }
            assertThat(tunnel.stop(waitForExit = true)).isFalse()
            assertThat(tunnel.hasOwnedProcess()).isTrue()
            assertThat(tunnel.captureRunningLaunch()).isNull()
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.FAILED)
            assertThat(tunnel.state.value.failure).isEqualTo(TunnelFailure.STOP_UNCONFIRMED)
            assertThat(runCatching { tunnel.start(Path.of("second.exe"), "second") }.exceptionOrNull()).isNotNull()
            assertThat(launches.get()).isEqualTo(1)
            fake.exit()
            withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.STOPPED } }
            assertThat(tunnel.hasOwnedProcess()).isFalse()
        } finally {
            fake.exit()
            assertThat(tunnel.stop(waitForExit = true)).isTrue()
        }
    }

    @Test
    fun stopDuringPreflightPreventsAnyLateTunCreationAndCannotOverwriteNewConfig() = runBlocking {
        val oldVersionEntered = CountDownLatch(1)
        val releaseOldVersion = CountDownLatch(1)
        val oldCheckCompleted = CountDownLatch(1)
        val launches = AtomicInteger()
        val fake = FakeProcess()
        var runningConfig: Path? = null
        val tunnel = WindowsBoxProcess(Files.createTempDirectory("lernet-fake-preflight"), { _, file ->
            launches.incrementAndGet()
            runningConfig = file
            fake
        }, { executable, args ->
            if (executable.fileName.toString() == "old.exe" && args.first() == "version") {
                oldVersionEntered.countDown()
                check(releaseOldVersion.await(10, TimeUnit.SECONDS))
            }
            if (executable.fileName.toString() == "old.exe" && args.first() == "check") oldCheckCompleted.countDown()
            if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else ""
        }, 0)
        try {
            tunnel.start(Path.of("old.exe"), "old configuration")
            check(oldVersionEntered.await(10, TimeUnit.SECONDS))
            assertThat(tunnel.captureRunningLaunch()).isNull()
            assertThat(tunnel.stop(waitForExit = true)).isTrue()
            tunnel.start(Path.of("new.exe"), "new configuration")
            withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.RUNNING } }
            releaseOldVersion.countDown()
            check(oldCheckCompleted.await(10, TimeUnit.SECONDS))
            assertThat(launches.get()).isEqualTo(1)
            assertThat(Files.readString(requireNotNull(runningConfig))).isEqualTo("new configuration")
            assertThat(tunnel.captureRunningLaunch()?.config).isEqualTo("new configuration")
        } finally {
            releaseOldVersion.countDown()
            fake.exit()
            tunnel.stop(waitForExit = true)
        }
    }

    @Test
    fun processExitIsReportedOnceAndOnlyAnExplicitNewAttemptCanReopenIt() = runBlocking {
        val launches = AtomicInteger()
        val recovered = FakeProcess()
        val tunnel = WindowsBoxProcess(
            Files.createTempDirectory("lernet-offline-retry"), { _, _ ->
                if (launches.incrementAndGet() == 1) FakeProcess().also { it.exit() } else recovered
            }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" },
            0,
        )
        try {
            tunnel.start(launch)
            val exited = withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.FAILED } }
            assertThat(launches.get()).isEqualTo(1)
            assertThat(tunnel.captureRunningLaunch()).isNull()
            tunnel.start(launch)
            val reopened = withTimeout(10_000) { tunnel.state.first { it.status == TunnelStatus.RUNNING } }
            assertThat(reopened.attemptId).isGreaterThan(exited.attemptId)
            assertThat(tunnel.captureRunningLaunch()).isSameInstanceAs(launch)
            assertThat(tunnel.stop(waitForExit = true)).isTrue()
            assertThat(tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(launches.get()).isEqualTo(2)
        } finally {
            recovered.exit()
            tunnel.stop(waitForExit = true)
        }
    }

    private fun fakeTunnel(fake: FakeProcess) = WindowsBoxProcess(
        Files.createTempDirectory("lernet-fake-restore"),
        { _, _ -> fake }, { _, args -> if (args.first() == "version") WindowsBoxProcess.PINNED_CORE_VERSION else "" }, 0
    )

    internal class FakeProcess(
        private val terminateOnDestroy: Boolean = true,
        private val logInput: String = "",
        private val allowStop: CountDownLatch? = null,
        private val allowExitNotification: CountDownLatch? = null,
    ) : Process() {
        private val closed = CountDownLatch(1)
        val logReadCompleted = CountDownLatch(1)
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = object : ByteArrayInputStream(logInput.toByteArray(Charsets.UTF_8)) {
            override fun close() {
                super.close()
                logReadCompleted.countDown()
            }
        }
        override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
        override fun waitFor(): Int {
            closed.await()
            allowExitNotification?.let { check(it.await(10, TimeUnit.SECONDS)) }
            return 0
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            allowStop?.await(timeout, unit)
            return !isAlive
        }
        override fun exitValue(): Int {
            check(!isAlive)
            return 0
        }
        override fun destroy() {
            if (terminateOnDestroy) exit()
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
        override fun isAlive(): Boolean = closed.count != 0L
        fun exit() {
            closed.countDown()
        }
    }
}
