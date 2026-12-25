<#
  Package deliverables.

  Produces (in the workspace root):
    offlinelisten-v<version>.apk              the signed release APK
    Mate70OfflineListen-Android-source.zip   the Android source code

  The version is read from app/build.gradle.kts so the file name can never
  drift away from what was actually built.

  NOTE: keep this file ASCII-only. Windows PowerShell 5.1 reads .ps1 as ANSI
  when there is no UTF-8 BOM, which corrupts non-ASCII literals.
#>
param(
    [string]$OutDir = (Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path))
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$apkSrc = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'

# versionName comes straight from the build script -- no hardcoded copy to forget
$version = '0.0.0'
$gradleFile = Join-Path $root 'app\build.gradle.kts'
if (Test-Path $gradleFile) {
    $hit = Select-String -LiteralPath $gradleFile -Pattern 'versionName\s*=\s*"([^"]+)"' |
        Select-Object -First 1
    if ($hit -and $hit.Matches.Count -gt 0) {
        $version = $hit.Matches[0].Groups[1].Value
    }
}

$apkOut = Join-Path $OutDir ("offlinelisten-v$version.apk")
$zipOut = Join-Path $OutDir 'Mate70OfflineListen-Android-source.zip'

if (-not (Test-Path $apkSrc)) {
    throw "APK not found: $apkSrc`nRun build-apk.ps1 first."
}

Copy-Item -LiteralPath $apkSrc -Destination $apkOut -Force
Write-Host ("APK  : {0} ({1} MB)" -f $apkOut, [math]::Round((Get-Item $apkOut).Length / 1MB, 2))

if (Test-Path $zipOut) { Remove-Item -LiteralPath $zipOut -Force }

$staging = Join-Path $env:TEMP ('offlinelisten-src-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $staging | Out-Null

$include = @(
    'settings.gradle.kts',
    'build.gradle.kts',
    'gradle.properties',
    'build-apk.ps1',
    'package.ps1',
    'README.md',
    'app'
)

foreach ($item in $include) {
    $src = Join-Path $root $item
    if (-not (Test-Path $src)) { continue }
    Copy-Item -LiteralPath $src -Destination $staging -Recurse -Force
}

# Icon source art + generator, so the launcher icon can be regenerated later
$iconTools = Join-Path (Split-Path -Parent $root) 'tools\icongen'
if (Test-Path $iconTools) {
    $dst = Join-Path $staging 'tools\icongen'
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    foreach ($f in @('IconGen.java', 'make-preview.ps1', 'VerifyFromApk.java')) {
        $p = Join-Path $iconTools $f
        if (Test-Path $p) { Copy-Item -LiteralPath $p -Destination $dst -Force }
    }
    $srcDir = Join-Path $iconTools 'source'
    if (Test-Path $srcDir) {
        Copy-Item -LiteralPath $srcDir -Destination $dst -Recurse -Force
    }
}

# drop build output and local caches
Get-ChildItem -LiteralPath $staging -Recurse -Directory -Force |
    Where-Object { $_.Name -in @('build', '.gradle', '.idea', 'captures', 'externalNativeBuild') } |
    ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force -ErrorAction SilentlyContinue }

# The neural-voice runtime (52 MB AAR) and the acoustic model (40 MB) are
# third-party binaries and are NOT put in the source package -- otherwise it
# would balloon past 90 MB. tools/fetch-neural-assets.ps1 pulls them back.
$aarInStage = Join-Path $staging 'app\libs'
if (Test-Path $aarInStage) {
    Get-ChildItem -LiteralPath $aarInStage -File -Filter '*.aar' |
        ForEach-Object { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction SilentlyContinue }
}
$modelInStage = Join-Path $staging 'app\src\main\assets\tts'
if (Test-Path $modelInStage) {
    Remove-Item -LiteralPath $modelInStage -Recurse -Force -ErrorAction SilentlyContinue
}
$fetchScript = Join-Path (Split-Path -Parent $root) 'tools\fetch-neural-assets.ps1'
if (Test-Path $fetchScript) {
    $dst = Join-Path $staging 'tools'
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    Copy-Item -LiteralPath $fetchScript -Destination $dst -Force
}

# NOTE: do not use Get-ChildItem -Include together with -LiteralPath here --
# on PowerShell 5.1 that combination matches every file and wipes the staging copy.
Get-ChildItem -LiteralPath $staging -Recurse -File -Force |
    Where-Object { $_.Name -like '*.iml' -or $_.Name -eq 'local.properties' } |
    ForEach-Object { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction SilentlyContinue }

Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zipOut -CompressionLevel Optimal
Remove-Item -LiteralPath $staging -Recurse -Force -ErrorAction SilentlyContinue

Write-Host ("ZIP  : {0} ({1} KB)" -f $zipOut, [math]::Round((Get-Item $zipOut).Length / 1KB, 1))
