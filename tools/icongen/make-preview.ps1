# Refresh the launcher icon previews in tools/icongen/preview.
# ASCII-only on purpose (PowerShell 5.1 reads .ps1 as ANSI without a BOM).
#
# Adaptive icon geometry (Android):
#   108dp canvas, the launcher masks the middle 72dp, only 66dp is guaranteed.
#   The preview reproduces the 72dp visible window with the two masks that
#   matter: a circle and a rounded square.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$res = Join-Path $root 'android\app\src\main\res'
$outDir = Join-Path $root 'tools\icongen\preview'
if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }

$canvas = 432          # 108dp at 4x
$visible = 288         # 72dp at 4x
$offset = ($canvas - $visible) / 2

function New-Bitmap([int]$w, [int]$h) {
    New-Object System.Drawing.Bitmap($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
}

function Scale-To([System.Drawing.Image]$img, [int]$size) {
    $bmp = New-Bitmap $size $size
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.DrawImage($img, 0, 0, $size, $size)
    $g.Dispose()
    return $bmp
}

function Compose-Layers([string]$bgPath, [string]$fgPath) {
    $bg = [System.Drawing.Image]::FromFile($bgPath)
    $fg = [System.Drawing.Image]::FromFile($fgPath)
    $bmp = New-Bitmap $canvas $canvas
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.DrawImage($bg, 0, 0, $canvas, $canvas)
    $g.DrawImage($fg, 0, 0, $canvas, $canvas)
    $g.Dispose()
    $bg.Dispose()
    $fg.Dispose()
    return $bmp
}

function Apply-Mask([System.Drawing.Image]$layers, [bool]$circle) {
    $bmp = New-Bitmap $canvas $canvas
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.Clear([System.Drawing.Color]::Transparent)
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    if ($circle) {
        $path.AddEllipse($offset, $offset, $visible, $visible)
    } else {
        $d = $visible * 0.25
        $path.AddArc($offset, $offset, $d, $d, 180, 90)
        $path.AddArc($offset + $visible - $d, $offset, $d, $d, 270, 90)
        $path.AddArc($offset + $visible - $d, $offset + $visible - $d, $d, $d, 0, 90)
        $path.AddArc($offset, $offset + $visible - $d, $d, $d, 90, 90)
        $path.CloseFigure()
    }
    $g.SetClip($path)
    $g.DrawImage($layers, 0, 0, $canvas, $canvas)
    $g.Dispose()
    return $bmp
}

function Save-At([System.Drawing.Image]$img, [string]$name, [int]$size) {
    $scaled = Scale-To $img $size
    $scaled.Save((Join-Path $outDir $name), [System.Drawing.Imaging.ImageFormat]::Png)
    $scaled.Dispose()
}

$layers = Compose-Layers (Join-Path $res 'drawable-nodpi\ic_launcher_bg.png') `
                         (Join-Path $res 'drawable-nodpi\ic_launcher_fg.png')

$circle = Apply-Mask $layers $true
$squircle = Apply-Mask $layers $false

Save-At $layers 'icon_adaptive_full.png' 512
Save-At $circle 'icon_adaptive_circle.png' 512
Save-At $squircle 'icon_adaptive_squircle.png' 512
Save-At $squircle 'icon_home_screen_192.png' 192
Save-At $squircle 'icon_home_screen_96.png' 96

$legacy = [System.Drawing.Image]::FromFile((Join-Path $res 'mipmap-xxxhdpi\ic_launcher.png'))
Save-At $legacy 'icon_legacy_192.png' 192
$legacy.Dispose()

$circle.Dispose()
$squircle.Dispose()
$layers.Dispose()

Write-Host 'preview updated'
