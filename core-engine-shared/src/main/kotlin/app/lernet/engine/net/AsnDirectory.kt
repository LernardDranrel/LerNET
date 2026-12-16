package app.lernet.engine.net

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.time.DateTimeException
import java.time.LocalDate
import java.util.zip.CRC32

/** A directory of independently compressed ranges. The lookup never needs to expand the entire snapshot. */
internal class AsnDirectory private constructor(
    val date: LocalDate,
    private val ipv4: List<Page>,
    private val ipv6: List<Page>,
) {
    class Page(
        val first: ByteArray,
        val offset: Long,
        val rows: Int,
        val unpacked: Int,
        val packed: Int,
    )

    fun page(address: ByteArray): Page? {
        val pages = if (address.size == 4) ipv4 else ipv6
        var low = 0
        var high = pages.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (compareAddress(address, pages[mid].first, 0) < 0) high = mid else low = mid + 1
        }
        return pages.getOrNull(low - 1)
    }

    private class Table(private val input: ByteBuffer, var offset: Long) {
        fun read(width: Int, pages: Int): List<Page> {
            var previous: ByteArray? = null
            return List(pages) {
                val first = ByteArray(width).also { input.get(it) }
                previous?.let { ensureIndex(compareAddress(first, it, 0) > 0) }
                previous = first
                val count = input.int
                val size = input.int
                val compressed = input.int
                ensureIndex(count in 1..1024)
                ensureIndex(size in (count * (2 * width + 4) + 6)..MAX_PAGE)
                ensureIndex(compressed in 1..MAX_PAGE)
                Page(first, offset, count, size, compressed).also { offset += compressed }
            }
        }
    }

    companion object {
        private const val MAGIC = 0x4c4e4131 // LNA1
        private const val HEADER = 52
        private const val MAX_PAGE = 1024 * 1024
        private const val MAX_SIZE = 32 * 1024 * 1024

        fun read(source: DataInputStream): AsnDirectory {
            val header = ByteArray(HEADER).also(source::readFully)
            val fields = ByteBuffer.wrap(header)
            ensureIndex(fields.int == MAGIC)
            val date = snapshotDate(fields.int)
            val v4 = fields.int
            val v6 = fields.int
            val size = fields.int
            // The final 32 bytes hold the SHA-256 of the upstream TSV archive.
            ensureIndex(v4 in 1..4096 && v6 in 1..4096 && size in 1..MAX_SIZE)
            val checksum = source.readInt()
            val directory = ByteArray(16 * v4 + 28 * v6).also(source::readFully)
            val crc = CRC32().apply {
                update(header)
                update(directory)
            }
            ensureIndex(crc.value.toInt() == checksum)
            val base = (HEADER + 4 + directory.size).toLong()
            val table = Table(ByteBuffer.wrap(directory), base)
            val result = AsnDirectory(date, table.read(4, v4), table.read(16, v6))
            ensureIndex(table.offset == base + size)
            return result
        }

        private fun snapshotDate(value: Int): LocalDate = try {
            LocalDate.of(value / 10_000, value / 100 % 100, value % 100)
        } catch (badDate: DateTimeException) {
            throw IOException("Invalid network index date", badDate)
        }
    }
}

internal fun ensureIndex(test: Boolean) {
    if (!test) throw IOException("Invalid network index")
}

internal fun compareAddress(address: ByteArray, bytes: ByteArray, offset: Int): Int {
    for (i in address.indices) {
        val difference = (address[i].toInt() and 255) - (bytes[offset + i].toInt() and 255)
        if (difference != 0) return difference
    }
    return 0
}
