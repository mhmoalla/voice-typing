# هر دو نسخه را با کامپایلری که همراه خود ویندوز است می‌سازد:
#   «برنامه»            نسخه‌ی کامل (فارسی + انگلیسی)
#   «تایپ صوتی فارسی»   نسخه‌ی مستقلِ فقط‌فارسی، همه‌چیز داخل یک فایل exe
# -Out     پوشه‌ی خروجی (اگر ندهید: dist)
# -Models  پوشه‌ی مدل‌ها (اگر ندهید: models؛ با get-models.ps1 پر می‌شود)
# -Test    به‌جای دو نسخه، یک نسخه‌ی آزمایشی در پوشه‌ی داده‌شده می‌سازد
param([string]$Out = '', [string]$Models = '', [string]$Test = '')
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$src = Join-Path $root 'src'
$engine = Join-Path $root 'engine'
if (-not $Out) { $Out = Join-Path $root 'dist' }
if (-not $Models) { $Models = Join-Path $root 'models' }
if (-not $Test) {
    foreach ($m in 'fa.tzf', 'en-fa.tzf', 'silero_vad.onnx') {
        if (-not (Test-Path (Join-Path $Models $m))) { throw "فایل $m در پوشه‌ی مدل‌ها نیست. اول get-models.ps1 را اجرا کنید." }
    }
    New-Item -ItemType Directory -Force $Out | Out-Null
    $Out = (Resolve-Path $Out).ProviderPath
    $Models = (Resolve-Path $Models).ProviderPath
}
& (Join-Path $src 'make-icon.ps1') -Out $src
$fw = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$refs = 'WPF\PresentationFramework.dll', 'WPF\PresentationCore.dll', 'WPF\WindowsBase.dll', 'WPF\UIAutomationClient.dll', 'WPF\UIAutomationTypes.dll', 'System.Xaml.dll', 'System.dll', 'System.Core.dll' |
        ForEach-Object { '/r:' + (Join-Path $fw $_) }
$cs = 'Program.cs', 'Edition.cs', 'Bar.cs', 'FieldIcon.cs', 'InputWatch.cs', 'MainWindow.cs', 'Theme.cs', 'Settings.cs', 'Engine.cs', 'Json.cs', 'Mic.cs', 'Typer.cs', 'TextFix.cs', 'Audio.cs', 'Files.cs', 'Refill.cs', 'Pack.cs', 'Test.cs' |
      ForEach-Object { Join-Path $src $_ }

function Build([string]$outDir, [string]$exe, [string[]]$defines, [string[]]$modelFiles, [string]$main, [switch]$Single) {
    New-Item -ItemType Directory -Force $outDir | Out-Null
    if (-not $Single) { New-Item -ItemType Directory -Force (Join-Path $outDir 'models'), (Join-Path $outDir 'fonts') | Out-Null }
    $final = Join-Path $outDir $exe
    $fresh = Join-Path $outDir ($exe -replace '\.exe$', '.new.exe')
    $extra = @()
    if ($defines) { $extra += '/define:' + ($defines -join ';') }
    if ($main) { $extra += '/main:' + $main }
    if ($Single) {
        # مدل‌ها مستقیم از داخل exe خوانده می‌شوند؛ هر چه نامش با files/ شروع شود بار اول روی دیسک باز می‌شود
        foreach ($m in $modelFiles + 'silero_vad.onnx') { $extra += "/resource:$(Join-Path $models $m),models/$m" }
        foreach ($n in 'tinyasr.dll', 'TinyASR-LICENSE.txt') { $extra += "/resource:$(Join-Path $engine $n),files/$n" }
        foreach ($font in Get-ChildItem (Join-Path $src 'fonts') -File) { $extra += "/resource:$($font.FullName),files/fonts/$($font.Name)" }
    }
    & (Join-Path $fw 'csc.exe') /nologo /noconfig /nowarn:1591 /codepage:65001 /utf8output /target:winexe /unsafe /platform:x64 /optimize+ "/out:$fresh" `
        "/win32icon:$(Join-Path $src 'app.ico')" "/win32manifest:$(Join-Path $src 'app.manifest')" `
        "/resource:$(Join-Path $src 'app.ico'),app.ico" "/resource:$(Join-Path $src 'on.ico'),on.ico" "/resource:$(Join-Path $src 'Styles.xaml'),Styles.xaml" `
        $extra $refs $cs
    if ($LASTEXITCODE -ne 0) { throw "ساخت $exe شکست خورد" }
    $old = Join-Path $outDir ($exe -replace '\.exe$', '.old.exe')
    if (Test-Path $old) { Remove-Item $old -Force -ErrorAction SilentlyContinue }
    try { Move-Item $fresh $final -Force }
    catch {
        # برنامه‌ی قبلی هنوز باز است: فایلش کنار گذاشته می‌شود تا با بستن برنامه، نسخه‌ی تازه اجرا شود
        Rename-Item $final (Split-Path $old -Leaf)
        Move-Item $fresh $final
        Write-Warning "$exe هنوز در حال اجراست؛ آن را ببندید و دوباره باز کنید."
    }
    if ($Single) { "ساخته شد (یک فایل): $final"; return }
    if ($modelFiles) { foreach ($m in $modelFiles + 'silero_vad.onnx') {
        $to = Join-Path $outDir "models\$m"
        if (-not (Test-Path $to)) { Copy-Item (Join-Path $models $m) $to }
    } }
    # قلمی که سر جایش هست دوباره نوشته نمی‌شود (برنامه‌ی باز آن را نگه داشته است)
    foreach ($font in Get-ChildItem (Join-Path $src 'fonts') -File) {
        $to = Join-Path $outDir "fonts\$($font.Name)"
        if (-not (Test-Path $to) -or (Get-Item $to).Length -ne $font.Length) { Copy-Item $font.FullName $to -Force }
    }
    foreach ($f in 'tinyasr.dll', 'TinyASR-LICENSE.txt') {
        $to = Join-Path $outDir $f
        if (-not (Test-Path $to)) { Copy-Item (Join-Path $engine $f) $to }
    }
    "ساخته شد: $final"
}

if ($Test) {
    $refs += '/r:' + (Join-Path $fw 'System.Drawing.dll')
    Build $Test 'VoiceTypeTest.exe' @('DEVTEST') $null 'VoiceType.DevTest'
} else {
    Build (Join-Path $Out 'برنامه') 'VoiceType.exe' @() @('fa.tzf', 'en-fa.tzf') ''
    Build (Join-Path $Out 'تایپ صوتی فارسی') 'VoiceTypeFa.exe' @('FA_ONLY') @('fa.tzf') '' -Single
}
