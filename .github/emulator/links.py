"""Connects a made-up service on an emulator, signs in with a real browser, and has a task use it. Takes pictures of every page on the way."""
import base64, hashlib, json, os, re, struct, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, quote, urlsplit

PKG = "com.stillm8.openphone"
HOST = "http://10.0.2.2:8098"
os.makedirs("out", exist_ok=True)
problems, asked, log, state = [], [], [], {}

LOOK = {"name": "list_issues", "title": "List issues", "description": "Lists open issues", "annotations": {"readOnlyHint": True},
        "inputSchema": {"type": "object", "required": ["project"], "properties": {"project": {"type": "string"}}}}
MAKE = {"name": "create_issue", "title": "Create issue", "description": "Makes a new issue", "annotations": {"readOnlyHint": False, "destructiveHint": False},
        "inputSchema": {"type": "object", "properties": {"title": {"type": "string"}, "body": {"type": "string"}}}}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def say(self, code, body, **h):
        b = body.encode() if isinstance(body, str) else json.dumps(body).encode()
        self.send_response(code)
        for k, v in {"Content-Type": "application/json", "Content-Length": str(len(b)), **{k.replace("_", "-"): v for k, v in h.items()}}.items(): self.send_header(k, v)
        self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        u = urlsplit(self.path); q = dict(parse_qsl(u.query)); log.append("GET " + u.path)
        if u.path.startswith("/.well-known/oauth-protected-resource"): return self.say(200, {"resource": HOST + "/mcp", "authorization_servers": [HOST]})
        if u.path == "/.well-known/oauth-authorization-server":
            return self.say(200, {"issuer": HOST, "authorization_endpoint": HOST + "/authorize", "token_endpoint": HOST + "/token", "registration_endpoint": HOST + "/register", "revocation_endpoint": HOST + "/revoke"})
        if u.path == "/authorize":
            state["challenge"] = q["code_challenge"]
            return self.say(302, "", Location=f"{q['redirect_uri']}?code=yes&state={quote(q['state'])}")
        self.say(404, "")

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode(); log.append("POST " + self.path)
        if self.path == "/register": return self.say(201, {"client_id": "phone"})
        if self.path == "/revoke": return self.say(200, "")
        if self.path == "/token":
            f = dict(parse_qsl(body)); proof = base64.urlsafe_b64encode(hashlib.sha256(f["code_verifier"].encode()).digest()).decode().rstrip("=")
            return self.say(200, {"access_token": "good", "refresh_token": "r", "expires_in": 3600}) if proof == state["challenge"] else self.say(400, {"error": "invalid_grant"})
        if self.path == "/mcp":
            if self.headers.get("Authorization") != "Bearer good": return self.say(401, "", WWW_Authenticate=f'Bearer resource_metadata="{HOST}/.well-known/oauth-protected-resource/mcp"')
            o = json.loads(body); p = o["params"]; log.append(o["method"] + " " + p.get("name", ""))
            r = {"tools": [LOOK, MAKE]}
            if o["method"] == "tools/call":
                state["args"] = p["arguments"]
                r = {"content": [{"type": "text", "text": "1. The login page is slow\n2. Dark mode is missing" if p["name"] == "list_issues" else "Issue 3 was created"}]}
            return self.say(200, {"jsonrpc": "2.0", "id": o["id"], "result": {"resultType": "complete", **r}})
        # The AI.
        prompt = json.loads(body); text = json.dumps(prompt, ensure_ascii=False)
        if prompt["messages"][0]["content"].startswith("You keep the notes"): return self.reply('{"skill": null}')
        if "newest mail" in text.split("Task: ")[-1]:
            state["mail"] = state.get("mail", 0) + 1
            return self.reply(json.dumps({"steps": [{"action": "open_app", "name": "Gmail"}] if state["mail"] % 2 else [{"action": "done", "summary": "Your newest mail is from Ali: lunch on Friday?"}], "left": ""}))
        asked.append(text); n = len(asked)
        steps = [{"action": "use", "service": state["part"], "tool": "list_issues", "input": {"project": "shop"}}] if n == 1 else \
            [{"action": "use", "service": state["part"], "tool": "create_issue", "input": {"title": "Fix the slow login", "body": "The login page takes ten seconds to open. Look at the pictures first, they are not made smaller."}},
             {"action": "done", "summary": "Too early"}] if n == 2 else [{"action": "done", "summary": "There were 2 open issues. I added a third: Fix the slow login."}]
        self.reply(json.dumps({"steps": steps, "left": ""}))

    def reply(self, s): self.say(200, {"choices": [{"message": {"role": "assistant", "content": s}}]})


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout
def sh(c): return adb("shell", c).decode(errors="replace")
def shot(name): open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))
def screen(): return sh("uiautomator dump /sdcard/ui.xml >/dev/null; cat /sdcard/ui.xml")


def expect(what, ok):
    print(("ok      " if ok else "FAILED  ") + what, flush=True)
    if not ok: problems.append(what); shot("failed-" + re.sub(r"\W+", "-", what)[:40]); print(re.findall(r'text="([^"]+)"', screen())[:60], log[-12:], flush=True)


