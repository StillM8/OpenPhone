# Guide

Everything OpenPhone does, in more detail than the [front page](../README.md).

- [How it looks](#how-it-looks)
- [Ways to open it](#ways-to-open-it)
- [Connections](#connections)
- [It learns](#it-learns)
- [It looks things up](#it-looks-things-up)
- [It waits, and thinks again](#it-waits-and-thinks-again)
- [Code mode](#code-mode)
- [Why it feels quick](#why-it-feels-quick)
- [Battery](#battery)
- [Not there yet](#not-there-yet)

## How it looks

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="images/controls.png" alt="Small panel with a field to type a task, a microphone and recent tasks"><br>
      <b>Ask from any app.</b> Tap the mountain bubble. Drag it anywhere, or hold it to talk.
    </td>
    <td width="50%" valign="top">
      <img src="images/countdown.png" alt="A four second countdown before a message is sent"><br>
      <b>Time to change your mind.</b> A message you asked for waits four seconds before it goes.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="images/working.png" alt="Progress pill with microphone and stop buttons"><br>
      <b>Out of the way.</b> A slim pill shows each step. Add to the task or stop it at any time.
    </td>
    <td width="50%" valign="top">
      <img src="images/result.png" alt="An answer with a box for a follow-up"><br>
      <b>Follow-ups.</b> It remembers your last few tasks for ten minutes.
    </td>
  </tr>
</table>

<p align="center">
  <img src="images/cursor.png" alt="The blue cursor pointing, tapping and bursting into drops when the task ends" width="100%">
</p>

**A cursor you can follow.** It glides to what it is about to tap, drags along when it scrolls, and pops when the task is over.

<p align="center">
  <img src="images/notch.png" alt="OpenPhone beside the camera hole: resting, working and showing an answer" width="100%">
</p>

**Made to fit your notch.** OpenPhone can rest around the camera, with or without the bubble, and open below the clock and icons while it works. Choose from six styles, then drag the shape or any of its four edges until it fits your camera. Tap a style again to turn it off. **Hidden** shows nothing, but a tap there still opens it. How much it glows, with the bubble, is up to you: off, soft or bright.

## Ways to open it

Choose any of these under **Ways to open**. The bubble is optional: drag it onto the × to hide it.

| Way | How |
| --- | --- |
| **Bubble** | Tap to ask, hold to talk |
| **Notch** | Choose a style under **Ways to open > Notch**. Tap to ask, hold to talk |
| **Notification** | Talk, Type and Open, always one swipe away. Off by default |
| **"Hey OpenPhone"** | Off by default, and downloads 14 MB when you turn it on under **Voice**. Tap the name to change it to any other, then say it three times so it knows your voice. Pause after the name, or switch to "say it all in one go" (about 40 MB more, in most languages). It listens on the phone only, and only on your home screen, while a task runs or while an answer is open, unless you choose otherwise, such as also for a number of seconds you set after you unlock, because Android shows a green microphone while any app listens |
| **Top panel button** | Next to Wi-Fi and Bluetooth |
| **Home screen bar** | Type or talk from your home screen |
| **App icon** | Hold it, then choose Talk or Type |
| **Default assistant** | Your phone's assistant button or gesture, and the assistant button on headphones. If Android asks which app to use, choose OpenPhone and **Always**. If it isn't asked and Google opens, clear the Google app's defaults in your phone's settings first |

<p align="center">
  <img src="images/screens.png" alt="Settings, how it moves, voice and ways to open screens" width="100%">
</p>

<sub>Images are rendered from the app's own screens with example data.</sub>

## Connections

Under **Connections** you can connect Google (Gmail, Calendar, Drive, Contacts, Tasks) and GitHub. OpenPhone then uses them directly, in the background, instead of opening their apps: "any mail from the bank today?", "make an issue for the slow login page".

- You sign in with the service itself, in your browser. OpenPhone never sees your password.
- Reading goes ahead. Changes are asked about first, with what exactly will be sent. Google asks this itself when others would notice, and drafts and the like you asked for go ahead.
- **Only look** makes a connection unable to change anything.
- Tap **Sign in**, choose your account and agree. Builds you make yourself have no app IDs for Google and GitHub, and show how to make them.

After a task in an app that can be connected, a card under the answer offers it. **Dismiss** and it won't ask for that app again.

Missing one? **Request an integration** on the same page sends us what you want, and nothing else.

This part is a library of its own, with more services, that other Android apps can use: see [links](../links/README.md).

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

Say "show me pictures of the Faisal Mosque" and swipe through them. A tap makes a picture large, to zoom in and swipe on. **Open page** goes to where it is from, and **Save** puts it in your gallery.

## It waits, and thinks again

- **It waits for pages.** While a page is loading or an answer is still being written, it waits, and reads long texts to the end. When something new arrives while the AI is thinking, it looks again before it decides.
- **It doesn't give up right away.** When things don't work out, it gets a picture and more time to think, and has to say what it took for granted before it goes on another way. After that it asks you.

## Code mode

When something repeats many times or needs exact timing, the AI writes one short script instead of answering after every tap. The script runs on your phone: it can loop, check the screen,
compare spots in a picture, and move several fingers at once, each with a cursor you can see. Scripts that worked can be saved and used again.

A script has no internet and no access to your files. All it can do is what OpenPhone can do on the screen, each press goes through [the same checks](../README.md#what-it-asks-first), it ends after a minute, and **Stop** ends it at once.

## Why it feels quick

- Common requests, such as opening apps, searches, timers, torch and volume, run without waiting for an AI.
- It starts the first step while the AI is still writing the rest.
- A task that worked before can be replayed without the AI, unless it changed a setting or needed approval.
- You choose how much it thinks. **Low** is the default, and **More > Your AI > Time each model** compares the models you can use. Under **Your AI** you can also give learning and memory a model of their own.

## Battery

**More > Battery** shows whether each setting costs hardly anything, a little or more, how long your last tasks took and what the whole phone used meanwhile. When you change a setting that makes a difference, OpenPhone says so. The levels are estimates, because Android doesn't tell an app what it uses.

To have answers read out when you ask by voice, turn that on under **Voice**. It uses the voice your phone came with.

Without a wake phrase, OpenPhone does nothing until you open it. When a task has a question, the microphone opens for your answer, unless you switch that off under **Voice**. With a wake phrase, the microphone is on while it listens, but only sounds are checked, not silence. It never listens with the screen off or locked.
The shorter the time it listens under **Voice**, the less it uses.

## Not there yet

- Live screen video and continuous conversation
- Drawing on the screen beyond a single highlight
- Testing on more real phones. [Yours would help](../README.md#try-it-on-your-phone).
