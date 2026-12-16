package app.lernet.engine.text

import java.io.FileNotFoundException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class UserTextTest {
    @Test fun `raw kotlin and java messages never reach the screen`() {
        assertEquals(
            "Не удалось проверить канал",
            UserText.of(IllegalStateException("Required value was null."), "Не удалось проверить канал")
        )
        assertEquals("Не удалось проверить канал", UserText.of(NullPointerException(), "Не удалось проверить канал"))
        assertEquals("Время ожидания истекло", UserText.of(SocketTimeoutException("connect timed out"), "x"))
        assertEquals("Адрес сервера не найден", UserText.of(RuntimeException("wrap", UnknownHostException("a.b")), "x"))
    }

    @Test fun `our own russian messages pass through`() {
        assertEquals("Дождись завершения переключения", UserText.of(IllegalStateException("Дождись завершения переключения"), "x"))
        assertEquals(
            "Импорт не выполнен: файл не найден",
            UserText.withReason("Импорт не выполнен", FileNotFoundException("C:\\a.json"))
        )
        assertEquals(
            "Импорт не выполнен.",
            UserText.withReason("Импорт не выполнен", IllegalArgumentException("Unexpected JSON token at offset 3"))
        )
        assertEquals("сервер не отвечает", UserText.clean("java.lang.IllegalStateException: boom", "сервер не отвечает"))
    }

    @Test fun anExceptionInRussianCannotExposeAFeedOrAProxyCredential() {
        val link = "https://editor:sample-password@feed.test/archive/sample-token?key=value"
        val error = IllegalArgumentException("Не удалось прочитать $link")
        assertEquals("Не удалось прочитать https://feed.test/***", UserText.of(error, "Ошибка чтения"))
        assertEquals(
            "Импорт не выполнен: Не удалось прочитать https://feed.test/***",
            UserText.withReason("Импорт не выполнен", error)
        )
        assertEquals(
            "Ошибка доступа, Authorization:***",
            UserText.clean("Ошибка доступа, Authorization: Bearer synthetic-value", "Ошибка")
        )
        assertEquals("Нет ответа", UserText.of(IllegalStateException("password=Секрет"), "Нет ответа"))
        assertEquals(
            "Отключено · trojan://***",
            UserText.clean("Exception", "Отключено · trojan://synthetic@service.test:443")
        )
    }

    @Test fun `errors are logged`() {
        val seen = mutableListOf<String>()
        UserText.logger = { context, error -> seen += "$context|${error.message}" }
        try {
            UserText.of(IllegalStateException("Required value was null."), "Не удалось")
        } finally {
            UserText.logger = { _, _ -> }
        }
        assertEquals(listOf("Не удалось|Required value was null."), seen)
    }
}
