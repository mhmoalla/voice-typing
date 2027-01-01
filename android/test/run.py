# برنامه را روی گوشی مجازی مثل یک کاربر امتحان می‌کند: کادر را لمس می‌کند، میکروفون را می‌زند
# و متنی را که در کادر نشسته با حرفِ گفته‌شده می‌سنجد.
import os
import re
import subprocess
import sys
import time

APK, HOST, SPEECH, OUT, PART = sys.argv[1:6]
MODELS = os.path.join(os.path.dirname(APK), 'models')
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


marks = 0


def clear():
    """از این‌جا به بعد. پاک کردنِ خودِ گزارش روی بعضی اندرویدها همیشه کار نمی‌کند، پس نشانه هم گذاشته می‌شود."""
    global marks
    marks += 1
    sh(f'logcat -c; log -t VoiceType MARK{marks}END')


def log():
    return adb('logcat', '-d', '-v', 'raw', '-s', 'VoiceType:*', 'HOST:*').split(f'MARK{marks}END')[-1]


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


def models(*names):
    """مدل‌ها برای آزمایش‌ها آماده در گوشی گذاشته می‌شوند؛ دانلودِ خود برنامه جدا آزمایش می‌شود."""
    sh(f'run-as {PKG} mkdir -p files/models')
    for n in names:
        adb('push', f'{MODELS}/{n}', f'/data/local/tmp/{n}', check=True)
        sh(f'chmod 644 /data/local/tmp/{n}; run-as {PKG} cp /data/local/tmp/{n} files/models/{n}; rm /data/local/tmp/{n}')


W, H = map(int, re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1])


def host(mode, extra=''):
    sh('am force-stop test.host')
    time.sleep(1.5)
    clear()
    sh(f'am start -W -n test.host/.HostActivity --es mode {mode} {extra}')
    time.sleep(2)
    # اگر کیبورد خودش باز شده، این لمس به جای کادر به یکی از کلیدهایش می‌خورد
    if 'mInputShown=true' not in sh('dumpsys input_method'):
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
        if last(r'STATE (\w+)') == 'LISTENING':  # شاید از سکوت خودش تمام کرده باشد
            tap(p)
        time.sleep(1)
        end = time.time() + 150
        while last(r'STATE (\w+)') not in (None, 'IDLE') and time.time() < end:
            time.sleep(0.5)
    time.sleep(3)


def settle(quiet=5, most=150):
    wait('SPEECH END', 90)
    end, old, since = time.time() + most, None, time.time()
    while time.time() < end:
        now = log().count('TEXT ['), last(r'LAG (\d)') == '1' and time.time()  # تا موتور عقب است، آرام نشده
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
sh('settings put global hide_error_dialogs 1')  # پیامِ «لانچر جواب نمی‌دهد»ِ خود شبیه‌ساز روی برنامه می‌افتاد
sdk = int(sh('getprop ro.build.version.sdk'))
print('sdk', sdk, sh('getprop ro.product.cpu.abilist').strip(), W, H, flush=True)


def bubble_part():
    models('fa.tzf', 'silero_vad.onnx')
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


BOUNDS = r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'


def press(name, kind='text'):
    """دکمه‌ای را از روی نوشته‌اش پیدا می‌کند و می‌زند."""
    for _ in range(4):
        sh('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml')
        ui = sh('cat /sdcard/ui.xml')
        # پیامِ «لانچر جواب نمی‌دهد»ِ خود شبیه‌ساز گاهی روی برنامه می‌افتد
        stuck = "isn't responding" in ui or 'isn&apos;t responding' in ui
        m = re.search('text="(Close app)' + BOUNDS, ui) if stuck else re.search(kind + '="(' + name + ')(?: ?[A-Zآ-ی]{2,6})?' + BOUNDS, ui)
        if m:
            x1, y1, x2, y2 = map(int, m.groups()[1:])
            tap(f'{(x1 + x2) // 2} {(y1 + y2) // 2}')
            if not stuck:
                return True
        time.sleep(1.5)
    return False


