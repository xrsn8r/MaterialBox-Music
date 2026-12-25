# Installs the freshly built app on this Windows PC, starts it, and saves a picture of the screen.
$ErrorActionPreference = "Stop"
$msi = (Get-ChildItem "desktop/build/compose/binaries/main/msi/*.msi")[0].FullName
$p = Start-Process msiexec -ArgumentList "/i `"$msi`" /qn /norestart /l*v install.log" -Wait -PassThru
if ($p.ExitCode -ne 0) { Get-Content install.log -Tail 40; throw "The installer failed: $($p.ExitCode)" }
$exe = "$env:LOCALAPPDATA\MB Music\MB Music.exe"
if (!(Test-Path $exe)) { throw "Not installed at $exe" }
$mpv = Get-ChildItem "$env:LOCALAPPDATA\MB Music" -Recurse -Filter mpv.exe
if (!$mpv) { throw "mpv is missing" }
Write-Host "Installed: $([math]::Round((Get-ChildItem "$env:LOCALAPPDATA\MB Music" -Recurse | Measure-Object Length -Sum).Sum / 1MB)) MB, mpv at $($mpv.FullName)"
Start-Process $exe
Start-Sleep 20
$app = Get-Process "MB Music" -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 }
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$b = [System.Windows.Forms.SystemInformation]::VirtualScreen
$i = New-Object System.Drawing.Bitmap $b.Width, $b.Height
$g = [System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size)
$i.Save("$PWD\installed.png")
if (!$app) { throw "The app didn't open a window" }
Write-Host "Window: $($app.MainWindowTitle)"
$app | ForEach-Object { $_.CloseMainWindow() | Out-Null }
if (!$app[0].WaitForExit(15000)) { throw "The app didn't close" }
Write-Host "Closed properly"
