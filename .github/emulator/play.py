"""Has OpenPhone play a small game it can only see in pictures, learn from that, and be shown something. A small server plays the AI."""
import base64, json, os, re, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG, GAME = "com.stillm8.openphone", "com.stillm8.dicetest"
os.makedirs("out", exist_ok=True)
asked, notes, problems = [], [], []
plan = []  # answers for the next turns, when a test wants its own
lessons = []  # and for the next notes to write
webbed, delays = [], []  # what was looked up on the web, and how long the next answers take
checks, verdicts = [], []  # looks at what a script did, and what to say about them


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
            reply = lessons.pop(0) if lessons else {"skill": {"name": "Say good night" if shown else "Play Dice Test", "when": "bedtime" if shown else "play the dice game",
                               "steps": ["Open \"Dice Test\"", "Tap the green button at 360,1300 until there are two dice", "Drag one onto the other"], "tips": ["Tapping the sky does nothing"]}}
        elif system.startswith("You look things up"):
            webbed.append(text)
            message = {"role": "assistant", "content": "**Oak** is the answer. ([example.com](https://www.example.com/tree))",
                       "annotations": [{"type": "url_citation", "url_citation": {"url": "https://www.example.com/tree", "title": "Trees", "start_index": 0, "end_index": 3}}]}
            return self.send(message)
        elif system.startswith("You check"):
            checks.append((text, pictures))
            reply = verdicts.pop(0) if verdicts else {"ok": True}
        else:
            asked.append((text, pictures))
            reply = plan.pop(0) if plan else self.play(text, len(pictures))
            if delays:
                time.sleep(delays.pop(0))
        self.send({"role": "assistant", "content": json.dumps(reply)})

    def send(self, message):
        body = json.dumps({"choices": [{"message": message}]}).encode()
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
prefs = {"url": "http://10.0.2.2:8099/openrouter.ai/v1", "model": "fake", "setupDone": True, "lastVoice": False, "hideBubble": True, "screenshots": True}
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
sh("dumpsys battery set ac 1; dumpsys battery set status 2"); adb("logcat", "-G", "8M"); adb("logcat", "-c")

say("play the dice game")
expect("it played to the end", until(lambda: len(asked) >= 5, 150))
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
expect("it is told what did nothing", len(looks) > 1 and re.search(r"2\. tap at [\d,]+: (nothing changed there|hardly anything changed there|it looks the same there)", looks[1][0]) is not None)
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

# Teaching it: two commands in a row, then going back over both.
asked.clear()
say("play the dice game and merge the small ones first")
until(lambda: len(asked) >= 5, 90)
time.sleep(5)
notes.clear()
lessons[:] = [{"skill": {"name": "Play Dice Test", "when": "play the dice game", "steps": ["Open \"Dice Test\"", "Merge the small dice first"], "tips": []}, "learned": ["I merge the small dice first"]}]
adb("logcat", "-c")
asked.clear()
say("go through each command i gave and what you did and learn from it")
expect("it goes back over the commands", until(lambda: any("teaching it" in n[0] for n in notes), 40))
back = next((n for n in notes if "teaching it" in n[0]), ("", "", []))
print(back[1][:3000], flush=True)
expect("with each of them, what was done and what was said", "Command 2" in back[1] and "merge the small ones first" in back[1] and "no not like that" in back[1] and "Drag die to its twin" in back[1])
expect("with several pictures", len(back[2]) >= 4 and "Picture 4" in back[1])
expect("and keeps what follows", until(lambda: "learned: 1" in adb("logcat", "-d", "-s", "OpenPhone:*").decode(errors="replace"), 20) and not asked)
time.sleep(2)
shot("went-through")
lessons.clear()
sh("input keyevent 3")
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
# Android now and then loses one of two fingers that come down at the same moment, so it gets a second try.
for again in range(2):
    restart()
    plan[:] = [{"steps": [{"action": "run", "saved": "Merge pairs", "args": {"n": 3}}]}, {"steps": [{"action": "done", "summary": "Merged again"}]}]
    say("merge those dice again quickly")
    if until(lambda: len(asked) >= 2, 60) and "merge 2 3" in game():
        break
    print("TRY AGAIN: one of the fingers was lost\n" + "\n".join(game()), flush=True)
    time.sleep(6)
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

# A skill with a script: written once, run from then on.
def settings(words, *answers):
    sh("am force-stop com.android.settings; input keyevent 3")
    time.sleep(3)
    asked.clear()
    notes.clear()
    with open("out/scripts.txt", "a") as f:
        f.write(steps_done() + "\n==== " + words + "\n")
    adb("logcat", "-c")
    plan[:] = answers
    say(words)