def until(test, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        if test(): return True
        time.sleep(0.5)
    return False


def press(text, tries=6):
    for i in range(tries):
        m = re.search(r'<node[^>]*(?:text|content-desc|hint)="' + re.escape(text) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen())
        if m:
            a, b, c, d = map(int, m.groups())
            if d - b > 20: sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(1.5); return True
        if i: sh("input swipe 500 1500 500 900 300")
        time.sleep(1)
    print("not found:", text, re.findall(r'text="([^"]+)"', screen()), flush=True)
    return False


def allow():
    """Where the white Allow button is, by looking at the picture: reading the screen switches the app's own service off, which ends a task."""
    raw = adb("exec-out", "screencap"); w, h = struct.unpack("<II", raw[:8]); px = raw[len(raw) - w * h * 4:]
    for y in range(h * 95 // 100, h // 2, -12):
        row = px[y * w * 4:(y + 1) * w * 4]; run = 0
        for x in range(w * 2 // 5, w, 4):
            run = run + 4 if row[x * 4:x * 4 + 3] == b"\xff\xff\xff" else 0
            if run > w // 6 and row[(w // 4) * 4:(w // 4) * 4 + 3] != b"\xff\xff\xff": return x - run // 2, y - 20
    return None


def connect_button():
    """The white button right across the card. Also by looking, for the same reason."""
    raw = adb("exec-out", "screencap"); w, h = struct.unpack("<II", raw[:8]); px = raw[len(raw) - w * h * 4:]
    rows = []
    for y in range(h // 10, h * 97 // 100, 6):
        row = px[y * w * 4:(y + 1) * w * 4]; run = most = end = 0
        for x in range(0, w, 6):
            run = run + 6 if row[x * 4:x * 4 + 3] == b"\xff\xff\xff" else 0
            if run > most: most, end = run, x
        if w * 0.45 < most < w * 0.9: rows.append((y, end - most // 2))
        elif rows and len(rows) * 6 > h // 50: break
        else: rows = []
    return (rows[0][1], (rows[0][0] + rows[-1][0]) // 2) if len(rows) * 6 > h // 50 else None


def newest_mail():
    n = state.get("mail", 0)
    sh("input keyevent 3"); time.sleep(2)
    sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type"); time.sleep(3)
    sh("input text 'read\\ my\\ newest\\ mail'"); time.sleep(1); sh("input keyevent 66")
    until(lambda: state.get("mail", 0) >= n + 2, 60); time.sleep(3)


def page(to="links"): sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page {to}"); time.sleep(3)
def back(): sh("input keyevent 4"); time.sleep(1.5)


for port in (8098, 8099): threading.Thread(target=ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever, daemon=True).start()
sh("settings put global hide_error_dialogs 1")
adb("install", "-r", "-g", sys.argv[1])
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
time.sleep(10)
sh("input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 0")
# The browser without its welcome pages.
sh("am set-debug-app --persistent com.android.chrome; echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line; pm grant com.android.chrome android.permission.POST_NOTIFICATIONS")
open("prefs.xml", "w").write(f'<map><string name="url">http://10.0.2.2:8099/v1</string><string name="model">fake</string><boolean name="setupDone" value="true" /><boolean name="lastVoice" value="false" /></map>')
sh(f"dumpsys deviceidle whitelist +{PKG}; am force-stop {PKG}")
adb("push", "prefs.xml", "/data/local/tmp/prefs.xml")
sh(f"run-as {PKG} mkdir -p shared_prefs; cat /data/local/tmp/prefs.xml | run-as {PKG} sh -c 'cat > shared_prefs/openphone.xml'")
subprocess.run(["adb", "shell", "am", "wait-for-broadcast-idle"], capture_output=True, timeout=300)
sh(f"am start -W -n {PKG}/.MainActivity")
for _ in range(6):
    sh(f"settings put secure enabled_accessibility_services {PKG}/.AgentService; settings put secure accessibility_enabled 1"); time.sleep(6)
    if "AgentService" in sh(f"dumpsys activity services {PKG}"): break
adb("logcat", "-c")

page("home"); sh("input swipe 500 1500 500 500 300"); time.sleep(1.5); shot("1-home")
page(); shot("2-connections")
expect("Google opens", press("Google")); shot("3-google")
expect("Google needs one tap", "Sign in with Google" in screen() and "Client ID" not in screen())
press("Choose what it may use"); expect("parts of it can be left out", "Gmail" in screen()); shot("4-google-parts"); back()
expect("Spotify opens", press("Spotify")); expect("without its app, it says where to get it", "Get Spotify" in screen()); shot("5-spotify"); back()
expect("GitHub opens", press("GitHub")); expect("GitHub needs one tap", "Sign in with GitHub" in screen()); shot("5-github")
press("Sign in with GitHub"); expect("GitHub's own page opens", until(lambda: "com.android.chrome" in sh("dumpsys window displays | grep mCurrentFocus"), 20)); time.sleep(6); shot("5-github-page"); page(); press("Cancel"); page(); back() if "Sign in with GitHub" in screen() else None
expect("only these three", "Notion" not in screen() and "Something else" not in screen())
expect("another can be asked for", press("Request an integration")); press("Send"); time.sleep(1); expect("not without a name", "Write its name first" in screen() or "App or service" in screen())
# Never sent from here: it would reach the real form.
press("App or service"); sh("input text Slack"); time.sleep(1); shot("6-request"); back() if "Request an integration" not in screen() else None; page()
sh(f"am start -W -f 0x20000000 -n {PKG}/.MainActivity --es page links --es add 1"); time.sleep(3)
expect("a service can be added by its address", "https://…" in screen())
press("Name"); sh("input text Workshop"); press("https://…"); sh(f"input text {HOST}/mcp"); time.sleep(1); shot("7-add")
press("Next"); shot("8-added")
expect("it starts to connect", press("Connect Workshop"))
time.sleep(3); shot("9-browser")
expect("the browser brought the sign-in back", until(lambda: "POST /token" in log, 60))
expect("the app comes back by itself", until(lambda: PKG in sh("dumpsys window displays | grep mCurrentFocus"), 20))
expect("it is connected", until(lambda: "Look and change" in screen(), 20)); time.sleep(1); shot("10-connected")
press("What it can do"); shot("11-what-it-can-do")
back(); time.sleep(1); shot("12-list")
expect("it is in the list of connected ones", "Workshop" in screen())
state["part"] = re.search(r"at\.(own-\w+)", sh(f"run-as {PKG} cat shared_prefs/links.xml")).group(1)
expect("the sign-in is not readable", "good" not in sh(f"run-as {PKG} cat shared_prefs/links.xml"))

sh("input keyevent 3"); time.sleep(2)
sh(f"am start -n {PKG}/.VoiceActivity -a {PKG}.OPEN.type --es how type"); time.sleep(3)
sh("input text 'list\\ my\\ workshop\\ issues\\ and\\ create\\ one'"); time.sleep(1); sh("input keyevent 66")
expect("the task looks there", until(lambda: "tools/call list_issues" in log, 40))
expect("the AI was told how", until(lambda: asked, 5) and "list_issues(project: string)" in asked[0])
expect("it asks before a change", until(lambda: len(asked) > 1 and allow(), 40)); time.sleep(1); shot("13-asks")
expect("the AI got the answer", len(asked) > 1 and "The login page is slow" in asked[1])
expect("nothing happened before the yes", "tools/call create_issue" not in log)
spot = allow()
if spot: sh(f"input tap {spot[0]} {spot[1]}")
expect("then it is done", until(lambda: "tools/call create_issue" in log, 15) and state["args"]["title"] == "Fix the slow login")
expect("and it says so", until(lambda: len(asked) == 3, 30)); time.sleep(3); shot("14-done")
expect("what came after wasn't believed too early", len(asked) == 3)
out = adb("logcat", "-d", "-s", "OpenPhone:I", "Links:I", "AndroidRuntime:E").decode(errors="replace")
expect("nothing private in the log", not re.search("slow login|login page|Bearer|good", out)); expect("no crash", "FATAL" not in out)

page(); press("Workshop"); press("Only look"); time.sleep(1); shot("15-only-look")
expect("and it can be told to only look", "1 way to look" in screen() and "to change" not in screen())
press("Disconnect"); press("Tap again to disconnect", 1)
expect("it can be disconnected", until(lambda: "POST /revoke" in log, 15)); time.sleep(1); shot("16-disconnected")

# A task done in Gmail offers to connect it.
sh(f"am start -n com.google.android.gm/.ConversationListActivityGmail"); time.sleep(8)
newest_mail(); shot("17-offer"); spot = connect_button()
expect("a task in Gmail offers to connect it", spot is not None)
if spot:
    sh(f"input tap {spot[0]} {spot[1]}")
    expect("one tap goes to Google's sign-in", until(lambda: "com.android.chrome" in sh("dumpsys window displays | grep mCurrentFocus"), 20)); time.sleep(6); shot("18-offer-google")
    newest_mail(); spot = connect_button(); expect("it is offered again when nothing came of it", spot is not None); shot("19-offer-again")
if spot:
    sh(f"input tap {spot[0]} {spot[1] + round(52 * int(re.search(r'(\d+)', sh('wm density')).group(1)) / 160)}"); time.sleep(2); shot("20-dismissed")
    expect("dismissing takes only the card away", connect_button() is None and "gmail" in sh(f"run-as {PKG} cat shared_prefs/openphone.xml"))
    newest_mail(); shot("21-not-again"); expect("and it isn't offered again", connect_button() is None)
expect("still no crash", b"FATAL" not in adb("logcat", "-d", "-s", "AndroidRuntime:E"))
open("out/log.txt", "w").write(out + "\n" + "\n".join(log))
sys.exit("\n".join(problems) if problems else 0)
