# آیکون برنامه را می‌سازد: app.ico از روی لوگوی آکادمی معلی (logo.png) و on.ico (میکروفون قرمز، در حال شنیدن)
param([string]$Out)
Add-Type -AssemblyName System.Drawing
function New-MicPng([int]$s, [string]$top, [string]$bottom) {
    $b = New-Object Drawing.Bitmap $s, $s
    $g = [Drawing.Graphics]::FromImage($b)
    $g.SmoothingMode = 'AntiAlias'
    $g.PixelOffsetMode = 'HighQuality'
    $k = $s / 24.0
    # زمینه: چهارگوش با گوشه‌های گرد و رنگ سایه‌دار
    $x = 0.7 * $k; $w = 22.6 * $k; $d = 11.6 * $k
    $box = New-Object Drawing.Drawing2D.GraphicsPath
    $box.AddArc($x, $x, $d, $d, 180, 90)
    $box.AddArc($x + $w - $d, $x, $d, $d, 270, 90)
    $box.AddArc($x + $w - $d, $x + $w - $d, $d, $d, 0, 90)
    $box.AddArc($x, $x + $w - $d, $d, $d, 90, 90)
    $box.CloseFigure()
    $paint = New-Object Drawing.Drawing2D.LinearGradientBrush (New-Object Drawing.PointF 0, 0), (New-Object Drawing.PointF 0, $s),
        ([Drawing.ColorTranslator]::FromHtml($top)), ([Drawing.ColorTranslator]::FromHtml($bottom))
    $g.FillPath($paint, $box)
    # میکروفون
    $p = New-Object Drawing.Drawing2D.GraphicsPath
    $p.AddArc(9.2*$k, 4.7*$k, 5.6*$k, 5.6*$k, 180, 180)
    $p.AddArc(9.2*$k, 8.0*$k, 5.6*$k, 5.6*$k, 0, 180)
    $p.CloseFigure()
    $g.FillPath([Drawing.Brushes]::White, $p)
    $pen = New-Object Drawing.Pen ([Drawing.Color]::White), (1.55*$k)
    $pen.StartCap = 'Round'; $pen.EndCap = 'Round'
    $g.DrawArc($pen, 7.0*$k, 6.1*$k, 10.0*$k, 10.0*$k, 12, 156)
    $g.DrawLine($pen, 12*$k, 16.4*$k, 12*$k, 19.1*$k)
    $g.Dispose()
    $m = New-Object IO.MemoryStream
    $b.Save($m, [Drawing.Imaging.ImageFormat]::Png)
    $b.Dispose()
    , $m.ToArray()
}
function New-LogoPng([int]$s) {
    $logo = [Drawing.Image]::FromFile((Join-Path $PSScriptRoot 'logo.png'))
    $b = New-Object Drawing.Bitmap $s, $s
    $g = [Drawing.Graphics]::FromImage($b)
    $g.InterpolationMode = 'HighQualityBicubic'
    $g.PixelOffsetMode = 'HighQuality'
    $g.DrawImage($logo, 0, 0, $s, $s)
    if ($s -le 32) {
        # در اندازه‌ی کوچک، نشانِ وسط کمی درشت‌تر تا کنار ساعت هم خوانا باشد
        $z = 0.13
        $clip = New-Object Drawing.Drawing2D.GraphicsPath
        $clip.AddEllipse(-0.08 * $s, -0.08 * $s, 1.16 * $s, 1.16 * $s)
        $g.SetClip($clip)
        $in = New-Object Drawing.RectangleF ($s * 0.09), ($s * 0.09), ($s * 0.82), ($s * 0.82)
        $src = New-Object Drawing.RectangleF (512 * 0.17), (512 * 0.14), (512 * 0.68), (512 * 0.76)
        $g.FillRectangle((New-Object Drawing.SolidBrush ([Drawing.Color]::FromArgb(79, 57, 246))), $in)
        $h = $in.Height; $w = $h * $src.Width / $src.Height
        $g.DrawImage($logo, (New-Object Drawing.RectangleF (($s - $w) / 2), $in.Y, $w, $h), $src, 'Pixel')
    }
    $g.Dispose(); $logo.Dispose()
    $m = New-Object IO.MemoryStream
    $b.Save($m, [Drawing.Imaging.ImageFormat]::Png)
    $b.Dispose()
    , $m.ToArray()
}
function New-Ico([string]$path, [string]$top, [string]$bottom) {
    $sizes = 16, 20, 24, 32, 48, 64, 256
    $pngs = foreach ($s in $sizes) { if ($top) { , (New-MicPng $s $top $bottom) } else { , (New-LogoPng $s) } }
    $m = New-Object IO.MemoryStream
    $w = New-Object IO.BinaryWriter $m
    $w.Write([uint16]0); $w.Write([uint16]1); $w.Write([uint16]$sizes.Count)
    $at = 6 + 16 * $sizes.Count
    for ($i = 0; $i -lt $sizes.Count; $i++) {
        $d = [byte]($sizes[$i] % 256)
        $w.Write($d); $w.Write($d); $w.Write([byte]0); $w.Write([byte]0); $w.Write([uint16]1); $w.Write([uint16]32)
        $w.Write([uint32]$pngs[$i].Length); $w.Write([uint32]$at)
        $at += $pngs[$i].Length
    }
    foreach ($p in $pngs) { $w.Write([byte[]]$p) }
    [IO.File]::WriteAllBytes($path, $m.ToArray())
}
New-Ico (Join-Path $Out 'app.ico')
New-Ico (Join-Path $Out 'on.ico') '#F2646A' '#CF2F36'
