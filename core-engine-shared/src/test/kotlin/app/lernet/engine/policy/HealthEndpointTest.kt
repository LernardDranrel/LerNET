package app.lernet.engine.policy

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class HealthEndpointTest {
    @Test fun onlyTypedInputAllowsABareHostAndNoParserRepairsCredentialsOrAnInvalidPort() {
        val converted = HealthEndpoint.evaluate("  Пример.рф:8443/тест?size=1  ").endpoint!!
        assertThat(converted.url).isEqualTo("https://xn--e1afmkfd.xn--p1ai:8443/%D1%82%D0%B5%D1%81%D1%82?size=1")
        assertThat(converted.hasQuery).isTrue()
        assertThat(HealthEndpoint.saved(converted.url)?.url).isEqualTo(converted.url)
        assertThat(HealthEndpoint.evaluate("[2001:db8::1]:65535/status").endpoint?.url)
            .isEqualTo("https://[2001:db8::1]:65535/status")
        assertThat(HealthEndpoint.evaluate("192.0.2.1:1/path").endpoint?.host).isEqualTo("192.0.2.1")
        assertThat(HealthEndpoint.saved("node.test/check")).isNull()
        assertThat(HealthEndpoint.saved(HealthEndpoint.DEFAULT)!!.url).isEqualTo(HealthEndpoint.DEFAULT)
        listOf(
            "", "http://host", "ftp://host", "https:///no", "https://@no", "https://name:pass@no",
            "example:0", "site.test:", "site.test:65536", "site.test:+5", "site.test:-1",
            "[::1]bad", "[::1]::443", "127.1", "256.0.0.1", "bad..name", "-wrong.test", "[192.0.2.1]",
            "test%40example.org", "site.test/x#y", "name.test/xx\\path", "a.test\ncomplication",
            "site.test/a%zz", "x.test/\u202eurl", "x.test/" + "a".repeat(2048)
        ).forEach {
            assertWithMessage(it.take(32)).that(HealthEndpoint.evaluate(it).problem).isNotNull()
        }
    }

    @Test fun oneHeadWithNoRedirectsProvesTransportEvenWhenTheResourceIsUnhappy() {
        listOf(200, 204, 301, 403, 405, 429, 503).forEach { code ->
            var calls = 0
            val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).addInterceptor { chain ->
                    val request = chain.request()
                    assertThat(request.method).isEqualTo("HEAD")
                    assertThat(request.url.toString()).isEqualTo("https://check.test/test")
                    calls++
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture").code(code)
                        .header("Location", "https://other.invalid/token")
                        .body("".toResponseBody()).build()
                }.build()
            val reply = HealthReply.measure(client, "https://check.test/test")
            assertThat(reply.latencyMs).isAtLeast(1L)
            assertThat(reply.httpStatus).isEqualTo(code)
            assertThat(calls).isEqualTo(1)
            assertThat(reply.detail).contains("HTTP $code")
            assertThat(runCatching { HealthReply.measure(client, "http://check.test/") }.isFailure).isTrue()
            assertThat(calls).isEqualTo(1)
        }
    }
}
