# مدلِ فهمِ سوایپ: مسیر انگشت را می‌گیرد و می‌گوید در هر لحظه کدام نقطه‌ی کیبورد منظور بوده است.
# جای کلیدها جداگانه داده می‌شود، پس با سوایپ انگلیسی یاد می‌گیرد و روی کیبورد فارسی کار می‌کند.
# ساختار از مقاله‌ی «FUTO Swipe: Layout-Agnostic Neural Swipe Decoding» (arXiv 2606.25247) الهام گرفته؛ وزن‌ها از صفر و فقط با داده‌ی MIT یاد گرفته می‌شوند.
#   train.py <پوشه‌ی داده> <خروجی> <دقیقه> [پهنا]
import glob
import json
import math
import struct
import sys
import time

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

from prep import CENTER

data, out, minutes = sys.argv[1], sys.argv[2], float(sys.argv[3])
W = int(sys.argv[4]) if len(sys.argv) > 4 else 128
torch.manual_seed(1)
MODES, KERNEL, DILATIONS = 8, 7, (1, 2, 3, 5, 8)


class Block(nn.Module):
    def __init__(s, dilation):
        super().__init__()
        s.deep = nn.Conv1d(W, W, KERNEL, padding=dilation * (KERNEL // 2), dilation=dilation, groups=W, bias=False)
        s.norm = nn.BatchNorm1d(W)
        s.wide = nn.Conv1d(W, 4 * W, 1)
        s.back = nn.Conv1d(2 * W, W, 1)
        s.ask, s.say = nn.Linear(W, W // 4), nn.Linear(W // 4, W)
        nn.init.zeros_(s.back.weight)
        nn.init.zeros_(s.back.bias)

    def forward(s, x):
        y = s.back(F.glu(s.wide(s.norm(s.deep(x))), 1))
        return x + y * torch.sigmoid(s.say(F.relu(s.ask(y.mean(2)))))[:, :, None]


class Net(nn.Module):
    def __init__(s):
        super().__init__()
        i = torch.arange(-3, 4).float()
        # هموارسازیِ ساویتسکی-گولای با ۷ نقطه: خودِ جا، سرعت و شتاب
        s.register_buffer('fir', torch.stack([(7 - i * i) / 21, i / 28, (i * i - 4) / 42])[:, None])
        s.first = nn.Conv1d(8, W, 2, 2)
        s.norm = nn.BatchNorm1d(W)
        s.blocks = nn.ModuleList(Block(d) for d in DILATIONS)
        s.gate, s.wave = nn.Conv1d(W, 1, 1), nn.Conv1d(W, MODES * MODES, 1)
        for c in (s.gate, s.wave):
            nn.init.zeros_(c.weight)
            nn.init.zeros_(c.bias)

    def features(s, x):  # [B, 2, T]
        b, _, t = x.shape
        f = F.conv1d(F.pad(x.reshape(b * 2, 1, t), (3, 3), mode='replicate'), s.fir).reshape(b, 2, 3, t)
        v, a = f[:, :, 1], f[:, :, 2]
        speed = (v * v).sum(1, keepdim=True).add(1e-10).sqrt()
        bend = ((v[:, :1] * a[:, 1:] - v[:, 1:] * a[:, :1]) / (speed ** 2 + 1e-5)).clamp(-2, 2)
        return torch.cat([f[:, :, 0] * 2 - 1, v * 20, a * 60, speed * 20, bend], 1)

    def forward(s, x, keys, mask):  # keys [B, K, 2]
        h = F.relu(s.norm(s.first(s.features(x))))
        for b in s.blocks:
            h = b(h)
        m = torch.arange(MODES, device=x.device).float() * math.pi
        cu, cv = torch.cos(keys[..., :1] * m), torch.cos(keys[..., 1:] * m)
        basis = (cu[..., :, None] * cv[..., None, :]).flatten(-2)
        z = torch.einsum('bmt,bkm->btk', s.wave(h), basis).masked_fill(~mask[:, None], -1e4)
        g = s.gate(h)[:, 0]
        return torch.cat([F.logsigmoid(-g)[..., None], F.log_softmax(z, -1) + F.logsigmoid(g)[..., None]], -1)  # صفر: هیچ کلیدی


def augment(x, rng):
    """مسیر و جای کلیدها با هم کج و راست می‌شوند تا مدل چیدمان انگلیسی را حفظ نکند."""
    b = len(x)
    u = lambda lo, hi: torch.rand(b, 1, generator=rng) * (hi - lo) + lo
    keys = CENTERS[None].repeat(b, 1, 1)
    # کلیدهای اضافه در جاهای خالی، چون کیبورد فارسی ۳۳ حرف دارد
    extra = torch.rand(b, 10, 2, generator=rng)
    near = ((extra[:, :, None] - keys[:, None]) * torch.tensor([10., 3.])).norm(dim=-1).amin(-1)
    keys = torch.cat([keys, extra], 1)
    mask = torch.cat([torch.ones(b, 26, dtype=torch.bool), (near > .75) & (torch.rand(b, 1, generator=rng) < .6)], 1)
    p = torch.cat([x.transpose(1, 2), keys], 1)
    px, py = p[..., 0] - .5, p[..., 1] - .5
    fx, fy = (torch.rand(b, 1, generator=rng) < .5).float() * 2 - 1, (torch.rand(b, 1, generator=rng) < .5).float() * 2 - 1
    px, py = px * fx, py * fy
    warp = (torch.rand(b, 1, generator=rng) < .7).float()
    px2 = px + warp * u(-.09, .09) * torch.sin(u(2, 7) * py + u(0, 6.28)) + warp * u(-.03, .03) * torch.sin(u(4, 9) * px + u(0, 6.28))
    py2 = py + warp * u(-.05, .05) * torch.sin(u(2, 6) * px + u(0, 6.28))
    px, py = px2 * u(.68, 1), py2 * u(.72, 1.04)
    a = torch.where(torch.rand(b, 1, generator=rng) < .25, u(-3.14, 3.14), u(-.12, .12))
    px, py = px * torch.cos(a) - py * torch.sin(a), px * torch.sin(a) + py * torch.cos(a) + u(-.1, .1) * px
    px, py = px + u(-.08, .08), py + u(-.06, .06)
    p = torch.stack([px, py], -1) + .5
    x, keys = p[:, :64].transpose(1, 2), p[:, 64:]
    # دستِ کم‌دقت: همه‌ی مسیر کمی نسبت به کلیدها جابه‌جاست
    size = torch.tensor([.1, .33])[None, :, None]
    return x + torch.randn(b, 2, 1, generator=rng) * .08 * size + torch.randn(x.shape, generator=rng) * .003, keys, mask


def targets(k):
    n = (k >= 0).sum(1)
    return (k + 1).clamp(min=0).long(), n


def loss(y, k, reduction='mean'):
    t, n = targets(k)
    l = F.ctc_loss(y.transpose(0, 1), t, torch.full((len(y),), y.shape[1]), n, 0, 'none', True)
    return l.mean() if reduction == 'mean' else l


@torch.no_grad()
def check(net, x, k, centers, most=4000):
    net.eval()
    x, k = torch.tensor(x[:most].astype(np.float32)).transpose(1, 2), torch.tensor(k[:most])
    keys = torch.tensor(centers)[None].expand(len(x), -1, -1)
    y = net(x, keys, torch.ones(keys.shape[:2], dtype=torch.bool))
    l = loss(y, k).item()
    best, right = y.argmax(-1).numpy(), 0
    for i in range(len(x)):
        s, old = [], 0
        for c in best[i]:
            if c != old and c:
                s.append(c - 1)
            old = c
        right += s == [c for c in k[i].tolist() if c >= 0]
    return l, 100 * right / len(x)


CENTERS = torch.tensor(CENTER)
parts = [np.load(f) for f in sorted(glob.glob(f'{data}/train*.npz'))]
X, K = torch.tensor(np.concatenate([p['x'] for p in parts])), torch.tensor(np.concatenate([p['k'] for p in parts]))
dev = np.load(f'{data}/dev.npz')
other = np.load(f'{data}/layouts.npz')
names = sorted({n.split('|')[0] for n in other.files})
net, mean = Net(), None
print('swipes', len(X), 'parameters', sum(p.numel() for p in net.parameters()), 'threads', torch.get_num_threads(), flush=True)
heavy = [p for n, p in net.named_parameters() if p.dim() > 1]
light = [p for n, p in net.named_parameters() if p.dim() <= 1]
TOP, BATCH = 3e-3, 512
opt = torch.optim.AdamW([{'params': heavy, 'weight_decay': .01}, {'params': light, 'weight_decay': 0}], lr=TOP, betas=(.9, .99))
rng = torch.Generator().manual_seed(5)
start, step, shown, avg = time.time(), 0, time.time(), 0
ema = {n: v.clone() for n, v in net.state_dict().items()}


def report(final=False):
    now = {n: v.clone() for n, v in net.state_dict().items()}
    net.load_state_dict(ema)
    r = {'qwerty': check(net, dev['x'], dev['k'], CENTER)}
    for n in names:
        if len(other[n + '|x']) > 300:
            r[n] = check(net, other[n + '|x'], other[n + '|k'], other[n + '|c'])
    print(f'[{(time.time() - start) / 60:.1f}m] step {step} epoch {step * BATCH / len(X):.2f} train {avg:.3f} |', ' '.join(f'{n} {l:.3f}/{g:.1f}%' for n, (l, g) in r.items()), flush=True)
    if not final:
        net.load_state_dict(now)
    net.train()


order, at = torch.randperm(len(X), generator=rng), 0
net.train()
while (done := (time.time() - start) / 60 / minutes) < 1:
    if at + BATCH > len(order):
        order, at = torch.randperm(len(X), generator=rng), 0
    i = order[at:at + BATCH]
    at += BATCH
    x, k = X[i].float().transpose(1, 2), K[i].clone()
    if step % 8 == 7:  # برعکس کشیدن هم سوایپِ درستی برای کلمه‌ی برعکس است
        x = x.flip(2)
        n = (k >= 0).sum(1)
        j = (n[:, None] - 1 - torch.arange(k.shape[1]))
        k = torch.where(j >= 0, k.gather(1, j.clamp(min=0)), -1)
    lr = TOP * min(1, (step + 1) / 500) * (.01 + .99 * .5 * (1 + math.cos(math.pi * done)))
    for g in opt.param_groups:
        g['lr'] = lr
    l = loss(net(*augment(x, rng)), k)
    opt.zero_grad(set_to_none=True)
    l.backward()
    nn.utils.clip_grad_norm_(net.parameters(), 1)
    opt.step()
    step += 1
    avg = l.item() if avg == 0 else avg * .99 + l.item() * .01
    q = min(.999, step / (step + 20))
    with torch.no_grad():
        for n, v in net.state_dict().items():
            if v.dtype.is_floating_point:
                ema[n].lerp_(v, 1 - q)
            else:
                ema[n].copy_(v)
    if time.time() - shown > max(60, minutes * 60 / 25):
        report()
        shown = time.time()
report(True)
net.eval()
torch.save(net.state_dict(), f'{out}/swipe.pt')

# ---------- فایل برای جاوا ----------
# BatchNorm در لایه‌ی پیش از خودش حل می‌شود؛ هر سطرِ وزن با یک مقیاس، یک‌بایتی نگه داشته می‌شود.
s = {n: v.double().numpy() for n, v in net.state_dict().items()}


def fold(w, norm):
    g = s[norm + '.weight'] / np.sqrt(s[norm + '.running_var'] + 1e-5)
    return w * g.reshape(-1, *[1] * (w.ndim - 1)), g, s[norm + '.bias'] - s[norm + '.running_mean'] * g


layers = []
w, g, b = fold(s['first.weight'], 'norm')
layers.append((w, s['first.bias'] * g + b))
for i in range(len(DILATIONS)):
    n = f'blocks.{i}.'
    w, g, b = fold(s[n + 'deep.weight'], n + 'norm')
    layers += [(w, b), (s[n + 'wide.weight'], s[n + 'wide.bias']), (s[n + 'back.weight'], s[n + 'back.bias']), (s[n + 'ask.weight'], s[n + 'ask.bias']), (s[n + 'say.weight'], s[n + 'say.bias'])]
layers += [(s['gate.weight'], s['gate.bias']), (s['wave.weight'], s['wave.bias'])]
with open(f'{out}/swipe.net', 'wb') as f:
    f.write(struct.pack('>iiii', 0x53574E31, W, len(DILATIONS), len(layers)))
    f.write(struct.pack(f'>{len(DILATIONS)}i', *DILATIONS))
    for w, b in layers:
        w = w.reshape(len(w), -1)
        scale = np.maximum(np.abs(w).max(1), 1e-9) / 127
        f.write(struct.pack('>ii', *w.shape) + scale.astype('>f4').tobytes() + b.astype('>f4').tobytes() + np.round(w / scale[:, None]).astype(np.int8).tobytes())
# چند نمونه با جوابِ همین‌جا، تا درستیِ نسخه‌ی جاوا سنجیده شود
with torch.no_grad():
    x = torch.tensor(dev['x'][:20].astype(np.float32)).transpose(1, 2)
    y = net(x, CENTERS[None].expand(20, -1, -1), torch.ones(20, 26, dtype=torch.bool))
with open(f'{out}/swipe.ref', 'wb') as f:
    f.write(struct.pack('>ii', 20, y.shape[1]) + x.numpy().astype('>f4').tobytes() + y.numpy().astype('>f4').tobytes())
json.dump({'width': W, 'steps': step, 'minutes': minutes}, open(f'{out}/info.json', 'w'))