def steps_done():
    return adb("logcat", "-d", "-s", "OpenPhone:*", "AndroidRuntime:E").decode(errors="replace")


def lesson(name, when, *scripts):
    return {"skill": {"name": name, "when": when, "steps": ['Open "Settings"', "Read the page"], "tips": [], "scripts": list(scripts)}}


READ = "open('Settings'); if (!waitFor('Battery', 4000)) swipe('up'); if (!waitFor('Battery', 4000)) throw new Error('No battery row'); swipe('up'); swipe('down'); return screen().app"
USE = {"steps": [{"action": "run", "what": "Read the page", "saved": "Read battery row", "then": "You are in {result}"}]}
lessons[:] = [lesson("Look at the battery row", "battery row, power line", {"name": "Read battery row", "args": "", "from": 1})]
settings("check my battery row", {"steps": [{"action": "run", "what": "Read the page", "code": READ, "then": "You are in {result}"}]})
expect("a script can end the task by itself", until(lambda: "Script ended" in steps_done(), 60) and until(lambda: notes, 30) and len(asked) == 1)
expect("pictures of the pages are there to learn from", bool(notes) and len(notes[0][2]) >= 1)
expect("the script is there to learn from", bool(notes) and "Script 1 that it ran" in notes[0][1] and "No battery row" in notes[0][1] and "You are in Settings" in notes[0][1])
expect("it is kept with the skill", until(lambda: "1 scripts" in steps_done(), 20))
time.sleep(5)
settings("show the battery row please", USE)
expect("other words lead to the script", until(lambda: "ok=true" in steps_done() and "Script ended" in steps_done(), 60) and len(asked) == 1)
expect("it sees the script but not its code", bool(asked) and '{"saved":"Read battery row"}' in asked[0][0] and "worked 1 times" in asked[0][0] and "No battery row" not in asked[0][0])
expect("what it did is looked at", until(lambda: checks, 20) and "show the battery row please" in checks[0][0] and "You are in Settings" in checks[0][0] and len(checks[0][1]) == 1)
time.sleep(6)
verdicts[:] = [{"ok": False, "why": "This is the wrong page.", "code": READ + " // better"}]
settings("show the battery row please")
expect("the same words need no AI", until(lambda: "without the model" in steps_done(), 60) and not asked)
expect("a wrong one is noticed", until(lambda: "Script checked, ok=false" in steps_done(), 20))
time.sleep(2)
shot("noticed")
settings("show the battery row please", USE)
expect("and put right, and not run blindly again", until(lambda: "Script ended" in steps_done(), 60) and len(asked) == 1 and "not tried yet" in asked[0][0])
time.sleep(5)

# One that no longer fits: it goes on by itself, and the script is put right.
WIFI = "open('Settings'); if (!waitFor('Network', 5000)) throw new Error('No network row'); swipe('up'); swipe('down'); return 'fine'"
lessons[:] = [lesson("See the network row", "network row", {"name": "Read network row", "args": "", "from": 1}, {"name": "A guess", "args": "", "code": "open('Settings'); tap('A'); tap('B')"})]
settings("where is my network row", {"steps": [{"action": "run", "what": "Read the page", "code": "if (args.again) tap('Nowhere at all'); " + WIFI, "then": "It is {result}"}]})
expect("a second skill, without the script nobody tried", until(lambda: "1 scripts" in steps_done(), 60))
time.sleep(5)
lessons[:] = [lesson("See the network row", "network row", {"name": "Read network row", "args": "", "from": 2})]
settings("find the network row", {"steps": [{"action": "run", "what": "Read the page", "saved": "Read network row", "args": {"again": True}, "then": "It is {result}"}]},
         {"steps": [{"action": "run", "what": "Read the page", "code": WIFI, "then": "It is {result}"}]})
