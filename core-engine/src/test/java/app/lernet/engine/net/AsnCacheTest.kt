package app.lernet.engine.net

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test

/** Reads the actual directory packaged for Android. No DNS resolver or other external data source. */
class AsnCacheTest {
    private val file = File("src/main/assets", LocalAsn.FILE_NAME)

    @Test fun anUnknownHolderLeavesOnlyTheNumberForTheEntireRange() {
        val lookup = LocalAsn { file.inputStream() }
        for (ip in listOf("138.59.68.0", "138.59.71.255")) {
            val result = requireNotNull(lookup.find(ip))
            assertThat(result.number).isEqualTo(11835)
            assertThat(result.description).isNull()
            assertThat(result.label).isEqualTo("AS11835")
        }
    }

    @Test fun theOriginDoesNotReplaceTheCountryOrAnAbsentName() {
        val geo = LocalGeoIp { File("src/main/assets/hop-geoip.idx").inputStream() }
        val origin = requireNotNull(LocalAsn { file.inputStream() }.find("8.8.8.8"))
        val fact = AsnFact(geo.country("8.8.8.8"), origin.number, origin.description)
        assertThat(fact).isEqualTo(AsnFact("US", 15169, "GOOGLE - Google LLC"))
        assertThat(HopPath.asnLabel(fact.asn, fact.org)).contains("Google LLC")
        assertThat(HopPath.asnLabel(null, null)).isNull()
    }

    @Test fun aCacheHitOnAnotherAddressInTheSamePageDoesNotReadTheAssetAgain() {
        var opens = 0
        val lookup = LocalAsn {
            opens++
            file.inputStream()
        }
        assertThat(lookup.find("8.8.8.1")?.number).isEqualTo(15169)
        assertThat(opens).isEqualTo(2)
        assertThat(lookup.find("8.8.8.254")?.number).isEqualTo(15169)
        assertThat(opens).isEqualTo(2)
    }

    @Test fun aDualStackPathSkipsInterveningPagesEvenInReverseOrder() {
        var reads = 0
        var opened = 0
        var closed = 0
        var skipped = 0L
        val lookup = LocalAsn {
            opened++
            object : FilterInputStream(file.inputStream()) {
                override fun read(): Int = super.read().also { if (it >= 0) reads++ }
                override fun read(bytes: ByteArray, off: Int, len: Int): Int =
                    super.read(bytes, off, len).also { if (it > 0) reads += it }
                override fun skip(count: Long): Long = super.skip(count).also { skipped += it }
                override fun close() {
                    closed++
                    super.close()
                }
            }
        }
        val addresses = listOf("2606:4700:4700::1111", "2001:4860:4860::8888", "8.8.8.8", "1.1.1.1")
        val results = lookup.lookup(addresses + addresses.reversed())
        assertThat(addresses.map { results[it]?.number }).containsExactly(13335, 15169, 15169, 13335).inOrder()
        assertThat(opened).isEqualTo(2)
        assertThat(closed).isEqualTo(opened)
        assertThat(reads).isLessThan(512 * 1024)
        assertThat(skipped).isGreaterThan(file.length() / 2)
    }

    @Test fun aLongPathEvictsOldPagesButKeepsTheLatestOneAvailable() {
        var opens = 0
        val index = LocalAsn {
            opens++
            file.inputStream()
        }
        val addresses = listOf(
            "1.0.0.0", "37.221.0.0", "46.191.183.0", "66.198.240.0", "82.138.8.128",
            "94.25.144.0", "103.209.91.0", "122.155.86.0", "148.74.208.0", "165.12.214.0",
            "181.119.0.0", "187.189.143.0", "194.0.230.0", "200.46.25.0", "206.248.32.0"
        )
        val results = index.lookup(addresses)
        assertThat(results.keys).containsExactlyElementsIn(addresses)
        val reads = opens
        assertThat(index.find(addresses.last())?.number).isEqualTo(results.getValue(addresses.last()).number)
        assertThat(opens).isEqualTo(reads)
        assertThat(index.find(addresses.first())?.number).isEqualTo(results.getValue(addresses.first()).number)
        assertThat(opens).isEqualTo(reads + 1)
    }

    @Test fun unavailableDirectoryCanBeOpenedAgainAndNeverFallsBackToARequest() {
        var attempts = 0
        val lookup = LocalAsn {
            if (++attempts == 1) throw IOException("offline snapshot unavailable")
            file.inputStream()
        }
        assertThat(runCatching { lookup.find("8.8.8.8") }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(lookup.find("8.8.8.8")?.number).isEqualTo(15169)
        assertThat(attempts).isEqualTo(3)
    }

    @Test fun aTruncatedPageIsNotRetainedBetweenAttempts() {
        var opens = 0
        val lookup = LocalAsn {
            if (++opens == 2) ByteArrayInputStream(ByteArray(20)) else file.inputStream()
        }
        assertThat(runCatching { lookup.find("1.1.1.1") }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(lookup.find("1.1.1.1")?.number).isEqualTo(13335)
        assertThat(opens).isEqualTo(3)
    }

    @Test fun parallelUsersShareOnlyTheDirectoryAndTheirLocalPages() {
        val opens = AtomicInteger()
        val lookup = LocalAsn {
            opens.incrementAndGet()
            file.inputStream()
        }
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(4)
        try {
            val results = List(12) {
                workers.submit<Int?> {
                    check(start.await(2, TimeUnit.SECONDS))
                    lookup.find("2001:4860:4860::8888")?.number
                }
            }
            start.countDown()
            results.forEach { assertThat(it.get(5, TimeUnit.SECONDS)).isEqualTo(15169) }
            assertThat(opens.get()).isEqualTo(2)
        } finally {
            workers.shutdownNow()
        }
    }
}
