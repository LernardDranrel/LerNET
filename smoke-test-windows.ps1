param([Parameter(Mandatory = $true)][string]$Archive)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$archivePath = (Resolve-Path -LiteralPath $Archive).Path
$base = [IO.Path]::GetFullPath((Join-Path $root '.tmp'))
if (-not (Test-Path -LiteralPath $base)) {
    New-Item -ItemType Directory -Path $base -ErrorAction Stop | Out-Null
}
$parent = Get-Item -LiteralPath $base -Force
if (-not $parent.PSIsContainer -or $parent.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) -or
        $parent.Parent.FullName -ne [IO.Path]::GetFullPath($root)) {
    throw "Refusing unexpected smoke-test parent: $base"
}
$leaf = 'lernet-smoke-' + [Guid]::NewGuid().ToString('N')
$smokeDirectory = Join-Path $base $leaf
$launcher = $null
$original = @{}
New-Item -ItemType Directory -Path $smokeDirectory -ErrorAction Stop | Out-Null
try {
    Expand-Archive -LiteralPath $archivePath -DestinationPath $smokeDirectory
    $image = Join-Path $smokeDirectory 'LerNET'
    foreach ($relativePath in @('LerNET.exe', 'app\LerNET.cfg', 'runtime\bin\server\jvm.dll', 'Start-LerNET.cmd', 'README-Windows.txt')) {
        if (-not (Test-Path -LiteralPath (Join-Path $image $relativePath))) {
            throw "Windows archive is missing $relativePath"
        }
    }
    if (-not ((Get-Content -LiteralPath (Join-Path $image 'runtime\release') -Raw) -match 'java.net.http')) {
        throw 'Windows runtime is missing java.net.http'
    }

    $exe = Join-Path $image 'LerNET.exe'
    $marker = Join-Path $smokeDirectory 'startup-ready.txt'
    # Restrict the packaged app's preferences, temporary files and JVM crash logs to this invocation.
    foreach ($name in @("APPDATA", "LOCALAPPDATA", "TEMP", "TMP")) {
        $original[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        $isolated = Join-Path $smokeDirectory $name
        New-Item -ItemType Directory -Path $isolated -ErrorAction Stop | Out-Null
        [Environment]::SetEnvironmentVariable($name, $isolated, 'Process')
    }
    $launcher = Start-Process -FilePath $exe -ArgumentList "--verify-startup=`"$marker`"" -WorkingDirectory $image -PassThru -WindowStyle Hidden
    if (-not $launcher.WaitForExit(60000)) { throw 'Timed out waiting for the offline UI check to exit' }
    if ($launcher.ExitCode -ne 0) { throw "Windows startup failed with exit code $($launcher.ExitCode)" }
    if (-not (Test-Path -LiteralPath $marker -PathType Leaf)) { throw 'Windows application did not complete UI startup' }
    if ((Get-Content -LiteralPath $marker -Raw) -ne 'ready') { throw 'Windows startup marker is invalid' }
    Write-Output 'Windows archive smoke test passed: application UI completed startup.'
} finally {
    foreach ($name in $original.Keys) {
        [Environment]::SetEnvironmentVariable($name, $original[$name], 'Process')
    }
    # Never enumerate or stop the user's LerNET processes, including other parallel checks.
    if ($null -ne $launcher) {
        if (-not $launcher.HasExited) {
            $launcher.Kill()
            if (-not $launcher.WaitForExit(10000)) { throw 'Test launcher did not exit' }
        }
        $launcher.Dispose()
    }
    if (Test-Path -LiteralPath $smokeDirectory) {
        $scratch = Get-Item -LiteralPath $smokeDirectory -Force
        $resolvedSmokeDirectory = (Resolve-Path -LiteralPath $smokeDirectory).ProviderPath
        if ($resolvedSmokeDirectory -ne $smokeDirectory -or $scratch.Parent.FullName -ne $base -or
                $scratch.Name -ne $leaf -or $scratch.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) -or
                (Get-Item -LiteralPath $base -Force).Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) -or
                (Get-ChildItem -LiteralPath $resolvedSmokeDirectory -Recurse -Force -Attributes ReparsePoint | Select-Object -First 1)) {
            throw "Refusing to remove unexpected smoke directory: $resolvedSmokeDirectory"
        }
        for ($attempt = 0; $attempt -lt 20; $attempt++) {
            try {
                Remove-Item -LiteralPath $resolvedSmokeDirectory -Recurse -Force -ErrorAction Stop
                break
            } catch {
                if ($attempt -eq 19) { throw }
                Start-Sleep -Milliseconds 500
            }
        }
    }
}
