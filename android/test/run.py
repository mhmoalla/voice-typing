# برنامه را روی گوشی مجازی مثل یک کاربر امتحان می‌کند: کادر را لمس می‌کند، میکروفون را می‌زند
# و متنی را که در کادر نشسته با حرفِ گفته‌شده می‌سنجد.
import os
import re
import subprocess
import sys
import time

APK, HOST, SPEECH, OUT = sys.argv[1:5]
PKG = 'ir.moalla.voicetype'
LIMIT = 0.25  # گوینده مصنوعی است، پس کمی خطا طبیعی است
os.makedirs(OUT, exist_ok=True)
bad = []


def adb(*a, check=False):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=180)
    if check and r.returncode:
        raise SystemExit(f'adb {a}: {r.stdout} {r.stderr}')
    return r.stdout.decode('utf-8', 'replace')


def sh(c):
    return adb('shell', c)


def shot(name):
    png = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout
    with open(f'{OUT}/{name}.png', 'wb') as f:
        f.write(png)


def log():
    return adb('logcat', '-d', '-v', 'raw', '-s', 'VoiceType:*', 'HOST:*')


def last(pattern):
    m = re.findall(pattern, log())
    return m[-1] if m else None


def wait(pattern, seconds):
    end = time.time() + seconds
    while time.time() < end:
        x = last(pattern)
        if x is not None:
            return x
        time.sleep(0.4)
    return None


def ok(name, good, note=''):
    print(('PASS ' if good else 'FAIL ') + name, note, flush=True)
    if not good:
        bad.append(name)
        shot('fail-' + re.sub(r'\W+', '-', name))


def letters(t):
    t = t.replace('\u200c', '').replace('ي', 'ی').replace('ك', 'ک').replace('\\n', ' ')
    return ''.join(re.findall(r'\w+', t))


def errors(ref, got):
    a, b = letters(ref), letters(got)
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1] / max(1, len(a))


def speech(name):
    if name is None:
        sh(f'run-as {PKG} rm -f files/speech.pcm')
        return ''
    adb('push', f'{SPEECH}/{name}.pcm', '/data/local/tmp/speech.pcm', check=True)
    sh(f'chmod 644 /data/local/tmp/speech.pcm; run-as {PKG} mkdir -p files; run-as {PKG} cp /data/local/tmp/speech.pcm files/speech.pcm')
    with open(f'{SPEECH}/{name}.txt', encoding='utf-8') as f:
        return f.read()


W, H = map(int, re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1])


def host(mode, extra=''):
    sh('am force-stop test.host')
    time.sleep(1.5)
    adb('logcat', '-c')
    sh(f'am start -W -n test.host/.HostActivity --es mode {mode} {extra}')
    time.sleep(2)
    sh(f'input tap {W // 3} {int(H * (0.3 if mode == "web" else 0.92))}')


def bubble():
    wait(r'BUBBLE (\d+ \d+)', 12)
    time.sleep(1.5)  # تا جایش زیر انگشت عوض نشود
    end = last(r'BUBBLE (\d+ \d+|hidden)')
    return None if end in (None, 'hidden') else end


def tap(p):
    sh(f'input tap {p}')


def stop():
    p = last(r'BUBBLE (\d+ \d+)')
    if p:
        tap(p)
    time.sleep(3)


def text():
    return (last(r'TEXT \[(.*)\]') or '').strip('"')


adb('install', '-r', '-g', APK, check=True)
adb('install', '-r', '-g', HOST, check=True)
sh('settings put secure show_ime_with_hard_keyboard 1')
sdk = int(sh('getprop ro.build.version.sdk'))
print('sdk', sdk, sh('getprop ro.product.cpu.abilist').strip(), W, H, flush=True)

# صفحه‌ی برنامه پیش از راه‌اندازی و بعد از آن
sh(f'am start -W -n {PKG}/.MainActivity')
time.sleep(3)
shot('app-1-setup')
sh(f'settings put secure enabled_accessibility_services {PKG}/{PKG}.BubbleService')
sh('settings put secure accessibility_enabled 1')
time.sleep(3)
sh('input keyevent 3')
time.sleep(1)
sh(f'am start -W -n {PKG}/.MainActivity')
time.sleep(2)
shot('app-2-ready')
for i in range(3, 6):
    sh(f'input swipe {W // 2} {int(H * .85)} {W // 2} {int(H * .2)} 400')
    time.sleep(1.2)
    shot(f'app-{i}')

