#!/usr/bin/env bash
# فایل‌های android/words/{fa,en}.{txt,lm} را از نو می‌سازد (چند دقیقه و چند گیگابایت دانلود؛ در ساخت معمولی برنامه لازم نیست).
#   learn.sh fa|en <پوشه‌ی خروجی>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); lang=$1; mkdir -p "$2"; out=$(realpath "$2")
cd "$(mktemp -d)"
P=https://object.pouta.csc.fi
curl -fsSL --retry 5 https://files.pythonhosted.org/packages/14/85/02f95ca414a5d629239a3fde8f4134a2355dd023044219192e48562dee71/hazm-0.12.1-py3-none-any.whl -o h.whl
echo "91507896f5b77dcfe26c710b457801e1204ab0d86dcb756a7ab5912719108db0  h.whl" | sha256sum -c -
part() { (curl -fsSL --retry 5 "$1" | $2 2>/dev/null | python3 "$here/text.py" "$3") || true; }  # بقیه‌ی فایل لازم نیست
M=https://huggingface.co/datasets/allenai/MADLAD-400/resolve/main/data
if [ "$lang" = fa ]; then
    (curl -fsSL --retry 5 $P/OPUS-OpenSubtitles/v2018/mono/fa.txt.gz | gunzip > subs.txt) & a=$!
    H=https://data.hplt-project.org/two/cleaned/pes_Arab
    (part $M/fa/fa_clean_0000.jsonl.gz gunzip 110; part $M/fa/fa_clean_0009.jsonl.gz gunzip 110) > google.txt & b=$!
    (part $H/3.jsonl.zst "zstd -dc" 110; part $H/6.jsonl.zst "zstd -dc" 110) > web.txt & c=$!
    K=https://raw.githubusercontent.com/b00f/lilak/master/src/data
    (curl -fsSL --retry 5 $K/lexicon | cut -d, -f1; curl -fsSL --retry 5 $K/dic_users) > lexicon
    wait $a; wait $b; wait $c
else # بقیه‌ی فایل لازم نیست، پس curl وسط کار قطع می‌شود
    (curl -fsSL $P/OPUS-OpenSubtitles/v2018/mono/en.txt.gz | gunzip 2>/dev/null | head -9000000 > subs.txt) || true
    part $M/en/en_clean_0000.jsonl.gz gunzip 250 > google.txt
    curl -fsSL --retry 5 "https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/refs/heads/main/dictionaries/en_US_wordlist.combined.gz?format=TEXT" | base64 -d | gunzip | sed -n 's/^ word=\([^,]*\),.*/\1/p' > lexicon
fi
wc -lc ./*.txt lexicon
for f in ./*.txt lexicon; do [ "$(wc -c < "$f")" -gt 300000 ] || { echo "too small: $f"; exit 1; }; done
export LEXICON=$PWD/lexicon
python3 "$here/learn.py" "$lang" h.whl "$out" ./*.txt