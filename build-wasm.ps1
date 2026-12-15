$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$proj = Join-Path $root "compiler-wasm"
$assets = Join-Path $root "app\src\main\assets\compiler"

Write-Host "Publishing compiler-wasm (Release)…"
dotnet publish $proj -c Release -o (Join-Path $proj "publish")

$wwwroot = Join-Path $proj "publish\wwwroot"
if (-not (Test-Path $wwwroot)) { throw "Publish output not found: $wwwroot" }

Write-Host "Copying to $assets"
if (Test-Path $assets) { Remove-Item $assets -Recurse -Force }
New-Item -ItemType Directory -Force -Path $assets | Out-Null
Copy-Item "$wwwroot\*" $assets -Recurse -Force

# aapt2 видит foo.wasm и foo.wasm.gz как один ресурс → "Duplicate resources".
# Предсжатые .gz/.br для WebView не нужны, сервер их не отдаёт с Content-Encoding.
Get-ChildItem $assets -Recurse -File | Where-Object { $_.Extension -in ".gz", ".br" } | Remove-Item -Force

Write-Host "Done. Now rebuild the Android app with .\build.ps1"
