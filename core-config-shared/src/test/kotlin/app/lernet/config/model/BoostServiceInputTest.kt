package app.lernet.config.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostServiceInputTest {
    private val video = "video.example"
    private val watch = requireNotNull(BoostService.draft("video", "Видео", video, ""))
    private fun inspect(domains: String = video, address: String = "", name: String = "") =
        BoostService.review("test", name, domains, address)

    @Test fun oneDomainCanProvideTheLabelAndSecureAddressWhileAnImportedServiceKeepsItsOwnIdentity() {
        val simple = requireNotNull(inspect("VIDEO.Example. video.example, video.example").service)
        assertEquals(BoostService("test", video, listOf(video), "https://video.example/"), simple)
        assertTrue(simple.valid())
        assertNull(BoostService.draft("test", "", video, ""))
        assertEquals(BoostInputProblem.REQUIRED, inspect(" ").problem)
        assertEquals(BoostInputProblem.NAME, inspect(name = "n".repeat(81)).problem)
        assertEquals(BoostInputProblem.NAME, inspect(name = "Bad\u0000name").problem)
        assertEquals(BoostInputProblem.TOO_LONG, inspect(".".repeat(4097)).problem)
        assertEquals(BoostInputProblem.TOO_MANY, inspect((1..25).joinToString(",") { "domain$it.example" }).problem)
        assertEquals(
            BoostInputProblem.DUPLICATE,
            BoostService.review("test", "", "VIDEO.EXAMPLE.", "", listOf(watch)).problem
        )
        assertEquals(watch, BoostService.review("video", "Видео", video, "", listOf(watch)).service)
    }

    @Test fun urlAndHumanDomainNormalizeToOneHostWithoutAccidentallySavingAPastedPath() {
        val original = "https://ПРИМЕР.рф/watch?not-saved=private#token"
        val paste = inspect(original)
        assertNull(paste.service)
        assertEquals(BoostInputProblem.DOMAIN, paste.problem)
        assertEquals("xn--e1afmkfd.xn--p1ai", paste.pastedHost)
        val linked = requireNotNull(inspect("пример.рф", "https://КИНО.пример.РФ:443/путь").service)
        assertTrue(linked.probeUrl.startsWith("https://xn--"))
        assertTrue(linked.probeUrl.endsWith(".xn--e1afmkfd.xn--p1ai:443/%D0%BF%D1%83%D1%82%D1%8C"))
        assertTrue(linked.valid())
        assertFalse(linked.toString().contains("xn--"))
        assertNull(inspect("https://login:password@video.example/").pastedHost)
        assertNull(inspect("https://пример.рф/ video.example").pastedHost)
        assertEquals(
            "https://video.example/",
            inspect(requireNotNull(inspect("https://video.example/watch?x=5").pastedHost)).service?.probeUrl
        )
    }

    @Test fun aProbeMustBelongToThisServiceWithoutCredentialsOrUnexpectedQuery() {
        for (invalid in listOf(
            "http://video.example", "//video.example", "https://x@video.example", "https://:443",
            "https://video.example:80", "https://video.example:", "https://video.example:443:443",
            "https://video.example/?", "https://video.example/#id", "https://login%40video.example/",
            "https://user@поддомен.video.example/"
        )) {
            assertEquals(invalid, BoostInputProblem.ADDRESS, inspect(address = invalid).problem)
        }
        for (other in listOf("https://notvideo.example/", "https://video.example.wrong/")) {
            assertEquals(BoostInputProblem.FOREIGN, inspect(address = other).problem)
        }
        assertEquals(BoostInputProblem.ADDRESS_SIZE, inspect(address = "https://video.example/" + "ю".repeat(120)).problem)
        assertNull(inspect("192.0.2.1").service)
        assertNull(inspect("*.example.org").service)
        assertTrue(requireNotNull(inspect(address = "https://cdn.video.example/status").service).valid())
    }

    @Test fun removingLastManualServiceDoesNotSilentlyEnableDiscovery() {
        val manual = FolderBoost(enabled = true, services = listOf(watch))
        val disabled = manual.withoutService(watch.id)
        assertFalse(disabled.enabled)
        assertTrue(disabled.services.isEmpty())
        val roundtrip = FolderConnection.decode(FolderConnection(boost = disabled).encode())
        assertFalse(roundtrip.boost.enabled)
        assertTrue(manual.copy(discoverOtherDomains = true).withoutService(watch.id).enabled)
        assertSame(manual, manual.withoutService("missing"))
        assertEquals(
            manual,
            manual.copy(
                services = listOf(
                    watch,
                    watch.copy(
                        id = "b", domains = listOf("b.example"),
                        probeUrl = "https://b.example/"
                    )
                )
            ).withoutService("b")
        )
    }
}
