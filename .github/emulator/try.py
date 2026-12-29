"""Installs OpenPhone on an emulator and has it do a short task. A small server plays the AI, so no account is needed."""
import json, os, re, subprocess, sys, threading, time
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.stillm8.openphone"
OUT = "out"
os.makedirs(OUT, exist_ok=True)
asked, problems = [], []


class FakeAI(BaseHTTPRequestHandler):
    def do_POST(self):
        prompt = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        text = json.dumps(prompt, ensure_ascii=False)
        # A failed check names the word too, without it being on the page.
        text = re.sub(r"Check failed.{0,12}Brightness", "Check failed", text)
        # Writing down what worked comes after the task and isn't part of it.
        if prompt["messages"][0]["content"].startswith("You keep the notes"):
            return self.answer('{"skill": null}')
        asked.append(text)
        turn = len(asked)
        if turn == 1:
            steps = [{"action": "open_app", "name": "Settings", "part": 1}, {"action": "swipe", "direction": "up"}, {"action": "swipe", "direction": "up"},
                     # Above what is on screen now, so it has to look back up.
                     {"action": "tap", "label": "Network & internet", "part": 2}, {"action": "back"},
                     {"action": "tap", "label": "Display", "part": 3, "see": "Brightness"}]
            head = {"plan": ["Open the settings", "Look at the network", "Open the Display page", "Check the brightness"]}
        elif "Brightness" not in text and len(asked) < 5:
            head = {"at": 3}
            # A slow emulator may still be opening the page, or may have missed the tap.
            steps = [{"action": "wait"}] if turn % 2 == 0 else [{"action": "tap", "label": "Display", "see": "Brightness"}]
        else:
            head = {"at": 4}
            steps = [{"action": "done", "part": 4, "summary": "Display settings are open"}]
        reply = json.dumps({**head, "steps": steps, "left": ""})
        self.answer(reply)

    def answer(self, reply):
        body = json.dumps({"choices": [{"message": {"role": "assistant", "content": reply}}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


def adb(*a, check=False, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120)
    if check and r.returncode:
        raise SystemExit(f"adb {a}: {r.stdout.decode()} {r.stderr.decode()}")
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(c):
    return adb("shell", c)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))


def expect(what, ok):
    print(("ok      " if ok else "FAILED  ") + what, flush=True)
    if not ok:
        problems.append(what)
        shot("failed-" + re.sub(r"\W+", "-", what)[:40])


def until(test, seconds=15):
    end = time.time() + seconds
    while time.time() < end:
        if test():
            return True
        time.sleep(0.4)
    return False


def windows():
    return sh("dumpsys window windows; dumpsys window displays | grep mCurrentFocus")


def ours():
    """How many windows the app draws over others: the bubble or a panel, and the cursor."""
    return len(set(re.findall(rf"Window #\d+ Window\{{(\w+) u0 {re.escape(PKG)}\}}", windows())))


def prefs(**extra):
    values = {"url": "http://10.0.2.2:8099/v1", "model": "fake", "setupDone": True, "lastVoice": False, **extra}
    xml = "<map>" + "".join(
        f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in values.items()) + "</map>"
    open("prefs.xml", "w").write(xml)
    service(False)
    sh(f"am force-stop {PKG}")
    adb("push", "prefs.xml", "/data/local/tmp/prefs.xml", check=True)
    sh(f"run-as {PKG} mkdir -p shared_prefs")
    sh(f"cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
    # Opening the app once is what a person does too; Android won't start the service of an app that was never opened.
    # Otherwise Android's question about battery limits would cover the screen.
    sh(f"dumpsys deviceidle whitelist +{PKG}")
    # Being stopped also switches the service off, and a busy Android may get round to that much later.
    subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
    sh(f"am start -W -n {PKG}/.MainActivity")
    service(True)
    bound = until(lambda: "AgentService" in sh("dumpsys activity services " + PKG), 30)
    print("service running:", bound, flush=True)
    time.sleep(3)


def service(on):
    if on:
        sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1")
    else:
        sh("settings delete secure enabled_accessibility_services")
        time.sleep(1)


def open_with(how):
    sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.{how} --es how {how}")


threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", 8099), FakeAI).serve_forever, daemon=True).start()
adb("install", "-r", "-g", sys.argv[1], check=True)
# A fresh emulator is still busy, and Android restarts the service when it gets round to the install.
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
time.sleep(15)
sh("input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 1")
adb("logcat", "-c")

prefs()
sh("input keyevent 3")
expect("the bubble shows", until(lambda: ours() == 1))
shot("1-bubble")



def typing():
    return re.search(rf"mCurrentFocus=Window\{{\w+ u0 {re.escape(PKG)}\}}", windows()) is not None


def task(name):
    """Types a task, records the screen and checks that the cursor comes, the steps happen and the cursor goes."""
    asked.clear()
    sh("am force-stop com.android.settings")  # so it starts at the first page
    open_with("type")
    expect(f"{name}: the text box opens", until(typing))
    sh("input text 'show%sme%show%sbright%sthis%sis'")
    time.sleep(1)
    shot(f"{name}-1-typing")
    rec = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "40", "/sdcard/task.mp4"])
    time.sleep(1.5)
    sh("input keyevent 66")
    expect(f"{name}: the cursor appears", until(lambda: not typing() and ours() >= 2, 40))
    until(lambda: len(asked) >= 1, 10)
    time.sleep(2.5)
    shot(f"{name}-2-working")
    expect(f"{name}: the task finishes", until(lambda: len(asked) >= 5 or len(asked) >= 2 and "Brightness" in asked[-1], 60))
    expect(f"{name}: the plan was ticked off", bool(asked) and "1. [done] Open the settings" in asked[-1])
    time.sleep(0.8)
    shot(f"{name}-3-result")
    expect(f"{name}: it ended on the Display page", bool(asked) and "com.android.settings" in asked[-1] and "Brightness" in asked[-1])
    expect(f"{name}: the cursor is gone afterwards", until(lambda: ours() == 1, 10))
    rec.wait()
    adb("pull", "/sdcard/task.mp4", f"{OUT}/{name}.mp4")


