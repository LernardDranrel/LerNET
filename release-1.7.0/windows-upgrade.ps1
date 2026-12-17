$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_OS -ne 'Windows') { throw 'This check requires a disposable Windows runner' }
$repo = 'LernardDranrel/LerNET'
$spec = Get-Content -Raw (Join-Path $PSScriptRoot 'build.json') | ConvertFrom-Json
$old = $spec.previous_assets.'LerNET-1.6.0-install.exe'
if ($old.digest -notmatch '^sha256:[a-f0-9]{64}$') { throw 'Missing published installer digest' }
$previous = Join-Path $env:RUNNER_TEMP 'previous-1.6.0.exe'
Invoke-WebRequest "https://github.com/$repo/releases/download/v1.6.0/LerNET-1.6.0-install.exe?previous=fea99da9" -OutFile $previous
if ('sha256:' + (Get-FileHash $previous).Hash.ToLowerInvariant() -ne $old.digest) { throw 'Previous installer checksum differs' }
$install = Join-Path $env:RUNNER_TEMP 'installed-LerNET'
$fixture = Join-Path $env:APPDATA 'LerNET'
$java = Join-Path $env:JAVA_HOME_21_X64 'bin/java.exe'
$sample = @{
    profiles = @(@{ id='qa-work'; name='Upgrade sample'; source='VLESS'; selectedOutboundId='a'; groupId='work';
        outbounds=@(@{ id='a'; tag='proxy'; type='vless'; singBoxJson='{"type":"vless","tag":"proxy","server":"192.0.2.42","server_port":443,"uuid":"11111111-1111-4111-8111-111111111111"}' }) })
    groups = @(@{ id='work'; name='Work'; autoSwap=$true }); selectedProfileId='qa-work'
}
New-Item $fixture -ItemType Directory -Force | Out-Null
$sample | ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8NoBOM (Join-Path $fixture 'state.json')
$sourceFile = Join-Path $PSScriptRoot 'WindowsProfileCheck.java'
$current = (Resolve-Path 'packages/LerNET-1.7.0-install.exe').Path
# Test discovery through the installed 1.6.0 and 1.7.0 readers before publishing.
$reader = Join-Path $PSScriptRoot 'ReleaseFeedCheck.java'
$feed = Join-Path $env:RUNNER_TEMP 'candidate-feed.json'
$baseUrl = "https://github.com/$repo/releases"
$entries = foreach ($asset in Get-ChildItem -LiteralPath 'packages' -File) {
    @{
        name=$asset.Name
        size=$asset.Length
        state='uploaded'
        digest='sha256:' + (Get-FileHash -LiteralPath $asset.FullName).Hash.ToLowerInvariant()
        browser_download_url="$baseUrl/download/v1.7.0/$($asset.Name)"
    }
}
if ($entries.Count -ne 4) { throw 'Expected all four candidate files' }
@{
    tag_name='v1.7.0'
    html_url="$baseUrl/tag/v1.7.0"
    draft=$false
    prerelease=$false
    body=Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'notes.md')
    assets=@($entries)
} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $feed -Encoding utf8NoBOM
foreach ($build in @($previous,$current)) {
    $p = Start-Process $build -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART',"/DIR=`"$install`"" -WindowStyle Hidden -PassThru -Wait
    if ($p.ExitCode -ne 0) { throw "Installer failed with $($p.ExitCode)" }
    if ($build -eq $current) {
        $files = Join-Path $env:RUNNER_TEMP 'portable'
        Expand-Archive -LiteralPath 'packages/LerNET-1.7.0-windows-portable.zip' -DestinationPath $files
        $image = Join-Path $files 'LerNET'
        foreach ($file in Get-ChildItem -LiteralPath $image -File -Recurse) {
            $relative = [IO.Path]::GetRelativePath($image, $file.FullName)
            if ((Get-FileHash -LiteralPath $file.FullName).Hash -ne (Get-FileHash -LiteralPath (Join-Path $install $relative)).Hash) {
                throw "Installed payload differs for $relative"
            }
        }
    }
    if (-not (Test-Path -LiteralPath (Join-Path $install 'LerNET.exe'))) { throw 'Installed executable missing' }
    $startupMarker = Join-Path $env:RUNNER_TEMP ("lernet-started-" + [guid]::NewGuid().ToString('N'))
    $client = Start-Process -FilePath (Join-Path $install 'LerNET.exe') -ArgumentList "--verify-startup=`"$startupMarker`"" -PassThru -WindowStyle Hidden
    if (-not $client.WaitForExit(45000)) {
        $client.Kill()
        throw 'Installed client timed out before finishing the startup check'
    }
    if ($client.ExitCode -ne 0 -or (Get-Content -Raw -LiteralPath $startupMarker) -ne 'ready') {
        throw 'Installed client did not finish opening its workspace'
    }
    & $java -cp "$install/app/*" $sourceFile $fixture
    if ($LASTEXITCODE) { throw 'The installed DesktopStore did not recover the selected profile and folder' }
    & $java -cp "$install/app/*" $reader $feed 1.7.0 1.6.0
    if ($LASTEXITCODE) { throw 'The installed update reader did not recognize the candidate' }
}
$key = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\{F503F0CF-7CE2-4ECB-96F5-841508E0992B}_is1'
if ((Get-ItemProperty -LiteralPath $key).DisplayVersion -ne '1.7.0') { throw 'Unexpected installed version' }
'The Windows installer replaced the published 1.6.0 in place. Both installed clients read the same selected profile and automatic folder.' | Tee-Object -FilePath $env:GITHUB_STEP_SUMMARY
