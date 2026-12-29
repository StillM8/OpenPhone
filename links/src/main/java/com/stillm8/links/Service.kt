package com.stillm8.links

/** How a service lets someone in. */
enum class Entry {
    /** The app introduces itself, and the user signs in with the browser. Nothing has to be set up. */
    BROWSER,
    /** A key the user makes on the website of the service. With an app ID, also with the browser. */
    TOKEN,
    /** The browser, with an app ID made on Google's website. */
    GOOGLE,
    /** Its own app on this phone. There is nothing to sign in to. */
    APP,
}

/** One address that offers tools. Most services have one; Google has one for each of its apps. */
data class Part(val id: String, val name: String, val url: String, val scopes: List<String> = emptyList())

/**
 * Something to connect to.
 * [words] are what people call the things in it. [asksItself] means it asks the user before anything others would notice.
 */
data class Service(
    val id: String, val name: String, val about: String, val entry: Entry, val parts: List<Part>,
    val words: List<String> = emptyList(), val asksItself: Boolean = false, val own: Boolean = false,
    /** For [Entry.APP]: which app that is. */
    val app: String = "",
)

/** What is in the list. All but the ones on the phone are run by the service itself, and speak the same language: https://modelcontextprotocol.io */
object Catalog {
    private const val G = "https://www.googleapis.com/auth/"
    private fun one(id: String, name: String, about: String, url: String, vararg words: String, entry: Entry = Entry.BROWSER) =
        Service(id, name, about, entry, listOf(Part(id, name, url)), words.toList())

    val GOOGLE = Service(
        "google", "Google", "Mail, calendar, files, contacts and to-dos", Entry.GOOGLE,
        listOf(
            Part("gmail", "Gmail", "https://gmailmcp.googleapis.com/mcp/v1", listOf("gmail.readonly", "gmail.compose", "gmail.modify").map { G + it }),
            Part("calendar", "Calendar", "https://calendarmcp.googleapis.com/mcp/v1",
                listOf("calendar.calendarlist.readonly", "calendar.events.freebusy", "calendar.events.readonly", "calendar.events").map { G + it }),
            Part("drive", "Drive", "https://drivemcp.googleapis.com/mcp/v1", listOf("drive.readonly", "drive.file").map { G + it }),
            Part("contacts", "Contacts", "https://people.googleapis.com/mcp/v1", listOf("directory.readonly", "userinfo.profile", "contacts.readonly").map { G + it }),
            Part("tasks", "Tasks", "https://tasksmcp.googleapis.com/mcp/v1", listOf("tasks.readonly", "tasks").map { G + it }),
        ),
        listOf("gmail", "mail", "email", "e-mail", "inbox", "calendar", "meeting", "appointment", "event", "drive", "document", "contact", "to-do", "todo"),
        asksItself = true,
    )

    val GITHUB = one("github", "GitHub", "Repositories, issues and pull requests", "https://api.githubcopilot.com/mcp/",
        "repo", "repository", "issue", "pull request", "commit", "branch", "release", "workflow", entry = Entry.TOKEN)

    val SPOTIFY = Service("spotify", "Spotify", "Music and podcasts", Entry.APP, listOf(Part("spotify", "Spotify", "")),
        listOf("play", "music", "song", "album", "playlist", "podcast", "artist"), app = "com.spotify.music")

    val ALL = listOf(
        GOOGLE, GITHUB, SPOTIFY,
        one("notion", "Notion", "Pages, notes and databases", "https://mcp.notion.com/mcp"),
        one("todoist", "Todoist", "To-dos and projects", "https://ai.todoist.net/mcp", "to-do", "todo"),
        one("linear", "Linear", "Issues and projects", "https://mcp.linear.app/mcp"),
        one("clickup", "ClickUp", "Tasks and docs", "https://mcp.clickup.com/mcp"),
        one("monday", "monday.com", "Boards and tasks", "https://mcp.monday.com/mcp", "monday.com"),
        one("atlassian", "Jira and Confluence", "Issues and pages", "https://mcp.atlassian.com/v1/mcp", "jira", "confluence"),
        one("airtable", "Airtable", "Tables and records", "https://mcp.airtable.com/mcp"),
        one("dropbox", "Dropbox", "Files and folders", "https://mcp.dropbox.com/mcp"),
        one("canva", "Canva", "Designs", "https://mcp.canva.com/mcp"),
        one("zapier", "Zapier", "Thousands of other apps", "https://mcp.zapier.com/api/v1/connect", "zap"),
        one("stripe", "Stripe", "Payments and customers", "https://mcp.stripe.com", "invoice"),
        one("vercel", "Vercel", "Projects and deployments", "https://mcp.vercel.com", "deployment"),
        one("cloudflare", "Cloudflare", "Domains and workers", "https://mcp.cloudflare.com/mcp"),
        one("sentry", "Sentry", "Errors in your apps", "https://mcp.sentry.dev/mcp"),
        one("supabase", "Supabase", "Databases and projects", "https://mcp.supabase.com/mcp"),
        one("netlify", "Netlify", "Sites and deployments", "https://netlify-mcp.netlify.app/mcp"),
        one("paypal", "PayPal", "Invoices and payments", "https://mcp.paypal.com/mcp"),
        one("square", "Square", "Sales, orders and customers", "https://mcp.squareup.com/mcp"),
        one("intercom", "Intercom", "Customer conversations", "https://mcp.intercom.com/mcp"),
        one("webflow", "Webflow", "Sites and content", "https://mcp.webflow.com/mcp"),
        one("wix", "Wix", "Sites, bookings and shops", "https://mcp.wix.com/mcp"),
    )
}
