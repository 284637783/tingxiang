<#
  Re-pack the HarmonyOS NEXT (ArkTS) source tree into a zip.

  ASCII-only on purpose: Windows PowerShell 5.1 reads .ps1 as ANSI without a BOM.
  The final Chinese-named zip is produced by renaming afterwards.
#>
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$staging = Join-Path $env:TEMP ('harm-' + [guid]::NewGuid().ToString('N'))
$zip = Join-Path $root 'Mate70HarmonyOS-source.zip'

New-Item -ItemType Directory -Force -Path $staging | Out-Null

$items = @('AppScope', 'entry', 'build-profile.json5', 'hvigorfile.ts',
           'oh-package.json5', 'README.md', 'BUILD.md')
foreach ($item in $items) {
    $src = Join-Path $root $item
    if (Test-Path $src) {
        Copy-Item -LiteralPath $src -Destination $staging -Recurse -Force
    }
}

# only the HarmonyOS web preview, not the Android icon tooling
$preview = Join-Path $root 'tools\preview'
if (Test-Path $preview) {
    $dst = Join-Path $staging 'tools\preview'
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $dst) | Out-Null
    Copy-Item -LiteralPath $preview -Destination $dst -Recurse -Force
}

Get-ChildItem -LiteralPath $staging -Recurse -Directory -Force |
    Where-Object { $_.Name -in @('build', '.hvigor', '.idea', 'node_modules', 'oh_modules') } |
    ForEach-Object { Remove-Item -LiteralPath $_.FullName -Recurse -Force -ErrorAction SilentlyContinue }

if (Test-Path $zip) { Remove-Item -LiteralPath $zip -Force }
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zip -CompressionLevel Optimal
Remove-Item -LiteralPath $staging -Recurse -Force -ErrorAction SilentlyContinue

Write-Host ("ZIP  : {0} ({1} KB)" -f $zip, [math]::Round((Get-Item $zip).Length / 1KB, 1))
