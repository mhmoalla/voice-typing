# مدل‌های گفتار را می‌گیرد (حدود ۶۵ مگابایت) و سالم بودنشان را بررسی می‌کند.
# فایلی که از قبل سالم سر جایش باشد دوباره گرفته نمی‌شود.
param([string]$To = (Join-Path $PSScriptRoot 'models'),
      [string]$From = 'https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models')
$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$files = [ordered]@{
    'fa.tzf'          = 'a80a02ad9ebf8d07b44ab748f7117a76406dab060b4db24d919095e4aab18d8e'
    'en-fa.tzf'       = '35464d05b0f542c898a1194fb7d5abcb99f2743760abcf4dc48934e08a0583c8'
    'silero_vad.onnx' = 'f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31'
}
New-Item -ItemType Directory -Force $To | Out-Null
$To = (Resolve-Path $To).ProviderPath
foreach ($name in $files.Keys) {
    $final = Join-Path $To $name
    if ((Test-Path $final) -and (Get-FileHash $final -Algorithm SHA256).Hash -eq $files[$name]) { "آماده است: $name"; continue }
    "در حال گرفتن: $name"
    $gz = "$final.gz"; $new = "$final.new"
    try {
        (New-Object Net.WebClient).DownloadFile("$From/$name.gz", $gz)
        $in = [IO.File]::OpenRead($gz)
        $un = New-Object IO.Compression.GZipStream $in, ([IO.Compression.CompressionMode]::Decompress)
        $o = [IO.File]::Create($new)
        try { $un.CopyTo($o) } finally { $o.Dispose(); $un.Dispose(); $in.Dispose() }
        if ((Get-FileHash $new -Algorithm SHA256).Hash -ne $files[$name]) { throw "فایل $name درست گرفته نشد. دوباره امتحان کنید." }
        Move-Item $new $final -Force
    }
    finally { Remove-Item $gz, $new -Force -ErrorAction SilentlyContinue }
}
'مدل‌ها آماده‌اند.'