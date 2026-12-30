"""Has the app fetch what writes speech down, by itself as after an update, and writes a recording down with it. Takes pictures of the Voice page.
sound/en.flac is 1462-170138-0027 of LibriSpeech (Panayotov and others, https://www.openslr.org/12, CC BY 4.0)."""
import os, re, struct, subprocess, sys, time
import soundfile as sf
PKG = "com.stillm8.openphone"; os.makedirs("out", exist_ok=True); problems = []
def adb(*a): return subprocess.run(["adb", *a], capture_output=True, timeout=180).stdout
def sh(c): return adb("shell", c).decode(errors="replace")
def shot(name): open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))
def expect(what, ok):
    print(("ok      " if ok else "FAILED  ") + what, flush=True)
    if not ok: problems.append(what)
def app(c): return sh(f"run-as {PKG} sh -c '{c}'")
def prefs(more):
    xml = f'<map><string name="url">http://10.0.2.2:8099/v1</string><string name="model">quick</string><boolean name="setupDone" value="true" />{more}</map>'
    open("prefs.xml", "w").write(xml); adb("push", "prefs.xml", "/data/local/tmp/prefs.xml"); sh(f"am force-stop {PKG}"); app("mkdir -p shared_prefs"); sh(f"cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
def page(name): sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {name}"); time.sleep(4)

adb("install", "-r", "-g", sys.argv[1]); sh("am wait-for-broadcast-idle"); time.sleep(10); sh("settings put global hide_error_dialogs 1; input keyevent 82; wm dismiss-keyguard; cmd battery unplug"); sh(f"dumpsys deviceidle whitelist +{PKG}")
prefs('<boolean name="oneBreath" value="true" /><string name="speechLanguage">en-PK</string>')
page("voice"); shot("v-before"); app("mkdir -p files/speech-1"); sh("cmd wifi set-wifi-enabled enabled")
sh("settings delete secure enabled_accessibility_services"); time.sleep(1); sh("cmd netpolicy set metered-network AndroidWifi false; cmd netpolicy list wifi-networks")
for _ in range(6):
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1"); time.sleep(6)
    if f"{PKG}/" in sh("dumpsys accessibility | grep -A3 'Bound services'"): break
    sh("settings delete secure enabled_accessibility_services"); time.sleep(2)
sh("cmd battery set ac 1"); began = time.time()
while time.time() - began < 150 and "en-ru-uk.tzf" not in app("ls files/speech-2"): time.sleep(3)
time.sleep(2); print(app("ls -la files files/speech-2 files/speech-2/engine")); print(adb("logcat", "-d", "-s", "OpenPhone:V").decode(errors="replace")[-2500:]); print(sh("dumpsys connectivity | grep -i -m6 'NetworkAgentInfo'")[:1500])
expect("the new model comes by itself", "en-ru-uk.tzf" in app("ls files/speech-2")); expect("and the old one goes", "speech-1" not in app("ls files"))
if problems: print(adb("logcat", "-d", "-s", "AndroidRuntime:E").decode(errors="replace")[:3000]); sys.exit(1)
x, r = sf.read(os.path.join(os.path.dirname(__file__), "sound/en.flac"), dtype="float32"); open("en.f32", "wb").write(x.tobytes()); adb("push", "en.f32", "/data/local/tmp/en.f32"); sh("chmod 644 /data/local/tmp/en.f32")
apk = sh(f"pm path {PKG}").split(":", 1)[1].strip()
sh("logcat -c"); said = app(f"cat /data/local/tmp/en.f32 > files/en.f32; CLASSPATH={apk} app_process -Djava.library.path=/system/lib64 /system/bin {PKG}.EarCheck /data/data/{PKG}/files/speech-2 en-ru-uk en /data/data/{PKG}/files/en.f32 2>&1"); print(said)
expect("it writes down what was said", all(w in said.lower() for w in ("youth and poverty", "everything was young"))); expect("a missing file is an error and no crash", "REFUSED IOException" in said)
prefs('<boolean name="wake" value="true" /><boolean name="oneBreath" value="true" /><boolean name="speechOnPhone" value="true" /><boolean name="speaks" value="true" /><string name="speechLanguage">en-PK</string>')
page("voice"); shot("v-after")
log = adb("logcat", "-d", "-s", "AndroidRuntime:E", "DEBUG:F").decode(errors="replace"); print(log[-3000:]); expect("no crash", PKG not in log)
sys.exit(1 if problems else 0)
