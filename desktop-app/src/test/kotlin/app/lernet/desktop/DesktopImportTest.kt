package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.net.RemoteTextFetcher
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.config.transfer.ArchiveOptions
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.review.recordFrame
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.SubscriptionReviewHost
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Headless Compose windows with synthetic files and clipboard. All HTTP is an injected response. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopImportTest {
    private val source = "https://updates.example.test/PRIVATE?auth=PRIVATE"
    private val first = "trojan://PRIVATE@127.0.0.1:3101#Первый"
    private val second = "trojan://PRIVATE@127.0.0.1:3102#Второй"
    private val sample = """{"type":"socks","tag":"Local","server":"127.0.0.1","server_port":2033}"""
    private val library = StoredState(
        groups = listOf(StoredGroup("lab", "Лаборатория"), StoredGroup("other", "Другие")),
        mode = "PROXY", autostart = false, crashGuard = false
    )

    private inner class Fixture(
        val firstReader: (suspend (Path) -> String)? = null,
        val readClipboard: (() -> String?)? = null,
    ) : AutoCloseable {
        val checked = mutableListOf<String>()
        val dir = Files.createTempDirectory("lernet-desktop-import")
        val store = DesktopStore(dir).also { it.save(library) }
        val calls = AtomicInteger()
        val commits = AtomicInteger()
        var picker: Path? = null
        var clip: String? = null
        var fail = false

        @Volatile var feed: String? = null

        @Volatile var beforeReply: suspend (Int) -> Unit = {}
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("No firewall") }, { error("No adapters") },
                { error("No DHCP") }
            ),
            importer = ImportCoordinator { url, _ ->
                check(url == source)
                val response = feed
                val request = calls.incrementAndGet()
                beforeReply(request)
                if (request == 1 && response == null) {
                    RemoteTextFetcher.Result.Err("Нет ответа")
                } else {
                    RemoteTextFetcher.Result.Ok(response ?: "$first\n$second", "text/plain", mapOf("profile-update-interval" to "6"))
                }
            }
        )
        var open by mutableStateOf(true)
        val scene = ImageComposeScene(464, 720, Density(1f), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    val ui by controller.state.collectAsState()
                    SubscriptionReviewHost(controller.subscriptionApproval)
                    if (firstReader != null) {
                        FirstProfilePanel(
                            { checked += it }, {}, {},
                            fileSlot = { receive -> FirstDesktopFile(receive, { picker }, firstReader) }
                        )
                    } else if (open) {
                        ImportDialog(
                            ui.saved, { open = false }, initialFolder = "lab",
                            download = controller::downloadImport,
                            save = { result, folder, name ->
                                commits.incrementAndGet()
                                if (fail) error("PRIVATE")
                                controller.saveImport(result, folder, name)
                            },
                            restore = { offer, links -> controller.saveArchive(offer, links, false, null) },
                            choose = { picker }, paste = readClipboard ?: { clip }
                        )
                    }
                }
            }
        })

        fun draw() {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun waitFor(condition: () -> Boolean) {
            val end = System.nanoTime() + 8_000_000_000
            do {
                draw()
                if (condition()) return
                Thread.sleep(12)
            } while (System.nanoTime() < end)
            Assert.fail(
                "Missing state, available tags: " + nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            )
        }
        fun nodes(): List<SemanticsNode> {
            fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
            return scene.semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
        }
        fun find(key: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun tag(key: String) = requireNotNull(find(key)) { key }
        fun texts() = nodes().flatMap { row ->
            row.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(row.config.getOrNull(SemanticsProperties.EditableText)?.text)
        }.joinToString(" ")
        fun enabled() = !tag("import_submit").config.contains(SemanticsProperties.Disabled)
        fun input(tag: String, raw: String) {
            assertTrue(tag(tag).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(raw)))
            repeat(3) { draw() }
        }
        fun click(key: String, twice: Boolean = false) {
            val control = tag(key)
            assertFalse(control.config.contains(SemanticsProperties.Disabled))
            val press = control.config[SemanticsActions.OnClick].action!!
            assertTrue(press())
            if (twice) press()
            repeat(3) { draw() }
        }

        fun tap(point: Offset, time: Long) {
            scene.sendPointerEvent(PointerEventType.Move, point, timeMillis = time)
            scene.sendPointerEvent(PointerEventType.Press, point, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, point, timeMillis = time + 40)
            repeat(3) { draw() }
        }
        fun shot(name: String) {
            repeat(3) { draw() }
            scene.render().use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
                recordFrame("$name.png", scene)
            }
        }
        override fun close() {
            scene.close()
            controller.close()
        }
    }

    @Test fun cancellingTheFirstReadCannotEraseTheNextJobOrDiscloseItsContents() {
        val started = Array(2) { CountDownLatch(1) }
        val release = Array(2) { CountDownLatch(1) }
        val finished = CountDownLatch(1)
        val reads = AtomicInteger()
        Fixture(firstReader = {
            val i = reads.getAndIncrement()
            started[i].countDown()
            check(release[i].await(12, TimeUnit.SECONDS))
            if (i == 0) {
                finished.countDown()
                throw IOException("PRIVATE")
            }
            second
        }).use {
            with(it) {
                try {
                    waitFor { find("first_file_slot") != null }
                    picker = dir.resolve("first")
                    val bounds = tag("first_file_slot").boundsInRoot
                    click("first_file_slot", twice = true)
                    waitFor { started[0].count == 0L && find("first_file_cancel") != null }
                    assertEquals(bounds, tag("first_file_cancel").boundsInRoot)
                    shot("windows-first-file-reading-150")
                    click("first_file_cancel")
                    picker = dir.resolve("second")
                    click("first_file_slot")
                    waitFor { started[1].count == 0L && find("first_file_cancel") != null }
                    release[0].countDown()
                    waitFor { finished.count == 0L }
                    repeat(10) { draw() }
                    assertNotNull(find("first_file_cancel"))
                    assertFalse("PRIVATE" in texts() || "Не удалось" in texts())
                    release[1].countDown()
                    waitFor { find("import_concealed") != null && find("first_file_slot") != null }
                    assertFalse("PRIVATE" in texts() || "Не удалось" in texts())
                    assertEquals(2, reads.get())
                    click("first_review")
                    assertEquals(listOf(second), checked)
                    assertTrue(store.load().profiles.isEmpty())
                } finally {
                    release.forEach { gate -> gate.countDown() }
                }
            }
        }
    }

    @Test fun aClipboardFailureAfterCancellationCannotCoverANewFile() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        Fixture(readClipboard = {
            started.countDown()
            release.await(12, TimeUnit.SECONDS)
            throw IOException("PRIVATE")
        }).use {
            with(it) {
                try {
                    waitFor { find("import_paste") != null }
                    click("import_paste")
                    waitFor { started.count == 0L && "Прервать" in texts() }
                    click("import_cancel")
                    picker = Files.writeString(dir.resolve("other.json"), sample)
                    click("import_from_file")
                    waitFor { enabled() }
                } finally {
                    release.countDown()
                }
                repeat(12) { draw() }
                assertFalse("Не удалось" in texts() || "PRIVATE" in texts())
                assertNotNull(find("import_concealed"))
                click("import_submit")
                waitFor { !open }
                assertEquals(1, store.load().profiles.size)
            }
        }
    }

    @Test fun stayingOnImportDisarmsTheDiscardButtonAndAllowsANewDecision() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            input("import_input", sample)
            waitFor { enabled() }
            click("import_cancel")
            val stay = tag("import_stay").config[SemanticsActions.OnClick].action!!
            val discard = tag("import_discard").config[SemanticsActions.OnClick].action!!
            stay()
            discard()
            assertTrue(open)
            waitFor { find("import_discard") == null && enabled() }
            click("import_cancel")
            discard()
            assertTrue(open)
            click("import_discard", twice = true)
            waitFor { !open }
            assertEquals(0, commits.get())
        }
    }

    @Test fun anOldSaveCannotRetryTheFailedWriteWithoutAnotherDecision() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            input("import_input", sample)
            waitFor { enabled() }
            fail = true
            val old = tag("import_submit").config[SemanticsActions.OnClick].action!!
            click("import_submit")
            waitFor { find("import_error") != null && enabled() }
            assertEquals(1, commits.get())
            fail = false
            old()
            repeat(5) { draw() }
            assertTrue(open)
            assertNotNull(find("import_error"))
            assertEquals(1, commits.get())
            click("import_submit")
            waitFor { !open }
            assertEquals(2, commits.get())
            assertEquals(1, store.load().profiles.size)
        }
    }

    @Test fun theDownloadActionCannotAcceptAnAnswerItHasNotDisplayed() = Fixture().use {
        with(it) {
            feed = first
            clip = source
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            val download = tag("import_submit").config[SemanticsActions.OnClick].action!!
            click("import_submit")
            waitFor { find("import_discard_response") != null && enabled() }
            download()
            repeat(5) { draw() }
            assertTrue(open)
            assertTrue(enabled())
            assertNotNull(find("import_discard_response"))
            assertEquals(0, commits.get())
            click("import_submit")
            waitFor { !open }
            assertEquals(1, commits.get())
            assertEquals(1, calls.get())
        }
    }

    @Test fun physicalDoubleClickOnDownloadLeavesTheResponseOpenForReview() {
        checkRapidTaps(nearEdge = false)
        checkRapidTaps(nearEdge = true)
    }

    private fun checkRapidTaps(nearEdge: Boolean) = Fixture().use {
        with(it) {
            feed = first
            clip = source
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            val key = tag("import_submit").boundsInWindow
            val download = if (nearEdge) Offset(key.center.x, key.bottom - 3) else key.center
            tap(download, 1000)
            waitFor { find("import_discard_response") != null && enabled() }
            val save = tag("import_submit").boundsInWindow
            tap(download, 1150)
            tap(download, 1300)
            repeat(6) { draw() }
            assertTrue("Unexpected change at $download, save bounds $save", open && enabled())
            assertNotNull(find("import_discard_response"))
            assertEquals(0, commits.get())
            tap(save.center, 2100)
            waitFor { !open }
            assertEquals(1, commits.get())
            assertEquals(1, calls.get())
        }
    }

    @Test fun failedCommitLeavesTheOriginalPrivateDraftAndItsDestinationEditable() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            shot("windows-import-ready-150")
            input("import_input", "{bad json}")
            waitFor { find("import_error") != null }
            assertFalse(enabled())
            click("import_cancel")
            shot("windows-import-leave-150")
            click("import_stay")
            assertTrue("{bad json}" in texts())
            picker = dir.resolve("selected.json").also { path -> Files.writeString(path, "\uFEFF$sample") }
            click("import_from_file")
            waitFor { find("import_concealed") != null && enabled() }
            input("import_name", "Первая")
            fail = true
            click("import_submit", twice = true)
            waitFor { find("import_error") != null && enabled() }
            assertTrue(open)
            assertEquals(1, commits.get())
            assertEquals(library, store.load())
            assertFalse("PRIVATE" in texts())
            assertTrue("Первая" in texts())
            shot("windows-import-failure-150")
            val error = tag("import_error")
            assertTrue("Error must be visible above the action", error.boundsInRoot.height >= error.size.height - 1f)
            assertTrue(error.boundsInRoot.bottom <= tag("import_submit").boundsInRoot.top + 1f)
            click("import_reveal")
            assertTrue(sample in texts())
            click("import_reveal")
            click("import_destination")
            click("destination_folder_other")
            val confirm = nodes().first { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text)
                        .orEmpty().any { row -> row.text == "Выбрать" }
            }
            confirm.config[SemanticsActions.OnClick].action!!.invoke()
            repeat(4) { draw() }
            fail = false
            click("import_submit", twice = true)
            waitFor { !open }
            assertEquals(2, commits.get())
            val stored = store.load()
            assertEquals("Первая", stored.profiles.single().name)
            assertEquals("other", stored.profiles.single().groupId)
            assertEquals("other", stored.selectedFolderId)
            assertEquals(0, calls.get())
        }
    }

    @Test fun anUpdateThatDisablesTlsCanBePostponedWithoutReplacingTheWorkingProfile() = Fixture().use {
        with(it) {
            val raw = """{"name":"work","outbounds":[{"type":"trojan","tag":"edge","server":"one.example",
                "server_port":443,"password":"PRIVATE","tls":{"enabled":true}}]}"""
            feed = raw
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "Кассет · 1" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            val original = store.load().profiles.single().selectedOutbound!!
            feed = raw.replace(""""enabled":true""", """"enabled":false""")
            controller.refreshSubscription(source)
            waitFor { find("subscription_approval") != null }
            assertTrue("отключится TLS" in texts())
            click("subscription_certificate_changes")
            waitFor { "После обновления · TLS выключен" in texts() }
            assertFalse("PRIVATE" in texts())
            shot("windows-subscription-tls-off-150")
            click("subscription_exit_close")
            click("subscription_postpone")
            waitFor { controller.subscriptionEntry(source)?.needsReview == true }
            val event = controller.subscriptionEntry(source)!!.history.first()
            assertEquals(mapOf("TLS_DISABLED" to 1), event.reviewCounts)
            assertFalse("PRIVATE" in event.toString())
            assertEquals(original, store.load().profiles.single().selectedOutbound)
            assertEquals(2, calls.get())
        }
    }

    @Test fun aSubscriptionCanRotateTheServerCertificateOnlyAfterASeparateReview() = Fixture().use {
        with(it) {
            val current = "a3".repeat(32)
            val rotated = "2f".repeat(32)
            val url = "hy2://PRIVATE@127.0.0.1:3101?insecure=1&pinSHA256="
            feed = url + current
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "только по отпечатку" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            feed = url + rotated
            controller.refreshSubscription(source)
            waitFor { find("subscription_approval") != null }
            assertFalse("PRIVATE" in texts() || current in texts() || "A3A3" in texts())
            assertTrue(current in store.load().profiles.single().selectedOutbound!!.singBoxJson)
            shot("windows-subscription-certificates-150")
            click("subscription_certificate_changes")
            waitFor { "A3A3" in texts() && "2F2F" in texts() }
            assertFalse("PRIVATE" in texts())
            shot("windows-subscription-pins-150")
            click("subscription_exit_close")
            click("subscription_postpone")
            waitFor { controller.subscriptionEntry(source)?.needsReview == true }
            assertTrue(current in store.load().profiles.single().selectedOutbound!!.singBoxJson)

            open = true
            waitFor { find("import_input") != null }
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { find("subscription_certificate_changes") != null && enabled() }
            assertTrue("Изменится отпечаток" in texts())
            click("subscription_certificate_changes")
            waitFor { "2F2F" in texts() }
            click("subscription_exit_close")
            click("import_discard_response")
            waitFor { find("subscription_certificate_changes") == null }
            open = false
            draw()
            controller.refreshSubscription(source)
            waitFor { find("subscription_approval") != null }
            feed = null
            click("subscription_accept")
            waitFor { controller.subscriptionEntry(source)?.needsReview == false }
            assertTrue(rotated in store.load().profiles.single().selectedOutbound!!.singBoxJson)
            assertEquals(4, calls.get())
        }
    }

    @Test fun interruptingASlowSubscriptionKeepsTheDraftAndOnlyTheNextReplyCanBeSaved() = Fixture().use {
        with(it) {
            val release = Array(2) { CountDownLatch(1) }
            val finished = CountDownLatch(1)
            beforeReply = { request ->
                check(release[request - 1].await(20, TimeUnit.SECONDS))
                if (request == 1) finished.countDown()
            }
            try {
                waitFor { find("import_input") != null }
                clip = source
                click("import_paste")
                waitFor { find("import_concealed") != null && enabled() }
                click("import_submit", twice = true)
                waitFor { "Загружаем" in texts() && calls.get() == 1 }
                assertFalse(tag("import_cancel").config.contains(SemanticsProperties.Disabled))
                assertTrue("Ожидаем ответ" in texts())
                assertFalse("По кнопке" in texts())
                shot("windows-import-interrupt-150")
                click("import_cancel")
                assertTrue(open && enabled())
                assertNotNull(find("import_concealed"))
                feed = second
                click("import_submit")
                waitFor { calls.get() == 2 }
                release[0].countDown()
                waitFor { finished.count == 0L }
                repeat(12) { draw() }
                assertTrue("Загружаем" in texts() && !enabled())
                assertFalse("PRIVATE" in texts() || "Нет ответа" in texts())
                assertTrue(store.load().profiles.isEmpty())
                assertNull(controller.subscriptionEntry(source))
                release[1].countDown()
                waitFor { enabled() && find("import_discard_response") != null }
                assertFalse("PRIVATE" in texts())
                click("import_submit")
                waitFor { !open }
                assertEquals(2, calls.get())
                assertEquals(1, commits.get())
                assertEquals("Второй", store.load().profiles.single().name)
            } finally {
                release.forEach { gate -> gate.countDown() }
            }
        }
    }

    @Test fun stoppingTheControllerCancelsAnInFlightUpdateBeforeTearingDownTheTunnel() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            feed = first + "\n" + second
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            val saved = store.load()
            val entry = requireNotNull(controller.subscriptionEntry(source))
            val started = CountDownLatch(1)
            val cancelled = CountDownLatch(1)
            beforeReply = {
                started.countDown()
                try {
                    awaitCancellation()
                } finally {
                    cancelled.countDown()
                }
            }
            controller.refreshSubscription(source)
            assertTrue(started.await(5, TimeUnit.SECONDS))
            controller.stopSubscriptionRequests()
            assertTrue(cancelled.await(3, TimeUnit.SECONDS))
            controller.refreshSubscription(source)
            assertEquals(2, calls.get())
            assertEquals(entry, controller.subscriptionEntry(source))
            assertEquals(saved, store.load())
        }
    }

    @Test fun disposalAndShutdownUseOneCloseOrderEvenIfExpertFailsToExit() {
        val actions = mutableListOf<String>()
        val close = DesktopSessionClose(
            { actions += "subscriptions" },
            {
                actions += "expert"
                error("offline")
            },
            { actions += "simple" },
        )
        assertTrue(runCatching { close() }.isFailure)
        close()
        assertEquals(listOf("subscriptions", "expert", "simple"), actions)
    }

    @Test fun explicitDownloadCanRetryAndSaveUsesOnlyTheReviewedResponse() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            clip = source
            click("import_paste")
            waitFor { find("import_concealed") != null && enabled() }
            assertEquals(0, calls.get())
            assertFalse("PRIVATE" in texts())
            click("import_submit")
            waitFor { "Нет ответа" in texts() && enabled() }
            assertEquals(1, calls.get())
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            assertNull(find("import_destination"))
            assertNull(find("import_name"))
            assertFalse("PRIVATE" in texts())
            assertTrue(store.load().profiles.isEmpty())
            shot("windows-import-downloaded-150")
            assertTrue("Создадим папку" in texts())
            click("import_discard_response")
            waitFor { find("import_discard_response") == null && "Загрузить" in texts() && enabled() }
            assertEquals(2, calls.get())
            click("import_submit")
            waitFor { "Кассет · 2" in texts() && enabled() }
            click("import_submit")
            waitFor { !open }
            assertEquals(3, calls.get())
            val saved = store.load()
            val folder = saved.groups.single { g -> g.subscriptionUrl == source }
            assertTrue(saved.profiles.all { row -> row.groupId == folder.id })
            assertEquals(setOf("Первый", "Второй"), saved.profiles.map { p -> p.name }.toSet())
            assertNotNull(controller.subscriptionEntry(source))
        }
    }

    @Test fun aMissingDestinationDoesNotOrphanProfilesAndAListKeepsIndividualNames() = Fixture().use {
        with(it) {
            val prepared = requireNotNull(ImportPlan.review("$first\n$second"))
            assertTrue(controller.saveImport(prepared, "missing", "") is DesktopImportResult.Refused)
            assertTrue(store.load().profiles.isEmpty())
            assertSame(DesktopImportResult.Saved, controller.saveImport(prepared, "lab", "Имя"))
            val saved = store.load()
            assertEquals(listOf("Первый", "Второй"), saved.profiles.map { p -> p.name })
            assertTrue(saved.profiles.all { p -> p.groupId == "lab" })
            assertEquals("lab", saved.selectedFolderId)
            val one = requireNotNull(ImportPlan.review(sample))
            assertSame(DesktopImportResult.Saved, controller.saveImport(one, "other", "Другой"))
            assertEquals(saved.selectedProfileId, store.load().selectedProfileId)
            assertEquals(saved.selectedFolderId, store.load().selectedFolderId)
        }
    }

    @Test fun archivePreviewCanBeCancelledAndWorkspaceCommitWaitsForAcknowledgement() = Fixture().use {
        with(it) {
            waitFor { find("import_input") != null }
            val text = DesktopTransfer.export(library)
            clip = text
            click("import_paste")
            waitFor { "Открыть архив" in texts() && enabled() }
            click("import_submit")
            waitFor { find("archive-back") != null }
            click("archive-back")
            waitFor { find("archive-back") == null && "Открыть архив" in texts() }
            assertEquals(library, store.load())
            click("import_submit")
            waitFor { find("archive-accept") != null }
            click("archive-accept")
            waitFor { !open }
            assertEquals(4, store.load().groups.size)
            val workspace = DesktopArchive(DesktopTransfer.review(library, text), expert = true)
            runBlocking {
                val started = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val operation = async {
                    controller.saveArchive(workspace, false, false) { _, _ ->
                        started.complete(Unit)
                        release.await()
                        error("Временная ошибка")
                    }
                }
                withTimeout(5000L) { started.await() }
                assertFalse(operation.isCompleted)
                release.complete(Unit)
                assertTrue(operation.await() is DesktopImportResult.Refused)
            }
            assertEquals(4, store.load().groups.size)
        }
    }

    @Test fun aChangedLibraryCannotBeErasedByAnEarlierWorkspaceReview() = exerciseReplacement(rename = true)

    @Test fun aCurrentWorkspaceReviewCanReplaceExactlyOnce() = exerciseReplacement(rename = false)

    private fun exerciseReplacement(rename: Boolean) = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("review.lernet.json"), DesktopTransfer.export(library))
            controller.openArchive(file, expert = true, approval = DesktopArchiveOffer(controller.state.value.saved))
            waitFor { controller.state.value.archive != null }
            val reviewed = requireNotNull(controller.state.value.archive)
            if (rename) assertTrue(controller.renameGroup("lab", "Изменено в библиотеке"))
            val calls = AtomicInteger()
            controller.acceptArchive(reviewed, false, true) { _, replace ->
                assertTrue(replace)
                calls.incrementAndGet()
            }
            controller.acceptArchive(reviewed, false, true) { _, _ -> calls.incrementAndGet() }
            waitFor { !controller.state.value.busy }
            assertEquals(if (rename) 0 else 1, calls.get())
            assertNull(controller.state.value.archive)
            if (rename) {
                assertTrue(controller.state.value.message.contains("изменил"))
                assertEquals("Изменено в библиотеке", store.load().groups.single { it.id == "lab" }.name)
            }
        }
    }

    @Test fun cancellingWorkspaceCommitReleasesArchiveUiAndPreviousDialogCannotClaimNextFile() = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("first.lernet.json"), DesktopTransfer.export(library))
            val second = Files.writeString(dir.resolve("other.lernet.json"), DesktopTransfer.export(library))
            controller.openArchive(file, expert = true)
            waitFor { controller.state.value.archive != null }
            val first = requireNotNull(controller.state.value.archive)
            val claimed = AtomicInteger()
            controller.acceptArchive(first, false, false) { _, _ ->
                claimed.incrementAndGet()
                throw CancellationException("SECRET workspace closed")
            }
            waitFor { !controller.state.value.busy }
            assertEquals(1, claimed.get())
            assertNull(controller.state.value.archive)
            assertFalse(controller.state.value.message.contains("SECRET"))
            assertTrue(controller.state.value.message.contains("отмен", ignoreCase = true))
            controller.openArchive(second, expert = true)
            waitFor { controller.state.value.archive != null }
            val next = requireNotNull(controller.state.value.archive)
            assertNotSame(first, next)
            controller.acceptArchive(first, false, false) { _, _ -> claimed.incrementAndGet() }
            controller.dismissArchive(first)
            assertSame(next, controller.state.value.archive)
            controller.acceptArchive(next, false, false) { _, _ -> claimed.incrementAndGet() }
            controller.acceptArchive(next, false, false) { _, _ -> claimed.incrementAndGet() }
            waitFor { !controller.state.value.busy }
            assertEquals(2, claimed.get())
            assertEquals(library, store.load())
        }
    }

    @Test fun unfinishedImportCannotBeOverlappedByAnExportOfTheOldLibrary() = Fixture().use {
        with(it) {
            val file = Files.writeString(dir.resolve("review.lernet.json"), DesktopTransfer.export(library))
            val dest = Files.writeString(dir.resolve("prior.lernet.json"), "original")
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            controller.openArchive(file, expert = true)
            waitFor { controller.state.value.archive != null }
            val preview = requireNotNull(controller.state.value.archive)
            controller.acceptArchive(preview, false, false) { _, _ ->
                started.complete(Unit)
                release.await()
            }
            try {
                waitFor { started.isCompleted }
                val offer = DesktopArchiveOffer(controller.state.value.saved)
                controller.exportTo(dest, offer, ArchiveOptions(false, true))
                assertTrue(controller.state.value.busy)
                assertFalse(controller.state.value.message.startsWith("Создаём архив"))
                assertEquals("original", Files.readString(dest))
            } finally {
                release.complete(Unit)
                waitFor { !controller.state.value.busy }
            }
            assertEquals("original", Files.readString(dest))
        }
    }
}
