package app.lernet.engine.net

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import org.junit.Test

class LocalGeoIpTest {
    private val indexFile = File("src/main/assets/hop-geoip.idx")

    @Test
    fun bundledNetworkOriginHasARealSnapshotForBothFamiliesAndNoPlaceholders() {
        val lookup = LocalAsn { File("src/main/assets", LocalAsn.FILE_NAME).inputStream() }
        val networks = lookup.lookup(
            listOf("2001:4860:4860::8888", "192.168.10.1", "8.8.8.8", "8.8.8.8", "1.1.1.1", "203.0.113.1", "example.org")
        )
        assertThat(networks.mapValues { it.value.number })
            .containsExactly("1.1.1.1", 13335, "8.8.8.8", 15169, "2001:4860:4860::8888", 15169)
        // A public IP with a private origin number in this snapshot must not be assigned a provider.
        assertThat(lookup.find("41.60.30.0")).isNull()
        assertThat(lookup.find("59.101.13.0")).isNull()
        assertThat(networks.getValue("8.8.8.8").label).contains("GOOGLE")
        assertThat(networks.getValue("8.8.8.8").source).isEqualTo("IPtoASN · 01.11.2026")
    }

    @Test
    fun bundledIndexMatchesPublicCountriesFromRoutingSets() {
        val lookup = LocalGeoIp { indexFile.inputStream() }
        assertThat(lookup.country("77.88.8.8")).isEqualTo("RU")
        assertThat(lookup.country("8.8.8.8")).isEqualTo("US")
        assertThat(lookup.country("1.1.1.1")).isEqualTo("AU")
        assertThat(lookup.country("2001:4860:4860::8888")).isEqualTo("US")
    }

    @Test
    fun privateAndNonLiteralAddressesStayUnknownWithoutOpeningIndex() {
        val lookup = LocalGeoIp { error("Index must not be opened") }
        assertThat(lookup.country("192.168.1.1")).isNull()
        assertThat(lookup.country("100.64.1.1")).isNull()
        assertThat(lookup.country("vpn.example")).isNull()
        assertThat(lookup.country("1.2.3.999")).isNull()
    }

    @Test
    fun invalidIndexIsRejected() {
        val lookup = LocalGeoIp { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
        val failure = runCatching { lookup.country("8.8.8.8") }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
    }
}
