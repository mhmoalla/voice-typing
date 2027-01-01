# آزمون‌ها: سوایپِ واقعی روی چیدمان‌هایی که مدل هرگز ندیده، و سوایپ‌های انگلیسی همراه جمله برای آزمون جاوا.
#   other.py layouts <swipe5.jsonl> <پوشه‌ی layouts> <خروجی.npz>
#   other.py java <test.jsonl (بخشی از آن)> <خروجی.bin> <تعداد>
import json
import os
import struct
import sys

import numpy as np

import prep

what, source, *rest = sys.argv[1:]
if what == 'layouts':
    boards = {}
    for f in os.listdir(rest[0]):
        b = json.load(open(f'{rest[0]}/{f}', encoding='utf-8'))
        boards[b.get('name', f[:-5])] = boards[f[:-5]] = b
    out = {}
    for l in open(source, encoding='utf-8'):
        d = json.loads(l)
        b = boards.get(d.get('layout'))
        if b is None:
            continue
        center = np.array([(k['cx'], k['cy']) for k in b['keys']], np.float32)
        r = prep.clean(d, {k['letter']: i for i, k in enumerate(b['keys'])}, center)
        if r and len(center) <= 64:
            o = out.setdefault(d['layout'], (center, [], []))
            o[1].append(r[0])
            o[2].append(r[1] + [-1] * (prep.LONGEST - len(r[1])))
    save = {}
    for n, (c, x, k) in out.items():
        print(n, len(c), 'keys', len(x), 'swipes', flush=True)
        save.update({n + '|c': c, n + '|x': np.stack(x).astype(np.float16), n + '|k': np.array(k, np.int8)})
    np.savez(rest[1], **save)
else:
    n, most = 0, int(rest[1])
    with open(rest[0], 'wb') as f:
        for i, l in enumerate(open(source, encoding='utf-8')):
            if i % 7:  # از آدم‌های بیشتری باشد
                continue
            d = json.loads(l)
            words = d['sentence'].split()
            if not prep.clean(d, prep.INDEX, prep.CENTER) or words[d['word_idx']] != d['word']:
                continue
            p = d['data']
            a, b = ' '.join(words[:d['word_idx']]).encode(), d['word'].encode()
            f.write(struct.pack('>HHH', len(a), len(b), len(p)) + a + b)
            f.write(np.array([(q['x'], q['y'], q['t'] - p[0]['t']) for q in p], '>f4').tobytes())
            n += 1
            if n == most:
                break
    print('java cases', n)
