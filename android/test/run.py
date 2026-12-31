# برنامه را روی گوشی مجازی مثل یک کاربر امتحان می‌کند: کادر را لمس می‌کند، میکروفون را می‌زند
# و متنی را که در کادر نشسته با حرفِ گفته‌شده می‌سنجد.
import os
import re
import subprocess
import sys
import time

APK, HOST, SPEECH, OUT, PART = sys.argv[1:6]
PKG = 'ir.moalla.voicetype'
LIMIT = 0.25  # گوینده مصنوعی است، پس کمی خطا طبیعی است
os.makedirs(OUT, exist_ok=True)
SLOW = 'arm' in APK  # روی شبیه‌ساز، دستورهای ARM ترجمه می‌شوند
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


def settle(quiet=5, most=150):
    wait('SPEECH END', 90)
    end, old, since = time.time() + most, None, time.time()
    while time.time() < end:
        now = log().count('TEXT [')
        if now != old:
            old, since = now, time.time()
        elif time.time() - since > quiet:
            return
        time.sleep(0.5)


def text():
    return (last(r'TEXT \[(.*)\]') or '').strip('"')


adb('install', '-r', '-g', APK, check=True)
adb('install', '-r', '-g', HOST, check=True)
sh('settings put secure show_ime_with_hard_keyboard 1')
sdk = int(sh('getprop ro.build.version.sdk'))
print('sdk', sdk, sh('getprop ro.product.cpu.abilist').strip(), W, H, flush=True)


def bubble_part():
    # صفحه‌ی برنامه پیش از راه‌اندازی و بعد از آن
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(3)
    sh(f'settings put secure enabled_accessibility_services {PKG}/{PKG}.BubbleService')
    sh('settings put secure accessibility_enabled 1')
    time.sleep(3)
    sh('input keyevent 3')
    time.sleep(1)
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(2)

    # ۱. میکروفون شناور در یک کادر گفت‌وگو؛ به نوشته‌ی قبلی کاربر نباید دست بخورد
    ref = speech('short')
    host('chat', '--es text ABC')
    p = bubble()
    ok('bubble appears', p is not None, str(p))
    shot('bubble-1-idle')
    if p:
        tap(p)
        end = time.time() + (40 if SLOW else 9)
        while len(text()) <= 5 and time.time() < end:
            time.sleep(0.2)
        shot('bubble-2-listening')
        live = text()
        ok('live text in the field while talking', len(live) > 5, live)
        settle(20 if SLOW else 5)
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
    s = wait(r'SENT \[(.*)\]', 120 if SLOW else 30)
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
        settle(20 if SLOW else 5)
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
        settle(20 if SLOW else 5)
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
    sh('cmd uimode night yes')
    time.sleep(2)
    host('chat')
    bubble()
    shot('bubble-4-dark')


def front():
    return re.findall(r'(?:topResumedActivity|mResumedActivity)[^\n]*', sh('dumpsys activity activities'))[:1]


def press(name):
    """دکمه‌ای را از روی نوشته‌اش پیدا می‌کند و می‌زند."""
    sh('uiautomator dump /sdcard/ui.xml')
    m = re.search(r'text="' + name + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh('cat /sdcard/ui.xml'))
    if m:
        x1, y1, x2, y2 = map(int, m.groups())
        tap(f'{(x1 + x2) // 2} {(y1 + y2) // 2}')
    return bool(m)


def keys():
    """جای کلیدهایی که الان روی صفحه‌اند."""
    time.sleep(1.6)
    return {k: (int(x), int(y)) for k, x, y in re.findall(r'(\S+?)@(\d+),(\d+)', last(r'KEYS (.*)') or '')}


def types(k, word):
    for ch in word:
        tap('%d %d' % k[ch])
        time.sleep(0.25)
    time.sleep(1)


def drag(k, word):
    """انگشت بی‌برداشتن از روی حرف‌ها رد می‌شود."""
    p = [k[ch] for ch in word]
    if len(p) == 2:
        sh('input swipe %d %d %d %d 350' % (*p[0], *p[1]))
    else:
        steps = ['DOWN %d %d' % p[0]]
        for a, b in zip(p, p[1:]):
            steps += ['MOVE %d %d' % (a[0] + (b[0] - a[0]) * i / 4, a[1] + (b[1] - a[1]) * i / 4) for i in range(1, 5)]
        steps.append('UP %d %d' % p[-1])
        sh('; '.join('input motionevent ' + s for s in steps))
    time.sleep(1.5)


