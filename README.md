<p align="center">
  <img src="docs/images/hero.png" alt="OpenPhone: tell your Android phone what to do. It does the tapping." width="100%">
</p>

<p align="center">
  <a href="https://github.com/StillM8/OpenPhone/releases">Download</a> ·
  <a href="#set-it-up">Set it up</a> ·
  <a href="#what-it-asks-first">Safety</a> ·
  <a href="#your-data">Your data</a> ·
  <a href="#try-it-on-your-phone">Report</a> ·
  <a href="#build-it">Build it</a>
</p>

OpenPhone is an Android assistant that uses your apps for you. Say or type what you want, and it reads the screen,
taps, types and scrolls until the task is finished. It works with your ChatGPT account or your own AI provider.

> [!NOTE]
> This is an early preview for Android 11 and newer. It has been used on one phone so far, a POCO X3 Pro with Android 12.
> The cursor, notch mode and wake phrase were tried on that phone too. Each release is also tested on emulated phones with Android 12 to 17.

## What it can do

Try things like:

- "Search YouTube for bread recipes"
- "Message Ali that I'm running 10 minutes late"
- "Set a timer for 12 minutes"
- "Open the settings and tell me how much storage is left"
- "Now do the same for Lahore", straight after another task

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/images/controls.png" alt="Small panel with a field to type a task, a microphone and recent tasks"><br>
      <b>Ask from any app.</b> Tap the mountain bubble. Drag it anywhere, or hold it to talk.
    </td>
    <td width="50%" valign="top">
      <img src="docs/images/countdown.png" alt="A four second countdown before a message is sent"><br>
      <b>Time to change your mind.</b> A message you asked for waits four seconds before it goes.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/images/working.png" alt="Progress pill with microphone and stop buttons"><br>
      <b>Out of the way.</b> A slim pill shows each step. Add to the task or stop it at any time.
    </td>
    <td width="50%" valign="top">
      <img src="docs/images/result.png" alt="An answer with a box for a follow-up"><br>
      <b>Follow-ups.</b> It remembers your last few tasks for ten minutes.
    </td>
  </tr>
</table>

<p align="center">
  <img src="docs/images/cursor.png" alt="The blue cursor pointing, tapping and bursting into drops when the task ends" width="100%">
</p>

**A cursor you can follow.** It glides to what it is about to tap, drags along when it scrolls, and pops when the task is over.

<p align="center">
  <img src="docs/images/notch.png" alt="OpenPhone beside the camera hole: resting, working and showing an answer" width="100%">
</p>

**Made to fit your notch.** OpenPhone can rest around the camera, with or without the bubble, and open below the clock and icons while it works. Choose from six styles, then drag the shape until it fits your camera.

OpenPhone can also remember things you tell it to.

## It connects

Under **Connections** you can connect Google (Gmail, Calendar, Drive, Contacts, Tasks), GitHub and Spotify. OpenPhone then uses them directly, in the background, instead of opening their apps: "any mail from the bank today?", "make an issue for the slow login page".

- You sign in with the service itself, in your browser. OpenPhone never sees your password.
- Reading goes ahead. Changes are asked about first, with what exactly will be sent. Google asks this itself when others would notice, and drafts and the like you asked for go ahead.
- **Only look** makes a connection unable to change anything.
- Tap **Sign in**, choose your account and agree. Builds you make yourself have no app IDs for Google and GitHub, and show how to make them.
- Spotify plays through its own app on your phone, with nothing to sign in to: "play Blinding Lights on Spotify".

Missing one? **Request an integration** on the same page sends us what you want, and nothing else.

This part is a library of its own, with more services, that other Android apps can use: see [links](links/README.md).

## It learns

- **From what worked.** Each task is noted down as it happens. Later your AI looks whether there is a skill in it, so next time it goes there directly.
- **From what went wrong.** When a task fails although it went by a skill, only the step that broke is put right, or one warning is added. A skill that fails three times in a row, and that couldn't be put right, is removed.
- **From teaching it.** Correct it as often as you like, then say "go through each command I gave and learn from it". It goes back over the whole sitting, with pictures of its moves and your corrections, and rewrites the skill.
- **When you want it to.** While your phone charges (the default), right after each task, or only when you press **Learn now**. You choose under **Skills**.
- **In small pieces.** A skill does one thing and has at most 250 tokens, or 500 for a game. The ones that fit a task best go along with it, found with BM25, which counts rare words such as an app's name more. Of the others the AI only sees the name and when to use them.
- **From you.** Say "watch me", or "when I say good night, do this", do it once yourself and press **Done**.
- **In games and other apps it can only see.** It compares the screen before and after each move, so it notices what worked. Games keep running while the AI thinks, and many online games don't allow automated play.

