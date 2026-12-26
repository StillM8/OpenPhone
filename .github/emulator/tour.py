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
sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1")
time.sleep(8)
adb("logcat", "-c")
for page in ("home", "motion", "voice", "ask", "ways", "notch", "past", "ai", "more", "permissions"):
    sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {page}")
    time.sleep(3)
    shot(page)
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
sh("input swipe 500 1700 500 500 300")
time.sleep(1)
shot("home-below")
# Every way to move, as a real panel: opened, left for a moment and closed.
for low, name in [(False, m) for m in ("LIQUID", "SPRING", "SLIDE", "GROW", "FADE", "NONE")] + [(True, m) for m in ("WAVE", "SPRING", "SLIDE", "GROW", "FADE", "NONE")]:
    more = dict(prefs, low=low, **{"motionBottom" if low else "motionTop": name})
    xml = "<map>" + "".join(f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in more.items()) + "</map>"
    open("prefs.xml", "w").write(xml)
    sh(f"input keyevent 3; am force-stop {PKG}")
    adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
    sh(f"cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1")
    time.sleep(5)
    film = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 9 /sdcard/m.mp4"])
    time.sleep(2)
    sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type")
    time.sleep(2.5)
    where = "bottom" if low else "top"
    shot(f"move-{where}-{name.lower()}")
    sh("input keyevent 4")
    time.sleep(0.7)
    sh("input keyevent 4")
    film.wait()
    adb("pull", "/sdcard/m.mp4", f"out/move-{where}-{name.lower()}.mp4")
log = adb("logcat", "-d", "-s", "AndroidRuntime:E").decode(errors="replace")
print(log)
sys.exit("FATAL" in log)
