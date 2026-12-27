"""Has OpenPhone play a small game it can only see in pictures, learn from that, and be shown something. A small server plays the AI."""
import base64, json, os, re, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG, GAME = "com.stillm8.openphone", "com.stillm8.dicetest"
os.makedirs("out", exist_ok=True)
asked, notes, problems = [], [], []
plan = []  # answers for the next turns, when a test wants its own


def pieces(prompt):
    """The system text, the task text and the pictures of a request."""
    m = prompt["messages"]
    content = m[-1]["content"]
    if isinstance(content, str):
        return m[0]["content"], content, []
    return m[0]["content"], "".join(c.get("text", "") for c in content), [c["image_url"]["url"] for c in content if c["type"] == "image_url"]


class FakeAI(BaseHTTPRequestHandler):
    def do_POST(self):
        system, text, pictures = pieces(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
        for i, p in enumerate(pictures):
            kind = "notes" if system.startswith("You keep") else "turn"
            open(f"out/{kind}-{len(notes) if kind == 'notes' else len(asked)}-{i}.jpg", "wb").write(base64.b64decode(p.split(",")[1]))
        if system.startswith("You keep"):
            notes.append((system, text, pictures))
            shown = "has just shown it" in system
            reply = {"skill": {"name": "Say good night" if shown else "Play Dice Test", "when": "bedtime" if shown else "play the dice game",
                               "steps": ["Open \"Dice Test\"", "Tap the green button at 360,1300 until there are two dice", "Drag one onto the other"], "tips": ["Tapping the sky does nothing"]}}
        else:
            asked.append((text, pictures))
            reply = plan.pop(0) if plan else self.play(text, len(pictures))
        body = json.dumps({"choices": [{"message": {"role": "assistant", "content": json.dumps(reply)}}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def play(self, text, pictures):
        size = re.search(r"picture of the screen is (\d+)x(\d+)", text)
        if not size or GAME not in text.split("App: ")[-1][:40]:
            return {"steps": [{"action": "open_app", "name": "Dice Test"}]}
        w, h = map(int, size.groups())
        def die(i): return int(w * (0.18 + 0.16 * (i % 5))), int(h * (0.5 + 0.09 * (i // 5)))
        def drag(a, b): return {"action": "drag", "x": die(a)[0], "y": die(a)[1], "to_x": die(b)[0], "to_y": die(b)[1]}
        turn = sum("picture of the screen is" in t for t, _ in asked)
        if turn == 1:
            return {"found": "The green button makes dice", "steps": [{"action": "tap", "x": w // 2, "y": int(h * 0.85), "times": 4, "what": "Summon button"}, {"action": "tap", "x": w // 2, "y": int(h * 0.25)}]}
        if turn == 2:
            return {"steps": [dict(drag(0, 1), what="die to its twin"), dict(drag(2, 3), hold=True)]}
        if turn == 3:
            return {"steps": [drag(1, 3), {"action": "done", "summary": "Too early"}]}
        return {"steps": [{"action": "done", "summary": "One die with three dots"}]}

    def log_message(self, *a):
        pass


def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout


def sh(c):
    return adb("shell", c).decode(errors="replace")


def shot(name):
    open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))


def expect(what, ok):
    print(("ok      " if ok else "FAILED  ") + what, flush=True)
    if not ok:
        problems.append(what)
        shot("failed-" + re.sub(r"\W+", "-", what)[:40])


def until(test, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        if test():
            return True
        time.sleep(0.4)
    return False


def idle():
    subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)


def windows():
    return sh("dumpsys window windows; dumpsys window displays | grep mCurrentFocus")


def typing():
    return re.search(rf"mCurrentFocus=Window\{{\w+ u0 {re.escape(PKG)}\}}", windows()) is not None


def say(words):
    sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type")
    until(typing)
    time.sleep(2)
    sh(f"input text '{words.replace(' ', '%s')}'")
    time.sleep(1)
    sh("input keyevent 66")


def game():
    return re.findall(r"DiceTest: (.+)", adb("logcat", "-d", "-s", "DiceTest:I").decode(errors="replace"))


def finger(x, y):
    """A press on the glass itself, unlike `input tap`, which Android mixes up with the touches of the app."""
    for down in (1, 0):
        subprocess.run(["adb", "emu", "event", "mouse", str(x), str(y), "0", str(down)], capture_output=True, timeout=20)
        time.sleep(0.09)


def press_done():
    """Done, or Stop, is at the right end of the small bar."""
    frames = []
    for part in windows().split("Window #")[1:]:
        f = re.search(r"\bm?[fF]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", part)
        if f"u0 {PKG}}}" in part.split("\n")[0] and f:
            frames.append(tuple(map(int, f.groups())))
    print("bar:", frames, flush=True)
    if not frames:
        open("out/windows.txt", "w").write(windows())
        return expect("the bar is found", False)
    a, b, c, d = min(frames, key=lambda f: (f[2] - f[0]) * (f[3] - f[1]))
    finger(c - 90, (b + d) // 2)


threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8099), FakeAI).serve_forever, daemon=True).start()
sh("settings put secure stylus_handwriting_enabled 0; settings put global hide_error_dialogs 1")
adb("install", "-r", "-g", sys.argv[1])
adb("install", "-r", "-g", sys.argv[2])
idle()
time.sleep(15)
prefs = {"url": "http://10.0.2.2:8099/v1", "model": "fake", "setupDone": True, "lastVoice": False, "hideBubble": True, "screenshots": True}
open("prefs.xml", "w").write("<map>" + "".join(f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in prefs.items()) + "</map>")
sh(f"input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 1; dumpsys deviceidle whitelist +{PKG}; am force-stop {PKG}")
adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
sh(f"run-as {PKG} mkdir -p shared_prefs; cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
idle()
sh(f"am start -W -n {PKG}/.MainActivity")
sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1")
expect("the service runs", until(lambda: "AgentService" in sh("dumpsys activity services " + PKG), 40))
time.sleep(4)
sh(f"input keyevent 3; cmd package resolve-activity {GAME}")
adb("logcat", "-G", "8M"); adb("logcat", "-c")

say("play the dice game")
expect("it played to the end", until(lambda: len(asked) >= 5, 60))
time.sleep(2)
shot("played")
print("\n".join(game()), flush=True)
print("\n".join(l[18:] for l in adb("logcat", "-d", "-s", "OpenPhone:I").decode(errors="replace").splitlines() if "Step " in l), flush=True)
expect("one tap step pressed four times", [f"summon {i}" for i in range(4)] == game()[:4])
expect("both dice were dragged onto their equals", "merge 0 1" in game() and "merge 2 3" in game())
expect("it went on from what it saw", "merge 1 3" in game())
looks = [(t, n) for t, n in asked if "picture of the screen is" in t]
expect("the second look has the picture from before too", len(looks) > 1 and len(looks[1][1]) == 2)
print(looks[1][0][-900:] if len(looks) > 1 else "", flush=True)
expect("it is told what did nothing", len(looks) > 1 and re.search(r"2\. tap at [\d,]+: (nothing|hardly anything) changed there", looks[1][0]) is not None)
expect("it is told what a drag did", len(looks) > 2 and re.search(r"1\. drag .*it changed there; .*", looks[2][0]) is not None)
expect("done waits for the last look", len(asked) == 5)
expect("it writes down how it went", until(lambda: len(notes) == 1, 20))
expect("with every move", bool(notes) and "Drag die to its twin (" in notes[0][1] and "Tap Summon button (at " in notes[0][1] and "4 times" in notes[0][1])
time.sleep(3)
asked.clear()
say("can you play that dice game")
expect("next time it knows how", until(lambda: asked, 20) and "HOW IT WORKED BEFORE" in asked[0][0] and "Tapping the sky does nothing" in asked[0][0])
until(lambda: len(asked) >= 5, 60)
time.sleep(4)
for again in range(3):
    asked.clear()
    sh(f"am force-stop {GAME}")
    adb("logcat", "-c")
    say("play the dice game once more")
    until(lambda: len(asked) >= 5, 60)
    time.sleep(6)
    expect(f"holding before dragging works, round {again + 1}", "merge 2 3" in game())

notes.clear()
asked.clear()
say("no not like that play it again")
until(lambda: len(asked) >= 5, 60)
expect("a correction improves the notes it had", until(lambda: notes, 20) and "This set right the task before" in notes[0][1] and "Notes that already exist" in notes[0][1])
time.sleep(4)

# A script: it fills the board, sees which dice are equal and moves two pairs at the same moment.
def script(code, **more):
    return {"steps": [{"action": "run", "what": "Merge the dice", "code": code, **more}]}


def restart():
    sh(f"am force-stop {GAME}; input keyevent 3")
    time.sleep(2)
    sh(f"am start -W -n {GAME}/.Game")
    time.sleep(3)
    asked.clear()
    with open("out/scripts.txt", "a") as f:
        f.write(adb("logcat", "-d", "-s", "OpenPhone:*", "DiceTest:*", "AndroidRuntime:E").decode(errors="replace") + "\n==== next\n")
    adb("logcat", "-c")


MERGE = """const at = []; for (let i = 0; i < 15; i++) at.push([W * (0.18 + 0.16 * (i % 5)), H * (0.5 + 0.09 * Math.floor(i / 5))]);
for (let i = 0; i < 4; i++) tap([W / 2, H * 0.85]);
wait(300);
const p = look(), g = p.groups(at).find(x => x.includes(0));
together(() => { drag(at[g[0]], at[g[1]]); drag(at[g[2]], at[g[3]]) });
wait(400);
const q = look();
return {equal: g, changed: q.changed(p, at[0]) > 0.1, same: q.changed(p, at[9]) < 0.05, args};"""
restart()
plan[:] = [script(MERGE, save="Merge pairs"), {"steps": [{"action": "note", "about": "gestures", "title": "Dice", "text": "Two at once works"}, {"action": "search", "query": "two at once"}]},
           {"steps": [{"action": "done", "summary": "Merged"}]}]
say("merge the dice quickly")
expect("the script came back", until(lambda: len(asked) >= 2, 60))
print("\n".join(game()), flush=True)
print(asked[1][0][-700:] if len(asked) > 1 else "", flush=True)
expect("it saw which dice are equal", len(asked) > 1 and '"equal":[0,1,2,3]' in asked[1][0])
expect("it saw what changed and what didn't", len(asked) > 1 and '"changed":true,"same":true' in asked[1][0])
expect("two fingers moved at once", "fingers 2" in game() and "merge 0 1" in game() and "merge 2 3" in game())
expect("it finds its own note", until(lambda: len(asked) >= 3, 30) and "Two at once works" in asked[2][0].split("merge the dice quickly", 1)[-1])
time.sleep(6)
restart()
plan[:] = [{"steps": [{"action": "run", "saved": "Merge pairs", "args": {"n": 3}}]}, {"steps": [{"action": "done", "summary": "Merged again"}]}]
say("merge those dice again quickly")
expect("a saved script runs again", until(lambda: len(asked) >= 2, 60) and '"n":3' in asked[1][0] and "merge 2 3" in game())
expect("it only gets titles until it asks", bool(asked) and "Merge pairs" in asked[0][0] and "Math.floor" not in asked[0][0])
time.sleep(6)

# Scripts that go wrong.
restart()
plan[:] = [script("log('before'); tap('Nowhere at all')"), script("phone.nothing(); fetch('http://10.0.2.2:8099')"), script("return await fetch('http://10.0.2.2:8099/v1').then(r => 'online', () => 'offline')"),
           script("while (true) {}"), {"steps": [{"action": "done", "summary": "Enough"}]}]
say("try something that goes wrong")
expect("mistakes come back as text", until(lambda: len(asked) >= 3, 60) and "stopped with" in asked[1][0] and "before" in asked[1][0])
expect("a script has no internet", until(lambda: len(asked) >= 4, 40) and "offline" in asked[3][0])
expect("an endless loop is ended", until(lambda: len(asked) >= 5, 90) and "The time is up" in asked[4][0])
time.sleep(6)


def covers():
    """Windows of ours as large as the screen, which is what the cursor is drawn on."""
    n = 0
    for part in windows().split("Window #")[1:]:
        f = re.search(r"\bm?[fF]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", part)
        if f"u0 {PKG}}}" in part.split("\n")[0] and f:
            a, b, c, d = map(int, f.groups())
            n += c - a >= w * 0.95 and d - b >= h * 0.8
    return n


# Stopped in the middle, at different moments: nothing may stay on the screen and no finger may move after it.
w, h = [int(n) for n in sh("wm size").split()[-1].split("x")]
for i, pause in enumerate((2.5, 3.1, 3.8)):
    restart()
    plan[:] = [script("for (;;) { together(() => { drag([W * 0.82, H * 0.5], [W * 0.18, H * 0.5]); drag([W * 0.18, H * 0.68], [W * 0.5, H * 0.68]) }); tap([W / 2, H * 0.85]); }")]
    say("keep going until i stop you")
    expect(f"it is at it, round {i + 1}", until(lambda: len(game()) > 3, 40))
    time.sleep(pause)
    shot(f"cursors-{i}")
    expect("the cursors show", covers() > 0)
    press_done()
    expect(f"no cursor stays after Stop, round {i + 1}", until(lambda: covers() == 0, 6))
    time.sleep(1)
    before = len(game())
    time.sleep(3)
    expect("and no finger moves", len(game()) == before and covers() == 0)
    plan.clear()
    sh("input keyevent 4")
    time.sleep(3)

# Showing it something, in the game and in an app with text.
notes.clear()
adb("logcat", "-c")
say("when i say good night do this")
time.sleep(3)
shot("watching")
sh(f"am start -n {GAME}/.Game")
time.sleep(3)
w, h = [int(n) for n in sh("wm size").split()[-1].split("x")]
for _ in range(3):
    sh(f"input tap {w // 2} {int(h * 0.85)}")
    time.sleep(1.6)
sh("am start -a android.settings.SETTINGS")
time.sleep(4)
for y in (0.55, 0.62):
    sh(f"input tap {w // 2} {int(h * y)}")
    time.sleep(3)
shot("watched")
press_done()
expect("it learns from being shown", until(lambda: notes, 30))
if notes:
    print(notes[-1][1], flush=True)
    expect("with what was said", "good night" in notes[-1][1])
    expect("with what was pressed", "Tap \"" in notes[-1][1])
    expect("with pictures of the game", len(notes[-1][2]) >= 1)
time.sleep(3)
shot("learned")
asked.clear()
say("good night")
expect("and does it when asked", until(lambda: asked, 20) and "the user showed you this" in asked[0][0])
until(lambda: len(asked) >= 5, 60)
time.sleep(8)

# Without saying what for, it asks.
notes.clear()
say("watch me")
time.sleep(2)
sh("am start -a android.settings.SETTINGS")
time.sleep(3)
sh(f"input tap {w // 2} {int(h * 0.6)}")
time.sleep(2)
press_done()
time.sleep(4)
shot("asks-what-for")
expect("it asks before it learns", not notes)
say("show me that page")
expect("the answer is what it is for", until(lambda: notes, 20) and re.search(r"have this done: .*page", notes[-1][1]) is not None)
time.sleep(3)
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page skills")
time.sleep(3)
shot("skills")
log = adb("logcat", "-d").decode(errors="replace")
open("out/log.txt", "w").write("\n".join(l for l in log.splitlines() if "OpenPhone" in l or "AndroidRuntime" in l or "DiceTest" in l))
expect("nothing crashed", f"Process: {PKG}" not in log)
if problems:
    raise SystemExit("Failed: " + "; ".join(problems))
print("Everything worked")