- **As scripts, when it is worth it.** When a long task goes the same way each time, its skill gets the script that worked. One that nobody tried, or that saves nothing, isn't kept. Next time that runs in one go, and if you ask in the same words, without waiting for the AI at all. If an app has changed, it goes on step by step and puts the script right.
- **It keeps order.** While your phone charges, at most once a day, it merges skills that belong together and puts away what wasn't used for a month. Nothing is lost, and you can undo it. This follows the skill curator of [Hermes Agent](https://github.com/NousResearch/hermes-agent). What you showed it is never merged or removed.
- **In a notebook of its own.** It decides what to write down about an app, a gesture or a way that failed. Only the titles for the app in front go with a task; it looks up the rest when it needs it.

Everything it has learned is listed under **Skills**, where you can read or remove it. It still asks before it sends, pays or deletes.

## It looks things up

Ask "who won the match yesterday" or "google the opening hours of the zoo", and it searches the web itself, without opening a browser, and shows the answer with its sources to tap. It also does that in the
middle of a task, when it needs an address or doesn't know how an app works. This uses the search of your own AI: it works with a ChatGPT sign-in and with OpenAI, OpenRouter and Perplexity keys. With another AI it searches in your browser and reads the results there.

Say "show me pictures of the Faisal Mosque" and swipe through them. A tap opens the page a picture is from, and Save puts it in your gallery.

## It waits, and thinks again

- **It waits for pages.** While a page is loading or an answer is still being written, it waits, and reads long texts to the end. When something new arrives while the AI is thinking, it looks again before it decides.
- **It doesn't give up right away.** When things don't work out, it gets a picture and more time to think, and has to say what it took for granted before it goes on another way. After that it asks you.

## Battery

**More > Battery** shows whether each setting costs hardly anything, a little or more, how long your last tasks took and what the whole phone used meanwhile. When you change a setting that makes a difference, OpenPhone says so. The levels are estimates, because Android doesn't tell an app what it uses.

## Code mode

When something repeats many times or needs exact timing, the AI writes one short script instead of answering after every tap. The script runs on your phone: it can loop, check the screen,
compare spots in a picture, and move several fingers at once, each with a cursor you can see. Scripts that worked can be saved and used again.

