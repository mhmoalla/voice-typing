# سوایپ‌های واقعیِ swipe.futo.org (مجوز MIT) را برای یادگیری آماده می‌کند.
#   curl ... | prep.py <خروجی.npz> [حداکثر سطر]
# هر سوایپ: ۶۴ نقطه با فاصله‌ی زمانی برابر، و کلیدهای کلمه بدون تکرارِ پشت سر هم.
import json
import sys
from multiprocessing import Pool

import numpy as np

T, LONGEST = 64, 20
ROWS = 'qwertyuiop', 'asdfghjkl', 'zxcvbnm'
KEYS = 'qwertyuiopasdfghjklzxcvbnm'
CENTER = np.array([((i + .5 + [0, .5, 1.5][r]) / 10, (r + .5) / 3) for r, row in enumerate(ROWS) for i in range(len(row))], np.float32)
SIZE = np.array([10, 3], np.float32)


def even(p):
    """مسیر با ۶۴ نقطه‌ی هم‌فاصله در زمان."""
    t = p[:, 2]
    at = np.linspace(t[0], t[-1], T)
    return np.stack([np.interp(at, t, p[:, 0]), np.interp(at, t, p[:, 1])], 1)


def clean(d, keys, center):
    """(مسیر، کلیدها) یا None اگر سوایپ به درد نخورد."""
    w = ''.join(c for c in d['word'].lower() if c not in "'’-.,")
    if d.get('dual_finger') or not w or any(c not in keys for c in w) or not isinstance(d['data'], list) or len(d['data']) < 4:
        return None
    k = [keys[w[0]]]
    for c in w[1:]:
        if keys[c] != k[-1]:
            k.append(keys[c])
    if not 2 <= len(k) <= LONGEST:
        return None
    p = np.array([(q['x'], q['y'], q['t']) for q in d['data']], np.float64)
    p[:, 2] -= p[0, 2]
    keep = np.r_[True, np.diff(p[:, 2]) > 0]
    p = p[keep]
    if len(p) < 4 or not 60 < p[-1, 2] < 12000 or (np.diff(p[:, 2]) <= 0).any() or np.abs(p[:, :2] - .5).max() > .8:
        return None
    e = even(p).astype(np.float32)
    c = center[k] * SIZE
    far = np.sqrt(((e[:, None] * SIZE - c[None]) ** 2).sum(-1))  # هر نقطه تا هر حرف، به اندازه‌ی کلید
    if far[0, 0] > 2 or far[-1, -1] > 2 or far.min(0).max() > 1.6:
        return None
    return e, k


def chunk(lines):
    o = []
    for l in lines:
        d = json.loads(l)
        r = clean(d, INDEX, CENTER)
        if r:
            p, k = r
            o.append((p.astype(np.float16), np.array(k + [-1] * (LONGEST - len(k)), np.int8)))
    return (np.stack([a for a, _ in o]), np.stack([b for _, b in o]), len(lines)) if o else None


def batches(f, most):
    part, n = [], 0
    for l in f:
        part.append(l)
        n += 1
        if len(part) == 4000:
            yield part
            part = []
        if n >= most:
            break
    if part:
        yield part


INDEX = {c: i for i, c in enumerate(KEYS)}
if __name__ == '__main__':
    most = int(sys.argv[2]) if len(sys.argv) > 2 else 10 ** 9
    xs, ks, seen = [], [], 0
    with Pool(4) as pool:
        for r in pool.imap(chunk, batches(sys.stdin.buffer, most)):
            if r:
                xs.append(r[0])
                ks.append(r[1])
                seen += r[2]
    x, k = np.concatenate(xs), np.concatenate(ks)
    np.savez(sys.argv[1], x=x, k=k)
    print(sys.argv[1], 'seen', seen, 'kept', len(x), flush=True)