task("bubble")


def say(words):
    open_with("type")
    until(typing)
    time.sleep(2)  # a slow emulator drops the first letters
    sh(f"input text '{words.replace(' ', '%s')}'")
    time.sleep(1)
    sh("input keyevent 66")


# Looking back, and going on from the last task.
asked.clear()
say("what was the last thing you did")
time.sleep(3)
shot("last-result")
expect("looking back needs no AI", not asked and ours() == 1)
say("is Settings installed")
time.sleep(3)
shot("is-it-installed")
expect("whether an app is there needs no AI", not asked)
open_with("controls")
time.sleep(2)
shot("small-panel")
say("now do it again")
expect("a follow-up gets the last steps", until(lambda: len(asked) >= 1, 20) and "Steps of the last one" in asked[0] and "Apps on this phone: " in asked[0])
sh(f"am start -n {PKG}/.MainActivity")

# A camera hole at the top, as many phones have.
sh("cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.hole")
time.sleep(8)
print("hole:", re.findall(r"boundingRect=\{[^}]*\}|mBounds=\[[^\]]*\]|Bounds=\[[^\]]*\]", sh("dumpsys display | grep -i cutout"))[:2], flush=True)
prefs(notch=True)
sh("input keyevent 3")
expect("it sits at the notch, with the bubble", until(lambda: ours() == 2))
prefs(notch=True, hideBubble=True, notchStyle="CIRCLE")
sh("input keyevent 3")
expect("the circle sits at the notch", until(lambda: ours() == 1))
time.sleep(1)
shot("notch-circle")
open_with("type")
time.sleep(1.5)
shot("notch-circle-open")
prefs(notch=True, hideBubble=True, notchStyle="RING")
sh("input keyevent 3")
expect("the ring sits at the notch", until(lambda: ours() == 1))
time.sleep(1)
shot("notch-ring")
prefs(notch=True, hideBubble=True)
sh("input keyevent 3")
expect("it sits at the notch alone", until(lambda: ours() == 1))
time.sleep(1)
shot("notch-0-resting")
task("notch")

# The same with movement, filmed, and then at the bottom of the screen.
sh("settings put global animator_duration_scale 1")
prefs(notch=True, hideBubble=True, notchStyle="CIRCLE")
sh("input keyevent 3")
time.sleep(1)
film = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 14 /sdcard/film.mp4"])
time.sleep(2)
for how in ("talk", "type", "controls"):
    open_with(how)
    time.sleep(3)
