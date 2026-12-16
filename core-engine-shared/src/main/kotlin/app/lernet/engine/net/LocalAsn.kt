package app.lernet.engine.net

import app.lernet.ui.routes.publicTraceAddressBytes
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.InflaterInputStream

/** Origin network of an address in a dated public snapshot. It need not be the subscriber's ISP. */
class NetworkOrigin(val number: Int, val description: String?, val date: LocalDate) {
    val label: String get() = listOfNotNull("AS$number", description).joinToString(" · ")
    val source: String get() = "IPtoASN · ${date.format(STAMP)}"

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
    }
}

/** All I/O is local. Resolve a trace in one forward pass and retain only a bounded set of decoded pages. */
class LocalAsn(private val open: () -> InputStream) {
    private val directory by lazy { DataInputStream(open()).use(AsnDirectory::read) }
    private val cache = LinkedHashMap<Long, Block>(8, .75f, true)
    private var retainedBytes = 0

    fun find(ip: String): NetworkOrigin? = lookup(listOf(ip))[ip]

    @Synchronized
    fun lookup(addresses: Collection<String>): Map<String, NetworkOrigin> {
        val queries = addresses.distinct().mapNotNull { ip ->
            val literal = publicTraceAddressBytes(ip) ?: return@mapNotNull null
            val page = directory.page(literal) ?: return@mapNotNull null
            Query(ip, literal, page)
        }.sortedBy { it.page.offset }
        if (queries.isEmpty()) return emptyMap()
        val results = linkedMapOf<String, NetworkOrigin>()
        Reader(open).use { reader ->
            for (query in queries) {
                val page = query.page
                val block = cache[page.offset] ?: load(reader, page)
                val entry = block.find(query.bytes, directory.date)
                if (entry != null) results[query.ip] = entry
            }
        }
        return results
    }

    private fun load(reader: Reader, page: AsnDirectory.Page): Block {
        val block = reader.read(page)
        cache[page.offset] = block
        retainedBytes += block.size
        while (retainedBytes > CACHE_BYTES || cache.size > CACHE_PAGES) {
            val first = cache.entries.iterator()
            retainedBytes -= first.next().value.size
            first.remove()
        }
        return block
    }

    private class Query(val ip: String, val bytes: ByteArray, val page: AsnDirectory.Page)

    private class Reader(private val open: () -> InputStream) : AutoCloseable {
        private var stream: DataInputStream? = null
        private var position = 0L

        fun read(page: AsnDirectory.Page): Block {
            val input = stream ?: DataInputStream(open()).also { stream = it }
            ensureIndex(position <= page.offset)
            while (position < page.offset) {
                val moved = input.skip(page.offset - position)
                if (moved == 0L && input.read() < 0) throw EOFException("Incomplete network index")
                position += moved.coerceAtLeast(1L)
            }
            val packed = ByteArray(page.packed).also(input::readFully)
            position += page.packed
            val bytes = ByteArray(page.unpacked)
            DataInputStream(InflaterInputStream(ByteArrayInputStream(packed))).use { pageData ->
                pageData.readFully(bytes)
                ensureIndex(pageData.read() == -1)
            }
            return Block(page, bytes)
        }

        override fun close() {
            stream?.close()
        }
    }

    private class Block(private val page: AsnDirectory.Page, private val bytes: ByteArray) {
        val size get() = bytes.size
        private val data = ByteBuffer.wrap(bytes)
        private val stride = page.first.size * 2 + 4

        init {
            ensureIndex(compareAddress(page.first, bytes, 0) == 0)
        }

        fun find(address: ByteArray, date: LocalDate): NetworkOrigin? {
            var low = 0
            var high = page.rows - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val offset = mid * stride
                when {
                    compareAddress(address, bytes, offset) < 0 -> high = mid - 1
                    compareAddress(address, bytes, offset + address.size) > 0 -> low = mid + 1
                    else -> return entry(data.getInt(offset + stride - 4), date)
                }
            }
            return null
        }

        private fun entry(offset: Int, date: LocalDate): NetworkOrigin {
            ensureIndex(offset in (page.rows * stride)..(size - 6))
            val asn = data.getInt(offset)
            val length = data.getShort(offset + 4).toInt()
            ensureIndex(asn > 0 && length in 0..512 && offset + 6 + length <= size)
            val label = String(bytes, offset + 6, length, Charsets.UTF_8).takeIf { it.isNotBlank() }
            return NetworkOrigin(asn, label, date)
        }
    }

    companion object {
        const val FILE_NAME = "hop-asn.idx"
        private const val CACHE_BYTES = 1024 * 1024
        private const val CACHE_PAGES = 12
    }
}
