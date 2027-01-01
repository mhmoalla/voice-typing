# جمله‌های آزمایش را با گوینده‌ی مصنوعی فارسی می‌سازد (۱۶ کیلوهرتز، تک‌کاناله، خام).
import io
import os
import shutil
import subprocess
import sys
import wave

import numpy as np
from piper import PiperVoice
from scipy.signal import resample_poly

voice = PiperVoice.load(sys.argv[1])
out = sys.argv[2]
os.makedirs(out, exist_ok=True)


def say(text):
    b = io.BytesIO()
    with wave.open(b, 'wb') as w:
        voice.synthesize_wav(text, w)
    b.seek(0)
    with wave.open(b) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)
        rate = w.getframerate()
    g = int(np.gcd(rate, 16000))
    return resample_poly(x, 16000 // g, rate // g)


def save(name, parts):
    x = [np.zeros(8000, np.float32)]
    for p in parts:
        x.append(say(p) if isinstance(p, str) else np.zeros(int(p * 16000), np.float32))
    x = np.concatenate(x + [np.zeros(16000, np.float32)])
    x += np.random.default_rng(1).normal(0, 12, len(x))
    np.clip(x, -32768, 32767).astype('<i2').tofile(f'{out}/{name}.pcm')
    with open(f'{out}/{name}.txt', 'w', encoding='utf-8') as f:
        f.write(' '.join(p for p in parts if isinstance(p, str)))
    print(name, round(len(x) / 16000, 1), 's')


save('short', ['سلام، حال شما چطور است؟', 0.8, 'فردا ساعت پنج به خانه‌ی مادربزرگ می‌رویم.'])
# گوینده‌ی مصنوعی هر بار کمی فرق می‌کند و گاهی «تمام» را نامفهوم می‌گوید؛ این یکی یک بار ضبط شده و مدل آن را درست می‌شنود
shutil.copy(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'send.pcm'), out)
with open(f'{out}/send.txt', 'w', encoding='utf-8') as f:
    f.write('سلام، من امروز کمی دیر می‌رسم. تمام.')
save('long', [
    'زبان فارسی یکی از زبان‌های کهن جهان است و میلیون‌ها نفر در ایران و افغانستان و تاجیکستان به آن سخن می‌گویند.',
    'دیروز با دوستانم به کوه رفتیم و کنار رودخانه چای خوردیم.',
    'هوا خنک بود و برگ درختان کم‌کم زرد می‌شد.',
    'معلم ما همیشه می‌گوید کتاب خواندن بهترین راه برای یاد گرفتن است.',
    'پدرم هر روز صبح زود بیدار می‌شود و پیش از رفتن به سر کار نان تازه می‌خرد.',
    'قرار است هفته‌ی آینده جلسه‌ای برای بررسی برنامه‌ی سال نو برگزار شود و همه‌ی همکاران باید گزارش خود را آماده کنند.',
    'اگر باران ببارد، مسابقه‌ی فوتبال به روز دیگری می‌افتد.',
])

# همان جمله به شکلِ پیام صوتیِ پیام‌رسان‌ها، و یک جمله‌ی انگلیسی
subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-f', 's16le', '-ar', '16000', '-ac', '1', '-i', f'{out}/short.pcm', '-ar', '48000', '-c:a', 'libopus', '-b:a', '24k', f'{out}/short.ogg'], check=True)
# گوینده‌ی اول کلمه‌ی تک را آن‌قدر کوتاه می‌گوید که هیچ مدلی نمی‌شنود؛ این دو با گوینده‌ی دیگری ساخته می‌شوند
# یک فایلِ بلند: جمله‌های long چند بار پشت سر هم
subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-stream_loop', '7', '-f', 's16le', '-ar', '16000', '-ac', '1', '-i', f'{out}/long.pcm', '-c:a', 'libopus', '-b:a', '24k', f'{out}/hour.ogg'], check=True)
voice = PiperVoice.load(sys.argv[4])
save('send2', ['سلام، من امروز کمی دیر می‌رسم.', 1.4, 'ارسال.'])
save('notsend', ['سلام، من امروز کمی دیر می‌رسم.', 1.4, 'پارسال.'])
voice = PiperVoice.load(sys.argv[3])
save('english', ['Hello, how are you today?', 0.8, 'We are going to my grandmother\'s house tomorrow at five.'])