expect("when a script fails, the AI gets its code", until(lambda: len(asked) >= 2, 60) and "Nowhere at all" in asked[1][0] and "Its code:" in asked[1][0])
expect("and the notes get what failed and what worked", until(lambda: notes, 40) and "it stopped with" in notes[0][1] and "it worked and returned fine" in notes[0][1] and "it failed the last time" in notes[0][1])
until(lambda: "1 scripts" in steps_done(), 20)
time.sleep(5)
settings("the network row again", {"steps": [{"action": "run", "what": "Read the page", "saved": "Read network row", "then": "It is {result}"}]})
expect("the repaired script works", until(lambda: "Script ended" in steps_done(), 60) and "ok=true" in steps_done().split("Script ended")[-1] and len(asked) == 1 and "worked 1 times" in asked[0][0])
time.sleep(5)
lessons[:] = [lesson("Read the display row", "display row", {"name": "Read display row", "args": "", "from": 1})]
settings("what does the display row say", {"steps": [{"action": "run", "what": "Read the page", "code": WIFI + " // third", "then": "It is {result}"}]})
expect("a third skill", until(lambda: "1 scripts" in steps_done(), 60))
time.sleep(5)


# The curator.
notes.clear()
lessons[:] = [{"merge": [{"from": ["Look at the battery row", "See the network row", "Read the display row"], "name": "Read a row in Settings", "when": "battery row, network row, display row", "steps": ['Open "Settings"', "For any row: run its script"], "tips": []}]}]
expect("three skills became one, by itself", until(lambda: "merged: 3" in steps_done(), 100) and bool(notes) and "put them in order" in notes[0][0] and "Look at the battery row" in notes[0][1])
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page skills")
time.sleep(3)
shot("tidied")
sh("input swipe 500 1700 500 500 300")
time.sleep(1)
shot("tidied-below")
settings("read me that battery row", USE)
expect("the merged skill still runs the script", until(lambda: "Script ended" in steps_done(), 60) and bool(asked) and "Read a row in Settings" in asked[0][0] and "ok=true" in steps_done().split("Script ended")[-1])
time.sleep(5)
notes.clear()
lessons.clear()

