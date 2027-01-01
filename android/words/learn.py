# مدل زبانِ کیبورد را از متن‌های آزاد یاد می‌گیرد: چه کلمه‌هایی هست، هر کدام چقدر رایج است و بعد از کدام می‌آید.
#   learn.py fa <hazm.whl> <خروجی> <متن...>      |      learn.py en - <خروجی> <متن...>
# خروجی: fa.txt (کلمه و وزن) و fa.lm (دوتایی‌ها و سه‌تایی‌ها) و fa.test (یک درصدِ متن که در یادگیری دیده نشده، فقط برای آزمون)
import math
import os
import re
import struct
import sys
import time
import zipfile
from collections import Counter, defaultdict
from multiprocessing import get_context

import numpy as np

Pool = get_context('fork').Pool  # هر پردازش همان متغیرهای این‌جا را دارد

lang, hazm, out, *files = sys.argv[1:]
FA = lang == 'fa'
Z = '\u200c'
UNK, MAX, EXTRA = 65535, 64000, 40000  # EXTRA: کلمه‌های درستِ کم‌کاربرد که فقط شناخته می‌شوند، بی‌آمارِ جمله
PAIRS, TRIPLES = (900000, 700000) if FA else (600000, 400000)
FIX = str.maketrans({'ي': 'ی', 'ى': 'ی', 'ك': 'ک', 'أ': 'ا', 'إ': 'ا', 'ۀ': 'ه', 'ة': 'ه', '\u0640': None, '\u0670': None, '\u200d': None, '\u200e': None, '\u200f': None, '\u00ac': Z,
                     '’': "'", '`': "'", **{chr(c): None for c in range(0x64b, 0x656)}})
SUBS = 3  # با گوشی بیشتر محاوره نوشته می‌شود؛ پس زیرنویس‌ها (subs) سه برابرِ متنِ وب حساب می‌شوند
L = 'آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤء'
TOK = re.compile(f'[{L}{Z}]+|\\S') if FA else re.compile("[A-Za-z]+(?:'[A-Za-z]+)*|\\S")
STOP = set('.!?؟…:\n-"«»()[]')
SKIP = set('،,؛;\'*♪')
# فحش‌های انگلیسی به خواست صاحب برنامه هستند (Words.RUDE نمی‌گذارد بی‌مقدمه پیشنهاد شوند)؛ توهین‌های نژادی و مانندش نه
BAD = re.compile('^(کون(ی|م|ت|ش|و|ه|تو|شو)?|کیر.{0,3}|کس‌?(کش|شر|خل|کشا).*|کص.*|جنده.*|(ن?می‌?|همی‌?)?گا[ئی]ید.*|بگا(م|ی|د|ه)?|جاکش.*|لاشی.*|دیوث.*|حشری.*|سکس.*|پورن.*|ممه.*|شاش.*|ریدم|ریدی|برین(م|ی)?|عن|گه|گوه.?|تخمی.*|حرومزاد.*|حرامزاد.*|فاحشه.*|عوضی.*)$'
                 if FA else "^(nigg.*|fagg?ot.*|l'.*|.*'ii|ofthe|inthe|(?-i:Iike|I'.*I.*|.*[a-z]I.*))$", re.I)
TAIL = {'ها', 'های', 'هایی', 'هاش', 'هام', 'هات', 'هاشون', 'هامون', 'هاتون', 'هایش', 'هایم', 'هایت', 'هایشان', 'هایمان', 'هایتان', 'هاست', 'هاشان'}

known, verb = {}, {}
lexicon = {l.strip() for l in open(os.environ['LEXICON'], encoding='utf-8')}
if FA:
    pack = zipfile.ZipFile(hazm)
    read = lambda n: pack.read(f'hazm/data/{n}.dat').decode('utf-8').splitlines()
    for line in read('words'):
        a = line.split('\t')
        w = a[0].translate(FIX)
        if len(a) > 2 and a[1].isdigit() and (a[2] != '0' or int(a[1])) and re.fullmatch(f'[{L}{Z}]+', w):
            known.setdefault(w.replace(Z, ''), w)
    for w in sorted(lexicon): # لیلک؛ اگر یک کلمه دو شکل داشت، شکلِ هضم می‌ماند
        w = w.translate(FIX).strip(Z)
        if len(w) > 1 and re.fullmatch(f'[{L}{Z}]+', w):
            known.setdefault(w.replace(Z, ''), w)
    now, past = set(), {'اومد'}
    for line in read('verbs'):
        a = line.strip().split('#')
        if len(a) == 2:
            if a[0]:
                past.add(a[0].translate(FIX))
            now.update(x.strip().translate(FIX) for x in a[1].split(' یا ') if x.strip())
    for line in read('iverbs'):
        a = line.split()
        if len(a) >= 2:
            now.add(a[-2].translate(FIX))
    past |= {p.replace('ان', 'ون') for p in past if len(p) > 3}
    for stems, ends in ((now, 'م ی د یم ید ین ند ن ه'.split()), (past, ['', *'م ی یم ید ین ند ن'.split()])):
        for s in stems:
            for e in ends:
                if len(s + e) > 1:
                    for pre in ('می', 'نمی'):
                        verb[pre + s + e] = pre + Z + s + e