# ۱. میکروفون شناور در یک کادر گفت‌وگو؛ به نوشته‌ی قبلی کاربر نباید دست بخورد
ref = speech('short')
host('chat', '--es text ABC')
p = bubble()
ok('bubble appears', p is not None, str(p))
shot('bubble-1-idle')
if p:
    tap(p)
    end = time.time() + 9
    while len(text()) <= 5 and time.time() < end:
        time.sleep(0.2)
    shot('bubble-2-listening')
    live = text()
    ok('live text in the field while talking', len(live) > 5, live)
    wait('SPEECH END', 40)
    time.sleep(3)
    shot('bubble-3-text')
    stop()
    t = text()
    e = errors(ref, t[3:])
    ok('text right (bubble)', t.startswith('ABC ') and e < LIMIT, f'{e:.2f} [{t}]')

# ۲. «تمام» پیام را می‌فرستد
speech('send')
host('chat')
p = bubble()
if p:
    tap(p)
s = wait(r'SENT \[(.*)\]', 25)
time.sleep(2)
ok('"tamam" sends', bool(s) and 'تمام' not in s and len(s) > 10, str(s))
ok('nothing left after sending', text() == '', text())
shot('send')

# ۳. حرف بلند و پیوسته
ref = speech('long')
host('chat')
p = bubble()
if p:
    tap(p)
    wait('SPEECH END', 90)
    time.sleep(4)
    shot('long')
    stop()
    t = text()
    e = errors(ref, t)
    ok('long speech', e < LIMIT, f'{e:.2f} [{t}]')

# ۴. صفحه‌ی وب
ref = speech('short')
host('web')
p = bubble()
ok('bubble in a web page', p is not None, str(p))
if p:
    tap(p)
    wait('SPEECH END', 40)
    time.sleep(3)
    shot('web')
    stop()
    t = text()
    e = errors(ref, t)
    ok('text right (web)', e < LIMIT, f'{e:.2f} [{t}]')

# ۵. در کادر رمز نباید بیاید
host('password')
ok('no bubble on passwords', bubble() is None)

# ۶. میکروفون واقعی: اندروید باید صدا را بدهد، نه سکوتِ اجباری
speech(None)
host('chat')
p = bubble()
if p:
    tap(p)
    x = wait(r'MIC silenced=(\w+)', 8)
    ok('android gives the real microphone (bubble)', x == 'false' or sdk < 29, str(x))
    stop()

# ۷. کیبورد صوتی
ref = speech('short')
sh('am force-stop test.host')  # کیبورد تازه با اولین کادر باز شود و خودش شنیدن را شروع کند.sleep(2)(f'ime enable {PKG}/.VoiceKeyboard')
sh(f'ime set {PKG}/.VoiceKeyboard')
host('chat', '--es text ABC')
time.sleep(4)
shot('keyboard-1-listening')
wait('SPEECH END', 40)
time.sleep(4)
shot('keyboard-2-text')
ok('bubble steps aside for our keyboard', last(r'BUBBLE (\d+ \d+|hidden)') in (None, 'hidden'))
sh('input keyevent 4')
time.sleep(3)
t = text()
e = errors(ref, t[3:])
ok('text right (keyboard)', t.startswith('ABC ') and e < LIMIT, f'{e:.2f} [{t}]')
speech(None)
host('chat')
time.sleep(3)
shot('keyboard-3-idle')
sh('cmd uimode night yes')
time.sleep(2)
host('chat')
time.sleep(3)
shot('keyboard-4-dark')
sh(f'am start -W -n {PKG}/.MainActivity')
time.sleep(2)
shot('app-6-dark')
sh('ime reset')
time.sleep(1)
host('chat')
bubble()
shot('bubble-4-dark')

crash = adb('logcat', '-d', '-b', 'crash')
ok('no crash', PKG not in crash, crash[:1500] if PKG in crash else '')
for name, a in (('logcat', ['-t', '5000']), ('crash', ['-b', 'crash'])):
    with open(f'{OUT}/{name}.txt', 'w', encoding='utf-8') as f:
        f.write(adb('logcat', '-d', *a))
print('memory:', re.findall(r'TOTAL.*', sh(f'dumpsys meminfo {PKG}'))[:2])
print('FAILED: ' + ', '.join(bad) if bad else 'ALL PASSED')
sys.exit(bool(bad))
