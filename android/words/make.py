# واژه‌نامه‌ی کیبورد (سوایپ و پیشنهاد کلمه) را از دو منبع آزاد می‌سازد:
#   هضم (MIT): املای درست و نیم‌فاصله‌ها؛ FrequencyWords (CC-BY-SA 4.0): این‌که مردم کدام کلمه را بیشتر به کار می‌برند.
#   make.py <hazm.whl> <fa_full.txt> <en_50k.txt> <پوشه‌ی خروجی>
import math
import re
import sys
import zipfile
from collections import Counter

hazm, fa, en, out = sys.argv[1:5]
Z = '\u200c'
SIZE_FA, SIZE_EN = 60000, 30000
FIX = str.maketrans({'ي': 'ی', 'ى': 'ی', 'ك': 'ک', 'أ': 'ا', 'إ': 'ا', 'ۀ': 'ه', '\u0640': None, '\u0670': None, **{chr(c): None for c in range(0x64b, 0x653)}})
WORD = re.compile('^[آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیئؤء]+$')
BAD_FA = re.compile('^(کون(ی|م|ت|ش|و|ه|تو|شو)?|کیر.{0,3}|کس(ی?‌?کش|شر|خل|کشا).*|کص.*|جنده.*|گا[ئی]ید.*|بگا(م|ی|د|ه)?|جاکش.*|لاشی.*|دیوث.*|حشری.*|سکس.*|پورن.*|ممه.*|شاش.*|ریدم|ریدی|برین(م|ی)?|عن|گه|گوه.?|تخمی.*)$')
BAD_EN = re.compile("^(.*fuck.*|.*shit.*|bitch.*|cunt.*|dick(s|head)?|nigg.*|whore.*|slut.*|puss(y|ies)|cock(s|sucker.*)?|porn.*|.*asshole.*|tits?|faggot.*|sex.*|boobs?|blowjob.*|bastard.*)$")


bad_verbs = {'می‌باشه', 'می‌باید', 'می‌آره', 'می‌داره', 'می‌داری', 'می‌دارم'}


def spaced(w):
    return w.replace(Z, '')


pack = zipfile.ZipFile(hazm)
read = lambda n: pack.read(f'hazm/data/{n}.dat').decode('utf-8').splitlines()

count = Counter()
for line in open(fa, encoding='utf-8'):
    a = line.split()
    if len(a) == 2:
        w = a[0].translate(FIX).strip('.-')
        if WORD.match(w):
            count[w] += int(a[1])

known, nouns = {}, set()
for line in read('words'):
    a = line.split('\t')
    if len(a) < 3 or not a[1].isdigit():
        continue
    w = a[0].translate(FIX)
    if not all(WORD.match(p) for p in w.split(Z)):
        continue
    f = int(a[1])
    if a[2] != '0' or f > 0:
        known[w] = max(f, known.get(w, 0))
        if 'N' in a[2]:
            nouns.add(w)

# فعل‌ها: «میخوام» و «می خوام» هر دو «می‌خوام» می‌شوند
present, past = set(), set()
for line in read('verbs'):
    a = line.strip().split('#')
    if len(a) == 2:
        if a[0]:
            past.add(a[0].translate(FIX))
        present.update(x.strip().translate(FIX) for x in a[1].split(' یا ') if x.strip())
past |= {p.replace('ان', 'ون') for p in past if len(p) > 3} | {'اومد'}  # خوند، تونست، موند
talk = set()
for line in read('iverbs'):
    a = line.split()
    if len(a) >= 2 and len(a[-2]) >= 1:
        talk.add(a[-2].translate(FIX))
ENDS = ['م', 'ی', 'د', 'یم', 'ید', 'ین', 'ند', 'ن', 'ه']
verb, loose = {}, set()
for stems, ends in ((present | talk, ENDS), (past, ['', 'م', 'ی', 'یم', 'ید', 'ین', 'ند', 'ن'])):
    for s in stems:
        for e in ends:
            r = s + e
            if len(r) < 2:
                continue
            for pre in ('می', 'نمی'):
                verb[pre + r] = pre + Z + r
            if stems is not past and r not in known:
                loose.add(r)
TAILS = ('ش', 'ت', 'م', 'شون', 'تون', 'مون')

