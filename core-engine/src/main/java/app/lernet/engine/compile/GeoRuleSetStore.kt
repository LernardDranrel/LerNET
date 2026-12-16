package app.lernet.engine.compile

import android.content.Context
import app.lernet.config.store.replaceSyncedFile
import app.lernet.routing.GeoRuleSets
import java.io.File
import java.nio.file.Files

/** The UI needs paths. Only native validation, startup and Expert attestation need files. */
object GeoRuleSetStore {
    fun directory(context: Context): String = File(context.filesDir, "rule-set").absolutePath

    private var prepared: String? = null

    /** First use per process on an IO thread. Keep valid sets, including the previous complete file on write failure. */
    @Synchronized
    fun install(context: Context): String {
        val dir = File(directory(context))
        if (prepared == dir.absolutePath && dir.isDirectory) return dir.absolutePath
        Files.createDirectories(dir.toPath())
        GeoRuleSets.bundled.forEach { code ->
            val name = GeoRuleSets.fileName(code)
            val data = context.assets.open("rule-set/$name").use { it.readBytes() }
            check(data.isNotEmpty())
            val target = File(dir, name)
            if (target.length() == data.size.toLong() && target.readBytes().contentEquals(data)) return@forEach
            val tmp = Files.createTempFile(dir.toPath(), ".geo-", ".tmp")
            try {
                Files.write(tmp, data)
                replaceSyncedFile(tmp, target.toPath())
            } finally {
                Files.deleteIfExists(tmp)
            }
        }
        prepared = dir.absolutePath
        return dir.absolutePath
    }

    /** Other local sets (for example live Boost routes) have their own storage lifecycle. */
    fun prepareFor(context: Context, json: String) {
        if ("geoip-" in json && ".srs" in json) install(context)
    }
}
