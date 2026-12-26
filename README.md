# OpenPhone

Tell your Android phone what to do by text or voice. OpenPhone reads the screen, taps, types and scrolls,
and can highlight where to tap. It asks before anything consequential. Android 11 or newer.

## Setup
1. Install the APK and open OpenPhone.
2. Tap **Continue with ChatGPT** and allow plan usage (eligible ChatGPT plan needed), or enter an
   OpenAI-compatible provider address, a vision-capable model and your API key, then Save.
   Turning on screen control first helps keep the app alive while you sign in.
3. Turn on screen control (Accessibility). On Android 13+ a sideloaded app may first need
   App info > menu > Allow restricted settings. On Xiaomi/MIUI also allow "Display pop-up windows
   while running in the background" so it can open apps.
4. Tap the blue mountain bubble.

## Using it
- **Bubble:** tap for controls, hold to talk, drag to move. It stays where you drop it.
- **Controls:** back, home, scroll, recents, torch, volume and more, plus your recent tasks, one tap each.
- **While it works:** a slim pill shows progress. The microphone or keyboard button (whichever you used last) changes or extends the task; **Stop** ends it.
- **Follow-ups:** for ten minutes it remembers the last few tasks, so "now do the same for Lahore" works.

- **Assistant:** choose OpenPhone under **Default assistant** and your assistant button or gesture opens it.
- **Voice:** uses Google's online speech recognition, in your SIM country's accent. Change both under **Voice**. If it fails, OpenPhone opens the phone's own voice box instead.

- **Memory:** say "remember that…" and it is used in later tasks. See, add or erase it under **Memory**. It is saved only from
  what you say, never from the screen, is encrypted on the phone, and goes to your AI provider with each task.

## Speed
- Web, YouTube and map searches, timers, alarms, settings pages, torch, volume and media also run without a model.
- The first step starts while the model is still writing the rest.
- A task that worked before is repeated without the model. Tasks that flip switches or needed approval never are.
- Opening an app, home, back and scrolling run on the phone without a model.
- The model gets the text of the screen; a screenshot is sent only when that isn't enough.
- One reply can hold several steps, each checked against the real screen and the guard rails.
- **Your AI > Time each model** times the models your account can use.

### Xiaomi, POCO and Redmi phones
MIUI's network priority mode stalls every background app for up to 30 seconds after each app switch, which makes
OpenPhone look stuck on "Thinking". Turn it off in the Wi-Fi assistant settings, or with a PC:
`adb shell settings put system user_network_priority_enabled 255` (note the old value first to be able to undo it).

## Thinking
Set how much the model reasons per step in the app, or tap **Thinking** in the controls to change it for
the next task. Low is the default. More thinking is slower and uses more of your plan.

## Safety
- Acts on its own by default. It always asks before paying, ordering, deleting, installing, granting access or signing out,
  before weakening the phone's security, and before every step inside banking, payment or trading apps.
- Messages, posts and calls you asked for go out after a 4 second countdown you can stop. If you didn't ask for one, it asks first.
- Settings you asked to switch are switched without a question.
- It will not operate password manager or authenticator apps.
- **Ask before > Every action** turns on confirmation for everything.
- Stop cancels the task. Tasks end after 40 turns.
- Password fields are never read or typed into, and no screenshot is sent while one is on screen.
- Screenshots and on-screen text go to your provider and may include private content.
- The API key and ChatGPT tokens are encrypted with the Android Keystore.

## ChatGPT sign-in
Uses OpenAI's [Sign in with ChatGPT for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source).
Requests count toward your plan; manage or disconnect it in ChatGPT settings.

## Design
The look follows [Opensky](https://github.com/saadkamal/opensky) by Saad Kamal and contributors (MIT, see [NOTICE.md](NOTICE.md)).

## Build
`gradle testDebugUnitTest assembleDebug` (JDK 17, Android SDK 35).

## Not yet
Live screen video and continuous voice, streaming replies, drawing beyond a single highlight.
