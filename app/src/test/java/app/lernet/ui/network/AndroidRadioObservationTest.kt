package app.lernet.ui.network

import app.lernet.engine.net.observation.SourceState
import app.lernet.routing.ConnectionNetworkFacts
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AndroidRadioObservationTest {
    private val wifi = AndroidRadio(wifi = true, rssiDbm = -62, frequencyMhz = 5180, linkSpeedMbps = 433, metered = false)

    @Test fun withoutLocationTheNameIsHiddenHonestlyAndTheButtonIsOffered() {
        val source = AndroidRadioText.source(wifi, 7)
        val row = source.rows.single()
        assertThat(row.fields["Имя сети"]).isEqualTo(AndroidRadioText.NAME_NEEDS_PERMISSION)
        assertThat(row.fields["Сигнал"]).isEqualTo("-62 дБм · хороший")
        assertThat(row.fields["Частота"]).isEqualTo("5180 МГц · 5 ГГц")
        assertThat(source.complete).isFalse()
        assertThat(AndroidRadioText.needsPermission(source)).isTrue()
    }

    @Test fun grantedLocationShowsTheNameAndNoButton() {
        val source = AndroidRadioText.source(wifi.copy(ssid = "Home", locationGranted = true), 7)
        assertThat(source.rows.single().fields["Имя сети"]).isEqualTo("Home")
        assertThat(source.complete).isTrue()
        assertThat(AndroidRadioText.needsPermission(source)).isFalse()
    }

    @Test fun locationSwitchedOffIsNotAPermissionProblem() {
        val source = AndroidRadioText.source(wifi.copy(locationGranted = true, locationOn = false), 7)
        assertThat(source.rows.single().fields["Имя сети"]).isEqualTo(AndroidRadioText.NAME_LOCATION_OFF)
        assertThat(AndroidRadioText.needsPermission(source)).isFalse()
    }

    @Test fun cachedRadioIdentityCannotSurviveMissingAccessInANewSnapshot() {
        for (radio in listOf(
            wifi.copy(ssid = "previous-office"),
            wifi.copy(ssid = "previous-office", locationGranted = true, locationOn = false),
            AndroidRadio(wifi = false, cellular = true, operator = "prior-carrier", signalLevel = 4, radioType = "LTE"),
        )) {
            val result = AndroidRadioText.source(radio, 7)
            assertThat(result.complete).isFalse()
            assertThat(result.rows.toString()).doesNotContain("previous-office")
            assertThat(result.rows.toString()).doesNotContain("prior-carrier")
            assertThat(result.rows.toString()).doesNotContain("4 из 4")
            assertThat(result.rows.toString()).doesNotContain("LTE")
        }
    }

    @Test fun cellularNeverClaimsAGenerationItDidNotAskFor() {
        val source = AndroidRadioText.source(
            AndroidRadio(wifi = false, cellular = true, operator = "Оператор", metered = true, roaming = false),
            7
        )
        val row = source.rows.single()
        assertThat(row.title).isEqualTo("Мобильная сеть")
        assertThat(row.fields["Роуминг"]).isEqualTo("Нет")
        assertThat(row.fields["Тип передачи данных"]).contains("Скрыто")
        assertThat(row.fields["Оператор"]).doesNotContain("Оператор")
        assertThat(AndroidRadioText.needsPhone(source)).isTrue()
        assertThat(source.complete).isFalse()
        assertThat(source.detail).contains("состоянию телефона")
    }

    @Test fun onlyConfirmedDataSubscriptionHasRadioReadingsAndNoDeviceIdentifierIsExported() {
        val facts = ConnectionNetworkFacts("cellular", subscription = "local:53")
        assertThat(radioSubscription(false, true, facts, 53)).isNull()
        assertThat(radioSubscription(true, false, facts, 53)).isNull()
        assertThat(radioSubscription(true, true, facts, 54)).isNull()
        assertThat(radioSubscription(true, true, facts.copy(subscription = ""), null)).isNull()
        assertThat(radioSubscription(true, true, facts.copy(transport = "wifi"), 53)).isNull()
        assertThat(radioSubscription(true, true, facts, null)).isEqualTo(53)
        assertThat(radioSubscription(true, true, facts.copy(subscription = ""), 53)).isEqualTo(53)
        assertThat(radioTechnology(0)).isNull()
        assertThat(radioTechnology(13)).isEqualTo("LTE")
        assertThat(radioTechnology(20)).contains("NR")
        val radio = AndroidRadio(
            wifi = false, cellular = true, phoneGranted = true, radioType = "LTE",
            operator = "Тест", signalLevel = 3, physicalInterface = "rmnet2"
        )
        val source = AndroidRadioText.source(radio, 7)
        val fields = source.rows.single().fields
        assertThat(fields["Тип передачи данных"]).isEqualTo("LTE")
        assertThat(fields["Сигнал"]).isEqualTo("3 из 4")
        assertThat(fields["Интерфейс"]).isEqualTo("rmnet2")
        assertThat(fields.values.joinToString()).doesNotContain("local:53")
        assertThat(AndroidRadioText.needsPhone(source)).isFalse()
        assertThat(source.complete).isTrue()
        val withheld = AndroidRadioText.source(radio.copy(radioType = null, signalLevel = 0), 8)
        assertThat(withheld.complete).isFalse()
        assertThat(AndroidRadioText.needsPhone(withheld)).isFalse()
        assertThat(withheld.rows.single().fields["Сигнал"]).isEqualTo("Не передан")
    }

    @Test fun noNetworkIsEmptyNotHealthy() {
        val source = AndroidRadioText.source(AndroidRadio(wifi = false), 7)
        assertThat(source.state).isEqualTo(SourceState.EMPTY)
        assertThat(source.complete).isTrue()
        assertThat(source.rows).isEmpty()
    }

    @Test fun bandsAndSignalWords() {
        assertThat(AndroidRadioText.band(2437)).isEqualTo("2,4 ГГц")
        assertThat(AndroidRadioText.band(6115)).isEqualTo("6 ГГц")
        assertThat(AndroidRadioText.signalWord(-50)).isEqualTo("отличный")
        assertThat(AndroidRadioText.signalWord(-80)).isEqualTo("слабый")
    }

    @Test fun collectorPutsTheRadioSourceBeforeVpnAndSurvivesItsFailure() {
        val ok = AndroidNetworkCollector(radioReader = { wifi }) { emptyList() }.collect { 5 }
        val ids = ok.sources.map { it.id }
        assertThat(ids.indexOf("wlan")).isLessThan(ids.indexOf("vpn"))
        val denied = AndroidNetworkCollector(radioReader = { throw SecurityException("secret-detail") }) { emptyList() }.collect { 5 }
        val wlan = denied.sources.single { it.id == "wlan" }
        assertThat(wlan.state).isEqualTo(SourceState.ACCESS_DENIED)
        assertThat(wlan.detail).doesNotContain("secret-detail")
        assertThat(AndroidNetworkCollector { emptyList() }.collect { 5 }.sources.none { it.id == "wlan" }).isTrue()
    }
}
