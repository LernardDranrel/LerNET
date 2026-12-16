package app.lernet.desktop

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ProfileSource
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.subscription.SubscriptionChanged
import app.lernet.config.subscription.SubscriptionOrigin
import app.lernet.config.subscription.SubscriptionRefresh
import app.lernet.desktop.protection.SimpleTunnelGuard
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopSubscriptionsTest {
    private val url = "https://sub.example/s"
    private fun out(id: String, server: String, uuid: String = "u1") =
        StoredOutbound(id, "proxy", "vless", """{"type":"vless","tag":"proxy","server":"$server","server_port":443,"uuid":"$uuid"}""")
    private fun profile(id: String, name: String, server: String, group: String? = "g") =
        StoredProfile(
            id,
            name,
            "SUBSCRIPTION",
            listOf(out("o-$id", server)),
            "o-$id",
            groupId = group,
            subscriptionUrl = url,
            dnsPolicy = "TUNNEL"
        )
    private fun draft(name: String, server: String, uuid: String = "u1"): ImportedProfileDraft {
        val o = NormalizedOutbound(
            "n-$name",
            "proxy",
            "vless",
            """{"type":"vless","tag":"proxy","server":"$server","server_port":443,"uuid":"$uuid"}"""
        )
        return ImportedProfileDraft(name, ProfileSource.SUBSCRIPTION, listOf(o), o.id, url)
    }

    @Test fun providerDnsIsRefreshedWithoutChangingLocalChoiceOrReusingAnIdOnSecondInsert() {
        val remote = draft("DE", "de.example").copy(dnsJson = """{"final":"old"}""")
        val first = DesktopSubscriptions.install(StoredState(defaultDnsPolicy = "PROFILE"), listOf(remote, remote), url, emptyMap())
        assertEquals(2, first.state.profiles.map { it.selectedOutboundId }.distinct().size)
        val newer = remote.copy(dnsJson = """{"final":"new"}""")
        val changed = DesktopSubscriptions.install(first.state, listOf(newer, newer), url, emptyMap())
        assertEquals(first.state.profiles.map { it.selectedOutboundId }, changed.state.profiles.map { it.selectedOutboundId })
        assertTrue(changed.state.profiles.all { it.dnsPolicy == "PROFILE" && it.dnsJson == newer.dnsJson })
        val removed = DesktopSubscriptions.install(
            changed.state, listOf(draft("DE", "de.example"), draft("DE", "de.example")),
            url, emptyMap()
        )
        assertTrue(removed.state.profiles.all { it.dnsJson == null })
    }

    @Test fun aDeletedSubscriptionCannotBeRecreatedByItsLateAnswer() {
        val saved = StoredState(profiles = listOf(profile("a", "DE", "de.example")))
        val plan = SubscriptionRefresh.plan(DesktopSubscriptions.configs(saved, url), listOf(draft("FI", "fi.example")), emptyMap())
        val removed = saved.copy(profiles = emptyList())
        val result = runCatching { DesktopSubscriptions.apply(removed, url, plan) }
        assertTrue(result.exceptionOrNull() is SubscriptionChanged)
        assertTrue(removed.profiles.isEmpty())
    }

    @Test fun anExplicitLocalChoiceSurvivesTheNextProviderReorder() {
        val store = DesktopStore(Files.createTempDirectory("lernet-exit-choice"))
        val a = StoredOutbound("A", "A", "socks", """{"type":"socks","tag":"A","server":"127.0.0.1","server_port":4441}""")
        val b = StoredOutbound("B", "B", "socks", """{"type":"socks","tag":"B","server":"127.0.0.1","server_port":4442}""")
        val row = StoredProfile(
            "pool", "Мост", "SUBSCRIPTION", listOf(a, b), a.id,
            subscriptionUrl = url, dnsPolicy = "TUNNEL"
        )
        store.save(StoredState(profiles = listOf(row), mode = "PROXY", crashGuard = false))
        DesktopController(
            store,
            SimpleTunnelGuard(
                { error("No firewall") }, { error("No adapters") }, { error("No DHCP") }
            ),
            runtime = WindowsRuntime(readDiagnostics = { CoreDiagnostics() }),
            checks = WindowsLinkChecks(networkSignature = { "fixture" }, physicalConnected = { true }),
        ).use { controller ->
            val baseline = controller.state.value.saved
            val start = baseline.profiles.single()
            val choice = start.copy(selectedOutboundId = "B")
            val chosen = controller.assembly.previewDraft(baseline, choice)
            val original = controller.assembly.previewDraft(baseline, start)
            assertEquals(ProfileWrite.SAVED, controller.library.saveEditedProfile(start, choice, chosen))
            assertEquals(ProfileWrite.PROFILE_CHANGED, controller.library.saveEditedProfile(start, start, original))
            val current = store.load()
            assertEquals("B", current.profiles.single().selectedOutboundId)
            val updated = DesktopSubscriptions.install(
                current,
                listOf(
                    ImportedProfileDraft(
                        row.name, ProfileSource.SUBSCRIPTION, listOf(b.model(), a.model()), b.id, url
                    )
                ),
                url, emptyMap()
            )
            val saved = updated.state.profiles.single()
            assertEquals(listOf("B", "A"), saved.outbounds.map { it.id })
            assertEquals("B", saved.selectedOutboundId)
            assertTrue(controller.assembly.preview(saved.id).json.contains("4442"))
            assertTrue(!controller.assembly.preview(saved.id).json.contains("4441"))
        }
    }

    @Test
    fun refreshKeepsSelectionAndFolderAndAddsIntoTheSameFolder() {
        val saved = StoredState(
            profiles = listOf(
                profile("a", "DE", "de.example"),
                profile("b", "NL", "nl.example"),
                profile("mine", "Мой", "my.example", group = null).copy(subscriptionUrl = null)
            ),
            groups = listOf(StoredGroup("g", "Подписка")),
            selectedProfileId = "a",
            defaultDnsPolicy = "UNDERLAY",
        )
        val configs = DesktopSubscriptions.configs(saved, url)
        val origins = configs.associate {
            it.id to SubscriptionOrigin(it.name, SubscriptionRefresh.hashOf(it.outbounds))
        }
        val plan = SubscriptionRefresh.plan(configs, listOf(draft("DE", "de.example", "u2"), draft("FI", "fi.example")), origins)
        val (next, added) = DesktopSubscriptions.apply(saved, url, plan)
        assertEquals("a", next.selectedProfileId)
        val de = next.profiles.first { it.id == "a" }
        assertEquals("o-a", de.selectedOutboundId)
        assertTrue(de.outbounds.single().singBoxJson.contains("u2"))
        assertEquals(listOf("a", "mine") + added, next.profiles.map { it.id })
        val fi = next.profiles.first { it.id == added.single() }
        assertEquals("g", fi.groupId)
        assertEquals(url, fi.subscriptionUrl)
        assertEquals("UNDERLAY", fi.dnsPolicy)
        assertEquals(url, next.groups.single().subscriptionUrl)
    }

    @Test
    fun goneConfigIsRemovedEvenWhenItHasRules() {
        val saved = StoredState(
            profiles = listOf(profile("a", "DE", "de.example"), profile("b", "NL", "nl.example")),
            groups = listOf(StoredGroup("g", "Подписка", subscriptionUrl = url)),
            rules = listOf(StoredRule("r", "b", sortIndex = 0)),
        )
        val configs = DesktopSubscriptions.configs(saved, url)
        val plan = SubscriptionRefresh.plan(configs, listOf(draft("DE", "de.example")), emptyMap())
        val (next, _) = DesktopSubscriptions.apply(saved, url, plan)
        assertEquals(listOf("a"), next.profiles.map { it.id })
        assertEquals(listOf("a"), next.profiles.filter { it.groupId == "g" }.map { it.id })
    }

    @Test
    fun ungroupedSubscriptionBecomesItsOwnFolder() {
        val saved = StoredState(profiles = listOf(profile("a", "DE", "de.example", group = null)))
        val next = DesktopSubscriptions.adoptAll(saved)
        val folder = next.groups.single()
        assertEquals(url, folder.subscriptionUrl)
        assertEquals("Подписка · sub.example", folder.name)
        assertEquals(folder.id, next.profiles.single().groupId)
    }

    @Test
    fun duplicateIsTheUsersOwnConfig() {
        val dir = Files.createTempDirectory("lernet-dup")
        val store = DesktopStore(dir)
        store.save(StoredState(profiles = listOf(profile("a", "DE", "de.example", group = null))))
        DesktopController(store).use { controller ->
            controller.library.duplicateProfile("a")
            val copy = controller.state.value.saved.profiles.first { it.id != "a" }
            assertNull(copy.subscriptionUrl)
            assertNull(copy.groupId)
        }
    }
}
