<#
  Fetch the neural-voice runtime and the acoustic model.

  Two things are not kept in the source package, because they are large
  third-party binaries:

    app/libs/sherpa-onnx-2.0.3.aar   (52 MB) sherpa-onnx Android runtime
    app/src/main/assets/tts/*         (40 MB) AISHELL-3 VITS acoustic model

  Run this script once before building the APK. Both come from the official
  sherpa-onnx release, so the result is reproducible.

  Usage:
    powershell -ExecutionPolicy Bypass -NoProfile -File tools\fetch-neural-assets.ps1

  NOTE: keep this file ASCII-only. Windows PowerShell 5.1 reads .ps1 as ANSI
  when there is no UTF-8 BOM, which corrupts non-ASCII literals.
#>
param(
    [string]$Root = (Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)),
    [switch]$SkipModel
)

$ErrorActionPreference = 'Stop'

$root = $Root
$libsDir = Join-Path $root 'android\app\libs'
$assetsDir = Join-Path $root 'android\app\src\main\assets\tts'
$tmp = Join-Path $env:TEMP ('neural-assets-' + [guid]::NewGuid().ToString('N'))

$aarUrl = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar'
$aarName = 'sherpa-onnx-2.0.3.aar'
$modelUrl = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2'
$modelArchive = 'vits-icefall-zh-aishell3.tar.bz2'

$modelFiles = @(
    'vits-aishell3.int8.onnx',
    'lexicon.txt',
    'tokens.txt',
    'number.fst',
    'date.fst',
    'phone.fst',
    'new_heteronym.fst'
)

function Get-File($url, $dest) {
    Write-Host ("Downloading {0}" -f $url)
    & curl.exe -fL --retry 5 --retry-delay 3 --max-time 3600 -o $dest $url
    if ($LASTEXITCODE -ne 0) { throw "download failed: $url" }
}

New-Item -ItemType Directory -Force -Path $libsDir | Out-Null
New-Item -ItemType Directory -Force -Path $assetsDir | Out-Null
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

# ---- 1) the sherpa-onnx Android runtime -------------------------------------
$aarPath = Join-Path $libsDir $aarName
if ((Test-Path $aarPath) -and ((Get-Item $aarPath).Length -gt 50000000)) {
    Write-Host ("AAR already present: {0}" -f $aarPath)
} else {
    Get-File $aarUrl $aarPath
}
Write-Host ("AAR  : {0} ({1} MB)" -f $aarPath, [math]::Round((Get-Item $aarPath).Length / 1MB, 2))

# ---- 2) the AISHELL-3 acoustic model ---------------------------------------
if ($SkipModel) {
    Write-Host 'Skipping the acoustic model.'
} else {
    $needModel = $false
    foreach ($f in $modelFiles) {
        $p = Join-Path $assetsDir $f
        if (-not (Test-Path $p) -or (Get-Item $p).Length -eq 0) { $needModel = $true }
    }
    if (-not $needModel) {
        Write-Host ('Model already present in ' + $assetsDir)
    } else {
        $archive = Join-Path $tmp $modelArchive
        Get-File $modelUrl $archive
        Write-Host 'Extracting...'
        & tar.exe -xf $archive -C $tmp
        if ($LASTEXITCODE -ne 0) { throw 'tar failed' }
        $found = Get-ChildItem -LiteralPath $tmp -Recurse -File -Filter 'vits-aishell3.int8.onnx' | Select-Object -First 1
        if (-not $found) { throw 'vits-aishell3.int8.onnx not found in the archive' }
        $src = $found.Directory.FullName
        foreach ($f in $modelFiles) {
            $s = Join-Path $src $f
            if (-not (Test-Path $s)) { throw ("missing in archive: " + $f) }
            [System.IO.File]::Copy($s, (Join-Path $assetsDir $f), $true)
        }
        Write-Host ('Model: ' + $assetsDir)
    }
}

Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
Write-Host 'Done.'