if not FA:
    known = {w.lower(): w for w in lexicon}
    for w in '''dumbass dumbasses badass badasses dickhead dickheads shithole shitholes batshit dipshit dipshits fuckup fuckups fuckhead fuckheads
                clusterfuck motherfuckin douchebag douchebags stfu lmao lmfao ffs'''.split():  # در فهرستِ اندروید نیستند
        known[w] = w
ENDS = TAIL | {'ام', 'ای', 'اند', 'ایم', 'اید', 'تر', 'ترین', 'تری', 'اش', 'ات', 'شان', 'تان', 'مان', 'شون', 'تون', 'مون'}


# چسبیده‌های محاوره: کارشون، دستمو، خوبه، کتابا، پدرت
SPOKEN = sorted('ش م ت ه و ا ی رو مو تو شو شون تون مون شونو تونو مونو اش ام ات ان این ایم اید ها های هاش هام هات هاشون هامون هاتون هارو اشو امو اتو ای ایی هایی یه ست اید یم ین'.split(), key=len, reverse=True)


def doubt(w):
    """کلمه چند بار باید دیده شده باشد تا بماند: در واژه‌نامه هست، از کلمه‌ای درست ساخته شده، یا هیچ‌کدام (اسم یا غلط)."""
    if not FA:
        j = w.lower()
        return 5 if j in known else 40 if j.endswith("'s") and j[:-2] in known else 200
    j = w.replace(Z, '')
    if j in known or j in verb:
        return 5
    a = w.split(Z)
    if len(a) > 1 and ''.join(a[:-1]) in known and (a[-1] in ENDS or a[-1] in known and len(a[-1]) > 2):
        return 10
    if any(j.endswith(e) and len(j) - len(e) > 2 and (j[:-len(e)] in known or j[:-len(e)] in verb) for e in SPOKEN):
        return 12
    return 90


def tokens(line):
    """کلمه‌های یک خط؛ '' یعنی مرز جمله و None یعنی چیزی که کلمه نیست."""
    r = ['']
    for t in TOK.findall(line.translate(FIX)):
        if len(t) == 1 and t in SKIP:
            continue
        if len(t) == 1 and t in STOP:
            if r[-1] != '':
                r.append('')
            continue
        if not (t[0] in L or t[0] == Z if FA else t[0].isalpha()):
            if r[-1] is not None:
                r.append(None)
            continue
        if FA:
            t = t.strip(Z)
            if not t:
                continue
            p = r[-1]
            if p:
                if (p == 'می' or p == 'نمی') and p + t.replace(Z, '') in verb:
                    r[-1] = verb[p + t.replace(Z, '')]
                    continue
                if t in TAIL and len(p) > 1:
                    r[-1] = p + Z + t
                    continue
                if t in ('ام', 'ای', 'اند', 'ایم', 'اید') and p[-1] == 'ه' and len(p) > 3:
                    r[-1] = p + Z + t
                    continue
        r.append(t)
    if r[-1] != '':
        r.append('')
    return r


def count(job):
    tag, lines = job
    c, first = Counter(), Counter()
    for i, l in enumerate(lines):
        if i % 100:
            t = tokens(l)
            c.update(x for x in t if x)
            if not FA:
                first.update(t[1:2])
    return tag, c, first


def number(job):
    tag, lines = job
    ids, test = [], []
    get = place.get
    for i, l in enumerate(lines):
        t = tokens(l)
        if i % 100:
            for x in t:
                ids.append(0 if x == '' else UNK if x is None else get(x, UNK))
        elif i % 1000 == 0 and len(t) > 4:
            test.append(tag + '\t' + ' '.join('.' if x == '' else '?' if x is None else name[place[x]] if x in place else '~' + x for x in t[1:-1]))
    return tag, np.array(ids, dtype=np.uint16), test


