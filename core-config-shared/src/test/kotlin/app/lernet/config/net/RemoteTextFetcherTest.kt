package app.lernet.config.net

import app.lernet.engine.LoopbackTls
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Test

class RemoteTextFetcherTest {
    @After fun resetRoute() = AppTraffic.set(AppTraffic.Route.Direct)

    @Test fun anEncryptedFeedCannotRedirectTheCredentialToAnUnencryptedSource(): Unit = runBlocking {
        val tls = LoopbackTls()
        MockWebServer().use { clear ->
            MockWebServer().use { secure ->
                secure.useHttps(tls.serverContext.socketFactory, false)
                clear.start()
                secure.start()
                clear.enqueue(MockResponse().setBody("must not be read"))
                val secret = "PRIVATE-NOT-FOR-LOGS"
                val insecure = clear.url("/subscription/$secret").newBuilder().host("127.0.0.1").build()
                secure.enqueue(MockResponse().setResponseCode(307).addHeader("Location", insecure))
                val origin = secure.url("/feed").newBuilder().host("127.0.0.1").build()
                val answer = OkHttpTextFetcher(tls.client().build()).fetch(origin.toString())
                assertThat(clear.requestCount).isEqualTo(0)
                assertThat(secure.requestCount).isEqualTo(1)
                val message = (answer as RemoteTextFetcher.Result.Err).message
                assertThat(message).contains("HTTPS")
                assertThat(message).doesNotContain(secret)
            }
        }
    }

    @Test fun anExplicitHttpFeedCanUpgradeToHttpsAndFollowARelativeLink(): Unit = runBlocking {
        val tls = LoopbackTls()
        MockWebServer().use { clear ->
            MockWebServer().use { secure ->
                secure.useHttps(tls.serverContext.socketFactory, false)
                clear.start()
                secure.start()
                val upgraded = secure.url("/feed").newBuilder().host("127.0.0.1").build()
                clear.enqueue(MockResponse().setResponseCode(301).addHeader("Location", upgraded))
                secure.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/latest"))
                secure.enqueue(MockResponse().setBody("verified").addHeader("Profile-Update-Interval", "24"))
                val answer = OkHttpTextFetcher(tls.client().build()).fetch(clear.url("/start").toString())
                assertThat((answer as RemoteTextFetcher.Result.Ok).body).isEqualTo("verified")
                assertThat(answer.headers["profile-update-interval"]).isEqualTo("24")
                assertThat(secure.requestCount).isEqualTo(2)
                assertThat(clear.requestCount).isEqualTo(1)
            }
        }
    }