film.wait()
adb("pull", "/sdcard/film.mp4", "out/film.mp4")
prefs(low=True, notch=True)
open_with("talk")
time.sleep(1.2)
shot("at-the-bottom")
sh("settings put global animator_duration_scale 0")
prefs(low=True)
task("bottom")

# On its side, both ways round. The camera is at the left or the right then.
sh("settings put system accelerometer_rotation 0")
for turn, where in ((1, "left"), (3, "right")):
    sh(f"settings put system user_rotation {turn}")
    prefs(notch=True, hideBubble=True)
    sh("am start -a android.settings.SETTINGS")
    time.sleep(2)
    expect(f"on its side nothing rests at the {where}", ours() == 0)
    time.sleep(1)
    shot(f"side-{where}")
    task(f"side-{where}")
sh("settings put system user_rotation 0")
time.sleep(2)

prefs(hideBubble=True, notification=True)
sh("input keyevent 3")
time.sleep(1)
expect("a hidden bubble stays hidden", ours() == 0)
expect("the notification shows", until(lambda: f"pkg={PKG}" in sh("dumpsys notification --noredact")))
sh("cmd statusbar expand-notifications")
time.sleep(2)
shot("4-notification")
sh("cmd statusbar collapse")

sh(f"cmd statusbar add-tile {PKG}/.OpenTile")
time.sleep(2)
sh("cmd statusbar expand-settings")
time.sleep(2)
shot("5-top-panel")
sh(f"cmd statusbar click-tile {PKG}/.OpenTile")
expect("the top panel button opens it", until(lambda: ours() == 1))
time.sleep(1)
shot("6-from-top-panel")

sh("cmd statusbar collapse")
prefs()
sh(f"am start -n {PKG}/.MainActivity")
time.sleep(3)
shot("7-settings")
sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
time.sleep(3)
expect("it still shows after turning the phone", ours() == 1)
sh("settings put system user_rotation 0")

prefs(notification=True)
expect("it runs in the foreground", until(lambda: "isForeground=true" in sh("dumpsys activity services " + PKG)))
# Every way in, twice in a row, and also straight after the phone has ended the app.
for how in ["type", "talk", "controls"] * 2:
    open_with(how)
    expect(f"{how} opens", until(lambda: ours() == 1 and "VoiceActivity" not in windows().split("mCurrentFocus")[-1], 8))
    time.sleep(1.5)
open_with("type")
until(typing)
for again in ("once", "twice"):
    sh(f"run-as {PKG} kill -9 $(pidof {PKG})")
    time.sleep(1)
    open_with("type")
    expect(f"it opens after being killed {again}", until(typing, 20))
sh("input keyevent 4; input keyevent 3")

# The button on headphones. It asks for a voice command, which Google's app often gets and answers with the settings page for assistants.
def opened(how, seconds=12):
    return until(lambda: f"Opened: {how}" in adb("logcat", "-d", "-s", "OpenPhone:I"), seconds)


def front():
    return windows().split("mCurrentFocus")[-1][:160]


def fresh(before="input keyevent 3"):
    sh(f"input keyevent 4; am force-stop com.android.settings; {before}")
    time.sleep(3)
    keep.append(adb("logcat", "-d"))
    adb("logcat", "-c")


keep = []
prefs()
sh(f"cmd role add-role-holder android.app.role.ASSISTANT {PKG}")
time.sleep(3)
print("settings page for assistants:", sh("cmd package resolve-activity --brief -a android.settings.VOICE_INPUT_SETTINGS | tail -1").strip(), flush=True)
print("assistant:", sh("cmd role get-role-holders android.app.role.ASSISTANT").strip(), flush=True)
for action in ("android.intent.action.VOICE_COMMAND", "android.intent.action.VOICE_ASSIST", "android.speech.action.WEB_SEARCH", "android.speech.action.VOICE_SEARCH_HANDS_FREE"):
    fresh()
    print(action, "goes to", sh(f"cmd package resolve-activity --brief -a {action} | tail -1").strip(), "| all:", sh(f"cmd package query-activities --brief -a {action} | grep /").split(), flush=True)
    sh(f"am start -a {action} -p {PKG}")
    expect(f"{action.split('.')[-1]} starts listening", opened("talk"))