score = Counter()
for w, n in count.items():
    if w in verb:
        continue
    if w[:2] == 'می' or w[:3] == 'نمی':
        t = next((t for t in TAILS if w.endswith(t) and w[:-len(t)] in verb), None)
        if t and w not in known:
            score[verb[w[:-len(t)]] + t] += n * 1.8
            continue
    score[w] += n * (.02 if w in loose else 1)
# در متن‌ها تقریباً به همان اندازه جدا («می خوام») هم نوشته شده که آن‌جا دو کلمه شمرده شده است
for joined, w in verb.items():
    if count[joined] >= 2:
        score[w] += count[joined] * 1.8
for w in ('می', 'نمی', 'ها', 'های', 'هایی', 'هام', 'هاش', 'هات'):
    score[w] *= .003

ALONE = {'تنها', 'آنها', 'اینها', 'اونها', 'بها', 'رها', 'مها'}
stop = {w.translate(FIX) for w in read('stopwords')} - {'کار', 'سال', 'روز', 'گونه', 'جمع'}
for w in nouns:
    if Z in w or len(w) < 2 or w in stop:
        continue
    for tail in ('ها', 'های', 'هایی', 'هاش', 'هام', 'هات', 'هاشون', 'هامون'):
        j = w + tail
        if count[j] < 2 or j in ALONE or j in known or j in verb:
            continue
        score[w + Z + tail] += score.pop(j, 0) * 3
for s in past:
    n = count[s + 'ه']
    if n >= 100:
        for tail in ('ام', 'ای', 'اند', 'ایم', 'اید'):
            score[s + 'ه' + Z + tail] += n * .02 + 6
for w, f in known.items():
    j = spaced(w)
    base = 2 + 3 * math.log10(1 + f)
    if j != w and j not in known and j not in ALONE:
        base += score.pop(j, 0)
    if f > 0 or score[w] or count[j]:
        score[w] = max(score[w], base)
for w, n in (('آن‌ها', 3000), ('این‌ها', 3000), ('ان‌شاءالله', 1500), ('ان‌شاالله', 1200), ('الحمدلله', 1500), ('معلی', 300), ('آکادمی', 300), ('السلام', 400), ('علیکم', 400), ('می‌باشد', 300), ('اپلیکیشن', 200), ('تلگرام', 500), ('واتساپ', 500), ('ایتا', 300), ('اینستاگرام', 500), ('گوشی', 1500)):
    score[w] = max(score[w], n)

keep = [(w, n) for w, n in score.items() if n >= (5 if w in known or Z in w else 22) and (len(spaced(w)) > 1 or w == 'و') and not BAD_FA.match(w) and w not in bad_verbs]
keep.sort(key=lambda a: (-a[1], a[0]))
keep = keep[:SIZE_FA]

english = []
for line in open(en, encoding='utf-8'):
    a = line.split()
    if len(a) == 2 and re.match("^[a-z]+('[a-z]+)?$", a[0]) and not BAD_EN.match(a[0]) and (len(a[0]) > 1 or a[0] in 'ai'):
        w = a[0]
        if w == 'i' or w.startswith("i'"):
            w = 'I' + w[1:]
        english.append((w, int(a[1]) / 40))
english = english[:SIZE_EN]

for name, words in (('fa', keep), ('en', english)):
    with open(f'{out}/{name}.txt', 'w', encoding='utf-8', newline='\n') as f:
        for w, n in words:
            f.write(f'{w}\t{round(100 * math.log(max(n, 1.01)))}\n')
    print(name, len(words), 'words, rarest:', [w.replace(Z, '~') for w, _ in words[-12:]])
print('top', ' '.join(w.replace(Z, '~') for w, _ in keep[:150]))
for k in (1000, 5000, 15000, 30000, 45000):
    print(k, ' '.join(w.replace(Z, '~') for w, _ in keep[k:k + 25]))
have = {w for w, _ in keep}
need = 'سلام می‌خوام نمی‌دونم می‌شه می‌کنم می‌گم کتاب‌ها بچه‌ها خونه مدرسه حجاب نماز قرآن امام دانشگاه برنامه پیام می‌خواهم می‌رود رفته‌ام شده‌اند پنج‌شنبه ممنون خداحافظ مامان بابا گوشی کیبورد معلی واقعا لطفا'.split()
missing = [w.replace(Z, '~') for w in need if w not in have]
print('missing:', missing)
if missing or len(keep) < 30000 or len(english) < 20000:
    sys.exit('the word list is not good enough')
