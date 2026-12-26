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
4. Tap the blue OP bubble.

## Safety
- Acts on its own by default. It still asks before sending, posting, calling, paying, ordering, deleting,
  installing or granting access, before flipping a system setting, before tapping something it can't read,
  and before every step inside banking, payment or trading apps.
- It will not operate password manager or authenticator apps.
- "Ask before every action" turns on confirmation for everything.
- Stop cancels the task. Tasks end after 25 steps.
- Password fields are never read or typed into, and no screenshot is sent while one is on screen.
- Screenshots and on-screen text go to your provider and may include private content.
- The API key and ChatGPT tokens are encrypted with the Android Keystore.

## ChatGPT sign-in
Uses OpenAI's [Sign in with ChatGPT for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source).
Requests count toward your plan; manage or disconnect it in ChatGPT settings.

## Build
`gradle testDebugUnitTest assembleDebug` (JDK 17, Android SDK 35).

## Not yet
Live screen video and continuous voice, streaming replies, drawing beyond a single highlight.
