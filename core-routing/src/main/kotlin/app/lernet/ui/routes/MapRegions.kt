package app.lernet.ui.routes

import java.util.Locale

data class MapRegion(val code: String, val flag: Int, val latitude: Float?, val longitude: Float?)

object MapRegions {
    val all: Map<String, MapRegion> by lazy {
        requireNotNull(javaClass.getResourceAsStream("/map-regions.tsv")).bufferedReader().useLines { rows ->
            rows.map { row ->
                val cell = row.split('\t')
                MapRegion(cell[0], cell[1].toInt(), cell.getOrNull(2)?.toFloat(), cell.getOrNull(3)?.toFloat())
            }.associateBy { it.code }
        }
    }

    private val names by lazy {
        CountryNames.all.flatMap { region ->
            listOf(region.nameRu, region.nameEn).filter { it.length > 2 }.map { name ->
                name.lowercase(Locale.ROOT) to region.code.uppercase(Locale.ROOT)
            }
        }.toMap()
    }
    private val words = Regex("[\\p{L}]+")
    private val flag = Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}")

    /** A library label, never an input to automatic routing or country failover. */
    fun labelCountry(name: String): String? {
        val emoji = flag.find(name)?.value
        if (emoji != null) {
            val code = emoji.codePoints().toArray().map { ('A'.code + it - 0x1f1e6).toChar() }.joinToString("")
            if (code in all) return code
        }
        val tokens = words.findAll(name).map { it.value }.toList()
        val candidates = buildSet {
            for (i in tokens.indices) {
                val token = tokens[i]
                if (token.length == 2 && token == token.uppercase(Locale.ROOT) && token in all) add(token)
                for (end in i + 1..minOf(i + 6, tokens.size)) {
                    names[tokens.subList(i, end).joinToString(" ").lowercase(Locale.ROOT)]?.let(::add)
                }
            }
        }
        return candidates.singleOrNull()
    }
}
