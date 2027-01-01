# متنِ سندهای jsonl را خط به خط بیرون می‌دهد و بعد از چند مگابایت می‌ایستد:  ... | python3 text.py <مگابایت>
import json
import sys

left = int(sys.argv[1]) * 1000000
for doc in sys.stdin.buffer:
    try:
        t = json.loads(doc)['text']
    except (ValueError, KeyError):
        continue  # آخرین خطِ دانلودِ نیمه‌کاره
    for l in t.replace('\\n', '\n').split('\n'):
        if 25 < len(l) < 600:
            b = (l + '\n').encode('utf-8')
            sys.stdout.buffer.write(b)
            left -= len(b)
    if left < 0:
        break
