try {
    $events = @(Get-WinEvent -Path $tracePath -Oldest -MaxEvents 250 -ErrorAction Stop)
    foreach ($event in $events) { Add-SafeEvent $event 'ETL TCP/IP' }
    $channels.Add(@{
        name = 'ETL TCP/IP'
        state = if ($events.Count -eq 0) { 'EMPTY' } else { 'AVAILABLE' }
        detail = if ($events.Count -ge 250) {
            'Первые 250 событий локальной записи; выборка ограничена.'
        } else {
            'Локальная короткая запись'
        }
        complete = ($events.Count -lt 250)
    })
} catch {
    $state = Failure-State $_
    if ($_.FullyQualifiedErrorId -match 'NoMatchingEventsFound') { $state = 'EMPTY' }
    $channels.Add(@{
        name = 'ETL TCP/IP'
        state = $state
        detail = 'Windows не декодировала события; исходный ETL сохранён. ' + (Failure-Detail $_)
        complete = ($state -eq 'EMPTY')
    })
}
[ordered]@{
    complete=(-not $script:eventClipped)
    channels = $channels.ToArray()
    rows = $rows.ToArray()
} | ConvertTo-Json -Depth 8 -Compress
