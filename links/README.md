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

## What each service needs

| Service | What the user does |
|---|---|
| Google | Makes a personal app ID once, on one page of Google, then signs in. |
| GitHub | Makes a key on GitHub's page, which is filled in beforehand, and pastes it. |
| Notion, Todoist, Linear and the rest | Signs in. |
| Something else | Gives the address of its MCP server, and signs in or pastes a key. |

An app can bring its own IDs, so its users skip those steps:

```kotlin
Links(context, "CallKeep", ids = mapOf("google" to AppId("….apps.googleusercontent.com", "…"), "github" to AppId("…")))
```

For GitHub that is an OAuth app with **device flow** switched on. For Google it is a client of the type **Desktop app** with **Use this client for an AI-powered agent**.
Before people outside your test users can use a Google ID that reads mail or files, Google has to [verify the app](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification).

## How it keeps things safe

- Sign-ins are encrypted with a key in the Android Keystore. Each app has its own; nothing is shared between apps.
- The app never sees a password. The browser returns to the phone itself, with PKCE and a check that the answer belongs to the question.
- A key goes only to the address it was made for, over https, and redirects aren't followed.
- **Only look** hides everything that isn't marked as reading, and refuses it when it is called anyway.
- Nothing a service says is written to the log.