def touch(name):
    """دکمه‌ای از خود کیبورد؛ uiautomator پنجره‌ی کیبورد را نمی‌بیند، پس خود کیبورد جایش را می‌گوید."""
    time.sleep(1.2)
    m = re.findall(r'\{' + re.escape(name) + r'@(\d+ \d+)\}', last(r'VIEWS (.*)') or '')
    if m:
        tap(m[0])
    return bool(m)


def keys():
    """جای کلیدهایی که الان روی صفحه‌اند."""
    time.sleep(1.6)
    return {k: (int(x), int(y)) for k, x, y in re.findall(r'(\S+?)@(\d+),(\d+)', last(r'KEYS (.*)') or wait(r'KEYS (.*)', 15) or '')}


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


def mic():
    time.sleep(3)
    return last(r'MICBAR (\d+ \d+)') or wait(r'MICBAR (\d+ \d+)', 15)


def more_part():
    """امکانات نسخه‌ی ۱.۳: دانلود با اولین لمسِ میکروفون، اعراب، اصلاح با یک لمس، متن‌ها، فاصله‌ی نگه‌داشته، تم‌ها و پیام صوتی."""
    # بعد از نصب، گوشی چند لحظه بعد کیبورد تازه را می‌شناسد
    for _ in range(20):
        sh(f'ime enable {PKG}/.VoiceKeyboard; ime set {PKG}/.VoiceKeyboard')
        if PKG in sh('settings get secure default_input_method'):
            break
        time.sleep(1)
    # ۱. اولین لمس میکروفون: انتخاب و دانلود
    speech(None)
    host('chat')
    tap(mic())
    time.sleep(3)
    shot('more-1-download')
    ok('first tap opens the download window', 'ModelActivity' in str(front()), str(front()))
    ok('download button', press('دانلود فارسی', 'content-desc'))
    time.sleep(2)
    shot('more-2-downloading')
    m = wait(r'MODEL (.*)', 240)
    ok('model downloads from its own source', m == 'fa ready', str(m))
    time.sleep(1)
    shot('more-3-downloaded')
    press('بستن')
    time.sleep(1)
    ref = speech('short')
    host('chat')
    tap(mic())
    time.sleep(2)
    shot('more-4-listening')
    settle(20 if SLOW else 5)
    e = errors(ref, text())
    ok('downloaded model writes', e < LIMIT, f'{e:.2f} [{text()}]')

    # ۲. کلمه‌ی پایانِ دلخواه
    speech('send2')
    host('chat')
    tap(mic())
    s = wait(r'SENT \[(.*)\]', 120 if SLOW else 30)
    ok('"ersal" sends', bool(s) and 'ارسال' not in s and len(s) > 10, f"{s} heard: {re.findall(r'(?:ALONE|COMMIT) .*', log())}")

    n = wait(r'LEARNED (\d+)', 10)
    ok('words of a sent message are learned', int(n or 0) > 3, str(n))

    # کلمه‌ی شبیه («پارسال») نباید پیام را بفرستد
    speech('notsend')
    host('chat')
    tap(mic())
    s = wait(r'SENT \[(.*)\]', 60 if SLOW else 14)
    ok('a word like "ersal" does not send', not s and len(text()) > 10, f'{s} [{text()}]')

    # ۳. نگه داشتن فاصله
    ref = speech('short')
    host('chat')
    k = keys()
    sh('input swipe %d %d %d %d %d' % (*k['#8'], *k['#8'], 40000 if SLOW else 10000))
    settle(20 if SLOW else 5)
    shot('more-5-hold-space')
    e = errors(ref, text())
    ok('hold space and talk', e < LIMIT, f'{e:.2f} [{text()}]')
    speech(None)
    host('chat')
    k = keys()
    types(k, 'سلام')
    sh('input swipe %d %d %d %d 480' % (*k['#8'], *k['#8']))
    time.sleep(4)
    ok('slow tap on space is still a space', text() == 'سلام ', f'[{text()}]')

    # ۴. نیم‌فاصله، نقطه با دو فاصله
    host('chat')
    k = keys()
    types(k, 'می')
    tap('%d %d' % k['#8'])
    types(k, 'خواهم')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok('half space by itself', text() == 'می\u200cخواهم ', f'[{text()}] {last(r"JOIN (.*)")}')
    types(k, 'سلام')
    sh('input tap %d %d & sleep 0.25; input tap %d %d; wait' % (*k['#8'], *k['#8']))
    time.sleep(1)
    ok('double space makes a dot', text() == 'می\u200cخواهم سلام. ', f'[{text()}]')

    # ۵. اصلاح با یک لمس، وسط کلمه‌ای که از قبل نوشته شده
    host('chat', '--es text سلام\\ دوصت\\ من')
    time.sleep(1)
    sh('input keyevent 22 22 22 22 22')
    time.sleep(2)
    ideas = last(r'IDEAS \[(.*)\]') or ''
    shot('more-6-fix-word')
    ok('close words for the wrong word', 'دوست' in ideas, ideas)
    if 'دوست' in ideas:
        touch('دوست')
        time.sleep(1)
        ok('one tap changes the whole word', text() == 'سلام دوست من', f'[{text()}]')

    # ۶. کشیدن از پاک‌کن به چپ و برگشتن
    host('chat', '--es text یک\\ دو\\ سه\\ چهار')
    k = keys()
    x, y = k['#2']
    d = int(sh('wm density').split()[-1]) / 160
    sh('; '.join(f'input motionevent {a} {int(x - d * n)} {y}' for a, n in (('DOWN', 0), ('MOVE', 30), ('MOVE', 58), ('UP', 58))) if sdk >= 31 else f'input swipe {x} {y} {int(x - d * 58)} {y} 300')
    time.sleep(1)
    ok('sliding from erase takes words', text().strip() in ('یک دو', 'یک'), f'[{text()}]')

    host('chat', '--es text سلام\\ 😀\\ 😀')
    k = keys()
    sh('; '.join(f'input motionevent {a} {int(k["#2"][0] - d * n)} {k["#2"][1]}' for a, n in (('DOWN', 0), ('MOVE', 15), ('MOVE', 32), ('UP', 32))) if sdk >= 31 else 'input tap %d %d; sleep 0.3; input tap %d %d; sleep 0.3; input tap %d %d' % (k['#2'] * 3))
    time.sleep(1)
    ok('emoji goes whole', text().strip() == 'سلام', ascii(text()))

    # ۶ب. علامت بعد از پیشنهاد می‌چسبد و فاصله بعد از آن می‌آید
    host('chat')
    k = keys()
    types(k, 'سلا')
    if touch('سلام'):
        time.sleep(1)
        tap('%d %d' % k['،'])
        time.sleep(1)
        ok('space moves after the mark', text() == 'سلام، ', f'[{text()}]')
    else:
        ok('suggestion can be picked', False, str(last(r'IDEAS (.*)')))

    # ۶ج. املای هم‌صدا درست می‌شود، نام کاربری دست نمی‌خورد
    host('chat')
    k = keys()
    types(k, 'حظور')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok('spelling by sound is fixed', text() == 'حضور ', f'[{text()}]')
    host('chat', '--es text @')
    k = keys()
    types(k, 'ممنن')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok('names after @ stay', text() == '@ممنن ', f'[{text()}]')

    # ۷. اعراب
    host('chat')
    k = keys()
    tap('%d %d' % k['#11'])
    k = keys()
    shot('more-7-marks')
    types(k, 'کَ')
    ok('fatha is written', text() == 'کَ', f'[{text()}]')
    tap('%d %d' % k['#11'])

    # ۸. متن‌ها: پیام قبلی در «گفته‌ها» هست
    host('chat')
    time.sleep(2)
    ok('texts button', touch('متن‌های کپی‌شده و آماده'))
    time.sleep(1)
    shot('more-8-clips')
    touch('گفته‌ها')
    time.sleep(1)
    shot('more-9-said')

    # ۹. ایموجی با جست‌وجو
    host('chat')
    k = keys()
    tap('%d %d' % k['#10'])
    time.sleep(1.5)
    shot('more-10-emoji')
    ok('emoji search opens', touch('جست‌وجوی ایموجی'))
    k = keys()
    types(k, 'گل')
    n = int(last(r'EMOJI (\d+)') or 0)
    shot('more-11-emoji-search')
    ok('emoji by name', n > 5 and text() == '', f'{n} [{text()}]')
    touch('🌹')
    time.sleep(1)
    ok('found emoji is written', len(text()) > 0, f'[{text()}]')

    # ۱۰. انگلیسی: میکروفون مدل انگلیسی را می‌خواهد و با آن می‌نویسد
    host('chat')
    k = keys()
    tap('%d %d' % k['#4'])
    time.sleep(1)
    tap(mic())
    time.sleep(2)
    ok('english asks for its own model', 'ModelActivity' in str(front()), str(front()))
    shot('more-12-english-model')
    press('بستن')
    models('en-fa.tzf')
    ref = speech('english')
    host('chat')
    tap(mic())
    settle(20 if SLOW else 5)
    e = errors(ref.lower(), text().lower())
    ok('english speech on the english layout', e < 0.3, f'{e:.2f} [{text()}]')
    k = keys()
    tap('%d %d' % k['#4'])

    # ۱۱. پیام صوتی به متن
    ref = speech('short')
    adb('push', f'{SPEECH}/short.ogg', '/data/local/tmp/short.ogg', check=True)
    sh(f'chmod 644 /data/local/tmp/short.ogg; run-as {PKG} cp /data/local/tmp/short.ogg files/short.ogg')
    sh(f'am start -n {PKG}/.SoundActivity -d file:///data/data/{PKG}/files/short.ogg')
    t = wait(r'SOUND \[(.*)\]', 200 if SLOW else 60)
    shot('more-13-voice-message')
    e = errors(ref, t or '')
    ok('voice message to text', e < LIMIT, f'{e:.2f} [{t}]')

    # ۱۱ب. فایل بلند: تکه‌ها با زمانشان؛ و وسطِ کار، تایپ صوتی معطل نمی‌ماند
    adb('push', f'{SPEECH}/hour.ogg', '/data/local/tmp/hour.ogg', check=True)
    sh(f'chmod 644 /data/local/tmp/hour.ogg; run-as {PKG} cp /data/local/tmp/hour.ogg files/hour.ogg')
    speech('short')
    clear()
    sh(f'am start -n {PKG}/.SoundActivity -d file:///data/data/{PKG}/files/hour.ogg')
    time.sleep(2)
    shot('more-13b-working')
    host('chat')
    tap(mic())
    settle(20 if SLOW else 5)
    e, early = errors(ref, text()), last(r'SOUND \[(.*)\]') is None
    ok('typing by voice while a file is read', e < LIMIT, f'{e:.2f} [{text()}] file still going: {early}')
    with open(f'{SPEECH}/long.txt', encoding='utf-8') as f:
        whole = f.read() * 8
    t = last(r'SOUND \[(.*)\]') or wait(r'SOUND \[(.*)\]', 1500 if SLOW else 600)
    size, parts = map(int, (re.findall(r'LENGTH (\d+) parts (\d+)', log()) or [(0, 0)])[-1])
    e = errors(whole[:len(t or '')], t or '')
    ok('long file to text', e < LIMIT and 6 <= parts <= 20 and .85 < size / len(whole) < 1.15, f'{e:.2f} parts {parts} length {size} of {len(whole)}')
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(2)
    shot('more-13c-home')
    ok('open a text from the list', press('hour'))
    time.sleep(3)
    shot('more-13d-text')
    sh('input keyevent 4')

    # ۱۱پ. خاموش و روشن کردنِ کیبورد از داخل برنامه
    time.sleep(1)
    press('کیبورد صوتی')
    time.sleep(1)
    shot('more-13e-off')
    press('خاموش شود')
    ok('keyboard is off', any(PKG not in sh('ime list -a -s') or time.sleep(1) for _ in range(15)), sh('ime list -a -s'))
    shot('more-13f-off')
    press('کیبورد صوتی')
    ok('keyboard is back in the phone list', any(PKG in sh('ime list -a -s') or time.sleep(1) for _ in range(20)), sh('ime list -a -s'))
    time.sleep(3)
    shot('more-13g-on')
    for _ in range(10):
        sh(f'ime enable {PKG}/.VoiceKeyboard; ime set {PKG}/.VoiceKeyboard')
        if PKG in sh('settings get secure default_input_method'):
            break
        time.sleep(1)

    # ۱۲. تنظیمات و تم‌ها
    sh(f'am start -W -n {PKG}/.SettingsActivity')
    time.sleep(2)
    shot('more-14-settings')
    for i in range(15, 20):
        sh(f'input swipe {W // 2} {int(H * .85)} {W // 2} {int(H * .2)} 400')
        time.sleep(1.2)
        shot(f'more-{i}-settings')
    for name in ('sky', 'paper', 'clear', 'night'):
        sh(f"run-as {PKG} sed -i '/name=.theme./d; s#</map>#<string name=\"theme\">{name}</string>\\n</map>#' shared_prefs/settings.xml; am force-stop {PKG}")
        sh(f'ime set {PKG}/.VoiceKeyboard')
        host('chat')
        time.sleep(3)
        shot(f'theme-{name}')