fresh()
sh("am start -a android.intent.action.VOICE_COMMAND")
time.sleep(5)
print("voice command, without saying who:", opened("talk", 1), front(), flush=True)
shot("9-voice-command")
fresh()
sh("input keyevent 231")
time.sleep(5)
print("assistant key:", opened("talk", 1), front(), flush=True)
shot("9-assistant-key")
# As on a phone where Google has the button for good.
fresh()
sh("am start -a android.intent.action.VOICE_COMMAND -p com.google.android.googlequicksearchbox")
time.sleep(7)
print("voice command that goes to Google:", opened("talk", 1), front(), re.findall(r"act=(\S+) .*?cmp=(\S+)", adb("logcat", "-d", "-s", "ActivityTaskManager:I")), flush=True)
shot("9-google")
fresh()
sh("am start -a android.settings.VOICE_INPUT_SETTINGS")
# Android 17 hides that page from every app like this one, on purpose. There, choosing OpenPhone and "Always" is the way.
hidden = int(sh("getprop ro.build.version.sdk").strip() or 0) >= 37
expect("the settings page that comes up instead makes way", hidden or opened("talk") and until(lambda: "settings" not in sh("dumpsys activity activities | grep -m1 -i resumedactivity").lower(), 5))
shot("9-instead-of-settings")
print(re.findall(r"Settings page: .*", adb("logcat", "-d", "-s", "OpenPhone:I")), flush=True)
expect("and goes back once", hidden or adb("logcat", "-d", "-s", "OpenPhone:I").count("opening instead") == 1)
fresh("am start -W -a android.settings.SETTINGS")
sh("am start -a android.settings.VOICE_INPUT_SETTINGS")
expect("but stays when the user goes there", not opened("talk", 6))
shot("9-settings-stay")
fresh()

# On a call a cheek or a finger touches things nobody meant to touch.
def said(line, seconds=20):
    return until(lambda: line in adb("logcat", "-d", "-s", "OpenPhone:I"), seconds)


prefs()
fresh()
expect("the bubble is there before a call", until(lambda: ours() == 1))
adb("emu", "gsm", "call", "5551234")
expect("a ringing phone counts as a call", said("On a call: true"))
sh("input keyevent 5")
time.sleep(4)
expect("the bubble is away on a call", until(lambda: ours() == 0))
shot("9-on-a-call")
sh(f"am start -a android.intent.action.VOICE_COMMAND -p {PKG}")
expect("the headphone button does nothing on a call", said("Not opened: on a call") and not opened("talk", 3) and ours() == 0)
open_with("type")
expect("opening it on purpose still works on a call", opened("type") and until(lambda: ours() == 1))
sh("input keyevent 4")
adb("emu", "gsm", "cancel", "5551234")
expect("the end of the call is noticed", said("On a call: false"))
sh("input keyevent 3")
expect("the bubble is back after the call", until(lambda: ours() == 1))
fresh()

log = "".join(keep) + adb("logcat", "-d")
open(f"{OUT}/log.txt", "w").write("\n".join(l for l in log.splitlines() if "OpenPhone" in l or "AndroidRuntime" in l or PKG in l))
expect("nothing crashed", f"Process: {PKG}" not in log)

# Android 17 can shut out every app that isn't made for people with a disability. It is off unless the user turns it on.
if int(sh("getprop ro.build.version.sdk").strip() or 0) >= 37:
    def protection(when):
        blocked = "no_non_tool_accessibility_service" in sh("dumpsys user; dumpsys device_policy")
        bound = "AgentService" in sh("dumpsys activity services " + PKG)
        print(f"advanced protection {when}: on={sh('cmd advanced_protection is-protection-enabled').strip()} blocks={blocked} running={bound} windows={ours()}", flush=True)
        sh(f"am start -n {PKG}/.MainActivity")
        time.sleep(4)
        shot("8-protection-" + when)

    sh("cmd advanced_protection set-protection-enabled true")
    time.sleep(6)
    protection("on")
    adb("reboot")
    time.sleep(20)
    adb("wait-for-device")
    until(lambda: sh("getprop sys.boot_completed").strip() == "1", 240)
    time.sleep(30)
    sh("input keyevent 82; wm dismiss-keyguard")
    protection("restarted")

if problems:
    raise SystemExit("Failed: " + "; ".join(problems))
print("Everything worked")
