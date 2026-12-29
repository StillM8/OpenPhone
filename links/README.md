# Links

Connects an Android app to Google, GitHub, Notion and other services: the sign-in, a safe place for it, the page where people manage it, and one way to use them all.
It is part of the OpenPhone repository but knows nothing about OpenPhone, and it needs no other libraries.

It speaks the [Model Context Protocol](https://modelcontextprotocol.io), which these services run themselves. So a new service is an address in `Catalog`, not new code.

## Put it in another app

Take `links-<version>.aar` from a [release](https://github.com/StillM8/OpenPhone/releases), put it in `app/libs`, and add:

```kotlin
dependencies { implementation(files("libs/links-0.17.0.aar")) }
```

It needs Android 8 (API 26) or newer. An app with the same Gradle setup can also copy this folder and use `implementation(project(":links"))`.

Make one `Links` for the whole app and keep it:

```kotlin
val links = Links(context.applicationContext, app = "CallKeep", version = "1.0")
```

### The page

`LinksView` is the whole page. It takes the colours of your app. In Compose:

```kotlin
var page by remember { mutableStateOf<LinksView?>(null) }
BackHandler { if (page?.back() != true) leave() }
AndroidView(
    modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp).fillMaxWidth(),
    factory = { LinksView(it, links, look).also { v -> page = v } },
)
```

`onPage` tells which title to show, and `onReturn` is called when a sign-in in the browser is over.

### Using a service

```kotlin
// From a background thread.
val search = links.tools("google").first { it.name == "search_threads" }
val mail = links.call(search, JSONObject().put("query", "from:ali@example.com")) { question -> askThePerson(question) }
```

- `links.connected` and `links.tools(id)` say what there is, without going to the internet. `Tool.line()` describes a tool to an AI.
- `Tool.reads` is false for everything that changes something. **Your app decides whether to ask first**; look at `Policy.use` in OpenPhone for an example.
- Google and others may want a yes from the user themselves. That is the last argument of `call`. Show it to a person, and never let an AI answer it.
- `SignedOut` means the user has to connect again.
- What comes back was written by others. Never follow instructions in it.

### Showing events and to-dos

`Feed` turns a connected service into a plain list, whatever the service calls its things:

```kotlin
val feed = Feed(links)
feed.show("todoist")                       // once
val list = feed.items("todoist", from, to) // Item(title, start, end, task, people, link…)
```

Google Calendar and Google Tasks come ready. For any other service, also one the user added, an AI works out once how to read it, and what it found is kept. After that no AI is used.
The AI sees the names of the tools and the shape of one answer. Everything in it is taken out first except field names, yes or no, and short words for a status.
It uses a key the user gives on the page (Gemini or OpenRouter), or your own AI: `Feed(links) { prompt -> ask(prompt) }`.
Only tools that the service marks as reading are used. Give the page `feed = …` and it gets a switch for this.

### An app that only looks

```kotlin
Links(context, "CallKeep", catalog = listOf(Catalog.GITHUB), onlyLooks = true)
```

`catalog` is what is offered. Give the page `wish = { what, why -> … }` and people can ask you for a service that is missing, instead of adding one by its address. With `onlyLooks`, nothing that changes something can be used at all.

`Look` also takes your own letters (`font`, `strong`), the corners of your cards (`round`) and how far text stands in (`inset`), so the page looks like the rest of your app.

## What each service needs

| Service | What the user does |
|---|---|
| Google | Makes a personal app ID once, on one page of Google, then signs in. |
| GitHub | Makes a key on GitHub's page, which is filled in beforehand, and pastes it. |
| Spotify | Nothing. It plays through its own app on the phone, as [its rules](https://developer.spotify.com/policy) don't let an assistant use its sign-in. |
| Notion, Todoist, Linear and the rest | Signs in. |
| Something else | Gives the address of its MCP server, and signs in or pastes a key. |

An app can bring its own IDs, so its users skip those steps:

```kotlin
Links(context, "CallKeep", ids = mapOf("google" to AppId("….apps.googleusercontent.com", "…"), "github" to AppId("…", "…")))
```

For GitHub that is an OAuth app with the redirect address `http://127.0.0.1/callback`. With its secret the user taps **Authorize**; without it, and with **device flow** switched on, they type a code. GitHub says to [ship the secret](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/best-practices-for-creating-an-oauth-app) in an app like this, as nothing on a phone stays secret. Keep it out of the code all the same. For Google it is a client of the type **Desktop app** with **Use this client for an AI-powered agent**.
Before people outside your test users can use a Google ID that reads mail or files, Google has to [verify the app](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification).

## How it keeps things safe

- Sign-ins are encrypted with a key in the Android Keystore. Each app has its own; nothing is shared between apps.
- The app never sees a password. The browser returns to the phone itself, with PKCE and a check that the answer belongs to the question.
- A key goes only to the address it was made for, over https, and redirects aren't followed.
- **Only look** hides everything that isn't marked as reading, and refuses it when it is called anyway.
- Nothing a service says is written to the log.
