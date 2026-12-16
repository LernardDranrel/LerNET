[Console]::OutputEncoding = [Text.UTF8Encoding]::new()
$script:eventClipped = $false
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$WarningPreference = 'SilentlyContinue'
$rows = [Collections.Generic.List[object]]::new()
$channels = [Collections.Generic.List[object]]::new()
$allowFields = @('ProcessId','ProcessID','Application','SourceAddress','SourcePort','DestAddress','DestPort',
    'DestinationAddress','DestinationPort','Protocol','FilterRTID','LayerRTID','LayerName','Status','ErrorCode',
    'InterfaceGuid','InterfaceIndex','ReasonCode','FailureReason','RemoteAddress','LocalAddress','LocalPort','RemotePort',
    'saddr','daddr','sport','dport','PID','connid','FailureCode','LocalSockAddr','RemoteSockAddr')

# Event text may contain secrets. Only copy the approved structured fields.
function Add-SafeEvent($event, $channel) {
    [xml]$xml = $event.ToXml()
    $fields = [ordered]@{'Время UTC'=$event.TimeCreated.ToUniversalTime().ToString('o');
        'Источник'=[string]$event.ProviderName; 'Event ID'=[string]$event.Id; 'Журнал'=$channel}
    if ($xml.Event.System.Execution.ProcessID) { $fields['PID источника'] = [string]$xml.Event.System.Execution.ProcessID }
    foreach ($item in @($xml.Event.EventData.Data)) {
        $name = [string]$item.Name
        if ($allowFields -contains $name) {
            $text = [string]$item.'#text'
            if ($text.Length -gt 1024) { $script:eventClipped = $true }
            $fields[$name] = $text.Substring(0, [Math]::Min(1024, $text.Length))
        }
    }
    $title = [string]$event.ProviderName + ' · ' + [string]$event.Id
    if ($event.Id -eq 5157 -and $event.ProviderName -eq 'Microsoft-Windows-Security-Auditing') {
        $title = 'Windows заблокировала соединение · 5157'
    }
    $recordKey = [string]$event.RecordId
    if ($channel -eq 'ETL TCP/IP') { $recordKey = [string]$event.TimeCreated.Ticks + ':' + [string]$rows.Count }
    $rows.Add([ordered]@{id=($channel + ':' + $recordKey); title=$title; fields=$fields})
}

function Failure-State($errorRecord) {
    if ($errorRecord.Exception -is [UnauthorizedAccessException] -or
        $errorRecord.FullyQualifiedErrorId -match 'Unauthorized|AccessDenied') {
        return 'ACCESS_DENIED'
    }
    return 'ERROR'
}
function Failure-Detail($errorRecord) {
    # Exception text can embed full event/XML data. Keep stable failure identifiers instead.
    $failure = $errorRecord.Exception
    while ($failure.InnerException) { $failure = $failure.InnerException }
    $type = $failure.GetType().FullName
    $code = [string]$errorRecord.FullyQualifiedErrorId
    # Throw can put arbitrary exception text into FullyQualifiedErrorId too.
    $allowed = '^(NoMatchingEventsFound|NoMatchingLogsFound|System\.[A-Za-z0-9_.]+|MethodInvocationException|' +
        'Parameter[A-Za-z]+|UnauthorizedAccessException|AccessDenied)(,[A-Za-z0-9_.]+)?$'
    if ($code -notmatch $allowed) { $code = 'UnclassifiedFailure' }
    return ($type + '; ' + $code + '; HRESULT=' + $failure.HResult)
}
