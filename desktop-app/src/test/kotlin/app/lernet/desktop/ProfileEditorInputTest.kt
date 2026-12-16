package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ServerCertificate
import app.lernet.config.parse.ImportCoordinator
import app.lernet.config.parse.ImportPlan
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.TlsHandshake
import app.lernet.review.ProfileEditorFixture as Fixture
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ProfileProperty
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ProfileEditorInputTest {
    private class Frame(
        val profile: StoredProfile,
        startPage: ProfileProperty,
        width: Int = 520,
        height: Int = 820,
        scale: Float = 1.25f,
    ) : AutoCloseable {
        val store = DesktopStore(Files.createTempDirectory("lernet-profile-edit"))
        private val groups = profile.subscriptionUrl?.let { listOf(StoredGroup("g", "Каталог", subscriptionUrl = it)) }.orEmpty()
        init {
            store.save(
                StoredState(
                    profiles = listOf(profile), selectedProfileId = profile.id, mode = "PROXY",
                    autostart = false, crashGuard = false, groups = groups
                )
            )
        }
        val controller = DesktopController(
            store,
            SimpleTunnelGuard(
                { error("No firewall") }, { error("No adapter") },
                { error("No DHCP") }
            ),
            readDiagnostics = { CoreDiagnostics() }, coreExecutable = { error("No native process") },
            networkSignature = { "fixture" }, physicalConnected = { true },
            importer = ImportCoordinator { _, _ -> error("No external HTTP") }
        )
        var closed = 0
        private val previous = mutableStateOf<StoredState?>(null)
        fun holdLibrary() {
            previous.value = controller.state.value.saved
            render()
        }
        fun releaseLibrary() {
            previous.value = null
            render()
        }

        private val scene = ImageComposeScene(width, height, Density(1f, scale), content = {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val current = previous.value ?: controller.state.collectAsState().value.saved
                DesktopProfileEditor(
                    current.profiles.firstOrNull { it.id == profile.id } ?: profile, current,
                    controller, { closed++ }, true, startPage
                )
            }
        })
        private var time = 0L
        private fun draw() {
            time += 75
            Snapshot.sendApplyNotifications()
            scene.render(time * 1_000_000L).close()
        }
        fun render() {
            repeat(6) { draw() }
            val deadline = System.nanoTime() + 10_000_000_000L
            while ((tagged("profile_pending") != null || tagged("profile_copying") != null) && System.nanoTime() < deadline) {
                Thread.sleep(6)
                draw()
            }
            assertNull(tagged("profile_pending"))
            assertNull(tagged("profile_copying"))
            draw()
        }
        fun awaitReceipt() {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (tagged("message_close") == null && System.nanoTime() < deadline) {
                Thread.sleep(6)
                draw()
            }
            render()
            node("message_close")
        }

        fun capture(id: String) {
            time += 150
            scene.render(time * 1_000_000L).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-editor-$id.png").writeBytes(bytes)
                recordFrame("win-editor-$id.png", scene)
            }
        }
        fun nodes(): List<SemanticsNode> {
            fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)
            return scene.semanticsOwners.flatMap { all(it.rootSemanticsNode) }
        }
        fun tagged(id: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun node(id: String) = requireNotNull(tagged(id)) { id }
        fun act(n: SemanticsNode) {
            assertTrue(n.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }
        fun click(id: String) = act(node(id))
        fun set(id: String, text: String) {
            assertTrue(node(id).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            render()
        }
        fun back() = act(
            nodes().first { n ->
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("К свойствам кассеты") == true
            }
        )
        fun choose(number: Int, captureName: String? = null) {
            click("profile_exit_picker")
            set("profile_exit_search", "node-$number.")
            val tag = "profile_exit_$number"
            val deadline = System.nanoTime() + 10_000_000_000L
            while (tagged(tag) == null && System.nanoTime() < deadline) {
                Thread.sleep(5)
                render()
            }
            val texts = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            assertFalse(texts.any { "PRIVATE" in it.text })
            if (captureName != null) capture(captureName)
            click(tag)
        }
        override fun close() {
            scene.close()
            controller.close()
        }
    }

    private fun library(subscription: Boolean, start: ProfileProperty = ProfileProperty.DETAILS): Frame {
        val profile = Fixture.original(subscription)
        return Frame(
            StoredProfile(
                profile.id, profile.name, profile.source,
                profile.outbounds.map { StoredOutbound(it.id, it.tag, it.type, it.singBoxJson) }, profile.selectedOutboundId,
                dnsJson = profile.dnsJson, dnsPolicy = profile.dnsPolicy, groupId = if (subscription) "g" else null,
                subscriptionUrl = profile.subscriptionUrl
            ),
            start, 420, 690, 1.5f
        )
    }

    @Test fun anOlderAssemblyCannotAcceptNewSettingsBeforeTheEditorRedraws() {
        library(false).use { frame ->
            with(frame) {
                render()
                val original = store.load().profiles.single()
                set("profile_name", "Из редактора")
                holdLibrary()
                controller.setLogLevel("debug")
                click("profile_save")
                assertEquals(0, closed)
                assertEquals(original, store.load().profiles.single())
                assertTrue(node("profile_inspect_path").config.contains(SemanticsProperties.Disabled))
                releaseLibrary()
                val reason = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                assertTrue(reason.any { it.text == "Уровень журнала" })
                assertTrue(reason.any { it.text == "Предупреждения → Отладка" })
                capture("updated-preview-150")
                click("profile_inspect_path")
                node("profile_copy_json")
                assertEquals(original, store.load().profiles.single())
                assertEquals(0, closed)
                click("profile_save")
                assertEquals(1, closed)
                assertEquals("Из редактора", store.load().profiles.single().name)
            }
        }
    }

    @Test fun anExitChoiceWaitsForANewPreviewButMotionPreferencesDoNotInvalidateIt() {
        library(true).use { frame ->
            with(frame) {
                render()
                choose(2)
                holdLibrary()
                controller.setLogLevel("debug")
                click("profile_save")
                assertEquals(0, closed)
                assertEquals("o1", store.load().profiles.single().selectedOutboundId)
                assertTrue(node("profile_inspect_path").config.contains(SemanticsProperties.Disabled))
                releaseLibrary()
                click("profile_inspect_path")
                node("profile_subscription_preview")
                node("effective_OTHERWISE")
                assertNull(tagged("profile_copy_json"))
                assertNull(tagged("cfg-subscription-copy"))
                capture("updated-provider-150")
                back()
                node("cfg-subscription-copy")
                holdLibrary()
                controller.setReduceMotion(!controller.state.value.saved.reduceMotion)
                click("profile_save")
                assertEquals(1, closed)
                assertEquals("o2", store.load().profiles.single().selectedOutboundId)
            }
        }
    }

    @Test fun anOutsideRenameCanBeCombinedWithTheEditedExitsWithoutSaving() {
        library(false, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                val original = store.load().profiles.single()
                set("profile_service", "Primary")
                choose(2)
                set("profile_path", "/backup")
                back()
                controller.rename(original.id, "Из библиотеки")
                render()
                click("profile_save")
                node("profile_merge")
                capture("merge-150")
                val stale = node("profile_merge").config[SemanticsActions.OnClick].action!!
                click("profile_keep_draft")
                click("profile_save")
                stale.invoke()
                render()
                node("profile_conflict")
                click("profile_merge")
                assertNull(tagged("profile_conflict"))
                node("profile_changes")
                assertEquals(0, closed)
                val before = store.load().profiles.single()
                assertEquals(original.outbounds, before.outbounds)
                assertEquals(original.selectedOutboundId, before.selectedOutboundId)
                assertEquals("Из библиотеки", before.name)
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Из библиотеки", saved.name)
                assertEquals("o2", saved.selectedOutboundId)
                assertTrue("Primary" in saved.outbounds.first().singBoxJson)
                assertTrue("/backup" in requireNotNull(saved.selectedOutbound).singBoxJson)
            }
        }
    }

    @Test fun bothNamesRequireAChoiceAndAnOlderDraftCannotReplaceALaterRename() {
        library(false).use { frame ->
            with(frame) {
                render()
                val id = store.load().profiles.single().id
                set("profile_name", "Из редактора")
                click("profile_mode_FULL_VPN")
                controller.rename(id, "Дом")
                render()
                click("profile_save")
                assertTrue(node("profile_merge").config.contains(SemanticsProperties.Disabled))
                click("profile_merge_NAME_DRAFT")
                capture("merge-choice-150")
                controller.rename(id, "Второе имя")
                render()
                click("profile_merge")
                assertEquals("Второе имя", store.load().profiles.single().name)
                click("profile_save")
                node("profile_conflict")
                assertTrue(node("profile_merge").config.contains(SemanticsProperties.Disabled))
                click("profile_merge_NAME_LIBRARY")
                click("profile_merge")
                assertNull(tagged("profile_conflict"))
                assertEquals(0, closed)
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Второе имя", saved.name)
                assertEquals("FULL_VPN", saved.modeOverride)
            }
        }
    }

    @Test fun aNativeKeyHashIsViewableButCannotBeReplacedByALeafPin() {
        val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 0x33 })
        val raw = """{"type":"hysteria2","tag":"main","server":"one.example","server_port":443,
            "password":"PRIVATE","tls":{"enabled":true,"certificate_public_key_sha256":"$encoded"}}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "main", "hysteria2", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 480, 720, 1.5f).use { frame ->
            frame.render()
            assertNull(frame.tagged("profile_set_pin"))
            assertNull(frame.tagged("profile_enable_trust"))
            assertNull(frame.tagged("public_key_0"))
            frame.click("profile_public_keys")
            val digest = frame.node("public_key_0").config[SemanticsProperties.Text].joinToString { it.text }
            assertEquals("33".repeat(32), digest.filter { it.isLetterOrDigit() })
            frame.capture("public-key-150")
            frame.click("public_keys_close")
            assertNull(frame.tagged("public_key_0"))
            assertEquals(raw, frame.store.load().profiles.single().selectedOutbound!!.singBoxJson)
        }
    }

    @Test fun aPinnedServerCanBeInspectedRepairedAndSavedWithoutItsPasswordEnteringTheForm() {
        val hash = "ab".repeat(32)
        val link = "hy2://PRIVATE@one.example?pinSHA256=$hash&insecure=1"
        val draft = requireNotNull(ImportPlan.review(link)?.ready).drafts.single()
        val out = draft.outbounds.single()
        val profile = StoredProfile(
            "id", "Линия", "VLESS",
            listOf(StoredOutbound(out.id, out.tag, out.type, out.singBoxJson)), out.id, dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 434, 690, 1.5f).use { frame ->
            with(frame) {
                render()
                click("profile_set_pin")
                val input = node("profile_pin_digest").config[SemanticsProperties.EditableText].text
                assertEquals(hash, input.replace(" ", "").lowercase())
                assertFalse(nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.any { "PRIVATE" in it.text })
                capture("certificate-150")
                click("profile_clear_pin")
                capture("certificate-remove-150")
                click("profile_cancel_pin")
                click("profile_cancel_pin")
                assertEquals(out.singBoxJson, store.load().profiles.single().selectedOutbound!!.singBoxJson)

                click("profile_set_pin")
                set("profile_pin_digest", "12:zz")
                assertTrue(node("profile_apply_pin").config.contains(SemanticsProperties.Disabled))
                val replacement = "1a".repeat(32)
                set("profile_pin_digest", replacement)
                click("profile_pin_chain")
                click("profile_apply_pin")
                set("profile_sni", "new.example")
                click("profile_save")
                val checked = store.load().profiles.single().selectedOutbound!!.singBoxJson
                assertTrue(replacement in checked && "new.example" in checked && "PRIVATE" in checked)
                assertFalse(hash in checked || "insecure" in checked)
                assertEquals(
                    ServerCertificate.Check.PIN_AND_CHAIN,
                    ServerCertificate.read(checked)?.check
                )
            }
        }
    }

    @Test fun staleApprovalCannotSaveAnOlderDraftAndLargePropertySetsStaySearchable() {
        val raw = """{"type":"socks","tag":"main","server":"127.0.0.1","server_port":4500}"""
        val entries = (1..800).joinToString(",") { """"opt-$it":"hidden-$it"""" }
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "main", "socks", raw)), "o",
            extensionsJson = "{$entries}", dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.EXTENSIONS, 420, 660, 1.5f).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("extension_row_799"))
                click("extension_list")
                set("extension_search", "hidden-800")
                assertNull(tagged("extension_row_799"))
                set("extension_search", "opt-800")
                capture("property-search-150")
                click("extension_row_799")
                set("extension_value", "updated")
                click("extension_apply")
                val stale = node("profile_save").config[SemanticsActions.OnClick].action!!
                back()
                set("profile_name", "")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                stale.invoke()
                render()
                assertEquals(0, closed)
                assertEquals(profile.extensionsJson, store.load().profiles.single().extensionsJson)
                set("profile_name", "Список")
                click("profile_save")
                assertEquals(1, closed)
                val properties = ProfileExtensions.parse(store.load().profiles.single().extensionsJson!!)
                assertEquals(800, properties.size)
                assertEquals("\"updated\"", properties.getValue("opt-800").toString())
                assertEquals("\"hidden-799\"", properties.getValue("opt-799").toString())
            }
        }
    }

    @Test fun grpcChangesAreReversibleAndAConcurrentRenameRequiresReload() {
        val raw = """{"type":"vless","tag":"vpn","server":"node.example","server_port":443,
            "uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true},
            "transport":{"type":"grpc","service_name":"old","idle_timeout":"4m"}}"""
        val profile = StoredProfile(
            "id", "Работа", "VLESS", listOf(StoredOutbound("o", "vpn", "vless", raw)),
            "o", dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("profile_path"))
                assertNull(tagged("profile_transport_mode"))
                node("profile_fingerprint")
                set("profile_sni", "https://example.net/")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                assertEquals(raw, store.load().profiles.single().selectedOutbound!!.singBoxJson)
                set("profile_sni", "example.net")
                set("profile_service", "Updated")
                capture("grpc")
                back()
                click("profile_changes")
                click("profile_restore_SNI")
                assertNull(tagged("profile_restore_SNI"))
                node("profile_restore_SERVICE")
                click("profile_open_config-preview")
                assertNull(tagged("profile_full_json"))
                click("profile_copy_json")
                click("profile_cancel_copy")
                assertNull(tagged("profile_full_json"))
                click("profile_reveal_json")
                val full = node("profile_full_json").config[SemanticsProperties.Text].joinToString { it.text }
                assertTrue(full.contains("Updated"))
                assertFalse(full.contains("clash_api"))
                assertFalse(full.contains("external_controller"))
                click("profile_reveal_json")
                back()
                controller.rename("id", "Из библиотеки")
                render()
                click("profile_save")
                node("profile_conflict")
                click("profile_keep_draft")
                node("profile_changes")
                assertEquals("Из библиотеки", store.load().profiles.single().name)
                click("profile_save")
                click("profile_reload")
                assertNull(tagged("profile_changes"))
                set("profile_name", "Из редактора")
                click("profile_mode_FULL_VPN")
                click("profile_open_profile-edit")
                set("profile_service", "NewService")
                click("profile_save")
                val saved = store.load().profiles.single()
                assertEquals(1, closed)
                assertEquals("Из редактора", saved.name)
                assertEquals("FULL_VPN", saved.modeOverride)
                val json = saved.selectedOutbound!!.singBoxJson
                assertTrue("NewService" in json && "idle_timeout" in json)
                assertFalse("\"path\"" in json || "server_name" in json)
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun changingAndRecheckingAnExitKeepsTheLastExplicitChoice() {
        library(false, ProfileProperty.SERVER).use { frame ->
            with(frame) {
                render()
                set("profile_service", "Primary")
                set("profile_sni", "invalid:/")
                choose(2, "filter-150")
                assertNull(tagged("profile_service"))
                set("profile_path", "/backup")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                click("profile_problem")
                capture("check-inactive-150")
                click("profile_inactive_cancel")
                node("profile_path")
                assertEquals("o1", store.load().profiles.single().selectedOutboundId)
                click("profile_problem")
                click("profile_inactive_select")
                node("profile_service")
                set("profile_sni", "valid.example")
                choose(2)
                back()
                click("profile_changes")
                click("profile_other_exits")
                capture("other-exits-150")
                click("profile_undo_1_SNI")
                assertNull(tagged("profile_undo_1_SNI"))
                node("profile_undo_1_SERVICE")
                click("profile_other_close")
                click("profile_open_dns-editor")
                click("profile_dns_PROFILE")
                click("profile_dns_cancel")
                assertTrue(node("profile_dns_TUNNEL").config[SemanticsProperties.Selected])
                click("profile_dns_PROFILE")
                click("profile_dns_confirm")
                click("dns_inherit_0")
                click("dns_secure_0")
                set("dns_tls_name_0", "new.example")
                set("dns_path_0", "/custom-dns")
                back()
                click("profile_cancel")
                capture("discard-150")
                click("profile_stay")
                assertEquals(0, closed)
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals("o2", saved.selectedOutboundId)
                assertEquals(Fixture.rows.map { it.id }, saved.outbounds.map { it.id })
                assertTrue("Primary" in saved.outbounds.first().singBoxJson)
                assertFalse("valid.example" in saved.outbounds.first().singBoxJson)
                assertTrue("/backup" in saved.outbounds[1].singBoxJson)
                assertEquals(Fixture.rows.last().singBoxJson, saved.outbounds.last().singBoxJson)
                val dns = saved.dnsJson.orEmpty()
                assertTrue("/custom-dns" in dns && "new.example" in dns && "PRIVATE" in dns && "9443" !in dns)
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun openANewIndependentCopyWithoutChangingTheConnectionSource() {
        library(true).use { frame ->
            with(frame) {
                render()
                val oldAction = node("cfg-subscription-copy").config[SemanticsActions.OnClick].action!!
                click("cfg-subscription-copy")
                awaitReceipt()
                assertEquals(0, closed)
                val state = store.load()
                val copy = state.profiles.single { it.id != profile.id }
                assertNull(copy.groupId)
                assertNull(copy.subscriptionUrl)
                assertEquals(profile.id, state.selectedProfileId)
                assertTrue(node("cfg-subscription-copy").config.contains(SemanticsProperties.Disabled))
                oldAction.invoke()
                render()
                assertEquals(2, store.load().profiles.size)
                capture("provider-copy-150")
                click("message_action")
                assertNull(tagged("cfg-subscription-copy"))
                set("profile_name", "Свой выход")
                click("profile_save")
                val result = store.load()
                assertEquals(1, closed)
                assertEquals(profile.id, result.selectedProfileId)
                assertEquals(profile, result.profiles.single { it.id == profile.id })
                assertEquals(copy.copy(name = "Свой выход"), result.profiles.single { it.id == copy.id })
                assertEquals(TunnelStatus.STOPPED, controller.tunnel.state.value.status)
            }
        }
    }

    @Test fun aCommittedCopyIsAvailableEvenBeforeTheParentLibraryRedraws(): Unit = library(true).use { frame ->
        with(frame) {
            holdLibrary()
            click("cfg-subscription-copy")
            awaitReceipt()
            assertEquals(2, store.load().profiles.size)
            assertFalse(
                nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .any { "Копия больше недоступна" in it.text }
            )
            node("message_action")
        }
    }

    @Test fun aDelayedCloseCannotDismissTheNextReceipt(): Unit = library(true).use { frame ->
        with(frame) {
            render()
            click("cfg-subscription-copy")
            awaitReceipt()
            val oldClose = node("message_close").config[SemanticsActions.OnClick].action!!
            click("message_close")
            click("cfg-subscription-copy")
            awaitReceipt()
            assertEquals(3, store.load().profiles.size)
            oldClose.invoke()
            render()
            node("message_action")
        }
    }

    @Test fun oldReceiptCannotReplaceANewDraftOrCreateExtraCopies() {
        library(true).use { frame ->
            with(frame) {
                render()
                click("cfg-subscription-copy")
                awaitReceipt()
                val oldOpen = node("message_action").config[SemanticsActions.OnClick].action!!
                click("message_close")
                assertNull(tagged("message_action"))
                oldOpen.invoke()
                render()
                node("cfg-subscription-copy")
                choose(2)
                oldOpen.invoke()
                render()
                click("profile_save")
                val result = store.load()
                assertEquals(2, result.profiles.size)
                assertEquals(profile.copy(selectedOutboundId = "o2"), result.profiles.single { it.id == profile.id })
            }
        }
    }

    @Test fun theProviderKeepsItsRowsAndCredentialsAndOnlyTheLocalChoiceChanges() {
        library(true).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("profile_open_profile-edit"))
                assertNull(tagged("profile_save"))
                choose(120)
                capture("provider-pending-150")
                assertTrue(node("cfg-subscription-copy").config.contains(SemanticsProperties.Disabled))
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals(profile.copy(selectedOutboundId = "o120"), saved)
                assertNull(controller.duplicateReviewedProfile(profile))
                assertEquals(1, store.load().profiles.size)
                val newId = requireNotNull(controller.duplicateReviewedProfile(saved))
                val copy = store.load().profiles.single { it.id != profile.id }
                assertEquals(newId, copy.id)
                assertNull(copy.subscriptionUrl)
                assertEquals(saved.selectedOutbound!!.singBoxJson, copy.selectedOutbound!!.singBoxJson)
            }
        }
    }

    @Test fun changingDnsPolicyNeverDropsTheListWithoutConfirmation() = library(false, ProfileProperty.DNS).use { frame ->
        with(frame) {
            render()
            click("profile_dns_PROFILE")
            click("profile_dns_confirm")
            click("dns_add_server")
            set("host_address", "other.example")
            click("profile_dns_TUNNEL")
            capture("confirm-policy-150")
            click("profile_dns_stay")
            node("dns_type_-1")
            click("profile_dns_UNDERLAY")
            click("profile_dns_revert")
            assertNull(tagged("dns_type_-1"))
            assertEquals("TUNNEL", store.load().profiles.single().dnsPolicy)
            click("profile_save")
            assertEquals(1, closed)
            val stored = store.load().profiles.single()
            assertEquals("UNDERLAY", stored.dnsPolicy)
            assertEquals(profile.dnsJson, stored.dnsJson)
        }
    }

    @Test fun repairingAStaleDnsReferenceLeavesPreciseProviderTimeoutsIntactUntilSave() {
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Группа", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = Fixture.damagedDnsGroup, dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 440, 780, 1.3f).use { frame ->
            with(frame) {
                fun reveal(index: Int) {
                    assertTrue(node("dns_group_body").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                    render()
                }
                render()
                click("dns_edit_group_1")
                assertTrue(node("dns_group_apply").config.contains(SemanticsProperties.Disabled))
                reveal(1)
                capture("group-repair")
                click("dns_group_repair")
                reveal(6)
                click("dns_group_times")
                reveal(7)
                click("dns_group_errors_edit")
                val field = nodes().single { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("После ошибки") == true }
                assertEquals("65", field.config[SemanticsProperties.EditableText].text)
                assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("45")))
                render()
                reveal(8)
                click("dns_group_wins_edit")
                capture("group-duration")
                click("dns_group_apply")
                assertEquals(profile.dnsJson, store.load().profiles.single().dnsJson)
                click("profile_save")
                assertEquals(1, closed)
                val stored = store.load().profiles.single().dnsJson!!
                val group = DnsDraft.read(stored).last().group!!
                assertEquals(listOf("secure"), group.members)
                assertEquals("45s", group.errorTtl)
                assertEquals("750ms", group.winTtl)
                assertTrue(stored.contains("extra"))
            }
        }
    }

    @Test fun dnsGroupSearchAndEditingWorkAcrossLargeDirectories() {
        val records = (1..200).joinToString(",") {
            """{"type":"udp","tag":"row-$it","server":"192.0.2.$it"}"""
        }
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = """{"servers":[$records],"final":"row-1"}""", dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 420, 690, 1.5f).use { frame ->
            with(frame) {
                fun reveal(index: Int) {
                    assertTrue(node("dns_group_body").config[SemanticsActions.ScrollToIndex].action!!.invoke(index))
                    render()
                }
                render()
                click("dns_add_group")
                click("dns_group_mode")
                click("dns_group_mode_option_2")
                capture("group-150")
                reveal(2)
                set("dns_group_search", "row-200")
                capture("group-match-150")
                click("dns_member_199")
                set("dns_group_search", "row-106")
                click("dns_member_105")
                click("dns_group_apply")
                click("dns_edit_group_-1")
                reveal(2)
                set("dns_group_search", "row-106")
                click("dns_member_105")
                click("dns_group_cancel")
                click("profile_save")
                assertEquals(1, closed)
                val rows = DnsDraft.read(store.load().profiles.single().dnsJson)
                assertEquals(201, rows.size)
                assertEquals("row-1", rows.single { it.primary }.tag)
                assertEquals("parallel", rows.last().group!!.mode)
                assertEquals(listOf("row-200", "row-106"), rows.last().group!!.members)
                assertEquals(2, rows.count { it.referenced })
            }
        }
    }

    @Test fun largeDnsDirectoryUsesAnIndependentSearchAndKeepsTheOriginalWhenOpeningRows() {
        val records = (1..200).joinToString(",") {
            """{"type":"udp","tag":"row-$it","server":"192.0.2.$it"}"""
        }
        val raw = """{"type":"socks","tag":"edge","server":"127.0.0.1","server_port":444}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "socks", raw)), "o",
            dnsJson = """{"servers":[$records],"final":"row-1"}""", dnsPolicy = "PROFILE"
        )
        Frame(profile, ProfileProperty.DNS, 460, 750, 1.5f).use { frame ->
            with(frame) {
                render()
                assertNull(tagged("dns_type_199"))
                click("dns_catalogue")
                set("dns_search", "row-200")
                capture("dns-list-150")
                click("dns_pick_199")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                click("dns_type_199")
                click("dns_type_199_tls")
                click("dns_secure_199")
                set("dns_tls_name_199", "dns.example")
                click("dns_primary_199")
                click("dns_remove_199")
                capture("dns-remove-150")
                click("dns_remove_cancel")
                back()
                click("profile_open_config-preview")
                click("profile_reveal_json")
                assertNull(tagged("profile_full_json"))
                set("profile_json_query", "192.0.2.200")
                val deadline = System.nanoTime() + 8_000_000_000L
                while (tagged("profile_json_fragment_0") == null && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                    render()
                }
                val snippet = node("profile_json_fragment_0").config[SemanticsProperties.Text].joinToString { it.text }
                assertTrue("192.0.2.200" in snippet)
                capture("json-match-150")
                click("profile_json_copy_all")
                click("profile_cancel_copy")
                assertNull(tagged("profile_json_fragment_0"))
                click("profile_save")
                assertEquals(1, closed)
                val rows = DnsDraft.read(store.load().profiles.single().dnsJson)
                assertEquals(200, rows.size)
                assertEquals("row-200", rows.single { it.primary }.tag)
                assertEquals("dns.example", rows.last().tlsName)
                assertEquals("tls", rows.last().type)
                assertEquals("udp", rows.first().type)
            }
        }
    }

    @Test fun theEditorKeepsTheOriginalClientSettingsWhenTheUserChoosesOrdinaryTls() {
        val raw = """{"type":"trojan","tag":"edge","server":"127.0.0.1","server_port":444,
            "password":"PRIVATE","tls":{"enabled":true,"utls":{"enabled":true,"fingerprint":"chrome","future":1}}}"""
        val profile = StoredProfile(
            "id", "Выход", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "trojan", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 520, 960).use { frame ->
            with(frame) {
                render()
                click("profile_fingerprint")
                click("profile_fingerprint_native")
                node("profile_utls_status")
                capture("native-tls-125")
                click("profile_save")
                val stored = store.load().profiles.single().selectedOutbound!!.singBoxJson
                val tls = Json.parseToJsonElement(stored).jsonObject.getValue("tls").jsonObject
                assertEquals(JsonPrimitive(true), tls["enabled"])
                assertNull(tls["insecure"])
                val client = tls.getValue("utls").jsonObject
                assertEquals(JsonPrimitive(false), client["enabled"])
                assertEquals(JsonPrimitive("chrome"), client["fingerprint"])
                assertEquals(JsonPrimitive(1), client["future"])
            }
        }
    }

    @Test fun disabledTlsAndRequiredClientAreHonestAboutWhichFieldsWillApply() {
        fun profile(tls: String) = StoredProfile(
            "id", "Выход", "JSON_PASTE",
            listOf(
                StoredOutbound(
                    "o", "edge", "vless",
                    """{"type":"vless","tag":"edge","server":"node.example","server_port":443,
                       "uuid":"00000000-0000-4000-8000-000000000000","tls":$tls}"""
                )
            ),
            "o", dnsPolicy = "TUNNEL"
        )
        val off = """{"enabled":false,"server_name":"inactive.example"}"""
        Frame(profile(off), ProfileProperty.SERVER).use { frame ->
            frame.render()
            frame.node("profile_tls_inactive")
            assertNull(frame.tagged("profile_fingerprint"))
            assertNull(frame.tagged("profile_sni"))
        }
        val required = """{"enabled":true,"reality":{"enabled":true},"utls":{"enabled":false,"fingerprint":"chrome"}}"""
        Frame(profile(required), ProfileProperty.SERVER, 520, 960).use { frame ->
            frame.render()
            frame.node("profile_utls_status")
            frame.capture("tls-required-125")
            frame.click("profile_fingerprint")
            frame.node("profile_fingerprint_option_0")
            assertNull(frame.tagged("profile_fingerprint_native"))
        }
    }

    @Test fun aLegacyModeCanBePickedAgainAndPropertiesAreTyped() {
        val raw = """{"type":"vless","tag":"edge","server":"127.0.0.1","server_port":444,"tls":{"enabled":true,
            "utls":{"enabled":true,"fingerprint":"from-source"}},"transport":{"type":"xhttp","mode":"legacy","path":"/ok"},
            "uuid":"00000000-0000-4000-8000-000000000000"}"""
        val profile = StoredProfile(
            "id", "Список", "JSON_PASTE", listOf(StoredOutbound("o", "edge", "vless", raw)), "o",
            dnsPolicy = "TUNNEL"
        )
        Frame(profile, ProfileProperty.SERVER, 480, 720, 1.5f).use { frame ->
            with(frame) {
                render()
                click("profile_fingerprint")
                click("profile_fingerprint_option_2")
                click("profile_fingerprint")
                click("profile_fingerprint_option_" + TlsHandshake.CHOICES.size)
                click("profile_transport_mode")
                click("profile_transport_mode_option_1")
                click("profile_transport_mode")
                click("profile_transport_mode_option_5")
                assertTrue(node("profile_save").config.contains(SemanticsProperties.Disabled))
                back()
                click("profile_open_extensions")
                click("extension_add")
                set("extension_name", "ready")
                click("extension_FLAG")
                click("extension_flag_true")
                capture("flag-150")
                click("extension_apply")
                click("extension_add")
                set("extension_name", "limit")
                click("extension_NUMBER")
                set("extension_value", "12,5")
                assertTrue(node("extension_apply").config.contains(SemanticsProperties.Disabled))
                set("extension_value", "12.5")
                click("extension_apply")
                click("profile_save")
                assertEquals(1, closed)
                val saved = store.load().profiles.single()
                assertEquals(raw, saved.selectedOutbound!!.singBoxJson)
                assertEquals("""{"ready":true,"limit":12.5}""", saved.extensionsJson)
            }
        }
    }

    @Test fun aMissingSelectionStillHasAnExitFromTheEditor() {
        val bad = StoredProfile("bad", "Пустая кассета", "JSON_PASTE", emptyList(), "missing")
        Frame(bad, ProfileProperty.DETAILS, 420, 620, 1.5f).use { frame ->
            with(frame) {
                render()
                node("profile_missing")
                capture("missing-150")
                click("profile_close_missing")
                assertEquals(1, closed)
            }
        }
    }
}
