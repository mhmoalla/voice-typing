#!/usr/bin/env bash
# فایل‌های android/words/{fa,en}.{txt,lm} را از نو می‌سازد (چند دقیقه و چند گیگابایت دانلود؛ در ساخت معمولی برنامه لازم نیست).
#   learn.sh fa|en <پوشه‌ی خروجی>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); lang=$1; mkdir -p "$2"; out=$(realpath "$2")
cd "$(mktemp -d)"
P=https://object.pouta.csc.fi
curl -fsSL --retry 5 https://files.pythonhosted.org/packages/14/85/02f95ca414a5d629239a3fde8f4134a2355dd023044219192e48562dee71/hazm-0.12.1-py3-none-any.whl -o h.whl
echo "91507896f5b77dcfe26c710b457801e1204ab0d86dcb756a7ab5912719108db0  h.whl" | sha256sum -c -
if [ "$lang" = fa ]; then
    (curl -fsSL --retry 5 $P/OPUS-OpenSubtitles/v2018/mono/fa.txt.gz | gunzip > subs.txt) & a=$!
    (curl -fsSL --retry 5 $P/OPUS-NLLB/v1/mono/fa.txt.gz | gunzip | awk 'NR%12==0 && length($0)>25' > web.txt) & b=$!
    wait $a; wait $b
else # بقیه‌ی فایل لازم نیست، پس curl وسط کار قطع می‌شود
    (curl -fsSL $P/OPUS-OpenSubtitles/v2018/mono/en.txt.gz | gunzip 2>/dev/null | head -9000000 > subs.txt) || true
fi
wc -lc ./*.txt
python3 "$here/learn.py" "$lang" h.whl "$out" ./*.txt