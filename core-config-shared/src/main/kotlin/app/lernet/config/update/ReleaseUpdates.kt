package app.lernet.config.update

import app.lernet.config.net.AppTraffic
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

data class ReleaseAsset(val name: String, val url: String, val size: Long, val sha256: String?)
data class ClientRelease(val version: String, val pageUrl: String, val notes: String, val assets: List<ReleaseAsset>) {
    fun windowsInstaller() = assets.singleOrNull { it.name == "LerNET-$version-install.exe" }
        ?.takeIf { ReleaseUpdates.installerAllowed(version, it) }
}

/** Shared release contract for both clients; no credentials or device report are sent. */
object ReleaseUpdates {
    const val RELEASES = "https://github.com/LernardDranrel/LerNET/releases"
    const val API = "https://api.github.com/repos/LernardDranrel/LerNET/releases/latest"
    private val json = Json { ignoreUnknownKeys = true }
    class RateLimited : IOException()
    private val sha = Regex("[a-fA-F0-9]{64}")
    private val safeName = Regex("[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)*")
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()

    fun versionParts(version: String): List<Int>? = version.removePrefix("v")
        .takeIf { it.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) }
        ?.split('.')?.map { it.toIntOrNull() ?: return null }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = versionParts(candidate) ?: return false
        val b = versionParts(current) ?: return false
        for (index in a.indices) if (a[index] != b[index]) return a[index] > b[index]
        return false
    }

    fun installerAllowed(version: String, asset: ReleaseAsset): Boolean =
        versionParts(version) != null &&
            !version.startsWith("v") &&
            asset.name == "LerNET-$version-install.exe" &&
            asset.url == "$RELEASES/download/v$version/${asset.name}" &&
            asset.size in 1L..600_000_000L &&
            asset.sha256?.matches(sha) == true

    fun parse(payload: String): ClientRelease {
        val root = json.parseToJsonElement(payload).jsonObject
        require(
            root["draft"] == JsonPrimitive(false) &&
                root["prerelease"] == JsonPrimitive(false)
        ) { "Релиз ещё не опубликован или является предварительным" }
        val tag = root["tag_name"]?.jsonPrimitive?.content.orEmpty()
        require(tag.length <= 34 && tag.startsWith('v') && versionParts(tag) != null) { "Неизвестный формат версии релиза" }
        val version = tag.removePrefix("v")
        val page = "$RELEASES/tag/$tag"
        require(root["html_url"]?.jsonPrimitive?.content == page) { "Неожиданный адрес релиза" }
        val prefix = "$RELEASES/download/$tag/"
        val assets = root["assets"]?.jsonArray.orEmpty().mapNotNull { element ->
            val item = element.jsonObject
            val name = item["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val url = item["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val size = item["size"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (name.length > 200 ||
                !safeName.matches(name) ||
                url != prefix + name ||
                size !in 1..600_000_000 ||
                item["state"]?.jsonPrimitive?.content != "uploaded"
            ) {
                return@mapNotNull null
            }
            val digest = item["digest"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("sha256:") }
                ?.removePrefix("sha256:")?.takeIf { it.matches(sha) }?.lowercase()
            ReleaseAsset(name, url, size, digest)
        }
        return ClientRelease(version, page, root["body"]?.jsonPrimitive?.contentOrNull.orEmpty().take(6000), assets)
    }

    suspend fun latest(binding: AppTraffic.Binding = AppTraffic.bind()): ClientRelease {
        val request = Request.Builder().url(API).header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2026-03-10").header("User-Agent", "LerNET-update-check").build()
        return execute(binding.client(http).newCall(request), binding)
    }

    internal suspend fun execute(call: Call, binding: AppTraffic.Binding): ClientRelease =
        binding.read(call) { response ->
            if (response.code == 403 || response.code == 429) throw RateLimited()
            check(response.code == 200) { "Не удалось получить релиз" }
            val body = requireNotNull(response.body) { "GitHub не передал данные релиза" }
            val payload = body.byteStream().use { stream ->
                readBounded(stream, 1_000_000, binding::requireCurrent).toString(Charsets.UTF_8)
            }
            binding.requireCurrent()
            parse(payload)
        }

    internal fun readBounded(input: InputStream, limit: Int, checkPath: () -> Unit = {}): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            checkPath()
            val count = input.read(buffer)
            if (count < 0) break
            check(output.size() + count <= limit) { "Ответ GitHub слишком большой" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
