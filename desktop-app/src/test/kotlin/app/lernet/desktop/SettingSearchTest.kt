package app.lernet.desktop

import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsPlatform
import app.lernet.ui.controls.settingHits
import org.junit.Assert.*
import org.junit.Test

class SettingSearchTest {
    private fun find(q: String, os: SettingsPlatform = SettingsPlatform.WINDOWS) = settingHits(q, os).map { it.panel }

    @Test fun everyPanelCanBeFoundAndBlankResets() {
        for (os in SettingsPlatform.entries) {
            assertEquals(SettingPanel.entries, find("  ", os))
            for (p in SettingPanel.entries) assertTrue(p in find(p.title, os))
        }
        assertEquals(listOf(SettingPanel.DEFAULTS), find(" МТУ  туннеля "))
        assertEquals(listOf(SettingPanel.PROXY), find("proxy пароль"))
        assertEquals(listOf(SettingPanel.APPEARANCE), find("размер шрифта"))
        assertEquals(listOf(SettingPanel.LOGGING), find("логи отладка"))
        assertEquals(listOf(SettingPanel.DEFAULTS), find("TLS xhttp"))
        assertTrue(find("___").isEmpty())
        assertTrue(find("ZZZ-not-found").isEmpty())
    }

    @Test fun onlyOfferOptionsThatExistOnTheRunningPlatform() {
        assertTrue(SettingPanel.RECOVERY in find("пауза", SettingsPlatform.ANDROID))
        assertTrue(find("пауза").isEmpty())
        assertTrue(SettingPanel.PROTECTION in find("ДНС"))
        assertFalse(SettingPanel.PROTECTION in find("ДНС", SettingsPlatform.ANDROID))
        assertTrue(SettingPanel.RECOVERY in find("проверочный URL"))
        assertFalse(SettingPanel.RECOVERY in find("проверочный URL", SettingsPlatform.ANDROID))
    }
}
