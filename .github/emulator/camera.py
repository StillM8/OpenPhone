"""Fits the shape at the camera on an emulator, taps the hidden one, and has it remember something by itself with a second model. A small server plays the AI."""
import json, os, re, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.stillm8.openphone"
os.makedirs("out", exist_ok=True)
problems, turns, looked = [], [], []
IMAGES = [{"image_url": f"https://raw.githubusercontent.com/StillM8/OpenPhone/main/docs/images/{n}.png", "origin_url": "https://github.com/StillM8/OpenPhone", "title": f"The {n} picture"} for n in ("hero", "controls", "result", "screens")]


class AI(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        prompt = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0)))); text = json.dumps(prompt, ensure_ascii=False)
        if "pictures of" in text.lower() and "\\nApp: " not in text and "You keep" not in text: reply = "The Faisal Mosque in Islamabad"
        elif "You keep the memory" in text:
            looked.append((prompt["model"], text)); reply = '{"add":["Calls his brother Ali on WhatsApp","Works at a bank in Dubai"],"join":[]}'
        elif "\\nApp: " not in text: reply = '{"skill": null}'
        elif "Faisal" in text and "Searched the web" not in text:
            print("asked for pictures as a task:", re.findall(r"[^\\]{0,80}Faisal[^\\]{0,40}", text)[:4], flush=True); turns.append(prompt["model"])
            reply = json.dumps({"steps": [{"action": "web", "query": "Pictures of Faisal Mosque", "tell": True, "pictures": True}], "left": ""})
        else: turns.append(prompt["model"]); reply = json.dumps({"steps": [{"action": "done", "summary": "Ali is on the line. PAGETEXT"}], "left": ""})
        b = json.dumps({"choices": [{"message": {"role": "assistant", "content": reply}}], **({"images": IMAGES} if "ictures of" in text and "\\nApp: " not in text else {})}).encode()
        self.send_response(200); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout
def sh(c): return adb("shell", c).decode(errors="replace")
def shot(name): open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))
def front(): return sh("dumpsys window displays | grep mCurrentFocus")


def expect(what, ok):
    print((("ok      ") if ok else "FAILED  ") + what, flush=True)
    if not ok: problems.append(what); shot("failed-" + re.sub(r"\W+", "-", what)[:40]); print(turns[-6:], front(), flush=True)
    return ok