def keyboard_part():
    models('fa.tzf', 'silero_vad.onnx')
    # ۱. راه‌اندازی: یک دکمه، برگشتِ خودکار بعد از روشن شدن کلید، باز شدن خودکار پنجره‌ی انتخاب
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(3)
    shot('app-1-setup')
    ok('setup button', press('کیبورد صوتی'))
    time.sleep(4)
    shot('app-2-settings')
    ok('keyboard settings open', PKG + '/.MainActivity' not in str(front()), str(front()))
    sh(f'ime enable {PKG}/.VoiceKeyboard')
    time.sleep(4)
    shot('app-3-choose')
    ok('comes back by itself', PKG + '/.MainActivity' in str(front()), str(front()))
    def listed():
        if 'mShowingDialog=true' in sh('dumpsys input_method') or 'InputMethod' in str(re.findall(r'mCurrentFocus[^\n]*', sh('dumpsys window'))) or 'Select input method' in sh('dumpsys window windows'):
            return True
        sh('uiautomator dump /sdcard/ui.xml')
        return 'فارسی و انگلیسی' in sh('cat /sdcard/ui.xml')
    ok('keyboard list opens by itself', any(listed() or time.sleep(1) for _ in range(8)))
    sh('input keyevent 4')
    sh(f'ime set {PKG}/.VoiceKeyboard')
    time.sleep(1)
    sh('input keyevent 3')
    time.sleep(1)
    sh(f'am start -W -n {PKG}/.MainActivity')
    time.sleep(2)
    shot('app-4-ready')
    press('راهنما')
    for i in range(5, 9):
        time.sleep(1.5)
        shot(f'app-{i}')
        sh(f'input swipe {W // 2} {int(H * .85)} {W // 2} {int(H * .2)} 400')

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
    tap('60 %d' % k['ش'][1])
    time.sleep(1)
    ok('emoji', len(text()) > 2, f'[{text()}]')
    host('chat')
    k = keys()
    tap('%d %d' % k['#4'])
    k = keys()
    types(k, 'hello')
    shot('keyboard-8-english')
    ok('english, first letter big', text() == 'Hello', f'[{text()}]')
    tap('%d %d' % k['#8'])
    types(k, 'im')
    tap('%d %d' % k['#8'])
    time.sleep(1)
    ok("im becomes I'm", text() == "Hello I'm ", f'[{text()}]')
    tap('%d %d' % k['#4'])
    time.sleep(1)

    # ۵. «تمام» از راه کیبورد
    speech('send')
    host('chat')
    m = wait(r'MICBAR (\d+ \d+)', 15)
    time.sleep(3)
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

{'bubble': bubble_part, 'keyboard': keyboard_part, 'more': more_part}[PART]()

crash = adb('logcat', '-d', '-b', 'crash')
ok('no crash', PKG not in crash, crash[:1500] if PKG in crash else '')
for name, a in (('logcat', ['-t', '5000']), ('crash', ['-b', 'crash'])):
    with open(f'{OUT}/{name}.txt', 'w', encoding='utf-8') as f:
        f.write(adb('logcat', '-d', *a))
print('memory:', re.findall(r'TOTAL.*', sh(f'dumpsys meminfo {PKG}'))[:2])
print('FAILED: ' + ', '.join(bad) if bad else 'ALL PASSED')
sys.exit(bool(bad))