A script has no internet and no access to your files. All it can do is what OpenPhone can do on the screen, each press goes through [the same checks](#what-it-asks-first), it ends after a minute, and **Stop** ends it at once.

## Ways to open it

Choose any of these under **Ways to open**. The bubble is optional: drag it onto the × to hide it.

| Way | How |
| --- | --- |
| **Bubble** | Tap to ask, hold to talk |
| **Notch** | Choose a style under **Ways to open > Notch**. Tap to ask, hold to talk |
| **Notification** | Talk, Type and Open, always one swipe away. Off by default |
| **"Hey OpenPhone"** | Off by default, and downloads 14 MB when you turn it on under **Voice**. Tap the name to change it to any other, then say it three times so it knows your voice. Pause after the name, or switch to "say it all in one go" (107 MB more, English). It listens on the phone only, and only on your home screen, while a task runs or while an answer is open, unless you choose otherwise, such as also for a number of seconds you set after you unlock, because Android shows a green microphone while any app listens |
| **Top panel button** | Next to Wi-Fi and Bluetooth |
| **Home screen bar** | Type or talk from your home screen |
| **App icon** | Hold it, then choose Talk or Type |
| **Default assistant** | Your phone's assistant button or gesture, and the assistant button on headphones. If Android asks which app to use, choose OpenPhone and **Always**. If it isn't asked and Google opens, clear the Google app's defaults in your phone's settings first |

<p align="center">
  <img src="docs/images/screens.png" alt="Settings, how it moves, voice and ways to open screens" width="100%">
</p>

<sub>Images are rendered from the app's own screens with example data.</sub>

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

## Your data

In short, and for Google accounts: the [privacy policy](PRIVACY.md).

- **Screen:** the text on your screen goes to the AI you chose while a task runs. While it works, a picture is sent only when the text isn't enough,
  never while a password field is showing, and you can turn pictures off. Either can include private content.
- **Web searches:** what is looked up goes to the search of your AI provider, with your country and time zone but no finer location. Pictures are loaded by your phone from the sites they are on.
- **Voice:** Google's online speech recognition is used by default. You can switch to your phone's own service under **Voice**.
- **Wake phrase:** if you turn it on, sound is checked by a small model on the phone and thrown away. Nothing is recorded or sent until it hears the phrase.
- **Memory:** saved only from what you say, never from your screen. It is sent to your AI with each task, and you can view, erase or turn it off.
- **Skills:** made from the steps of your tasks, up to 15 of which wait encrypted on the phone until it learns from them, and from what you tap and type while you show it something, which goes to your AI then. Passwords are left out.
- **Pictures to learn from:** when it learns from a task, up to four pictures of the pages it passed go to your AI, and one of the last page the first few times a script runs by itself. Never of banking or password apps or password fields. Turning pictures off, or learning, stops this.
- **Going through a sitting:** up to 15 commands of the last hours are kept encrypted on the phone, with pictures only in memory. When you ask for it, they and up to 16 pictures go to your AI.
- **Notebook:** written by the AI about apps and gestures. Notes that look like passwords, PINs or card numbers are refused.
- **Connections:** what a task looks up in a connected service goes to your AI, just like the text on your screen, and what the AI asks for goes to that service. Your phone talks to each service directly, with nothing of ours in between.
- **Sign-in, keys, memory, notebook and skills** are encrypted on the phone with the Android Keystore.

## Why it feels quick

- Common requests, such as opening apps, searches, timers, torch and volume, run without waiting for an AI.
- It starts the first step while the AI is still writing the rest.
- A task that worked before can be replayed without the AI, unless it changed a setting or needed approval.
- You choose how much it thinks. **Low** is the default, and **More > Your AI > Time each model** compares the models you can use.

## Try it on your phone

OpenPhone has been on very few real phones, and phone makers change Android in ways an emulator doesn't show. If you try it, please tell us how it went:

- **[Something went wrong](https://github.com/StillM8/OpenPhone/issues/new?template=problem.yml)**: we look at these first, and we're happy to help you get it working.
- **[It works on my phone](https://github.com/StillM8/OpenPhone/issues/new?template=phone.yml)**: just as useful, so others know about your model.
- **[I have an idea](https://github.com/StillM8/OpenPhone/issues/new?template=idea.yml)**

The quickest way is **More > Tell us how it runs** in the app. It fills in your phone's model and versions, and copies a technical report for you to paste. Issues are public, so leave names, messages and other private things out of your text and screenshots.

## Battery

Without a wake phrase, OpenPhone does nothing until you open it. When a task has a question, the microphone opens for your answer, unless you switch that off under **Voice**. With a wake phrase, the microphone is on while it listens, but only sounds are checked, not silence. It never listens with the screen off or locked.
The shorter the time it listens under **Voice**, the less it uses.

## Build it

You need JDK 17, Gradle and Android SDK 35. The app is written in Kotlin with no UI libraries.

```sh
gradle testDebugUnitTest assembleDebug
```

ChatGPT sign-in uses OpenAI's [Sign in with ChatGPT for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source).

## Not there yet

- Live screen video and continuous conversation
- Drawing on the screen beyond a single highlight
- Testing on more real phones. [Yours would help](#try-it-on-your-phone).

## Thank you, Opensky

OpenPhone's colours, mountain sky, voice shape and several icons are adapted from
[Opensky](https://github.com/saadkamal/opensky) by [Saad Kamal](https://github.com/saadkamal) and contributors, shared under the MIT licence.
It is a beautiful piece of work, and this app wouldn't look or feel the way it does without it.
The full notice is in [NOTICE.md](NOTICE.md).

OpenPhone is a separate project and isn't affiliated with Opensky or OpenAI.