def batches(tagged=False):
    for f in files:
        tag = os.path.basename(f).split('.')[0]
        part = []
        with open(f, encoding='utf-8', errors='replace') as h:
            for l in h:
                if len(l) < 600:
                    part.append(l)
                if len(part) == 100000:
                    yield part if not tagged else (tag, part)
                    part = []
        yield part if not tagged else (tag, part)


start = time.time()
said = lambda *a: print(f'[{time.time() - start:.0f}s]', *a, flush=True)
raw, talk, first = Counter(), Counter(), Counter()
with Pool(4) as pool:
    for tag, c, f in pool.imap_unordered(count, batches(True)):
        raw.update(c)
        if tag == 'subs':
            talk.update(c)
        first.update(f)
said('tokens', sum(raw.values()), 'different', len(raw))

# شکل‌های گوناگونِ یک کلمه (میخوام، می‌خوام) یکی می‌شوند
group = defaultdict(list)
for w, n in raw.items():
    group[w.replace(Z, '') if FA else w.lower()].append((n, w))
total, weighed, face = {}, {}, {}
for j, v in group.items():
    n = sum(a for a, _ in v)
    v.sort(reverse=True)
    best = v[0][1]
    if FA:
        half = next((w for a, w in v if Z in w and a >= .12 * n), None)
        t = next((t for t in ('شون', 'تون', 'مون', 'ش', 'ت', 'م') if j.endswith(t) and j[:-len(t)] in verb), None)
        best = verb.get(j) or (verb[j[:-len(t)]] + t if t and j not in known else None) or half or (known.get(j) if n < 2000 else None) or best
    else:  # اسم خاص با حرف بزرگ؛ حرف بزرگِ اول جمله حساب نیست
        big = sum(a - first[w] for a, w in v if w[0].isupper() and not w.isupper())
        inner = sum(a - first[w] for a, w in v)
        low = j if big < .6 * max(1, inner) else j[0].upper() + j[1:]
        best = 'I' + j[1:] if j == 'i' or j.startswith("i'") else low
    total[best] = total.get(best, 0) + n
    weighed[best] = weighed.get(best, 0) + n + (SUBS - 1) * sum(talk[w] for _, w in v)
    face[j] = best
# کلمه‌ای که هیچ واژه‌نامه‌ای نمی‌شناسد (اسم‌ها، محاوره، غلط) باید خیلی بیشتر دیده شده باشد
need = {w: doubt(w) for w, n in total.items() if n > 4}
fine = {w for w, n in need.items() if n < 50}
keep = [(weighed[w], w) for w, n in total.items() if not BAD.match(w) and (len(w) > 1 or w in ('و' if FA else 'aI')) and len(w) < 25 and n >= need.get(w, 999)]
keep.sort(key=lambda a: (-a[0] / (1 if a[1] in fine else 3), a[1]))
more = [a for a in keep[MAX:] if a[1] in fine][:EXTRA]
keep = keep[:MAX]
name = [''] + [w for _, w in keep]
at = {w: i for i, w in enumerate(name) if i}
place = {w: at[face[w.replace(Z, '') if FA else w.lower()]] for w in raw if face[w.replace(Z, '') if FA else w.lower()] in at}
everything = sum(raw.values()) + (SUBS - 1) * sum(talk.values())
covered = sum(n for n, _ in keep) / everything
said('words', len(keep), f'cover {100 * covered:.1f}% of the text, rarest count', keep[-1][0])
del group, raw, talk

seq, tests = {True: [], False: []}, []
with Pool(4) as pool:
    for tag, a, t in pool.imap_unordered(number, batches(True)):
        seq[tag == 'subs'].append(a)
        tests += t


def merge(a, b):
    """دو شمارش با هم: a با وزن SUBS."""
    k = np.concatenate([a[0], b[0]])
    c = np.concatenate([a[1] * SUBS, b[1]])
    o = np.argsort(k, kind='stable')
    k, c = k[o], c[o]
    start = np.flatnonzero(np.r_[True, k[1:] != k[:-1]])
    return k[start], np.add.reduceat(c, start)