def until(test, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        found = test()
        if found: return found
        time.sleep(0.5)
    return None


def page(name): sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {name}"); time.sleep(3)
def screen(): return sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")
def pref(name): return re.search(rf'name="{name}"[^>]*?(?:value="([^"]*)"|>([^<]*)<)', sh(f"run-as {PKG} cat shared_prefs/openphone.xml"))
def value(name): m = pref(name); return m and (m.group(1) or m.group(2))


def on():
    """Reading the screen from outside switches the app's own service off."""
    sh("settings delete secure enabled_accessibility_services"); time.sleep(1)
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1"); time.sleep(5)


def press(what):
    m = re.search(rf'(?:text|content-desc)="{what}[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen())
    if not expect(f"there is {what}", m): return False
    a, b, c, d = map(int, m.groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(2); return True


def ours(): return [tuple(map(int, m)) for m in re.findall(rf"Window #\d+ Window\{{\w+ u0 {re.escape(PKG)}\}}.*?frame=\[(-?\d+),(-?\d+)\]\[(\d+),(\d+)\]", sh("dumpsys window windows"), re.S)]


threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8099), AI).serve_forever, daemon=True).start()
sh("settings put global hide_error_dialogs 1")
adb("install", "-r", "-g", sys.argv[1])
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
time.sleep(10)
sh("input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 0")
open("prefs.xml", "w").write('<map><string name="url">http://10.0.2.2:8099/api.perplexity.ai/v1</string><string name="model">quick</string><string name="studyModel">deep</string><boolean name="hideBubble" value="true" /><boolean name="setupDone" value="true" /><boolean name="lastVoice" value="false" /></map>')
sh(f"dumpsys deviceidle whitelist +{PKG}; am force-stop {PKG}")
adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
sh(f"run-as {PKG} mkdir -p shared_prefs; cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
sh("cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.tall")
sh(f"am start -W -n {PKG}/.MainActivity")
for _ in range(6):
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1"); time.sleep(6)
    if "AgentService" in sh(f"dumpsys activity services {PKG}"): break
adb("logcat", "-c")

W, H = [int(n) for n in sh("wm size").split()[-1].split("x")]
page("notch"); shot("1-off")
for style in ("Buttons", "Circle", "Hidden"):
    press(style); expect(f"{style} is on", value("notch") == "true" and value("notchStyle") == style.upper()); on(); page("home"); page("notch"); time.sleep(2); shot(f"2-{style.lower()}")

# The view to fit it: pull the lower edge down, then the upper one.
m = re.search(r'content-desc="The shape around[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen())
if expect("the view to fit it is there", m):
    a, b, c, d = map(int, m.groups()); x = (a + c) // 2; before = value("notchHEIGHT")
    def dots():
        """The blue dots above each other, by looking."""
        raw = adb("exec-out", "screencap"); w = int.from_bytes(raw[:4], "little"); h = int.from_bytes(raw[4:8], "little"); px = raw[len(raw) - w * h * 4:]
        at = [y for y in range(b, d) if px[(y * w + x) * 4:(y * w + x) * 4 + 3] == bytes((38, 139, 255))]
        return (at[0] + 12, at[-1] - 12) if at else (b + 30, d - 60)
    top, low = dots(); sh(f"input swipe {x} {low} {x} {low + 60} 500"); time.sleep(1.5)
    was = int(value("notchHEIGHT") or 0), int(value("notchDOWN") or 0)
    expect("the lower edge can be pulled down", was[0] > 3 and was[1] == 0)
    top, low = dots(); sh(f"input swipe {x} {top} {x} {top + 40} 500"); time.sleep(1.5); now = int(value("notchHEIGHT") or 0), int(value("notchDOWN") or 0)
    print(was, now, flush=True)
    expect("the upper edge moves and the lower one stays", now[1] > was[1] and sum(now) == sum(was))
    on(); page("home"); page("notch"); time.sleep(2); shot("3-top-edge")
    press("Reset the fit")

# Hidden: nothing to see, but a tap there opens the controls.
on(); sh("input keyevent 3"); time.sleep(3); shot("4-hidden-home")
spots = ours(); print("windows", spots, flush=True)
small = [s for s in spots if s[2] - s[0] < W // 2 and s[1] < 60]
if expect("a place to tap is there", small):
    a, b, c, d = small[0]; sh(f"input tap {(a + c) // 2 + (c - a) // 3} {(b + d) // 2}"); time.sleep(3); shot("5-hidden-tapped")
    expect("a tap there opens the controls", any(s[2] - s[0] > W // 2 for s in ours()))

page("notch"); press("Hidden"); expect("a second tap turns it off", value("notch") == "false"); shot("6-off-again")

# It remembers something by itself, with the other model.
on(); sh("input keyevent 3"); time.sleep(1); sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type"); time.sleep(3)
sh("input text 'call%smy%sbrother%sAli%son%sWhatsApp'"); time.sleep(1); sh("input keyevent 66")
expect("the task runs with the quick model", until(lambda: turns, 40) and set(turns) == {"quick"})
time.sleep(4); page("memory"); shot("7-memory-before")
xml = None
# Where the button is, without switching the service off: from a picture of the same page drawn before.
for y in range(H * 9 // 10, H // 3, -40):
    sh(f"input tap {W // 6} {y}"); time.sleep(0.5)
    if looked: break
expect("it goes through what was asked", until(lambda: looked, 15))
if looked:
    model, text = looked[-1]; expect("with the model for that", model == "deep"); expect("and only with what the user said", "brother Ali" in text and "PAGETEXT" not in text)
time.sleep(4); shot("8-memory-after"); xml = screen()
expect("what was said is remembered", "Calls his brother Ali on WhatsApp" in xml); expect("what was made up isn't", "Dubai" not in xml); expect("and it can be undone", "Undo what it picked up" in xml)
page("key"); shot("9-two-models")

# Pictures: a tap makes one large, a swipe goes on, back closes it.
on(); sh("input keyevent 3"); time.sleep(2); sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type"); time.sleep(3); shot("a-typing")
sh("input text 'show%sme%spictures%sof%sthe%sFaisal%sMosque'"); time.sleep(1); sh("input keyevent 66")
expect("pictures come", until(lambda: re.search(r"Pictures: [1-9]", adb("logcat", "-d", "-s", "OpenPhone:I").decode(errors="replace")), 60)); time.sleep(3); shot("a-pictures")
print(adb("logcat", "-d", "-s", "OpenPhone:V").decode(errors="replace")[-2500:], flush=True)
panel = max(ours(), key=lambda s: s[3] - s[1], default=(0, 0, 0, 0)); print("panel", panel, flush=True)
def large(): return any(s[2] - s[0] == W and s[3] - s[1] > H * 0.9 for s in ours())
a, b, c, d = panel; sh(f"input tap {(a + c) // 2 - 60} {b + (d - b) * 6 // 10}"); time.sleep(4); shot("b-large")
if expect("a tap makes one large", large()):
    sh(f"input swipe {W * 8 // 10} {H // 2} {W // 5} {H // 2} 150"); time.sleep(4); shot("c-next")
    sh(f"input tap {W // 2} {H // 2}; input tap {W // 2} {H // 2}"); time.sleep(2); shot("d-zoomed")
    sh("input keyevent 4"); time.sleep(1.5); expect("back closes it and leaves the answer", not large() and ours()); shot("e-closed")

# How much it glows.
for i, level in enumerate(("OFF", "SOFT", "BRIGHT")):
    sh(f"am force-stop {PKG}")
    xml = f'<map><string name="url">http://10.0.2.2:8099/v1</string><string name="model">quick</string><boolean name="setupDone" value="true" /><string name="glow">{level}</string><boolean name="notch" value="true" /><string name="notchStyle">RING</string></map>'
    open("prefs.xml", "w").write(xml); adb("push", "prefs.xml", "/data/local/tmp/prefs.xml"); sh(f"cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
    time.sleep(2); page("ways"); on(); page("home"); page("ways"); shot(f"f-ways-{level.lower()}"); sh("input keyevent 3"); time.sleep(2); shot(f"g-glow-{level.lower()}")
log = adb("logcat", "-d", "-s", "AndroidRuntime:E").decode(errors="replace"); print(log); expect("no crash", "FATAL" not in log)
sys.exit(1 if problems else 0)
