package app.lernet.desktop

import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SettingsPlatform
import app.lernet.ui.controls.SettingsTrail
import app.lernet.ui.controls.settingHits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun aLabelFromTheCurrentPlatformCanLeadToItsPanelWithoutIndexingASettingValue() {
        val label = "Данные для входа в прокси"
        val labels = mapOf(SettingPanel.PROXY to listOf(label))
        val hit = settingHits(label, SettingsPlatform.ANDROID, labels).single()
        assertEquals(SettingPanel.PROXY, hit.panel)
        assertEquals(label, hit.matches)
        assertEquals("Программы через VPN", SettingPanel.APPS.titleFor(SettingsPlatform.WINDOWS))
        assertEquals("Приложения через VPN", SettingPanel.APPS.titleFor(SettingsPlatform.ANDROID))
        assertTrue(settingHits("fixture-password", SettingsPlatform.ANDROID, labels).isEmpty())
    }

    @Test fun onlyOfferOptionsThatExistOnTheRunningPlatform() {
        assertTrue(SettingPanel.RECOVERY in find("пауза", SettingsPlatform.ANDROID))
        assertEquals(listOf(SettingPanel.RECOVERY), find("пауза"))
        assertTrue(find("пауза без трафика").isEmpty())
        assertTrue(SettingPanel.PROTECTION in find("ДНС"))
        assertFalse(SettingPanel.PROTECTION in find("ДНС", SettingsPlatform.ANDROID))
        assertTrue(SettingPanel.RECOVERY in find("проверочный URL"))
        assertEquals(listOf(SettingPanel.RECOVERY), find("проверочный URL", SettingsPlatform.ANDROID))
        assertEquals(listOf(SettingPanel.RECOVERY), find("адрес проверка HTTPS"))
        assertEquals(listOf(SettingPanel.LOGGING), find("загрузки копии", SettingsPlatform.ANDROID))
        assertTrue(find("загрузки копии").isEmpty())
        assertEquals(listOf(SettingPanel.LOGGING), find("сохранить журнал"))
        assertEquals(listOf(SettingPanel.INTEGRATION), find("перезагрузка", SettingsPlatform.ANDROID))
        assertTrue(find("перезагрузка").isEmpty())
        assertEquals(listOf(SettingPanel.INTEGRATION), find("при входе в систему"))
    }

    @Test fun relatedPanelsRememberTheirPositionDoNotLoopAndRecoverAfterRecreation() {
        val path = SettingsTrail()
        path.open(SettingPanel.UPDATES, 410)
        path.open(SettingPanel.LOGGING, 135)
        path.open(SettingPanel.RECOVERY, 90)
        path.open(SettingPanel.LOGGING, 400)
        val restored = SettingsTrail.restore(path.encode())
        assertEquals(SettingPanel.LOGGING, restored.panel)
        assertEquals(90, restored.offset)
        assertEquals(SettingPanel.UPDATES, restored.previous)
        restored.back()
        assertEquals(SettingPanel.UPDATES, restored.panel)
        assertEquals(135, restored.offset)
        restored.back()
        restored.back()
        assertNull(restored.panel)
        assertEquals(410, restored.offset)
        assertEquals(SettingPanel.UPDATES, restored.returnTo)
        assertNull(SettingsTrail.restore(listOf("missing:100")).panel)
    }
}
