package app.lernet

import app.lernet.config.db.GroupEntity
import app.lernet.config.db.OutboundEntity
import app.lernet.config.db.ProfileEntity
import app.lernet.ui.config.ConfigEditorIntent
import app.lernet.ui.home.HomeIntent
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.importcfg.ImportIntent
import org.junit.Assert.assertFalse
import org.junit.Test

class AndroidDescriptionTest {
    @Test fun anIntentOrEntityInAnExceptionCannotUnfoldSubscriptionInput() {
        val link = "https://updates.example/sub/PRIVATE-LINK"
        val body = """{"password":"PRIVATE-PASSWORD"}"""
        val profile = ProfileEntity("p", "PRIVATE-NAME", 0, 0, "VLESS", "o", link, null, extensionsJson = body)
        val outbound = OutboundEntity("o", "p", "exit", "socks", body)
        val group = GroupEntity("g", "PRIVATE-FOLDER", subscriptionUrl = link)
        val home = HomeUiState(skippedRules = listOf("PRIVATE-APP"))
        for (item in listOf(
            profile, outbound, group, home, HomeIntent.RefreshSubscription(link),
            ConfigEditorIntent.Extensions(body), ConfigEditorIntent.Path("/PRIVATE-PATH"),
            ImportIntent.SetInput(link, true), ImportIntent.SetInput(body, false),
        )) {
            assertFalse(item.javaClass.simpleName, item.toString().contains("PRIVATE"))
        }
    }
}
