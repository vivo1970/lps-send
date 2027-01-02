# Builds the launcher icons for Android 5 to 7 (before adaptive icons, Android 8) from the adaptive icon layers:
#   <res>\values\colors.xml (ic_launcher_background) + <res>\drawable-nodpi\ic_launcher_fg.png (108 dp at 432 px)
#   -> <res>\mipmap-<density>\ic_launcher.png (rounded square) and ic_launcher_round.png (circle), 48 dp
# The letters fill the safe 64 dp square of the layers: the rounded square shows the middle 92 dp, the circle the
# middle 100 dp (so that the corners of the letters stay inside it).
# Usage: powershell -ExecutionPolicy Bypass -File scripts\make-legacy-icons.ps1 [-Res app\src\main\res]
param([string]$Res = (Join-Path (Split-Path $PSScriptRoot -Parent) 'app\src\main\res'))
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$colors = [IO.File]::ReadAllText((Join-Path $Res 'values\colors.xml'))
if ($colors -notmatch 'name="ic_launcher_background">#([0-9A-Fa-f]{6})<') { throw 'ic_launcher_background not found in colors.xml' }
$bg = [System.Drawing.ColorTranslator]::FromHtml('#' + $Matches[1])
$fg = New-Object System.Drawing.Bitmap (Join-Path $Res 'drawable-nodpi\ic_launcher_fg.png')
if ($fg.Width -ne $fg.Height) { throw 'ic_launcher_fg.png is not square' }

# the middle [dp] of the layers on their background, at the size of the layer
function Get-Middle([int]$dp) {
    $visible = [int]($fg.Width * $dp / 108)
    $offset = [int](($fg.Width - $visible) / 2)
    $m = New-Object System.Drawing.Bitmap $visible, $visible, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($m)
    $g.Clear($bg)
    $g.InterpolationMode = 'HighQualityBicubic'; $g.PixelOffsetMode = 'HighQuality'
    $g.DrawImage($fg, (New-Object System.Drawing.Rectangle 0, 0, $visible, $visible),
        (New-Object System.Drawing.Rectangle $offset, $offset, $visible, $visible), [System.Drawing.GraphicsUnit]::Pixel)
    $g.Dispose()
    return $m
}
$square = Get-Middle 92
$circle = Get-Middle 100

function Save-Icon([int]$size, [bool]$round, [string]$path) {
    $full = if ($round) { $circle } else { $square }
    $visible = $full.Width
    $b = New-Object System.Drawing.Bitmap $size, $size, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($b)
    $g.Clear([System.Drawing.Color]::Transparent)
    $g.InterpolationMode = 'HighQualityBicubic'; $g.PixelOffsetMode = 'HighQuality'; $g.SmoothingMode = 'AntiAlias'
    $shape = New-Object System.Drawing.Drawing2D.GraphicsPath
    if ($round) { $shape.AddEllipse(0, 0, $size, $size) }
    else {
        $r = [Math]::Max(2, [int]($size * 0.24))          # corner diameter
        $e = $size - $r
        $shape.AddArc(0, 0, $r, $r, 180, 90); $shape.AddArc($e, 0, $r, $r, 270, 90)
        $shape.AddArc($e, $e, $r, $r, 0, 90); $shape.AddArc(0, $e, $r, $r, 90, 90); $shape.CloseFigure()
    }
    $brush = New-Object System.Drawing.TextureBrush $full
    $brush.ScaleTransform($size / $visible, $size / $visible)
    $g.FillPath($brush, $shape)
    $brush.Dispose(); $shape.Dispose(); $g.Dispose()
    $b.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $b.Dispose()
}

foreach ($d in @(@('mdpi', 48), @('hdpi', 72), @('xhdpi', 96), @('xxhdpi', 144), @('xxxhdpi', 192))) {
    $dir = Join-Path $Res "mipmap-$($d[0])"
    New-Item -ItemType Directory -Force $dir | Out-Null
    Save-Icon $d[1] $false (Join-Path $dir 'ic_launcher.png')
    Save-Icon $d[1] $true (Join-Path $dir 'ic_launcher_round.png')
}
$square.Dispose(); $circle.Dispose(); $fg.Dispose()
Write-Host "Wrote the launcher icons for Android 5 to 7 in $Res\mipmap-*dpi"