def press_text(text):
    """Presses what has this text on a page of ours."""
    xml = sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")
    m = re.search(r'text="' + text + r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if m:
        a, b, c, d = map(int, m.groups())
        sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
    return bool(m)


# Away from the charger it only notes down what it did.
sh("dumpsys battery set ac 0; dumpsys battery set status 3")
time.sleep(2)
lessons[:] = [lesson("Find the sound page", "sound volume page", {"name": "Find sound", "args": "", "from": 1})]
settings("where can i change the sound", {"steps": [{"action": "run", "what": "Read the page", "code": WIFI + " // sound", "then": "It is {result}"}]})
expect("a task is noted down", until(lambda: "Noted for later" in steps_done(), 60))
time.sleep(8)
expect("and the AI isn't asked about it yet", not notes)
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page skills")
time.sleep(3)
shot("waiting")
expect("the button is there", press_text("Learn now from 1 task"))
expect("and learns when pressed", until(lambda: "1 scripts" in steps_done(), 30) and len(notes) == 1)
time.sleep(4)
shot("learned-now")
lessons[:] = [lesson("Find the storage page", "storage space page", {"name": "Find storage", "args": "", "from": 1})]
settings("how much space is left", {"steps": [{"action": "run", "what": "Read the page", "code": WIFI + " // storage", "then": "It is {result}"}]})
until(lambda: "Noted for later" in steps_done(), 60)
time.sleep(5)
expect("the next one waits too", not notes)
sh("dumpsys battery set ac 1; dumpsys battery set status 2")
expect("and is learned once it charges", until(lambda: "1 scripts" in steps_done(), 40) and len(notes) == 1)
time.sleep(3)

# Going wrong with a skill puts the skill right, and too long an answer is sent back.
row = {"name": "Read a row in Settings", "when": "battery row, network row, display row", "steps": ['Open "Settings"', "For any row: run its script"]}
lessons[:] = [{"skill": dict(row, steps=["Look at the page, word by word and line by line " * 4] * 14)}, {"skill": dict(row, tips=["If the row is gone, swipe up first"])}]
LOST = {"steps": [{"action": "swipe", "direction": "up"}, {"action": "done", "ok": False, "summary": "The row is gone."}]}
settings("the battery row is gone", *[LOST] * 6)
expect("it gets stuck", until(lambda: "Stuck, asking" in steps_done(), 60))
time.sleep(2)
say("no idea")
expect("it learns from what went wrong", until(lambda: "put right: 1" in steps_done(), 60) and "has just gone wrong" in notes[0][0] and "The row is gone" in notes[0][1])
expect("and asks for less when it is too long", len(notes) == 2 and "250 at most" in notes[1][1])
time.sleep(4)
settings("read me the battery row now", USE)
expect("the skill has the new line", until(lambda: asked, 30) and "swipe up first" in asked[0][0])
expect("the others come with when to use them", bool(asked) and "- Find the sound page: sound volume page" in asked[0][0])
until(lambda: "Script ended" in steps_done(), 60)
time.sleep(5)
notes.clear()
lessons.clear()

# Questions: the microphone opens for them, and only for them.
def heard():
    return "listening for an answer" in steps_done()


sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
speech = "speech.RecognitionService" in sh("dumpsys package") or "RecognitionService" in sh("cmd package query-services -a android.speech.RecognitionService")
settings("send the photo to sam", {"steps": [{"action": "ask", "question": "Which Sam do you mean?"}]}, {"steps": [{"action": "done", "summary": "Sent to Sam Khan"}]})
expect("a question opens the microphone", until(heard, 25) or not speech)
print("speech service:", speech, flush=True)
shot("question")
say("the second one")
if not until(lambda: len(asked) >= 2, 30):
    print("no answer arrived:\n" + steps_done(), flush=True)
expect("the answer goes on with the same task", until(lambda: len(asked) >= 2, 30) and "Which Sam do you mean?" in asked[1][0] and "the second one" in asked[1][0])
adb("logcat", "-c")
time.sleep(5)
shot("after-question")
expect("no microphone when it is done", not heard())

settings("open openphone app and find its skill how its saved", {"steps": [{"action": "own", "page": "skills", "say": "Skills are kept encrypted in the app"}]})
expect("it knows its own app", until(lambda: "Own page: skills" in steps_done(), 30) and "You are yourself an app on this phone: OpenPhone" in asked[0][0])
time.sleep(3)
shot("own-skills")
settings("open openphone app")
expect("and opens it without AI", until(lambda: "Own page: home" in steps_done(), 20) and not asked)

GIVE_UP = {"steps": [{"action": "done", "ok": False, "summary": "The page wants a code."}]}
# The home screen may still be filling in, and then it looks once more, so there are answers to spare.
settings("open the secret page", *[GIVE_UP] * 8)
expect("when it is stuck, it asks", until(lambda: "Stuck, asking" in steps_done(), 60))
n = len(asked)
plan[:] = [{"steps": [{"action": "done", "summary": "It is open"}]}]
thought = [(t, p) for t, p in asked if "STOP AND THINK AGAIN" in t]
expect("but it thinks again first, with a picture", n in (3, 4, 5) and len(thought) == 2 and all(p for t, p in thought) and "STOP AND THINK" not in asked[0][0])
time.sleep(3)
shot("stuck")
say("the code is on the fridge")
expect("and goes on with what you say", until(lambda: len(asked) > n, 30) and "You were stuck: The page wants a code." in asked[n][0] and "on the fridge" in asked[n][0])
time.sleep(4)

# A page that takes its time: it waits, and reads all of it.
def slow(words, *answers):
    sh(f"am force-stop {GAME}")
    settings(words, *answers)


ASK = [{"action": "open_app", "name": "Slow Answer"}, {"action": "tap", "label": "Get answer"}]
slow("ask for the word", {"steps": ASK}, {"steps": [{"action": "done", "summary": "The word is maple"}]})
expect("it waits for a page that is loading, and reads to the end", until(lambda: len(asked) >= 2, 60) and "The word is maple" in asked[1][0].split("Elements:")[-1])
expect("without asking in between", "Waiting for the page to load" in steps_done() and len(asked) == 2)
shot("slow-answer")
time.sleep(4)
# This one doesn't say that it is loading, and the text comes while the AI is thinking.
delays[:] = [0, 9]
slow("ask for the quiet word", {"steps": [ASK[0], {"action": "tap", "label": "Ask quietly"}]}, {"steps": [{"action": "done", "ok": False, "summary": "There was no answer"}]}, {"steps": [{"action": "done", "summary": "It is birch"}]})
expect("what came while it was thinking is read first", until(lambda: len(asked) >= 3, 80) and "The word is birch" in asked[2][0].split("Elements:")[-1] and "still filling in" in asked[2][0])
time.sleep(4)
delays.clear()
slow("ask for the quiet word patiently", {"steps": [ASK[0], {"action": "tap", "label": "Ask quietly"}, {"action": "wait", "seconds": 20, "text": "The word is"}]}, {"steps": [{"action": "done", "summary": "It is birch"}]})
expect("it can wait for a text", until(lambda: len(asked) >= 2, 60) and "The word is birch" in asked[1][0].split("Elements:")[-1])
time.sleep(4)

# Pinching, tapping twice, several fingers and how loud it is.
def felt():
    return [l.split("TouchTest: ")[-1].strip() for l in adb("logcat", "-d", "-s", "TouchTest:I").decode(errors="replace").splitlines() if "TouchTest: " in l]


def loudness():
    return int((re.search(r"STREAM_MUSIC:.*?streamVolume:\s*(\d+)", sh("dumpsys audio"), re.S) or re.search(r"volume is (\d+)", sh("cmd media_session volume --stream 3 --get")))[1])


TOUCH = {"action": "open_app", "name": "Touch Page"}
DONE = {"steps": [{"action": "done", "summary": "Looked at it"}]}
slow("have a close look at the photo", {"steps": [TOUCH, {"action": "pinch", "zoom": "in"}, {"action": "pinch", "zoom": "out", "times": 2}, {"action": "tap", "label": "Photo", "times": 2}]}, DONE)
until(lambda: len(asked) >= 2, 40)
time.sleep(1)
print(felt(), flush=True)
expect("two fingers apart zoom in", felt().count("zoomed in") == 1)
expect("together zoom out, twice", felt().count("zoomed out") == 2)
expect("two taps on a button are a double tap", felt().count("double tap") == 1)
time.sleep(3)
slow("tap the photo with three fingers", {"steps": [TOUCH]}, DONE)
time.sleep(1)
slow("tap the photo with three fingers", {"steps": [TOUCH, {"action": "look"}]}, {"steps": [{"action": "multi_tap", "places": [[200, 900], [360, 900], [520, 900]]}]},
     {"steps": [{"action": "tap", "x": 360, "y": 900, "times": 14}]}, DONE)
until(lambda: len(asked) >= 4, 60)
time.sleep(1)
print(felt(), flush=True)
expect("three fingers tap at once", "fingers 3" in felt())
expect("fourteen quick taps all arrive", felt().count("fingers 1") == 14)
time.sleep(3)
settings("set the volume to 40%")
expect("volume without AI", until(lambda: "Handled on the phone" in steps_done(), 20) and not asked)
time.sleep(1)
most = int((re.search(r"in range \[\d+\.\.(\d+)\]", sh("cmd media_session volume --stream 3 --get")) or [0, 0])[1])
print("volume", loudness(), "of", most, flush=True)
expect("it is as loud as asked", most > 0 and abs(loudness() - most * 0.4) < 1)
settings("make the alarm a bit louder", {"steps": [{"action": "volume", "level": 100, "of": "alarm"}, {"action": "back"}]}, DONE)
expect("the AI can set each volume and hears how loud it is", until(lambda: len(asked) >= 2, 30) and "alarm 100%" in asked[1][0])
time.sleep(4)

# Looking things up without a browser.
webbed.clear()
settings("google which tree is the strongest")
expect("a search needs no browser and no other AI turn", until(lambda: "Searched the web" in steps_done(), 30) and len(webbed) == 1 and "which tree is the strongest" in webbed[0] and not asked)
time.sleep(1)
shot("web-answer")
expect("and stays where it was", "com.android.chrome" not in sh("dumpsys window displays | grep mCurrentFocus"))
time.sleep(3)
settings("write down the strongest tree", {"steps": [{"action": "web", "query": "strongest tree"}]}, {"steps": [{"action": "done", "summary": "Oak"}]})
expect("what it looks up is there for the next step", until(lambda: len(asked) >= 2, 40) and "Oak is the answer." in asked[1][0] and "example.com" in asked[1][0])
time.sleep(4)

# Added in the middle, and stopped with a word.
settings("wait for me", *[{"steps": [{"action": "wait"}]}] * 12)
until(lambda: len(asked) >= 2, 30)
say("and read the battery row")
expect("something can be added while it works", until(lambda: "the user added: and read the battery row" in (asked[-1][0] if asked else ""), 30))
say("stop it")
time.sleep(3)
n = len(asked)
time.sleep(4)
expect("saying stop stops it", len(asked) == n and n < 12)
plan.clear()

time.sleep(8)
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
for page in ("battery", "past"):
    sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {page}")
    time.sleep(3)
    shot(page)
log = adb("logcat", "-d").decode(errors="replace")
open("out/log.txt", "w").write("\n".join(l for l in log.splitlines() if "OpenPhone" in l or "AndroidRuntime" in l or "DiceTest" in l))
expect("nothing crashed", f"Process: {PKG}" not in log)
if problems:
    raise SystemExit("Failed: " + "; ".join(problems))
print("Everything worked")
