import glob, io, os, wave
import numpy as np
from piper import PiperVoice, SynthesisConfig
from scipy.signal import resample_poly
os.makedirs('said')
words = {'ersal': 'ارسال', 'ersaldot': 'ارسال.', 'ersalkon': 'ارسال کن', 'salam': 'سلام', 'bale': 'بله', 'bashe': 'باشه', 'na': 'نه', 'mersi': 'مرسی', 'hala': 'حالا', 'emsal': 'امسال', 'donbal': 'دنبال', 'parsal': 'پارسال', 'aslan': 'اصلاً', 'ersali': 'ارسالی'}
for f in sorted(glob.glob('*.onnx')):
    v = PiperVoice.load(f)
    for k, t in words.items():
        for speed in (1.0, 1.4):
            b = io.BytesIO()
            with wave.open(b, 'wb') as w:
                v.synthesize_wav(t, w, syn_config=SynthesisConfig(length_scale=speed))
            b.seek(0)
            with wave.open(b) as w:
                x, r = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32), w.getframerate()
            g = int(np.gcd(r, 16000))
            x = resample_poly(x, 16000 // g, r // g)
            np.clip(x, -32768, 32767).astype('<i2').tofile(f'said/{f[:-5]}-{k}-{speed}.pcm')
