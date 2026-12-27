"""Opens every settings page on an emulator and takes a picture of it, with example data."""
import os, subprocess, sys, time

PKG = "com.stillm8.openphone"
os.makedirs("out", exist_ok=True)


def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout


def sh(c):
    return adb("shell", c).decode(errors="replace")


def shot(name):
    open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))


sh("settings put global hide_error_dialogs 1")  # a slow launcher would cover everything with a message
adb("install", "-r", "-g", sys.argv[1])
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
time.sleep(10)
prefs = {"url": "http://10.0.2.2:8099/v1", "model": "gpt-6.1-terra", "setupDone": True, "notch": True, "notchStyle": "CIRCLE", "hideBubble": True,
         "low": True, "wake": True, "listens": "BOTH", "oneBreath": True, "name": "Jarvis"}
xml = "<map>" + "".join(f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in prefs.items()) + "</map>"
open("prefs.xml", "w").write(xml)
sh(f"input keyevent 82; wm dismiss-keyguard; dumpsys deviceidle whitelist +{PKG}; am force-stop {PKG}")
adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
sh(f"run-as {PKG} mkdir -p shared_prefs; cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
sh("cmd overlay enable --user 0 com.android.internal.display.cutout.emulation.hole; settings put global animator_duration_scale 1")
# Being stopped also switches the service off, and a busy Android may get round to that much later.
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
sh(f"am start -W -n {PKG}/.MainActivity")  # Android won't start the service of an app that was never opened
for _ in range(6):
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1")
    time.sleep(8)
    if "AgentService" in sh(f"dumpsys activity services {PKG}"):
        break
else:
    sys.exit("See and tap did not stay on")
adb("logcat", "-c")
for page in ("home", "motion", "voice", "ask", "ways", "notch", "past", "skills", "battery", "report", "ai", "more", "permissions"):
    sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {page}")
    time.sleep(3)
    shot(page)
# The bar for the home screen: refused first, which has to be explained, then added.
import re


def press(text):
    xml = sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")
    spot = re.search(r'text="' + text + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml, re.I)
    if not spot:
        print("not found:", text, re.findall(r'text="([^"]+)"', xml), flush=True)
        return False
    a, b, c, d = map(int, spot.groups())
    sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
    return True


def bar_log():
    return adb("logcat", "-d", "-s", "OpenPhone:I").decode(errors="replace")


sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page ways")
time.sleep(3)
if not press("Home screen"):
    sys.exit("No way to add the bar")
time.sleep(4)
shot("bar-asks")
sh("input keyevent 4")
time.sleep(5)
shot("bar-refused")
if "Bar added: false" not in bar_log():
    sys.exit("A bar that didn't come goes unnoticed")
press("Home screen")
time.sleep(4)
if not (press("Add to home screen") or press("Add automatically") or press("Add")):
    sys.exit("The home screen didn't ask")
time.sleep(5)
shot("bar-added")
if "Bar added: true" not in bar_log():
    sys.exit("The bar wasn't added")
# Something to remember, typed in as a person would.
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page memory")
time.sleep(2)
size = [int(n) for n in sh("wm size").split()[-1].split("x")]
for fact in ("My%sbrother%sis%scalled%sAli", "I%slive%sin%sRawalpindi"):
    xml = sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")
    import re
    spot = re.search(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if spot:
        a, b, c, d = map(int, spot.groups())
        sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
        time.sleep(1.5)
        sh(f"input text {fact}")
        sh("input keyevent 66")
        time.sleep(1.5)
sh("input keyevent 111")
time.sleep(1)
shot("memory")
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page home")
time.sleep(2)
# From page to page as a person would, filmed.
film = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 12 /sdcard/film.mp4"])
time.sleep(1.5)
size = [int(n) for n in sh("wm size").split()[-1].split("x")]
for touch in ((0.78, 0.33), None, (0.3, 0.62), None):
    if touch:
        sh(f"input tap {int(size[0] * touch[0])} {int(size[1] * touch[1])}")
    else:
        sh("input keyevent 4")
    time.sleep(2)
film.wait()
adb("pull", "/sdcard/film.mp4", "out/film.mp4")
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page home")
time.sleep(3)
sh("input swipe 500 1700 500 500 300")
time.sleep(1)
shot("home-below")
# Every way a panel can move, tried from its own page. Slowed down, as an emulator draws few pictures a second.
import re
sh("settings put global animator_duration_scale 4")
for where, names in (("top", ("Liquid", "Spring", "Slide", "Grow", "Fade", "None")), ("bottom", ("Wave", "Spring", "Slide", "Grow", "Fade", "None"))):
    for name in names:
        sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page motion")
        time.sleep(4)
        if where == "bottom":
            sh("input swipe 500 1700 500 700 300")
            time.sleep(3)
        xml = sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")
        spots = re.findall(r'content-desc="%s\. [^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % name, xml)
        if not spots:
            print("Not found:", where, name)
            continue
        a, b, c, d = map(int, spots[-1] if where == "bottom" else spots[0])
        film = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 12 /sdcard/m.mp4"])
        time.sleep(1.5)
        sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
        film.wait()
        adb("pull", "/sdcard/m.mp4", f"out/move-{where}-{name.lower()}.mp4")
print(sh(f"run-as {PKG} cat shared_prefs/openphone.xml | grep -o 'motion[^<]*'"))
sh("settings put global animator_duration_scale 1")
log = adb("logcat", "-d", "-s", "AndroidRuntime:E").decode(errors="replace")
print(log)
sys.exit("FATAL" in log)
