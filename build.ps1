param([switch]$SkipWasm)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$tools = "C:\Users\ivand\android-tools"

if (-not (Test-Path "$tools\jdk17\bin\java.exe")) { throw "JDK 17 not found at $tools\jdk17" }
if (-not (Test-Path "$tools\sdk\platform-tools")) { Write-Host "WARNING: Android SDK platform-tools not found; run sdkmanager first." }

# Собираем WASM-компилятор и кладём его в assets, иначе DEVICE-режим не заработает.
if (-not $SkipWasm) {
    & (Join-Path $root "build-wasm.ps1")
}

$env:JAVA_HOME = "$tools\jdk17"
$env:ANDROID_HOME = "$tools\sdk"
$env:ANDROID_SDK_ROOT = "$tools\sdk"
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

Push-Location $root
try {
    # Локальный Gradle 8.7 уже скачан — не тянем дистрибутив через wrapper заново.
    if (Test-Path "$tools\gradle-8.7\bin\gradle.bat") {
        & "$tools\gradle-8.7\bin\gradle.bat" assembleDebug
    } elseif (Test-Path "$root\gradlew.bat") {
        & "$root\gradlew.bat" assembleDebug
    } else {
        throw "Gradle not found"
    }
} finally {
    Pop-Location
}

Write-Host ""
Write-Host "APK: $root\app\build\outputs\apk\debug\EmpireForge-1.0.apk"
