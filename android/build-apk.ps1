<#
  One-click APK build script.

  Usage:
    powershell -ExecutionPolicy Bypass -File .\build-apk.ps1
    powershell -ExecutionPolicy Bypass -File .\build-apk.ps1 -Task assembleDebug

  The whole toolchain lives in ../android-toolchain (portable JDK + Android SDK
  + Gradle), so nothing has to be installed system-wide.

  NOTE: keep this file ASCII-only. Windows PowerShell 5.1 reads .ps1 files as
  ANSI when they have no UTF-8 BOM, which corrupts non-ASCII literals.
#>
param(
    [string]$Task = "assembleRelease",
    [switch]$UseDaemon
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$tc = Join-Path (Split-Path -Parent $root) 'android-toolchain'

# --- locate JDK -----------------------------------------------------------
$jdkHome = $null
if (Test-Path (Join-Path $tc 'jdk')) {
    $cand = Get-ChildItem (Join-Path $tc 'jdk') -Directory |
        Where-Object { Test-Path (Join-Path $_.FullName 'bin\java.exe') } |
        Select-Object -First 1
    if ($cand) { $jdkHome = $cand.FullName }
}
if (-not $jdkHome) {
    $jh = $env:JAVA_HOME
    if ($jh -and (Test-Path (Join-Path $jh 'bin\java.exe'))) { $jdkHome = $jh }
}
if (-not $jdkHome) { throw "JDK not found. Expected android-toolchain\jdk to contain JDK 17." }

# --- locate Android SDK ---------------------------------------------------
$sdk = $null
if (Test-Path (Join-Path $tc 'sdk\platforms\android-34')) {
    $sdk = Join-Path $tc 'sdk'
} elseif ($env:ANDROID_HOME -and (Test-Path $env:ANDROID_HOME)) {
    $sdk = $env:ANDROID_HOME
}
if (-not $sdk) { throw "Android SDK not found. Expected android-toolchain\sdk with platform-34." }

# --- locate Gradle --------------------------------------------------------
$gradle = Join-Path $tc 'gradle-8.7\bin\gradle.bat'
if (-not (Test-Path $gradle)) {
    $g = Get-ChildItem $tc -Directory -Filter 'gradle-*' |
        Where-Object { Test-Path (Join-Path $_.FullName 'bin\gradle.bat') } |
        Select-Object -First 1
    if ($g) { $gradle = Join-Path $g.FullName 'bin\gradle.bat' }
}
if (-not (Test-Path $gradle)) { throw "Gradle not found. Expected android-toolchain\gradle-8.7." }

$env:JAVA_HOME = $jdkHome
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:PATH = (Join-Path $jdkHome 'bin') + ';' + $env:PATH

Write-Host "JDK   : $jdkHome"
Write-Host "SDK   : $sdk"
Write-Host "GRADLE: $gradle"
Write-Host "TASK  : $Task"
Write-Host ""

$gradleArgs = @('-p', $root, $Task, '--console=plain')
if (-not $UseDaemon) { $gradleArgs += '--no-daemon' }

& $gradle @gradleArgs
exit $LASTEXITCODE
