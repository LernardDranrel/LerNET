package app.lernet.desktop.observation

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import app.lernet.engine.text.UserText
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Existing journals only: this reader never enables a log, auditing, or network activity. */
internal class WindowsObservationEvents(
    private val runner: ObservationCommandRunner = SystemObservationCommandRunner,
    private val systemDirectory: File = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32"),
) {
    fun read(now: Long = System.currentTimeMillis()): ObservationSource = execute(
        EVENTS_SCRIPT, now, "events", "Что заметила Windows",
        "События за последние 30 минут. Windows записывает только включённые журналы; отсутствие записи не доказывает отсутствие сбоя.",
    )

    fun readTrace(file: File, now: Long = System.currentTimeMillis()): ObservationSource {
        // The path is encoded as data, never interpolated into PowerShell syntax.
        val pathData = Base64.getEncoder().encodeToString(file.absolutePath.toByteArray(StandardCharsets.UTF_8))
        val script = "\$tracePath = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('$pathData'))\n" +
            COMMON_SCRIPT + "\n" + TRACE_SCRIPT
        return execute(
            script, now, "trace-events", "События короткой записи",
            "События TCP/IP из локального ETL. Видны только поля, которые предоставил источник Windows; это не расшифровка трафика."
        )
    }

    private fun execute(script: String, now: Long, id: String, title: String, explanation: String): ObservationSource {
        val result = try {
            runner.run(
                listOf(
                    File(systemDirectory, "WindowsPowerShell/v1.0/powershell.exe").absolutePath,
                    "-NoProfile", "-NonInteractive", "-EncodedCommand",
                    Base64.getEncoder().encodeToString(script.toByteArray(StandardCharsets.UTF_16LE))
                ),
                35_000
            )
        } catch (error: Exception) {
            return ObservationSource(
                id, title, explanation, SourceState.ERROR,
                detail = UserText.withReason("Не удалось прочитать источник", error),
                capturedAt = now, complete = false
            )
        }
        if (result.timedOut) {
            return ObservationSource(
                id, title, explanation, SourceState.TIMEOUT,
                detail = "Чтение журнала заняло больше 35 секунд.", capturedAt = now, complete = false
            )
        }
        observationOutputProblem(result)?.let {
            return ObservationSource(
                id, title, explanation, SourceState.ERROR,
                detail = it, capturedAt = now, complete = false
            )
        }
        return parse(result.output, id, title, explanation, now)
    }

    internal fun parse(
        output: String,
        id: String = "events",
        title: String = "Что заметила Windows",
        explanation: String = "Существующие события Windows",
        now: Long = System.currentTimeMillis()
    ): ObservationSource = try {
        val envelope = Json.parseToJsonElement(output.trim().removePrefix("\uFEFF")) as JsonObject
        fun JsonObject.completeFlag() = if ("complete" !in this) {
            true
        } else {
            requireNotNull((get("complete") as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull)
        }
        var clipped = !envelope.completeFlag()
        val received = envelope["rows"] as JsonArray
        val rows = received.take(250).map { value ->
            val row = value as JsonObject
            val fields = (row["fields"] as JsonObject).mapValues { (key, field) ->
                require(key.isNotBlank() && key.length <= 256 && field is JsonPrimitive && field.isString)
                if (field.content.length > 1_024) clipped = true
                field.content.take(1_024)
            }
            val recordId = row.string("id")
            val recordTitle = row.string("title")
            require(recordId.isNotBlank() && recordTitle.isNotBlank() && fields.size <= 256)
            EvidenceRow(recordId, recordTitle, fields)
        }
        val statuses = (envelope["channels"] as JsonArray).map { it as JsonObject }
        require(statuses.size in 1..64 && statuses.distinctBy { it.string("name") }.size == statuses.size)
        val allStatusesComplete = statuses.map {
            require(it.string("name").isNotBlank() && it.string("state") in SourceState.entries.map { state -> state.name })
            it.completeFlag()
        }.all { it }
        val available = statuses.count { it.string("state") in setOf("AVAILABLE", "EMPTY") }
        val missing = statuses.filter { it.string("state") !in setOf("AVAILABLE", "EMPTY") }
        require(rows.isNotEmpty() || statuses.none { it.string("state") == "AVAILABLE" })
        require(rows.isEmpty() || statuses.any { it.string("state") != "EMPTY" })
        val complete = missing.isEmpty() && !clipped && received.size < 250 && allStatusesComplete
        val status = when {
            available > 0 -> if (rows.isEmpty()) SourceState.EMPTY else SourceState.AVAILABLE
            statuses.all { it.string("state") == "ACCESS_DENIED" } -> SourceState.ACCESS_DENIED
            statuses.all { it.string("state") == "UNSUPPORTED" } -> SourceState.UNSUPPORTED
            statuses.all { it.string("state") == "TIMEOUT" } -> SourceState.TIMEOUT
            else -> SourceState.ERROR
        }
        val detail = buildString {
            append("Прочитано журналов · $available из ${statuses.size}. Событий · ${rows.size}.")
            if (missing.isNotEmpty()) append(" Недоступны " + missing.joinToString { it.string("name") } + ".")
            if (clipped) append(" Часть полей сокращена.")
            if (received.size >= 250 || statuses.any { it.string("state") == "AVAILABLE" && !it.completeFlag() }) {
                append(" Показана ограниченная выборка.")
            }
        }
        val channelRows = statuses.map { channel ->
            EvidenceRow(
                "channel:${channel.string("name")}", channel.string("name"),
                mapOf("Статус источника" to channel.string("state"), "Описание" to channel.string("detail"))
            )
        }
        ObservationSource(id, title, explanation, status, rows + channelRows, detail, now, complete = complete)
    } catch (error: Exception) {
        ObservationSource(
            id, title, explanation, SourceState.ERROR,
            detail = observationJsonProblem(error), capturedAt = now, complete = false
        )
    }

    private fun JsonObject.string(key: String) = requireNotNull(
        (this[key] as? JsonPrimitive)?.takeIf {
            it.isString && it.content.length <= 1_024
        }?.content
    )

    companion object {
        // Do not use Message: arbitrary event text can contain command lines or secrets.
        private val COMMON_SCRIPT = """
            [Console]::OutputEncoding = [Text.UTF8Encoding]::new()
            ${ '$' }script:eventClipped = ${ '$' }false
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}ProgressPreference = 'SilentlyContinue'
            ${'$'}WarningPreference = 'SilentlyContinue'
            ${'$'}rows = [Collections.Generic.List[object]]::new()
            ${'$'}channels = [Collections.Generic.List[object]]::new()
            ${'$'}allowFields = @('ProcessId','ProcessID','Application','SourceAddress','SourcePort','DestAddress','DestPort',
                'DestinationAddress','DestinationPort','Protocol','FilterRTID','LayerRTID','LayerName','Status','ErrorCode',
                'InterfaceGuid','InterfaceIndex','ReasonCode','FailureReason','RemoteAddress','LocalAddress','LocalPort','RemotePort',
                'saddr','daddr','sport','dport','PID','connid','FailureCode','LocalSockAddr','RemoteSockAddr')
            function Add-SafeEvent(${ '$' }event, ${ '$' }channel) {
                [xml]${'$'}xml = ${'$'}event.ToXml()
                ${'$'}fields = [ordered]@{'Время UTC'=${'$'}event.TimeCreated.ToUniversalTime().ToString('o');
                    'Источник'=[string]${'$'}event.ProviderName; 'Event ID'=[string]${'$'}event.Id; 'Журнал'=${'$'}channel}
                if (${ '$' }xml.Event.System.Execution.ProcessID) { ${ '$' }fields['PID источника'] = [string]${ '$' }xml.Event.System.Execution.ProcessID }
                foreach (${ '$' }item in @(${ '$' }xml.Event.EventData.Data)) {
                    ${'$'}name = [string]${'$'}item.Name
                    if (${ '$' }allowFields -contains ${ '$' }name) {
                        ${ '$' }text = [string]${ '$' }item.'#text'
                        if (${ '$' }text.Length -gt 1024) { ${ '$' }script:eventClipped = ${ '$' }true }
                        ${ '$' }fields[${ '$' }name] = ${ '$' }text.Substring(0, [Math]::Min(1024, ${ '$' }text.Length))
                    }
                }
                ${'$'}title = [string]${'$'}event.ProviderName + ' · ' + [string]${'$'}event.Id
                if (${ '$' }event.Id -eq 5157 -and ${ '$' }event.ProviderName -eq 'Microsoft-Windows-Security-Auditing') { ${ '$' }title = 'Windows заблокировала соединение · 5157' }
                ${'$'}recordKey = [string]${'$'}event.RecordId
                if (${ '$' }channel -eq 'ETL TCP/IP') { ${ '$' }recordKey = [string]${ '$' }event.TimeCreated.Ticks + ':' + [string]${ '$' }rows.Count }
                ${'$'}rows.Add([ordered]@{id=(${ '$' }channel + ':' + ${ '$' }recordKey); title=${'$'}title; fields=${'$'}fields})
            }
            function Failure-State(${ '$' }errorRecord) {
                if (${ '$' }errorRecord.Exception -is [UnauthorizedAccessException] -or ${ '$' }errorRecord.FullyQualifiedErrorId -match 'Unauthorized|AccessDenied') { return 'ACCESS_DENIED' }
                return 'ERROR'
            }
            function Failure-Detail(${ '$' }errorRecord) {
                # Exception text can embed full event/XML data. Keep stable failure identifiers instead.
                ${'$'}failure = ${'$'}errorRecord.Exception
                while (${ '$' }failure.InnerException) { ${ '$' }failure = ${ '$' }failure.InnerException }
                ${'$'}type = ${'$'}failure.GetType().FullName
                ${'$'}code = [string]${'$'}errorRecord.FullyQualifiedErrorId
                # Throw can put arbitrary exception text into FullyQualifiedErrorId too.
                if (${ '$' }code -notmatch '^(NoMatchingEventsFound|NoMatchingLogsFound|System\.[A-Za-z0-9_.]+|MethodInvocationException|Parameter[A-Za-z]+|UnauthorizedAccessException|AccessDenied)(,[A-Za-z0-9_.]+)?${ '$' }') { ${ '$' }code = 'UnclassifiedFailure' }
                return (${ '$' }type + '; ' + ${ '$' }code + '; HRESULT=' + ${ '$' }failure.HResult)
            }
        """.trimIndent()

        internal val EVENTS_SCRIPT = COMMON_SCRIPT + "\n" + """
            ${'$'}since = (Get-Date).AddMinutes(-30)
            ${'$'}specs = @(
                @{name='System'; providers=@('Microsoft-Windows-TCPIP','Microsoft-Windows-Dhcp-Client','Microsoft-Windows-DNS-Client','RasClient','RasMan','IKEEXT','Schannel')},
                @{name='Application'; providers=@('RasClient','RasMan')},
                @{name='Microsoft-Windows-DNS-Client/Operational'; providers=@()},
                @{name='Microsoft-Windows-Dhcp-Client/Admin'; providers=@()},
                @{name='Microsoft-Windows-WLAN-AutoConfig/Operational'; providers=@()},
                @{name='Microsoft-Windows-RasClient/Operational'; providers=@()},
                @{name='Security'; providers=@(); ids=@(5157)}
            )
            foreach (${ '$' }spec in ${ '$' }specs) {
                try {
                    ${'$'}log = Get-WinEvent -ListLog ${'$'}spec.name -ErrorAction Stop
                    if (-not ${ '$' }log.IsEnabled) { ${ '$' }channels.Add(@{name=${ '$' }spec.name;state='UNSUPPORTED';detail='Журнал отключён; LerNET его не включает.'}); continue }
                    ${'$'}filter = @{LogName=${'$'}spec.name; StartTime=${'$'}since}
                    if (${ '$' }spec.providers.Count -gt 0) {
                        # Get-WinEvent rejects a provider absent from this log. Query only published names.
                        ${ '$' }providers = @(${ '$' }spec.providers | Where-Object { ${ '$' }log.ProviderNames -contains ${ '$' }_ })
                        if (${ '$' }providers.Count -eq 0) {
                            ${ '$' }channels.Add(@{name=${ '$' }spec.name;state='UNSUPPORTED';detail='В журнале нет зарегистрированных сетевых источников.';complete=${ '$' }false}); continue
                        }
                        ${ '$' }filter.ProviderName = ${ '$' }providers
                    }
                    if (${ '$' }spec.ids) { ${ '$' }filter.Id = ${ '$' }spec.ids }
                    try { ${ '$' }found = @(Get-WinEvent -FilterHashtable ${ '$' }filter -MaxEvents 80 -ErrorAction Stop) }
                    catch { if (${ '$' }_.FullyQualifiedErrorId -match 'NoMatchingEventsFound') { ${ '$' }found = @() } else { throw } }
                    foreach (${ '$' }event in ${ '$' }found) { Add-SafeEvent ${ '$' }event ${ '$' }spec.name }
                    ${'$'}channels.Add(@{name=${'$'}spec.name;state=$(if(${ '$' }found.Count -eq 0){'EMPTY'}else{'AVAILABLE'});detail=$(if(${ '$' }found.Count -ge 80){'Последние 80 событий за 30 минут; выборка ограничена.'}else{'За последние 30 минут'});complete=(${ '$' }found.Count -lt 80)})
                } catch {
                    ${'$'}state = Failure-State ${'$'}_
                    if (${ '$' }_.FullyQualifiedErrorId -match 'NoMatchingLogsFound') { ${ '$' }state = 'UNSUPPORTED' }
                    ${'$'}channels.Add(@{name=${'$'}spec.name;state=${'$'}state;detail=($(if(${ '$' }state -eq 'ACCESS_DENIED'){'Не хватает прав для чтения.'}elseif(${ '$' }state -eq 'UNSUPPORTED'){'Журнал отсутствует.'}else{'Windows не предоставила журнал.'}) + ' ' + (Failure-Detail ${ '$' }_));complete=${ '$' }false})
                }
            }
            [ordered]@{complete=(-not ${ '$' }script:eventClipped);channels=${ '$' }channels.ToArray(); rows=@(${ '$' }rows.ToArray() | Sort-Object { ${ '$' }_.fields['Время UTC'] } -Descending | Select-Object -First 250)} | ConvertTo-Json -Depth 8 -Compress
        """.trimIndent()

        private val TRACE_SCRIPT = """
            try {
                ${'$'}events = @(Get-WinEvent -Path ${'$'}tracePath -Oldest -MaxEvents 250 -ErrorAction Stop)
                foreach (${ '$' }event in ${ '$' }events) { Add-SafeEvent ${ '$' }event 'ETL TCP/IP' }
                ${'$'}channels.Add(@{name='ETL TCP/IP';state=$(if(${ '$' }events.Count -eq 0){'EMPTY'}else{'AVAILABLE'});detail=$(if(${ '$' }events.Count -ge 250){'Первые 250 событий локальной записи; выборка ограничена.'}else{'Локальная короткая запись'});complete=(${ '$' }events.Count -lt 250)})
            } catch {
                ${'$'}state = Failure-State ${'$'}_
                if (${ '$' }_.FullyQualifiedErrorId -match 'NoMatchingEventsFound') { ${ '$' }state = 'EMPTY' }
                ${'$'}channels.Add(@{name='ETL TCP/IP';state=${'$'}state;detail=('Windows не декодировала события; исходный ETL сохранён. ' + (Failure-Detail ${ '$' }_));complete=(${ '$' }state -eq 'EMPTY')})
            }
            [ordered]@{complete=(-not ${ '$' }script:eventClipped);channels=${ '$' }channels.ToArray();rows=${ '$' }rows.ToArray()} | ConvertTo-Json -Depth 8 -Compress
        """.trimIndent()
    }
}
