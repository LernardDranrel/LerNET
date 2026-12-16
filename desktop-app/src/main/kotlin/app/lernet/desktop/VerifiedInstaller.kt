package app.lernet.desktop

import app.lernet.config.net.AppTraffic
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.ReleaseAsset
import app.lernet.config.update.ReleaseUpdates
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** One explicit hand-off. A dismissed card or failed check owns only its own temporary file. */
internal class VerifiedInstaller private constructor(internal val file: Path, private val asset: ReleaseAsset) : AutoCloseable {
    private val claimed = AtomicBoolean()

    override fun close() {
        if (claimed.compareAndSet(false, true)) removeTemporaryFile()
    }

    private fun removeTemporaryFile() {
        runCatching { Files.deleteIfExists(file) }
        runCatching { Files.deleteIfExists(file.parent) }
    }

    fun handOff(launch: (Path) -> Unit) {
        check(claimed.compareAndSet(false, true)) { "Этот файл уже закрыт" }
        try {
            check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == asset.size)
            Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                DesktopUpdates.copyVerified(input, OutputStream.nullOutputStream(), asset.size, checkNotNull(asset.sha256))
                launch(file)
            }
        } catch (failure: Exception) {
            removeTemporaryFile()
            throw failure
        }
    }

    companion object {
        private val hosts = setOf(
            "release-assets.githubusercontent.com", "objects.githubusercontent.com",
            "github-releases.githubusercontent.com"
        )
        private val redirects = setOf(301, 302, 303, 307, 308)

        internal fun approvedRedirect(next: HttpUrl) =
            next.isHttps && next.port == 443 && next.host in hosts && next.username.isEmpty() &&
                next.password.isEmpty() && next.fragment == null && next.encodedPath.length > 1

        /** The response digest belongs to this release and file. Redirect destinations are checked before dialing. */
        internal fun receive(
            release: ClientRelease,
            base: OkHttpClient,
            binding: AppTraffic.Binding,
            track: (Call) -> Unit = {},
            progress: (Int) -> Unit = {}
        ): VerifiedInstaller {
            val asset = requireNotNull(release.windowsInstaller()) { "Для выпуска нет проверяемого установщика" }
            require(release.pageUrl == "${ReleaseUpdates.RELEASES}/tag/v${release.version}")
            val client = binding.client(base.newBuilder().followRedirects(false).followSslRedirects(false).build())
            var request = Request.Builder().url(asset.url).build()
            repeat(4) {
                binding.requireCurrent()
                val call = client.newCall(request)
                track(call)
                call.execute().use { reply ->
                    binding.requireCurrent()
                    if (reply.code in redirects) {
                        val target = reply.header("Location")?.let(request.url::resolve)
                        check(target != null && approvedRedirect(target)) { "Неожиданный адрес скачивания. Откройте релиз на GitHub." }
                        request = Request.Builder().url(target).build()
                        return@repeat
                    }
                    check(reply.code == 200) { "Не удалось скачать установщик. GitHub ответил HTTP ${reply.code}." }
                    val body = requireNotNull(reply.body)
                    check(body.contentLength() < 0 || body.contentLength() == asset.size) { "Размер установщика изменился." }
                    val folder = Files.createTempDirectory("LerNET-update-")
                    val pending = VerifiedInstaller(folder.resolve(asset.name), asset)
                    try {
                        Files.newOutputStream(
                            pending.file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS
                        ).use { output ->
                            body.byteStream().use { input ->
                                DesktopUpdates.copyVerified(
                                    input, output, asset.size, requireNotNull(asset.sha256),
                                    checkPath = binding::requireCurrent, progress = progress
                                )
                            }
                        }
                        binding.requireCurrent()
                        return pending
                    } catch (failure: Exception) {
                        pending.close()
                        throw failure
                    }
                }
            }
            error("Слишком много перенаправлений. Откройте релиз на GitHub.")
        }

        suspend fun download(release: ClientRelease, progress: (Int) -> Unit): VerifiedInstaller {
            val path = AppTraffic.bind()
            val active = AtomicReference<Call?>(null)
            var waiting: VerifiedInstaller? = null
            try {
                withContext(Dispatchers.IO) {
                    suspendCancellableCoroutine<Unit> { result ->
                        result.invokeOnCancellation { active.get()?.cancel() }
                        result.resumeWith(
                            runCatching {
                                val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
                                    .readTimeout(45, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()
                                waiting = receive(release, client, path, track = {
                                    active.set(it)
                                    if (!result.isActive) throw CancellationException()
                                }, progress = progress)
                            }
                        )
                    }
                }
                return checkNotNull(waiting).also { waiting = null }
            } finally {
                waiting?.close()
            }
        }
    }
}
