# OpenPhone

**Tell your Android phone what you want. It does the tapping.**

<a href="docs/demo.mp4"><img src="docs/images/demo.webp" alt="OpenPhone sets a timer, finds out how much storage is left, and opens a bread recipe on YouTube" width="100%"></a>

<sub>Recorded on a POCO X3 Pro. Waits are sped up or cut. <a href="docs/demo.mp4">Watch it as a video</a>.</sub>

**[Download](https://github.com/StillM8/OpenPhone/releases/latest)** · [Set it up](#set-it-up) · [Guide](docs/guide.md) · [Privacy](PRIVACY.md)

OpenPhone uses your apps for you. Say or type a task, and it reads the screen, taps, types and scrolls until it is done. It works with your ChatGPT account or your own AI provider.

> [!NOTE]
> This is an early version for Android 11 and newer. It has been used on one real phone so far, and each release is tested on emulated phones with Android 12 to 17.

## What it can do

- **Use any app.** "Search YouTube for bread recipes", "Message Ali that I'm running 10 minutes late".
- **Do simple things at once.** Timers, torch, volume and opening apps don't wait for an AI.
- **Look things up.** It searches the web and answers with its sources.
- **Connect.** Google, GitHub and Spotify, [and you can ask for more](docs/guide.md#connections).
- **Learn.** It keeps what worked, takes corrections, and can [watch you do it once](docs/guide.md#it-learns).
- **Open your way.** A bubble, the camera notch, a wake phrase, a widget or [your assistant button](docs/guide.md#ways-to-open-it).

<p align="center">
  <img src="docs/images/notch.png" alt="OpenPhone beside the camera hole: resting, working and showing an answer" width="100%">
</p>

## Set it up

1. Download the APK from [Releases](https://github.com/StillM8/OpenPhone/releases) and install it.
2. Open OpenPhone and choose your AI:
   - **ChatGPT:** sign in with your account. An eligible plan is needed, and tasks count toward it.
   - **Your own provider:** enter an OpenAI-compatible address, a model that can see images, and your key.
3. Turn on **See and tap**. This is Android's accessibility permission, and it lets OpenPhone read the screen and press buttons.
4. Tap the mountain bubble and ask for something.

**Android 13 or newer:** if the switch is greyed out, open App info for OpenPhone, tap the menu, and choose **Allow restricted settings**.

**Advanced Protection:** this optional Android mode [blocks installing apps from a file](https://developer.android.com/privacy-and-security/advanced-protection-mode), so install OpenPhone before turning it on.
From Android 17 it can also [block apps like this one](https://www.androidauthority.com/android-17-beta-2-advanced-protection-mode-accessibility-apps-3648860/) from reading the screen. OpenPhone kept working with it on in our emulator tests, but a real phone may differ.

<details>
<summary><b>Xiaomi, POCO and Redmi phones</b></summary>

- Allow **Display pop-up windows while running in the background**, so OpenPhone can open apps.
- If your phone still closes it, switch on **Autostart** and choose **No restrictions** under **More > Access**.
</details>

## What it asks first

| It does this | When |
| --- | --- |
| **Asks you** | Paying, ordering, deleting, installing, granting access, signing out, weakening security, and every step in banking, payment and trading apps |
| **Asks you, too** | Changes in a connected service, except harmless ones you asked for in Google, such as a draft |
| **Counts down 4 seconds** | Messages, posts and calls you asked for. If you didn't ask for it, it asks first |
| **Just does it** | Opening, searching, scrolling, and ordinary settings you asked to change |
| **Never does it** | Uses password manager or authenticator apps, or reads or fills in password fields |

You can make it ask before every step under **Safety**. **Stop** ends a task at any time.

These checks lower the risk, but an AI can still misread a screen. Keep an eye on anything important.

## Try it on your phone

OpenPhone has been on very few real phones, and phone makers change Android in ways an emulator doesn't show. If you try it, please tell us how it went:

- **[Something went wrong](https://github.com/StillM8/OpenPhone/issues/new?template=problem.yml)**: we look at these first, and we're happy to help you get it working.
- **[It works on my phone](https://github.com/StillM8/OpenPhone/issues/new?template=phone.yml)**: just as useful, so others know about your model.
- **[I have an idea](https://github.com/StillM8/OpenPhone/issues/new?template=idea.yml)**

The quickest way is **More > Tell us how it runs** in the app. It fills in your phone's model and versions, and copies a technical report for you to paste. Issues are public, so leave names, messages and other private things out of your text and screenshots.

## Build it

You need JDK 17, Gradle and Android SDK 35. The app is written in Kotlin with no UI libraries.

```sh
gradle testDebugUnitTest assembleDebug
```

ChatGPT sign-in uses OpenAI's [Sign in with ChatGPT for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source).

## Thank you, Opensky

OpenPhone's colours, mountain sky, voice shape and several icons are adapted from
[Opensky](https://github.com/saadkamal/opensky) by [Saad Kamal](https://github.com/saadkamal) and contributors, shared under the MIT licence.
It is a beautiful piece of work, and this app wouldn't look or feel the way it does without it.
The full notice is in [NOTICE.md](NOTICE.md).

OpenPhone is a separate project and isn't affiliated with Opensky or OpenAI.
