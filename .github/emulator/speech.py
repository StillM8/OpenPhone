"""Compares models that write down speech. Not part of the tests."""
import csv, glob, io, json, os, re, subprocess, tarfile, time, unicodedata, urllib.request
import numpy as np, soundfile as sf, sherpa_onnx as so
def get(u, f):
    if not os.path.exists(f): subprocess.run(["curl", "-sSLf", "--retry", "3", "-o", f, u], check=True)
    return f
def wav(b):
    x, r = sf.read(b, dtype="float32"); x = x if x.ndim == 1 else x[:, 0]
    if r != 16000: n = int(len(x) * 16000 / r); x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype("float32")
    return x
sets = {}
for lang in ("en_us", "ur_pk", "hi_in"):
    b = f"https://huggingface.co/datasets/google/fleurs/resolve/main/data/{lang}"
    want = {}
    for l in open(get(f"{b}/test.tsv", lang + ".tsv")):
        c = l.rstrip("\n").split("\t"); want.setdefault(c[1], c[2])
    t = tarfile.open(get(f"{b}/audio/test.tar.gz", lang + ".tgz")); out = []
    for m in t:
        n = os.path.basename(m.name)
        if n in want: out.append((want[n], wav(io.BytesIO(t.extractfile(m).read()))))
        if len(out) >= 120: break
    sets[lang] = out
# Short commands, said with South Asian accents by a synthetic voice.
get("https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-l2arctic-medium.tar.bz2", "p.tar.bz2"); subprocess.run("tar xf p.tar.bz2", shell=True, check=True)
d = "vits-piper-en_US-l2arctic-medium"
tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=so.OfflineTtsVitsModelConfig(model=glob.glob(d + "/*.onnx")[0], tokens=d + "/tokens.txt", data_dir=d + "/espeak-ng-data"))))
cfg = json.load(open(glob.glob(d + "/*.onnx.json")[0])); ids = cfg.get("speaker_id_map", {}); print("speakers", ids)
says = ["open YouTube", "call Ali", "set an alarm for seven thirty in the morning", "turn on the flashlight", "send Ahmed a message that I will be late", "play Blinding Lights on Spotify", "order biryani from Foodpanda",
        "what is the weather in Rawalpindi", "take a screenshot", "turn the volume down", "open WhatsApp and read my last message", "navigate to the airport", "set a timer for ten minutes", "turn off Bluetooth", "read my newest email", "remind me to pay the electricity bill tomorrow"]
sets["commands"] = []
for who in [n for n in ("RRBI", "SVBI", "ASI", "TNI") if n in ids] or list(ids)[:4]:
    for s in says:
        a = tts.generate(s, sid=ids[who], speed=1.0); x = np.array(a.samples, "float32"); n = int(len(x) * 16000 / a.sample_rate)
        sets["commands"].append((s, np.concatenate([np.zeros(1600), np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x), np.zeros(12800)]).astype("float32")))
def norm(s):
    s = unicodedata.normalize("NFC", s.lower()).replace("’", "'").replace("ي", "ی").replace("ك", "ک")
    for a, b in (("seven thirty", "7 30"), ("7:30", "7 30"), ("ten minutes", "10 minutes"), ("you tube", "youtube"), ("whats app", "whatsapp"), ("flash light", "flashlight"), ("blue tooth", "bluetooth"), ("e-mail", "email")): s = s.replace(a, b)
    return "".join(c if unicodedata.category(c)[0] in "LMN" else " " for c in s if unicodedata.category(c) != "Mn" or c > "\u0900" and c < "\u0980").split()
def dist(a, b):
    r = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, r[0] = r[0], i
        for j, y in enumerate(b, 1): p, r[j] = r[j], min(r[j] + 1, r[j - 1] + 1, p + (x != y))
    return r[-1]
os.makedirs("raw", exist_ok=True)
for k, v in sets.items():
    for i, (_, x) in enumerate(v): x.tofile(f"raw/{k}-{i}.f32")
def tiny(model, lang, name, live):
    files = [f"raw/{name}-{i}.f32" for i in range(len(sets[name]))]; t = time.time()
    r = subprocess.run(["./run", model, "silero_vad.onnx", lang, "live" if live else "file"], input="\n".join(files), capture_output=True, text=True); print(r.stderr[-600:])
    return r.stdout.split("\n")[:len(files)], time.time() - t
get("https://github.com/StillM8/OpenPhone/releases/download/wake-1/speech-1.zip", "s.zip"); subprocess.run("mkdir -p s; unzip -qo s.zip -d s", shell=True, check=True)
def now(name):
    r = so.OfflineRecognizer.from_moonshine_v2(encoder="s/encoder_model.ort", decoder="s/decoder_model_merged.ort", tokens="s/tokens.txt", num_threads=4); out = []; t = time.time()
    for _, x in sets[name]: s = r.create_stream(); s.accept_waveform(16000, x); r.decode_stream(s); out.append(s.result.text)
    return out, time.time() - t
jobs = [("now", n, None) for n in ("en_us", "commands")]
for m, l, names in (("en-ru-uk", "en", ("en_us", "commands")), ("en-es-it-pt", "en", ("en_us", "commands")), ("hi-mr-ur", "ur", ("ur_pk", "hi_in")), ("hi-mr-ur", "hi", ("hi_in",)), ("vani", "en", ("en_us", "commands", "ur_pk", "hi_in"))):
    for n in names: jobs += [(m, n, l)]
for m, n, l in jobs:
    for live in ((False, True) if m != "now" else (False,)):
        try: got, took = now(n) if m == "now" else tiny(m + ".tzf", l, n, live)
        except Exception as e: print("FAILED", m, n, repr(e)[:300]); continue
        w = sum(len(norm(a)) for a, _ in sets[n]); e = sum(dist(norm(a), norm(b)) for (a, _), b in zip(sets[n], got)); secs = sum(len(x) for _, x in sets[n]) / 16000
        print(f"RESULT {m:12} {l} {n:9} {'live' if live else 'whole'}  wrong words {100 * e / w:5.1f}%  exact {sum(norm(a) == norm(b) for (a, _), b in zip(sets[n], got))}/{len(got)}  {secs / took:.0f}x", flush=True)
        for (a, _), b in list(zip(sets[n], got))[: 34 if n == "commands" else 4]:
            if n != "commands" or norm(a) != norm(b): print("     ", a, "|", b)