    @Test fun redirectsShareOneTimeLimitWithoutRevealingTheAddress(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(307).addHeader("Location", "/asset/PRIVATE")
                    .setHeadersDelay(850, TimeUnit.MILLISECONDS)
            )
            server.enqueue(MockResponse().setBody("late reply").setHeadersDelay(850, TimeUnit.MILLISECONDS))
            val client = OkHttpTextFetcher.defaultClient().newBuilder()
                .callTimeout(1350, TimeUnit.MILLISECONDS).build()
            val response = OkHttpTextFetcher(client).fetch(server.url("/sub/PRIVATE").toString())
            assertThat(response).isEqualTo(RemoteTextFetcher.Result.Err("Время ожидания истекло"))
            assertThat(server.requestCount).isEqualTo(2)
        }
    }

    @Test fun aPreapprovedListenerCannotBeSubstitutedWithADirectClient(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("no"))
            val address = server.url("/PRIVATE").toString()
            AppTraffic.set(AppTraffic.Route.Through(LocalProxyAccess(34523, "app", "secret")))
            val selected = AppTraffic.bind()
            AppTraffic.set(AppTraffic.Route.Direct)
            val read = OkHttpTextFetcher().fetch(address, selected)
            assertThat(read).isEqualTo(RemoteTextFetcher.Result.Err(AppTraffic.PATH_CHANGED))
            assertThat(server.requestCount).isEqualTo(0)
        }
    }

    @Test fun anInterruptedFeedCannotPublishALateResultEvenIfTheSameRouteReturns(): Unit = runBlocking {
        MockWebServer().use { server ->
            val allowReply = CountDownLatch(1)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    allowReply.await(10, TimeUnit.SECONDS)
                    return MockResponse().setBody("stale")
                }
            }
            server.start()
            val job = async(Dispatchers.IO) { OkHttpTextFetcher().fetch(server.url("/old").toString()) }
            try {
                assertThat(server.takeRequest(3, TimeUnit.SECONDS)).isNotNull()
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
                assertThat(withTimeout(3000) { job.await() }).isEqualTo(RemoteTextFetcher.Result.Err(AppTraffic.PATH_CHANGED))
                assertThat(server.requestCount).isEqualTo(1)
            } finally {
                allowReply.countDown()
                job.cancelAndJoin()
            }
        }
    }

    @Test fun aChangingRouteCannotFollowAnAlreadyReceivedRedirect(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/private"))
            server.enqueue(MockResponse().setBody("late"))
            server.start()
            val client = OkHttpTextFetcher.defaultClient().newBuilder()
                .addNetworkInterceptor { chain ->
                    val response = chain.proceed(chain.request())
                    if (response.isRedirect) AppTraffic.set(AppTraffic.Route.Closed)
                    response
                }.build()
            val result = OkHttpTextFetcher(client).fetch(server.url("/first").toString())
            assertThat(server.requestCount).isEqualTo(1)
            assertThat(result).isEqualTo(RemoteTextFetcher.Result.Err(AppTraffic.PATH_CHANGED))
            val blocked = OkHttpTextFetcher().fetch(server.url("/closed").toString())
            assertThat(blocked).isEqualTo(RemoteTextFetcher.Result.Err(AppTraffic.CLOSED_MESSAGE))
            assertThat(server.requestCount).isEqualTo(1)
        }
    }

    @Test fun aTruncatedMultibyteCharacterCannotSilentlyChangeACredential(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(65, -62))))
            server.enqueue(MockResponse().setBody("\uFEFFdata"))
            server.start()
            val client = OkHttpTextFetcher()
            val url = server.url("/local").toString()
            assertThat(client.fetch(url)).isInstanceOf(RemoteTextFetcher.Result.Err::class.java)
            assertThat((client.fetch(url) as RemoteTextFetcher.Result.Ok).body).isEqualTo("data")
        }
    }

    @Test fun cancellingAnOpenBodyStopsOnlyThatCallAndKeepsResponseSecretsOutOfLogs(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("slow answer".repeat(4)).throttleBody(1, 200, TimeUnit.MILLISECONDS))
            server.enqueue(
                MockResponse().setBody("PRIVATE").addHeader("Set-Cookie", "auth=PRIVATE")
                    .addHeader("profile-update-interval", "12").setBodyDelay(300, TimeUnit.MILLISECONDS)
            )
            val bodies = CountDownLatch(2)
            val cancelled = AtomicInteger()
            val client = OkHttpTextFetcher.defaultClient().newBuilder()
                .eventListener(object : EventListener() {
                    override fun responseHeadersEnd(call: Call, response: Response) = bodies.countDown()
                    override fun canceled(call: Call) {
                        cancelled.incrementAndGet()
                    }
                }).build()
            val source = OkHttpTextFetcher(client)
            val binding = AppTraffic.bind()
            val slow = async(Dispatchers.IO) { source.fetch(server.url("/draft").toString()) }
            assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
            val other = async(Dispatchers.IO) { source.fetch(server.url("/scheduled").toString()) }
            assertThat(bodies.await(5, TimeUnit.SECONDS)).isTrue()
            withTimeout(3000) { slow.cancelAndJoin() }
            assertThat(cancelled.get()).isEqualTo(1)
            assertThat(binding.current).isTrue()
            val result = withTimeout(3000) { other.await() } as RemoteTextFetcher.Result.Ok
            assertThat(result.body).isEqualTo("PRIVATE")
            assertThat(result.headers).containsExactly("profile-update-interval", "12")
            assertThat(result.toString()).doesNotContain("PRIVATE")
            assertThat(server.requestCount).isEqualTo(2)
        }
    }

    @Test fun aChunkedTransferReportsOnlyReceivedBytesThenSwitchesToLocalReview(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setChunkedBody("PRIVATE".repeat(4), 7)
                    .throttleBody(8, 100, TimeUnit.MILLISECONDS)
            )
            val progress = SourceProgress()
            val source = OkHttpTextFetcher()
            val transfer = async(Dispatchers.IO + progress) { source.fetch(server.url("/PRIVATE").toString()) }
            assertThat(currentCoroutineContext()[SourceProgress]).isNull()
            val sample = withTimeout(3_000) {
                progress.stage.first { it is SourceProgress.Stage.Receiving && it.bytes > 0 }
            } as SourceProgress.Stage.Receiving
            assertThat(sample.total).isNull()
            assertThat(sample.toString()).doesNotContain("PRIVATE")
            assertThat((withTimeout(3_000) { transfer.await() } as RemoteTextFetcher.Result.Ok).body.length).isEqualTo(28)
            assertThat(progress.stage.value).isEqualTo(SourceProgress.Stage.Inspecting)
        }
    }

    @Test fun readsWholeBodyLargerThanOneSegmentAndHeaders(): Unit = runBlocking {
        val line = "trojan://password@server.example.com:443#Server\n"
        val body = line.repeat(2_000)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(body).addHeader("Profile-Update-Interval", "8"))
            server.start()
            val result = OkHttpTextFetcher().fetch(server.url("/sub").toString()) as RemoteTextFetcher.Result.Ok
            assertThat(result.body.length).isEqualTo(body.length)
            assertThat(result.headers["profile-update-interval"]).isEqualTo("8")
        }
    }
}
