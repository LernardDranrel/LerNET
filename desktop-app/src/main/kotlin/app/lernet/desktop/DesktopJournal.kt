package app.lernet.desktop

import app.lernet.engine.text.JournalCopy
import app.lernet.engine.text.JournalWords
import app.lernet.engine.text.UserText
import java.nio.file.Path
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.concurrent.thread

internal class DesktopJournal(private val tunnel: WindowsBoxProcess, private val showMessage: (String) -> Unit) {
    /** «Сохранить журнал»: both journal segments into one file the user chose; nothing is sent anywhere. */
    fun save(target: Path) {
        thread(name = "lernet-windows-save-journal", isDaemon = true) {
            runCatching {
                val header = journalHeader()
                writeSelectedFile(target) { tunnel.writeJournal(header, it) }
            }.onSuccess {
                val status = if (tunnel.journalIncomplete.value) "Сохранён журнал с пропусками" else "Журнал сохранён"
                showMessage("$status · $target")
            }.onFailure { error ->
                showMessage(UserText.withReason("Не удалось сохранить журнал", error))
            }
        }
    }

    /** Copy only the captured selection. Never include a programme's full installation path. */
    fun forClipboard(
        technical: List<String>? = tunnel.state.value.logs,
        requests: List<LiveConnection>? = null,
    ): String = JournalCopy.text(
        header = if (technical == null) "" else journalHeader(),
        technical = technical,
        requests = requests?.asReversed()?.map { row ->
            val owner = row.process.substringAfterLast('\\').substringAfterLast('/').ifBlank { "?" }
            val address = row.destination.ifBlank { row.host }
            val target = if (row.host.isNotBlank() && address != row.host) "${row.host} ($address)" else address
            val via = row.observedExit ?: row.chains.joinToString(" → ") { JournalWords.kernel(it) }
            val state = when {
                row.active -> "идёт"
                row.observationEnded -> "нет записи о завершении"
                journalSilent(row) -> "нет ответа"
                else -> "завершено"
            }
            val started = row.startedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() }
            val route = listOf(owner, target, row.rule, via, state).filter(String::isNotBlank).joinToString(" → ")
            listOfNotNull(started, row.network, route, "↑${row.upload} ↓${row.download} Б")
                .filter(String::isNotBlank).joinToString("  ").replace('\n', ' ').replace('\r', ' ')
        },
    )

    private fun appVersion(): String = runCatching {
        DesktopJournal::class.java.getResourceAsStream("/lernet-version.txt")!!.bufferedReader().use { it.readText().trim() }
    }.getOrDefault("?")

    private fun journalHeader(): String =
        "LerNET ${appVersion()} для Windows · ядро sing-box-lx ${WindowsBoxProcess.PINNED_CORE_VERSION} · " +
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} · ${OffsetDateTime.now()}"
}
