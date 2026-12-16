package app.lernet.config.transfer

import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.policy.PolicyWorkspaceCodec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveReviewTest {
    private val url = "https://subscriptions.example/access/SENSITIVE"
    private val exit = TransferOutbound("out", "private", "socks", """{"server":"hidden.example","tag":"private","password":"SENSITIVE"}""")
    private val profile = TransferProfile("p1", "secret", "SUBSCRIPTION", listOf(exit), "out", subscriptionUrl = url)
    private val group = TransferGroup(
        "g", "SENSITIVE", listOf("p1"), true, subscriptionUrl = url,
        connection = FolderConnection(boost = FolderBoost(enabled = true))
    )
    private val bundle = TransferBundle(
        scope = "all", groups = listOf(group), profiles = listOf(profile), rules = emptyList(),
        selectedProfileId = "p1", selectedFolderId = "g"
    )

    @Test fun archiveNamesKeepWholeCharactersAndTheExtensionWithoutLeakingASubscription() {
        val settings = ArchiveOptions(templates = false, subscriptions = false)
        fun name(folder: String?, options: ArchiveOptions = settings) =
            ArchiveContents(folder, 1, 2, 1, 1, 0).fileName(options)
        val stem = "я".repeat(39)
        assertEquals("LerNET-$stem📼.lernet.json", name("$stem📼 дальше"))
        assertEquals("LerNET-$stem.lernet.json", name("${stem}е\u0308 ещё"))
        assertEquals("LerNET-База_1___2.лер.lernet.json", name(" База/1\\:\u202e2.лер... "))
        assertEquals("LerNET-тест_.lernet.json", name("тест\uD83D"))
        for (sensitive in listOf(url, "password=secret", "...", "  ", "Профили vless://user@server.test")) {
            assertEquals("LerNET-папка.lernet.json", name(sensitive))
        }
        assertEquals("LerNET-library.lernet.json", name(null))
        assertEquals("LerNET-all.lernet.json", name(null, settings.copy(templates = true)))
    }

    @Test fun anArchiveChoiceCannotIncludeAWorkspaceWithDifferentSecretsOrAGroupScope() {
        val settings = ArchiveOptions(templates = true, subscriptions = false)
        val workspace = PolicyMigration.migrate(bundle)
        val single = bundle.copy(scope = "group")
        val other = workspace.copy(legacy = bundle.copy(profiles = listOf(profile.copy(subscriptionUrl = null))))
        assertTrue(runCatching { settings.encode(bundle, other) }.isFailure)
        assertTrue(runCatching { settings.encode(single, workspace.copy(legacy = single)) }.isFailure)
        assertTrue(runCatching { settings.encode(bundle) }.isFailure)
        assertTrue(runCatching { settings.copy(templates = false).encode(bundle, workspace) }.isFailure)
        val raw = settings.encode(bundle, workspace)
        assertTrue(url !in raw)
        val copy = PolicyWorkspaceCodec.decode(raw)
        assertEquals(workspace.saved, copy.saved)
        assertEquals(exit, copy.legacy.profiles.single().outbounds.single())
        assertTrue(copy.legacy.subscriptionAddresses().isEmpty())
        assertEquals(group.connection, copy.legacy.groups.single().connection)
    }

    @Test fun noSecretsInSummaryAndCopiesCannotTakeOverAnExistingSubscription() {
        val installed = NormalizedOutbound("local", "else", "socks", """{"password":"SENSITIVE","server":"hidden.example"}""")
        val second = profile.copy(id = "p2", subscriptionUrl = "http://other.example/secret")
        val raw = TransferCodec.encode(bundle.copy(profiles = listOf(profile, second)))
        val review = ArchiveReview.read(raw, listOf(installed), setOf(url))
        assertEquals(2, review.matchingExits)
        assertEquals(1, review.repeatedExits)
        assertEquals(1, review.boosted)
        assertEquals(1, review.availableSubscriptions)
        assertEquals(1, review.alreadyLinked)
        assertEquals(1, review.unencrypted)
        assertTrue(review.hasFolderSelection)
        assertTrue(listOf("SENSITIVE", "hidden.example", "secret", "http").none { it in review.toString() })
        assertTrue(review.accepted(false).subscriptionAddresses().isEmpty())
        val restored = TransferCodec.decode(review.acceptedText(true))
        assertNull(restored.groups.single().subscriptionUrl)
        assertNull(restored.profiles.first().subscriptionUrl)
        assertEquals(second.subscriptionUrl, restored.profiles.last().subscriptionUrl)
        assertEquals(group.profileIds, restored.groups.single().profileIds)
        assertEquals(bundle.copy(profiles = listOf(profile, second)), review.accepted(true, replace = true))
    }

    @Test fun invalidMarkerDamagedJsonAndUnsupportedSettingsFailBeforeReview() {
        fun rejected(raw: String) = assertThrows(IllegalArgumentException::class.java) {
            ArchiveReview.read(raw, emptyList(), emptySet())
        }
        val raw = TransferCodec.encode(bundle)
        assertEquals(1, ArchiveReview.read("\uFEFF$raw", emptyList(), emptySet()).profiles)
        rejected(raw.replace("\"format\"", "\"missing\""))
        rejected(raw.replace("\"version\"", "\"missing\""))
        val unsafe = Json { encodeDefaults = true }
        for (invalid in listOf(
            profile.copy(dnsJson = "[]"), profile.copy(extensionsJson = "{"),
            profile.copy(outbounds = listOf(exit.copy(singBoxJson = "null"))),
            profile.copy(outbounds = listOf(exit.copy(type = ""))),
            profile.copy(subscriptionUrl = "file:///not-a-feed"),
        )) {
            rejected(unsafe.encodeToString(bundle.copy(profiles = listOf(invalid))))
        }
        val badService = BoostService("svc", "service", listOf("host.example"), "http://host.example/")
        val badPolicy = group.connection.copy(boost = FolderBoost(true, services = listOf(badService)))
        rejected(unsafe.encodeToString(bundle.copy(groups = listOf(group.copy(connection = badPolicy)))))
    }

    @Test fun emptyLibraryKeepsSelectionAndLargeUtf8InputIsRejectedEvenWithShorterCharCount() {
        val review = ArchiveReview.read(TransferCodec.encode(bundle), emptyList(), emptySet())
        assertFalse(review.empty)
        assertFalse(review.hasLibrary)
        assertEquals(bundle, review.accepted(true))
        assertEquals(bundle.selectedProfileId, review.accepted(false).selectedProfileId)
        val oversized = TransferCodec.encode(bundle).replace("secret", "Я".repeat(10_000_000))
        assertTrue(oversized.length < 20_000_000)
        val failure = assertThrows(IllegalArgumentException::class.java) { TransferCodec.decode(oversized) }
        assertTrue(failure.message.orEmpty().contains("20 МБ"))
    }
}
