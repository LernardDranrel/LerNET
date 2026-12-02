function Save-InstalledWindow([string]$Executable, [string]$Destination) {
    if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_OS -ne 'Windows') { throw 'Requires a disposable Windows runner' }
    Add-Type -AssemblyName System.Drawing
    if (-not ('LerNetVisualCapture' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class LerNetVisualCapture {
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window,out Rect bounds);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr window,IntPtr target,uint flags);
}
'@
    }
    $client = Start-Process -FilePath $Executable -PassThru
    try {
        for ($i=0; $i -lt 45; $i++) {
            Start-Sleep -Milliseconds 800
            $client.Refresh()
            if ($client.HasExited) { return }
            $window = $client.MainWindowHandle
            if ($window -eq [IntPtr]::Zero -or $client.MainWindowTitle -notmatch 'LerNET') { continue }
            $bounds = New-Object LerNetVisualCapture+Rect
            if (-not [LerNetVisualCapture]::GetWindowRect($window,[ref]$bounds)) { continue }
            $width = $bounds.Right - $bounds.Left
            $height = $bounds.Bottom - $bounds.Top
            if ($width -lt 480 -or $height -lt 320 -or $width -gt 4096 -or $height -gt 4096) { continue }
            $bitmap = New-Object Drawing.Bitmap $width,$height
            $graphics = [Drawing.Graphics]::FromImage($bitmap)
            try {
                $dc = $graphics.GetHdc()
                try { $painted = [LerNetVisualCapture]::PrintWindow($window,$dc,2) }
                finally { $graphics.ReleaseHdc($dc) }
                if (-not $painted) { continue }
                $colors = [Collections.Generic.HashSet[int]]::new()
                for ($y=60; $y -lt $height-20; $y+=9) {
                    for ($x=20; $x -lt $width-20; $x+=11) { $null = $colors.Add($bitmap.GetPixel($x,$y).ToArgb()) }
                }
                if ($colors.Count -lt 65) { continue }
                $bitmap.Save($Destination,[Drawing.Imaging.ImageFormat]::Png)
                return
            } finally { $graphics.Dispose(); $bitmap.Dispose() }
        }
        Write-Warning 'The Windows runner could not return a populated client surface.'
    } finally {
        if (-not $client.HasExited) { $client.Kill(); $client.WaitForExit(10000) | Out-Null }
        $client.Dispose()
    }
}

