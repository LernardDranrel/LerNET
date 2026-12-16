$since = (Get-Date).AddMinutes(-30)
$specs = @(
    @{name='System'; providers=@(
        'Microsoft-Windows-TCPIP','Microsoft-Windows-Dhcp-Client','Microsoft-Windows-DNS-Client',
        'RasClient','RasMan','IKEEXT','Schannel'
    )},
    @{name='Application'; providers=@('RasClient','RasMan')},
    @{name='Microsoft-Windows-DNS-Client/Operational'; providers=@()},
    @{name='Microsoft-Windows-Dhcp-Client/Admin'; providers=@()},
    @{name='Microsoft-Windows-WLAN-AutoConfig/Operational'; providers=@()},
    @{name='Microsoft-Windows-RasClient/Operational'; providers=@()},
    @{name='Security'; providers=@(); ids=@(5157)}
)
foreach ($spec in $specs) {
    try {
        $log = Get-WinEvent -ListLog $spec.name -ErrorAction Stop
        if (-not $log.IsEnabled) {
            $channels.Add(@{name=$spec.name;state='UNSUPPORTED';detail='Журнал отключён; LerNET его не включает.'})
            continue
        }
        $filter = @{LogName=$spec.name; StartTime=$since}
        if ($spec.providers.Count -gt 0) {
            # Get-WinEvent rejects a provider absent from this log. Query only published names.
            $providers = @($spec.providers | Where-Object { $log.ProviderNames -contains $_ })
            if ($providers.Count -eq 0) {
                $channels.Add(@{
                    name = $spec.name
                    state = 'UNSUPPORTED'
                    detail = 'В журнале нет зарегистрированных сетевых источников.'
                    complete = $false
                })
                continue
            }
            $filter.ProviderName = $providers
        }
        if ($spec.ids) { $filter.Id = $spec.ids }
        try { $found = @(Get-WinEvent -FilterHashtable $filter -MaxEvents 80 -ErrorAction Stop) }
        catch { if ($_.FullyQualifiedErrorId -match 'NoMatchingEventsFound') { $found = @() } else { throw } }
        foreach ($event in $found) { Add-SafeEvent $event $spec.name }
        $channels.Add(@{
            name = $spec.name
            state = if ($found.Count -eq 0) { 'EMPTY' } else { 'AVAILABLE' }
            detail = if ($found.Count -ge 80) { 'Последние 80 событий за 30 минут; выборка ограничена.' } else { 'За последние 30 минут' }
            complete = ($found.Count -lt 80)
        })
    } catch {
        $state = Failure-State $_
        if ($_.FullyQualifiedErrorId -match 'NoMatchingLogsFound') { $state = 'UNSUPPORTED' }
        $detail = if ($state -eq 'ACCESS_DENIED') {
            'Не хватает прав для чтения.'
        } elseif ($state -eq 'UNSUPPORTED') {
            'Журнал отсутствует.'
        } else {
            'Windows не предоставила журнал.'
        }
        $channels.Add(@{
            name = $spec.name
            state = $state
            detail = $detail + ' ' + (Failure-Detail $_)
            complete = $false
        })
    }
}
[ordered]@{
    complete=(-not $script:eventClipped)
    channels = $channels.ToArray()
    rows = @($rows.ToArray() | Sort-Object { $_.fields['Время UTC'] } -Descending | Select-Object -First 250)
} | ConvertTo-Json -Depth 8 -Compress
