package app.lernet.engine.net

import app.lernet.ui.routes.isPublicTraceAddress
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAsnTest {
    private fun data(write: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().apply {
        DataOutputStream(this).use(write)
    }.toByteArray()

    private fun address(ip: String) = InetAddress.getByName(ip).address

    private class Chunk(val directory: ByteArray, val content: ByteArray)

    private fun page(start: String, end: String, number: Int, label: String, pointer: Int? = null): Chunk {
        val first = address(start)
        val raw = data {
            write(first)
            write(address(end))
            writeInt(pointer ?: (first.size * 2 + 4))
            writeInt(number)
            val bytes = label.toByteArray()
            writeShort(bytes.size)
            write(bytes)
        }
        val packed = ByteArrayOutputStream().apply { DeflaterOutputStream(this).use { it.write(raw) } }.toByteArray()
        val entry = data {
            write(first)
            writeInt(1)
            writeInt(raw.size)
            writeInt(packed.size)
        }
        return Chunk(entry, packed)
    }

    private fun fixture(pointer: Int? = null): ByteArray {
        val pages = listOf(
            page("8.8.8.2", "8.8.8.9", 64496, "Пример сети", pointer),
            page("8.8.8.11", "8.8.8.13", 64497, ""),
            page("2001:4860::1", "2001:4860::ff", 65536, "Example")
        )
        val header = data {
            writeBytes("LNA1")
            writeInt(20261003)
            writeInt(2)
            writeInt(1)
            writeInt(pages.sumOf { it.content.size })
            write(ByteArray(32))
        }
        val table = data { pages.forEach { write(it.directory) } }
        return data {
            write(header)
            writeInt(CRC32().apply { update(header + table) }.value.toInt())
            write(table)
            pages.forEach { write(it.content) }
        }
    }

    @Test fun lookupIncludesBothEndsSkipsHolesAndReusesIndexAndPages() {
        var opened = 0
        var closed = 0
        val fixture = fixture()
        val directory = LocalAsn {
            opened++
            object : ByteArrayInputStream(fixture) {
                override fun skip(n: Long) = 0L
                override fun close() {
                    closed++
                    super.close()
                }
            }
        }
        val addresses = listOf("2001:4860::ff", "8.8.8.13", "8.8.8.11", "8.8.8.2", "2001:4860::1", "8.8.8.9")
        val missing = listOf("8.8.8.1", "8.8.8.10", "8.8.8.14", "2001:4860::", "2001:4860::100")
        val result = directory.lookup(addresses + missing + addresses)
        assertEquals(addresses.toSet(), result.keys)
        assertEquals("AS64496 · Пример сети", result.getValue("8.8.8.2").label)
        assertEquals("AS64497", result.getValue("8.8.8.13").label)
        assertEquals("IPtoASN · 03.10.2026", result.getValue("2001:4860::ff").source)
        assertEquals(65536, result.getValue("2001:4860::1").number)
        assertEquals(64496, directory.find("8.8.8.8")?.number)
        missing.forEach { assertNull(directory.find(it)) }
        assertEquals(2, opened)
        assertEquals(opened, closed)
    }

    @Test fun specialAddressesAreNeitherMappedNorEligibleForAnOnlineLookup() {
        val invalid = listOf(
            "vpn.example", "8.8.8.01", "8.8.8.+1", "192.168.3.2", "10.0.0.1", "100.66.0.1", "203.0.113.1",
            "::1", "fe80::a%2", "fe80::a", "::ffff:8.8.8.8", "2001:db8::1", "3fff:fff::1", "2001:2::1",
            "2001::1", "2002:808:808::1", "fc00::1", "2001:4860::1%wlan0", "0123:-3"
        )
        assertTrue(LocalAsn { error("Opened local data unnecessarily") }.lookup(invalid).isEmpty())
        assertTrue(HopReferenceSession.eligible(invalid).isEmpty())
        invalid.forEach { assertFalse(it, isPublicTraceAddress(it)) }
        assertTrue(isPublicTraceAddress("2001:4860:4860::8888"))
        assertTrue(isPublicTraceAddress("3fff:1000::1"))
    }

    @Test fun damagedDirectoriesAndIncompleteCompressedPagesAreRejected() {
        val original = fixture()
        val broken = listOf(
            original.copyOf(31),
            original.clone().apply { this[0] = 0 },
            original.clone().apply { this[8] = 127 },
            original.clone().apply { this[60] = 10 },
            original.copyOf(original.size - 2),
            original.clone().apply { this[lastIndex] = (last().toInt() xor 2).toByte() },
            fixture(Int.MAX_VALUE)
        )
        broken.forEach { bytes ->
            val lookup = LocalAsn { ByteArrayInputStream(bytes) }
            val error = runCatching { lookup.lookup(listOf("8.8.8.8", "2001:4860::1")) }.exceptionOrNull()
            assertTrue("Unexpected result: $error", error is IOException)
        }
    }
}
