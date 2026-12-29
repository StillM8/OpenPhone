"""Has a task done in Gmail on an emulator, and tries the card that offers to connect it. Never signs in."""
import json, os, re, struct, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.stillm8.openphone"
os.makedirs("out", exist_ok=True)
problems, turns = [], []


class AI(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        prompt = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0)))); text = json.dumps(prompt, ensure_ascii=False)
        if "\\nApp: " not in text: reply = '{"skill": null}'
        else:
            app = re.search(r"\\nApp: ([\w.]+)", text).group(1); turns.append(app)
            step = {"action": "done", "summary": "Your newest mail is from Ali: lunch on Friday?"} if app == "com.google.android.gm" else {"action": "open_app", "name": "Gmail"}
            reply = json.dumps({"steps": [step], "left": ""})
        b = json.dumps({"choices": [{"message": {"role": "assistant", "content": reply}}]}).encode()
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


def button():
    """The middle of the white Connect button, found by looking: reading the screen would switch the app's own service off.
    It is white, wide and has the dark card on both sides, which tells it from a search bar."""
    raw = adb("exec-out", "screencap"); w, h = struct.unpack("<II", raw[:8]); px = raw[len(raw) - w * h * 4:]
    rows = []
    for y in range(h // 12, h * 97 // 100, 6):
        row = px[y * w * 4:(y + 1) * w * 4]
        at = [x for x in range(0, w, 6) if row[x * 4:x * 4 + 3] == b"\xff\xff\xff"]
        good = False
        if at and w * 0.4 < at[-1] - at[0] < w * 0.9 and at[0] > 24 and at[-1] < w - 24:
            left, right = (row[x * 4:x * 4 + 3] for x in (at[0] - 18, at[-1] + 18))
            good = max(left) < 110 and max(right) < 110
        if good: rows.append((y, (at[0] + at[-1]) // 2))
        elif len(rows) >= 8: break
        else: rows = []
    return (rows[0][1], (rows[0][0] + rows[-1][0]) // 2) if len(rows) >= 8 else None


def ask():
    sh("input keyevent 3; am force-stop com.google.android.gm"); time.sleep(2); turns.clear()
    sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type"); time.sleep(3)
    sh("input text 'read\\ my\\ newest\\ mail'"); time.sleep(1); sh("input keyevent 66")
    return until(lambda: "com.google.android.gm" in turns, 60)


threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8099), AI).serve_forever, daemon=True).start()
sh("settings put global hide_error_dialogs 1")
adb("install", "-r", "-g", sys.argv[1])
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
time.sleep(10)
sh("input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 0; pm grant com.google.android.gm android.permission.POST_NOTIFICATIONS")
sh("am set-debug-app --persistent com.android.chrome; echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line; pm grant com.android.chrome android.permission.POST_NOTIFICATIONS")
open("prefs.xml", "w").write('<map><string name="url">http://10.0.2.2:8099/v1</string><string name="model">fake</string><boolean name="setupDone" value="true" /><boolean name="lastVoice" value="false" /></map>')
sh(f"dumpsys deviceidle whitelist +{PKG}; am force-stop {PKG}")
adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
sh(f"run-as {PKG} mkdir -p shared_prefs; cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
sh(f"am start -W -n {PKG}/.MainActivity")
for _ in range(6):
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1"); time.sleep(6)
    if "AgentService" in sh(f"dumpsys activity services {PKG}"): break
adb("logcat", "-c")

expect("the task gets to Gmail", ask())
spot = until(button, 15); time.sleep(1); shot("1-offer")
if expect("then it offers to connect Gmail", spot):
    sh(f"input tap {spot[0]} {spot[1]}")
    expect("one tap goes to the sign-in", until(lambda: "com.android.chrome" in front(), 20)); time.sleep(8); shot("2-sign-in")
    expect("it asks again another time", ask() and (spot := until(button, 15))); time.sleep(1); shot("3-again")
if spot:
    down = round(52 * int(re.findall(r"\d+", sh("wm density"))[-1]) / 160)
    sh(f"input tap {spot[0]} {spot[1] + down}"); time.sleep(1.5); shot("4-dismissed")
    expect("Dismiss takes the card away", button() is None)
    expect("and it is remembered", "gmail" in sh(f"run-as {PKG} cat shared_prefs/openphone.xml"))
    expect("the task still works", ask()); time.sleep(4); shot("5-not-again"); expect("without the card", button() is None)
log = adb("logcat", "-d", "-s", "OpenPhone:I", "Links:I", "AndroidRuntime:E").decode(errors="replace"); open("out/log.txt", "w").write(log)
expect("no crash", "FATAL" not in log)
sys.exit("\n".join(problems) if problems else 0)
