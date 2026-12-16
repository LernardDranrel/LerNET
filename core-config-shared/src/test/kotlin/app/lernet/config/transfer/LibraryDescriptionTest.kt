package app.lernet.config.transfer

import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.parse.ImportedProfileDraft
import app.lernet.config.subscription.FolderView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDescriptionTest {
    @Test fun anExplicitTransferKeepsCredentialsButIncidentalDescriptionsNeverCarryThem() {
        val link = "https://updates.example/sub/PRIVATE-LINK"
        val body = """{"type":"socks","tag":"exit","username":"PRIVATE-USER","password":"PRIVATE-PASSWORD"}"""
        val outbound = NormalizedOutbound("o", "exit", "socks", body)
        val profile = Profile("p", "PRIVATE-NAME", 0, 0, ProfileSource.VLESS, "o", listOf(outbound), link, null)
        val draft = ImportedProfileDraft(profile.name, profile.source, profile.outbounds, "o", link)
        val group = Group("g", "PRIVATE-GROUP", listOf("p"), subscriptionUrl = link)
        val folder = FolderView(group.id, group.name, group.profileIds, link)
        val stored = TransferOutbound("o", "exit", "socks", body)
        val cassette = TransferProfile("p", profile.name, "VLESS", listOf(stored), "o", subscriptionUrl = link)
        val box = TransferGroup("g", group.name, listOf("p"), subscriptionUrl = link)
        val bundle = TransferBundle(scope = "all", groups = listOf(box), profiles = listOf(cassette), rules = emptyList())
        val access = LocalProxyAccess(2080, "PRIVATE-USER", "PRIVATE-PASSWORD")
        val wire = TransferCodec.encode(bundle)
        assertTrue("explicit export", wire.contains("PRIVATE-PASSWORD"))
        assertTrue("explicit proxy URL", access.url().contains("PRIVATE-USER"))
        assertEquals(bundle, TransferCodec.decode(wire))
        for (item in listOf(access, outbound, profile, draft, group, folder, stored, cassette, box, bundle)) {
            assertFalse(item.javaClass.simpleName, item.toString().contains("PRIVATE"))
        }
    }
}