def chains(ids):
    ids = ids.astype(np.uint64)
    a, b = ids[:-1], ids[1:]
    good = (a != UNK) & (b != UNK) & ~((a == 0) & (b == 0))
    pairs = np.unique((a[good] << np.uint64(16)) | b[good], return_counts=True)
    a, b, c = ids[:-2], ids[1:-1], ids[2:]
    good = (a != UNK) & (b != UNK) & (c != UNK) & (b != 0) & (c != 0)
    return pairs, np.unique((a[good] << np.uint64(32)) | (b[good] << np.uint64(16)) | c[good], return_counts=True)


one, found = np.zeros(len(name)), []
for spoken in (True, False):
    ids = np.concatenate(seq.pop(spoken))
    one += np.bincount(ids[ids != UNK].astype(np.int64), minlength=len(name)) * (SUBS if spoken else 1)
    found.append(chains(ids))
    said('numbered', len(ids))
(pk, pc), (tk, tc) = (merge(found[0][i], found[1][i]) for i in (0, 1))
del found, ids
said('pairs', len(pk), 'triples', len(tk))


def top(k, c, most, least):
    ok = c >= least
    k, c = k[ok], c[ok]
    if len(k) > most:
        s = np.sort(np.argpartition(-c, most)[:most])
        k, c = k[s], c[s]
    return k, c


def quant(p):  # منفیِ لگاریتم در یک بایت
    return np.clip(np.round(-np.log(p) * 16), 0, 255).astype(np.uint8)


allpairs = (pk, pc)
pk, pc = top(pk, pc, PAIRS, 3)
tk, tc = top(tk, tc, TRIPLES, 4)
pp = np.maximum(pc - .7, .1) / np.maximum(1, one[(pk >> np.uint64(16)).astype(np.int64)])
where = np.searchsorted(allpairs[0], tk >> np.uint64(16))
tp = np.maximum(tc - .7, .1) / np.maximum(1, allpairs[1][where])
rows = np.searchsorted(pk, np.arange(len(name) + 1, dtype=np.uint64) << np.uint64(16)).astype('>i4')
with open(f'{out}/{lang}.lm', 'wb') as f:
    f.write(struct.pack('>iiii', 0x4C4D3031, len(name), len(pk), len(tk)))
    f.write(rows.tobytes())
    f.write((pk & np.uint64(0xffff)).astype('>u2').tobytes())
    f.write(quant(pp).tobytes())
    f.write((tk >> np.uint64(16)).astype('>u4').tobytes())
    f.write((tk & np.uint64(0xffff)).astype('>u2').tobytes())
    f.write(quant(tp).tobytes())
with open(f'{out}/{lang}.txt', 'w', encoding='utf-8', newline='\n') as f:
    for i in range(1, len(name)):
        f.write(f'{name[i]}\t{round(-100 * math.log(max(1, one[i]) / everything))}\n')
    for n, w in more:
        f.write(f'{w}\t{round(-100 * math.log(n / everything))}\n')
with open(f'{out}/{lang}.test', 'w', encoding='utf-8', newline='\n') as f:
    f.write('\n'.join(tests[::max(1, len(tests) // 12000)]))
said('written; words without sentence statistics:', len(more))
print('more', ' '.join(w.replace(Z, '~') for _, w in more[::max(1, len(more) // 150)]))
print('strange', ' '.join(w.replace(Z, '~') for _, w in keep if w not in fine)[:3000])

show = lambda w: w.replace(Z, '~')
print('top', ' '.join(map(show, name[1:120])))
for k in (1000, 5000, 15000, 30000, 45000, 60000):
    print(k, ' '.join(map(show, name[k:k + 25])))
for w in ('سلام', 'خیلی', 'حالت', 'می‌خوام', 'صبح', 'خدا', 'دست', 'ممنون', '') if FA else ('how', 'thank', 'good', ''):
    i = at.get(w, 0)
    r = range(rows[i], rows[i + 1])
    print(f'[{w}] ->', ' '.join(show(name[int(pk[x]) & 0xffff]) or '.' for x in sorted(r, key=lambda x: -pc[x])[:10]))
must = 'سلام می‌خوام نمی‌دونم می‌شه می‌کنم می‌گم کتاب‌ها بچه‌ها خونه مدرسه حجاب نماز قرآن امام دانشگاه برنامه پیام می‌خواهم می‌رود رفته‌ام شده‌اند پنج‌شنبه ممنون خداحافظ مامان بابا گوشی کیبورد واقعا لطفا'.split() if FA else "hello I don't I'm London because the".split()
print('missing:', [show(w) for w in must if w not in at])