def keyboard_part():
    # ۱. راه‌اندازی: یک دکمه، برگشتِ خودکار بعد از روشن شدن کلید، باز شدن خودکار پنجره‌ی انتخاب
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(3)
    shot('app-1-setup')
    ok('setup button', press('شروع'))
    time.sleep(4)
    shot('app-2-settings')
    ok('keyboard settings open', PKG + '/.MainActivity' not in str(front()), str(front()))
    sh(f'ime enable {PKG}/.VoiceKeyboard')
    time.sleep(4)
    shot('app-3-choose')
    ok('comes back by itself', PKG + '/.MainActivity' in str(front()), str(front()))
    ok('keyboard list opens by itself', 'com.android.server.inputmethod' in sh('dumpsys window windows') or 'mShowingDialog=true' in sh('dumpsys input_method') or 'Select input method' in sh('dumpsys window windows') or 'InputMethod' in str(re.findall(r'mCurrentFocus[^\n]*', sh('dumpsys window'))))
    sh('input keyevent 4')
    sh(f'ime set {PKG}/.VoiceKeyboard')
    time.sleep(1)
    sh('input keyevent 3')
    time.sleep(1)
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(2)
    shot('app-4-ready')
    for i in range(5, 8):
        sh(f'input swipe {W // 2} {int(H * .85)} {W // 2} {int(H * .2)} 400')
        time.sleep(1.2)
        shot(f'app-{i}')

    # ۲. صدا، با دکمه‌ی میکروفون بالای کلیدها
    ref = speech('short')
    host('chat', '--es text ABC')
    m = wait(r'MICBAR (\d+ \d+)', 15)
    time.sleep(2)
    shot('keyboard-1-idle')
    tap(last(r'MICBAR (\d+ \d+)') or m)
    time.sleep(4)
    shot('keyboard-2-listening')
    settle(20 if SLOW else 5)
    shot('keyboard-3-text')
    t = text()
    e = errors(ref, t[3:])
    ok('text right (keyboard)', t.startswith('ABC ') and e < LIMIT, f'{e:.2f} [{t}]')
    ok('bubble stays away', last(r'BUBBLE (\d+ \d+|hidden)') in (None, 'hidden'))

    # ۳. تایپ با انگشت، پیشنهاد، سوایپ
    speech(None)
    host('chat')
    k = keys()
    types(k, 'سلا')
    shot('keyboard-4-ideas')
    ideas = last(r'IDEAS \[(.*)\]') or ''
    ok('suggests while typing', 'سلام' in ideas, ideas)
    types(k, 'م')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok('typing with fingers', text() == 'سلام ', f'[{text()}]')
    drag(k, 'را')
    ok('swipe, short word', text() == 'سلام را', f'[{text()}] {last(r"SWIPE (.*)")}')
    tap('%d %d' % k['#2'])
    time.sleep(1)
    ok('erase takes the whole swiped word', text() == 'سلام ', f'[{text()}]')
    if sdk >= 31:
        for word, path in (('شما', 'شما'), ('دوست', 'دوست')):
            drag(k, path)
            shot(f'keyboard-5-swipe-{len(path)}')
            ok(f'swipe {word}', word in (last(r'SWIPE (.*)') or ''), last(r'SWIPE (.*)'))
        ok('space between swiped words', text().count(' ') == 2, f'[{text()}]')
    else:
        drag(k, 'را')
    tap('%d %d' % k['.'])
    time.sleep(1)
    ok('mark sticks to the word', text().endswith('.') and not text().endswith(' .'), f'[{text()}]')

    # ۳ب. فهم جمله: کلمه‌ی بعد، اصلاح غلط و برگرداندنش
    host('chat')
    k = keys()
    types(k, 'صبح')
    tap('%d %d' % k['#8'])
    time.sleep(1.5)
    ideas = last(r'IDEAS \[(.*)\]') or ''
    shot('keyboard-5-next-word')
    ok('next word is guessed', 'بخیر' in ideas, ideas)
    types(k, 'ممنن')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok('typo is fixed', text() == 'صبح ممنون ', f'[{text()}] {last(r"FIX (.*)")}')
    tap('%d %d' % k['#2'])
    time.sleep(1)
    ok('erase brings the own word back', text() == 'صبح ممنن ', f'[{text()}]')

    # ۴. صفحه‌های دیگر کیبورد
    host('chat')
    k = keys()
    tap('%d %d' % k['#5'])
    k = keys()
    types(k, '۱۲')
    shot('keyboard-6-symbols')
    ok('numbers', text() == '۱۲', f'[{text()}]')
    tap('%d %d' % k['#7'])
    k = keys()
    tap('%d %d' % k['#10'])
    time.sleep(2)
    shot('keyboard-7-emoji')
    tap('60 %d' % k['ض'][1])
    time.sleep(1)
    ok('emoji', len(text()) > 2, f'[{text()}]')
    host('chat')
    k = keys()
    tap('%d %d' % k['#4'])
    k = keys()
    types(k, 'hello')
    shot('keyboard-8-english')
    ok('english, first letter big', text() == 'Hello', f'[{text()}]')
    tap('%d %d' % k['#4'])
    time.sleep(1)

    # ۵. «تمام» از راه کیبورد
    speech('send')
    host('chat')
    m = wait(r'MICBAR (\d+ \d+)', 15)
    time.sleep(1.5)
    tap(last(r'MICBAR (\d+ \d+)') or m)
    s = wait(r'SENT \[(.*)\]', 120 if SLOW else 30)
    ok('"tamam" sends (keyboard)', bool(s) and 'تمام' not in s and len(s) > 10, str(s))

    # ۶. رمز: میکروفون خاموش، حروف انگلیسی
    host('password')
    k = keys()
    shot('keyboard-9-password')
    ok('english letters on passwords', 'q' in k)

    sh('cmd uimode night yes')
    time.sleep(2)
    speech(None)
    host('chat')
    time.sleep(3)
    shot('keyboard-dark')
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(2)
    shot('app-dark')

(bubble_part if PART == 'bubble' else keyboard_part)()

crash = adb('logcat', '-d', '-b', 'crash')
ok('no crash', PKG not in crash, crash[:1500] if PKG in crash else '')
for name, a in (('logcat', ['-t', '5000']), ('crash', ['-b', 'crash'])):
    with open(f'{OUT}/{name}.txt', 'w', encoding='utf-8') as f:
        f.write(adb('logcat', '-d', *a))
print('memory:', re.findall(r'TOTAL.*', sh(f'dumpsys meminfo {PKG}'))[:2])
print('FAILED: ' + ', '.join(bad) if bad else 'ALL PASSED')
sys.exit(bool(bad))
