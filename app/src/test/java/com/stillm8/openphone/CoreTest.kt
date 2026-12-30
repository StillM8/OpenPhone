package com.stillm8.openphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class CoreTest {
    @Test fun looksThingsUpInsteadOfCarryingThem() {
        val notes = listOf(Note("WhatsApp", "Where archived chats are", "Pull the chat list down", at = 1), Note("WhatsApp", "Mute a chat", "Hold it, then the bell", at = 2, used = 3), Note("gestures", "Reorder a list", "Hold first, then drag"), Note("Maps", "Offline maps", "Behind the picture at the top right", "tap('x')"))
        val index = Notebook.index(notes, "WhatsApp")
        assertTrue(index, "4 notes. For this app: Mute a chat; Where archived chats are; Reorder a list" in index && "Offline" !in index && "bell" !in index)
        assertTrue("Saved script" in Notebook.search("offline maps", notes, emptyList(), emptyList(), emptyList(), 0)); assertEquals("Nothing found", Notebook.search("bluetooth", notes, emptyList(), emptyList(), emptyList(), 0))
        assertEquals(notes, Notebook.decode(Notebook.encode(notes)))
        assertEquals(4, Notebook.add(notes, Note("whatsapp", "mute a chat", "Swipe it left")).size)
        assertNull(Notebook.make("Bank", "Login", "The PIN is 1234", "", 0)); assertNull(Notebook.make("Bank", "Card", "", "type('4111 1111 1111 1111')", 0))
        val facts = (1..20).map { "Fact number $it" } + "Their brother is called Ali"
        assertEquals("Their brother is called Ali", Notebook.relevant(facts + (21..30).map { "Fact number $it" }, "message my brother")[0]); assertEquals(8, Notebook.relevant(facts, "x").size)
    }

    @Test fun readsAScript() {
        val a = Protocol.parseAll("""{"steps":[{"action":"note","about":"Dice","title":"Summon","text":"Green button"},{"action":"run","what":"Merge","code":"for (const i of [1]) { tap([i, 2]) } return '}'","save":"Merge pairs"}]}""").map { it.action }
        assertEquals(Action.Write("Dice", "Summon", "Green button"), a[0]); assertEquals("Merge pairs", (a[1] as Action.Script).save)
        assertEquals("""{"n":3}""", (Protocol.parse("""{"action":"run","saved":"Merge pairs","args":{"n":3}}""").action as Action.Script).args)
        assertThrows(IllegalArgumentException::class.java) { Protocol.parse("""{"action":"run"}""") }
        assertEquals(listOf(listOf(0, 2, 4), listOf(1, 3)), Scene.groups(5) { i, k -> i % 2 == k % 2 })
        java.io.File("build/script.js").apply { parentFile.mkdirs() }.writeText(Code.wrap("log('hi', args.n); together(() => { drag([1,2],[3,4]); tap('Go') }); const p = look(); return p.groups([[1,2],[3,4]]).length + find('ok').label + (await tap(find('ok')))", JSONObject("""{"n":3}"""), 720 to 1600))
    }

    private fun skill(name: String, whenever: String, app: String = "", shown: Boolean = false, at: Long = 0) = Skill(name, whenever, app, listOf("Open it"), shown = shown, at = at)

    @Test fun whatWasLearnedIsFoundAgain() {
        val food = skill("Order food again on Foodpanda", "order my usual, get me dinner, reorder food"); val dice = skill("Play Random Dice", "play random dice for me", "com.percent.royaldice")
        val all = listOf(food, dice, skill("Send a voice note", "record a voice message on WhatsApp"))
        assertEquals(listOf(food), Skill.pick(all, "can you order my usual food")); assertEquals(listOf(dice), Skill.pick(all, "Play Random Dice"))
        assertEquals(emptyList<Skill>(), Skill.pick(all, "turn on bluetooth"))
        // In a game the task itself may say little.
        assertEquals(listOf(dice), Skill.pick(all, "win this one", "com.percent.royaldice"))
        assertEquals(all - dice, Skill.forget(all, "how to play random dice")); assertEquals(all, Skill.forget(all, "my brother is called Ali"))
        val said = Skill.describe(listOf(dice), all)
        assertTrue("1. Open it" in said && "recall: \n- Order food again on Foodpanda: order my usual, get me dinner, reorder food\n- Send a voice note: record" in said)
        assertEquals(all, Skill.decode(Skill.encode(all)))
    }

    @Test fun aSkillCarriesItsScript() {
        val good = "open('Shop'); tap(args.what); return 'ok'"
        val ran = listOf(Ran("Try", "tap('x')", "{}", false, "Not on screen: x"), Ran("Order", good, """{"what":"Rice"}""", true, "ok"))
        val s = Skill.parse("""{"skill":{"name":"Order from Shop","when":"order food","steps":["Open \"Shop\""],"scripts":[{"name":"Order","args":"what: the dish","from":2},{"name":"Other","args":"","code":"open('Shop')"},{"name":"Bad","args":"","code":"type('4111 1111 1111 1111')"}]}}""", "a.shop", false, 5, ran)!!
        assertEquals(listOf(Routine("Order", "what: the dish", good, 1), Routine("Other", "", "open('Shop')")), s.scripts)
        assertEquals(s, Skill.decode(Skill.encode(listOf(s))).single())
        // Read to use it, the code stays out. Read to improve it, it is there.
        assertTrue("start with run {\"saved\":\"Order\",\"args\":{...}}, args: what: the dish" in s.write() && "tap(args.what)" !in s.write() && "not tried yet" in s.write() && good in s.write(true))
        // Improving the notes keeps what is not mentioned, and what works.
        val better = Skill.add(listOf(s), s.copy(steps = listOf("New"), scripts = listOf(Routine("Other", "", ""), Routine("Track", "", "open('Shop'); tap('Orders')")))).single()
        assertEquals(listOf("Order", "Track"), better.scripts.map { it.name }); assertEquals(1, better.scripts[0].runs)
        // Failing three times in a row is enough.
        var all = Skill.ran(listOf(s), "order", false); assertEquals(1, all[0].scripts[0].failed)
        all = Skill.ran(all, "Order", true); assertEquals(0, all[0].scripts[0].failed); assertEquals(2, all[0].scripts[0].runs)
        repeat(3) { all = Skill.ran(all, "Order", false) }; assertEquals(listOf("Other"), all[0].scripts.map { it.name })
        listOf("stop", "Stop it.", "hey Jarvis, stop", "never mind", "please cancel that").forEach { assertTrue(it, Past.stops(it)) }
        listOf("stop the music", "cancel my order", "no", "don't stop", "add milk").forEach { assertFalse(it, Past.stops(it)) }
        mapOf("open openphone app" to "home", "Open OpenPhone" to "home", "show me OpenPhone's skills" to "skills", "open openphone and show skills" to "skills", "open open phone settings" to "home",
            "open openphone app and find its skill how its saved" to null, "open phone" to null, "open chrome" to null).forEach { (said, page) -> assertEquals(said, page, Own.asked(said)) }
        // Looked at afterwards and found wrong: put right when that is known, otherwise counted as a failure.
        assertEquals(Routine("Other", "", "open('Shop'); tap('Orders')"), Skill.wrong(listOf(s), "other", "open('Shop'); tap('Orders')")[0].scripts[1]); assertEquals(1, Skill.wrong(listOf(s), "Order", "")[0].scripts[0].failed)
        assertTrue(Skill.plain("""{"what":"rice"}""", "Order Rice")); assertFalse(Skill.plain("""{"day":"2026-12-28"}""", "book it for tomorrow")); assertTrue(Skill.plain("{}", "x"))
        val step = Protocol.parse("""{"action":"run","what":"Order it","saved":"Order","args":{"what":"rice"},"then":"Ordered: {result}"}""")
        assertEquals(step, Protocol.parseAll(Protocol.encode(listOf(step))).single())
        assertTrue("together(" in Protocol.SYSTEM && "together(" in Skill.LEARN && "\$" !in Skill.LEARN.substringBefore("CODE\n"))
    }

    @Test fun curatesWithoutLosingAnything() {
        val day = 86_400_000L
        val r = Routine("Send", "", "open('Chat')", 3)
        val a = Skill("Message a person", "message", "chat", listOf("1"), at = 90 * day, used = 2, scripts = listOf(r)); val b = Skill("Message a group", "group", "chat", listOf("2"), at = 89 * day, used = 1)
        val c = Skill("Mute a chat", "mute", "chat", listOf("3"), at = 88 * day); val mine = Skill("Good night", "good night", "chat", listOf("4"), shown = true, at = 1); val old = Skill("Old thing", "old", "x", listOf("5"), at = 10 * day)
        val all = Curator.sweep(listOf(a, b, c, mine, old), 91 * day)
        assertEquals(listOf("Old thing"), all.filter { it.away }.map { it.name })
        assertEquals("Old thing", Skill.pick(all, "old thing").single().name); assertFalse("Old thing" in Skill.describe(emptyList(), all))
        assertEquals(listOf(a, b, c), Curator.cluster(all)); assertEquals(emptyList<Skill>(), Curator.cluster(listOf(a, b, mine)))
        val m = Curator.parse("""{"merge":[{"from":["Message a person","message a group","Good night"],"name":"Send a message","when":"message, group","steps":["For a group: ..."],"tips":[]},{"from":["Mute a chat"],"name":"X","when":"","steps":["y"]}]}""", listOf(a, b, c), 91 * day)!!
        assertEquals(listOf(a, b), m.old); assertEquals(listOf(r), m.made.single().scripts); assertEquals(3, m.made[0].used)
        val now = Curator.apply(all, m)
        assertEquals(setOf("Mute a chat", "Good night", "Send a message"), now.filterNot { it.away }.map { it.name }.toSet())
        assertEquals(all.toSet(), Curator.undo(now, Curator.decode(Curator.encode(m))!!).toSet())
        assertNull(Curator.parse("""{"merge":[]}""", listOf(a, b, c), 0)); assertNull(Curator.parse("no", listOf(a), 0))
    }

    @Test fun learningKeepsNothingPrivate() {
        val s = Skill.parse("""Here: {"skill":{"name":"Log in to the portal","when":"check my grades","steps":["Open \"Portal\"","Type the password hunter2","Tap \"Grades\""],"tips":["Card 4111 1111 1111 1111"]}}""", "a.b", false, 5)!!
        assertEquals(listOf("Open \"Portal\"", "Tap \"Grades\""), s.steps); assertEquals(emptyList<String>(), s.tips); assertEquals("a.b", s.app)
        assertNull(Skill.parse("""{"skill":null}""", "", false, 0)); assertNull(Skill.parse("sorry", "", false, 0))
    }

    @Test fun rareWordsCountMore() {
        val all = listOf("Foodpanda", "Daraz", "Uber", "Bykea", "Cheetay").map { skill("Order something on $it", "order from $it") }
        assertEquals(listOf(all[1]), Skill.pick(all, "order rice from daraz"))
        // "Order" is in every one of them, so by itself it says nothing.
        assertTrue(Skill.pick(all, "order a taxi to work").isEmpty())
        assertEquals(1, Skill.pick(all.take(1), "order from foodpanda").size)
    }

    @Test fun skillsStayShortAndTheBadOnesGo() {
        val long = skill("Do it", "do it").copy(steps = listOf("Tap \"Go\""), tips = List(6) { "x".repeat(400) })
        assertEquals(2, long.squeeze(Skill.TOKENS)!!.tips.size); assertNull(long.copy(steps = List(14) { "y".repeat(200) }).squeeze(Skill.TOKENS))
        val two = Skill.parseAll("""{"skill":{"name":"Find an address","when":"address","steps":["Open \"Maps\""]},"more":[{"name":"Send a text","when":"text","steps":["Open \"Chat\""]},{"name":"","steps":[]}]}""", "", false, 1)
        assertEquals(listOf("Find an address", "Send a text"), two.map { it.name })
        assertTrue(Skill.blameless("""{"skill":null,"outside":true}""")); assertFalse(Skill.blameless("""{"skill":null}"""))
        val bad = skill("Bad", "b").copy(failed = 3); val mine = skill("Mine", "m", shown = true).copy(failed = 5); val once = skill("Once", "o").copy(failed = 1)
        assertEquals(listOf(mine, once), Skill.prune(listOf(bad, mine, once))); assertEquals(0, Skill.clear(listOf(once), listOf("Once"))[0].failed)
        assertTrue("You keep" in Skill.FAILED && Skill.FAILED.contains("together("))
    }

    @Test fun tasksWaitToBeLearnedFrom() {
        val l = Lesson("Check it", "Done", true, listOf("Open"), listOf("44%"), "a.b", "\nmore", listOf("S"), listOf(Ran("R", "open('A')", "{}", true, "ok")), true, 7)
        assertEquals(listOf(l), Lesson.decode(Lesson.encode(listOf(l)))); assertEquals(emptyList<Lesson>(), Lesson.decode(""))
        assertEquals(listOf(8L), Lesson.add(listOf(l), l.copy(task = "check it", at = 8)).map { it.at }); assertEquals(2, Lesson.add(listOf(l), l.copy(ok = false)).size)
        var all = emptyList<Lesson>(); repeat(20) { all = Lesson.add(all, l.copy(task = "t$it")) }; assertEquals(Lesson.MAX, all.size); assertEquals("t19", all.last().task)
    }

    @Test fun waitsForWhatIsStillComing() {
        listOf("Loading", "Loading…", "Loading results...", "Searching…", "Thinking", "Please wait", "Just a moment...", "Generating", "Stop generating", "Wird geladen").forEach { assertTrue(it, Screen.busy(it)) }
        listOf("Loading dock 4", "Searching for a job", "Thinking fast and slow", "Processing fee", "Connecting flights", "Wait", "", "Refreshing drinks").forEach { assertFalse(it, Screen.busy(it)) }
        assertTrue(Past.unsure("I didn’t see a response")); assertTrue(Past.unsure("Google shows no answer")); assertFalse(Past.unsure("It is 24 degrees in Rawalpindi"))
        assertEquals(Action.Wait(1), Protocol.parse("""{"action":"wait"}""").action); assertEquals(Action.Wait(30, "Sent"), Protocol.parse("""{"action":"wait","seconds":90,"text":"Sent"}""").action)
        assertEquals("It loads", Protocol.head("""{"think":"It loads"}""").think); assertEquals("medium", Thinking.harder("low")); assertEquals("high", Thinking.harder("high"))
    }

    @Test fun looksThingsUpItself() {
        assertEquals(Action.Web("Who won", true), Protocol.parse("""{"action":"web","query":"Who won","tell":true}""").action)
        val a = Web.clean("**Pakistan** won by 5 runs. ([espn.com](https://www.espn.com/a?x=1), [BBC](https://bbc.co.uk/s))\n\n- See [the card](https://www.espn.com/b)")
        assertEquals("Pakistan won by 5 runs.\n\n• See the card", a.text); assertEquals(listOf("espn.com", "bbc.co.uk"), a.sources.map { it.host })
        val j = JSONObject("""{"annotation":{"type":"url_citation","url":"https://x.org/1","title":"X"}}"""); assertEquals(listOf(Web.Source("X", "https://x.org/1")), Web.cites(j))
        assertEquals(Web.Way.NONE, Web.way("https://generativelanguage.googleapis.com/v1beta/openai")); assertEquals(Web.Way.OPENROUTER, Web.way("https://openrouter.ai/api/v1"))
    }

    @Test fun keepsOnlyScriptsThatEarnedIt() {
        val long = "open('A'); tap('B'); tap('C')"
        assertTrue(Skill.worth(long)); assertFalse(Skill.worth("open('A'); tap('B')")); assertTrue(Skill.worth("for (const n of ['a','b']) tap(n)"))
        val made = Skill("Do it", "", steps = listOf("a"), scripts = listOf(Routine("Tried", "", long, runs = 1), Routine("Guess", "", long), Routine("Tiny", "", "open('A')", runs = 1)))
        assertEquals(listOf("Tried"), Skill.earned(made, emptyList()).scripts.map { it.name })
        assertEquals(listOf("Tried", "Guess"), Skill.earned(made, listOf(Skill("Old", "", scripts = listOf(Routine("guess", "", "x"))))).scripts.map { it.name })
    }

    @Test fun goesBackOverASitting() {
        listOf("go through each command I gave, what you did, and learn from it", "Now go over what we did and curate it better", "learn from this experience", "review everything you did", "learn from this", "go through what you’ve done").forEach { assertTrue(it, Skill.reviews(it)) }
        listOf("go through my inbox", "review this app on the play store", "go over to daraz", "learn from this video on youtube", "what did you do").forEach { assertFalse(it, Skill.reviews(it)) }
        val m = 60_000L; fun l(at: Long) = Lesson("t$at", "", true, emptyList(), emptyList(), "", at = at * m)
        val all = listOf(l(1), l(100), l(110), l(130))
        assertEquals(listOf(100L, 110L, 130L), Lesson.together(all, 0).map { it.at / m }); assertEquals(listOf(130L), Lesson.together(all, 110 * m).map { it.at / m })
        assertEquals(3, Lesson.together(all, 130 * m).size); assertTrue(Lesson.together(emptyList(), 0).isEmpty())
        assertEquals(listOf(0, 1), Lesson.spread(2, 5)); assertEquals(listOf(2, 5, 9), Lesson.spread(10, 3))
        assertEquals(listOf("Merge high ones last"), Skill.learned("""{"skill":null,"learned":["Merge high ones last"]}""")); assertTrue("You keep" in Skill.REVIEWED)
        val dice = Skill("Play dice", "", steps = listOf("Tap Summon near (360,1410)", "Merge equal dice", "Do not tap Hunt. Do not spend diamonds or money"))
        assertEquals(listOf(dice.steps[0], dice.steps[2]), Skill.lost(dice, listOf(dice.copy(steps = listOf("Summon when there is room", "Merge equal dice", "Do not tap Hunt")))))
        assertTrue(Skill.lost(dice, listOf(dice.copy(steps = listOf("Never spend diamonds or money, and do not tap Hunt", "Summon at 360,1410")))).isEmpty())
        val long = dice.copy(steps = listOf("a"), tips = listOf("Never spend money", "x".repeat(80), "Never tap Hunt"))
        assertEquals(listOf(long.tips[0], long.tips[2]), long.squeeze(20)!!.tips)
        assertEquals(Action.Review("dice"), Protocol.parse("""{"action":"review","about":"dice"}""").action)
    }

    @Test fun saysWhatASettingCosts() {
        fun at(wake: Boolean = true, l: Config.Listens = Config.Listens.HOME, s: Config.Studies = Config.Studies.CHARGING) = Cost.of("Jarvis", wake, l, false, true, s, true)
        assertNull(Cost.change(at(), at(l = Config.Listens.BOTH)))
        assertTrue(Cost.change(at(), at(l = Config.Listens.ALWAYS))!!.startsWith("Uses more battery. “Hey Jarvis”"))
        assertTrue(Cost.change(at(), at(wake = false))!!.startsWith("Uses less")); assertTrue(Cost.change(at(), at(s = Config.Studies.DONE))!!.contains("Learning"))
        val p = Past(1, "a", "b", seconds = 75, turns = 3, used = 4); assertEquals("1 min 15 s, asked the AI 3 times, phone used about 4 mAh", p.effort()); assertEquals(listOf(p), Past.decode(Past.encode(listOf(p))))
    }

    @Test fun shownSkillsStay() {
        val old = skill("Say good night", "good night", shown = true)
        assertTrue(Skill.add(listOf(old), skill("say good night", "else")).single().let { it.shown && it.whenever == "good night" })
        var all = listOf(old)
        repeat(Skill.MAX + 5) { all = Skill.add(all, skill("Number $it", "n", at = 1L + it)) }
        assertEquals(Skill.MAX, all.size); assertTrue(old in all); assertTrue(all.none { it.name == "Number 0" })
    }

    @Test fun hearsThatItIsBeingShown() {
        assertEquals("", Skill.shows("Watch me")); assertEquals("", Skill.shows("watch what I do.")); assertEquals("", Skill.shows("learn this")); assertEquals("", Skill.shows("let me show you something"))
        assertEquals("play random dice", Skill.shows("Let me show you how to play random dice")); assertEquals("order biryani", Skill.shows("I'll show you how to order biryani"))
        assertEquals("good night", Skill.shows("When I say \"good night\", do this")); assertEquals("good night", Skill.shows("whenever i say good night do what i do"))
        for (t in listOf("show me the battery page", "watch the new video on YouTube", "learn Spanish on Duolingo", "when is my flight")) assertNull(t, Skill.shows(t))
        assertTrue(Skill.keeps("Remember how you did that")); assertFalse(Skill.keeps("remember that my brother is Ali"))
    }

    @Test fun aCorrectionIsALesson() {
        for (t in listOf("No, the other one", "that's wrong", "I meant WhatsApp Business", "next time use Chrome", "not like that", "you should have pressed Save", "don't use that account")) assertTrue(t, Skill.corrects(t))
        for (t in listOf("no problem, thanks", "open notes", "note that I'm out of milk", "now do the same for Lahore", "show me tomorrow's weather")) assertFalse(t, Skill.corrects(t))
    }

    @Test fun severalMovesInAGame() {
        val steps = Protocol.parseAll("""{"steps":[{"action":"tap","x":360,"y":1400,"times":3},{"action":"drag","x":100,"y":900,"to_x":200,"to_y":900},{"action":"tap","x":5,"y":6},{"action":"tap","id":3}]}""")
        assertEquals(listOf(Action.Tap(null, 360, 1400, false, null, 3), Action.Drag(100, 900, 200, 900), Action.Tap(null, 5, 6, false)), steps.map { it.action })
        // After a step that leads elsewhere, a place no longer means anything.
        assertEquals(1, Protocol.parseAll("""{"steps":[{"action":"open_app","name":"Dice"},{"action":"tap","x":5,"y":6}]}""").size)
        assertEquals(Action.Drag(150, 1350, 300, 1350), Protocol.unscale(steps[1], 720f / 1080).action)
        assertEquals(Action.Tap(3, null, null, false), Protocol.unscale(Step(Action.Tap(3, null, null, false), "", false), 0.5f).action)
        assertThrows(IllegalArgumentException::class.java) { Protocol.parseAll("""{"steps":[{"action":"drag","x":1,"y":2}]}""") }
        // Sliding to pay asks as pressing does.
        assertEquals(Policy.Level.ASK, Policy.level(steps[1], "Slide to pay", false)); assertEquals(Policy.Level.GO, Policy.level(steps[1], "", false))
    }

    @Test fun pinchesTapsAndVolume() {
        fun one(s: String) = Protocol.parse(s).action
        assertEquals(Action.Pinch(-1, -1, true, 3), one("""{"action":"pinch","zoom":"in","times":3}"""))
        assertEquals(Action.Taps(listOf(10 to 20, 30 to 40), 2), one("""{"action":"multi_tap","places":[[10,20],[30,40]],"times":2}"""))
        assertEquals(Action.Taps(listOf(20 to 40, 60 to 80)), Protocol.unscale(Step(Action.Taps(listOf(10 to 20, 30 to 40)), "", false), 0.5f).action)
        assertEquals(Action.Pinch(-1, -1, false), Protocol.unscale(Step(Action.Pinch(-1, -1, false), "", false), 0.5f).action)
        for (bad in listOf("""{"action":"multi_tap"}""", """{"action":"multi_tap","places":[[1]]}""", """{"action":"volume"}""", """{"action":"volume","level":5,"of":"fridge"}""")) assertThrows(bad, IllegalArgumentException::class.java) { one(bad) }
        assertEquals(Action.Volume(40, "ring"), one("""{"action":"volume","level":40,"of":"ringtone"}"""))
        assertEquals(Action.Volume(null, "media", -20), one("""{"action":"volume","by":-20}"""))
        // Several fingers ask as one does.
        assertEquals(Policy.Level.ASK, Policy.level(Step(Action.Taps(listOf(1 to 1)), "", false), "Pay now", false))
        fun m(s: String) = Instant.match(s) { false }?.action
        assertEquals(Action.Volume(50), m("Set the volume to 50%")); assertEquals(Action.Volume(50), m("volume 50 percent.")); assertEquals(Action.Volume(100, "alarm"), m("turn my alarm volume to max"))
        assertEquals(Action.Volume(30), m("turn the volume down to 30")); assertEquals(Action.Volume(null, "media", 20), m("turn the volume up by 20"))
        assertEquals(Action.Control("volume up"), m("increase the volume")); assertEquals(Action.Volume(null, "ring", -15), m("lower the ringtone volume"))
        assertEquals(Action.Pinch(-1, -1, false), m("pinch in")); assertEquals(Action.Pinch(-1, -1, true), m("zoom in"))
        assertNull(m("volume 400")); assertNull(m("volume 2 of the book")); assertNull(m("set the volume to 50 and play jazz"))
        assertEquals("all", Volumes.asked("what's the volume?")); assertEquals("alarm", Volumes.asked("What is my alarm volume")); assertNull(Volumes.asked("what is the volume of a sphere"))
        assertEquals(8, Volumes.step(50, 0, 15)); assertEquals(1, Volumes.step(1, 0, 15)); assertEquals(0, Volumes.step(0, 0, 15)); assertEquals(1, Volumes.step(0, 1, 7))
    }

    @Test fun headphonesThatLeadToTheSettings() {
        val set = "com.android.settings"; val google = "com.google.android.googlequicksearchbox"; val others = setOf(google)
        fun after(vararg seen: Pair<String, Long>) = Detour().apply { seen.forEach { on(it.first, it.second) } }
        assertTrue(after("game" to 0, set to 60_000).uninvited(set, 60_050, others))
        assertTrue(after("game" to 0, google to 60_000, set to 60_300).uninvited(set, 60_350, others))
        // Whoever was in the settings or in the other assistant went there on purpose.
        assertFalse(after("game" to 0, set to 60_000).uninvited(set, 90_000, others))
        assertFalse(after("game" to 0, google to 10_000, set to 60_000).uninvited(set, 60_050, others))
        assertFalse(after(set to 0, "com.google.android.permissioncontroller" to 60_000).uninvited("com.google.android.permissioncontroller", 60_010, others))
        assertFalse(after(set to 0).uninvited(set, 50, others))
        assertEquals(Detour.Page.SURE, Detour.page(set, "com.android.settings.Settings\$ManageAssistActivity"))
        assertEquals(Detour.Page.NAMED, Detour.page("com.google.android.permissioncontroller", "x.Role", setOf("x.Role"))); assertEquals(Detour.Page.NONE, Detour.page("com.google.android.permissioncontroller", "x.Grant", setOf("x.Role")))
        assertEquals(Detour.Page.NONE, Detour.page(set, "com.android.settings.Settings")); assertEquals(Detour.Page.NONE, Detour.page("game", "ManageAssist"))
    }

    @Test fun hasAWholeHand() {
        fun one(s: String) = Protocol.parse(s).action
        assertEquals(Action.Drag(1, 2, 3, 4, Action.How.HOLD), one("""{"action":"drag","x":1,"y":2,"to_x":3,"to_y":4,"hold":true}"""))
        assertEquals(Action.Drag(1, 2, 3, 4, Action.How.FLICK), one("""{"action":"flick","x":1,"y":2,"to_x":3,"to_y":4}"""))
        assertEquals(Action.Carry(4, null, null, "Trash", Action.How.DRAG), one("""{"action":"drag","id":4,"to_label":"Trash"}"""))
        assertEquals(Action.Pinch(5, 6, false), one("""{"action":"pinch","x":5,"y":6,"zoom":"out"}"""))
        assertEquals(3000, (one("""{"action":"long_press","x":5,"y":6,"seconds":3}""") as Action.Tap).hold)
        assertEquals(Action.Control("recents"), one("""{"action":"press","button":"recents"}"""))
        assertThrows(IllegalArgumentException::class.java) { one("""{"action":"press","button":"power off"}""") }
        assertEquals("Summon button", Protocol.parse("""{"action":"tap","x":5,"y":6,"what":"Summon button"}""").what)
        // An element's number only holds for the page it was read on, its name also later.
        assertEquals(1, Protocol.parseAll("""{"steps":[{"action":"back"},{"action":"drag","id":1,"to_id":2}]}""").size)
        assertEquals(2, Protocol.parseAll("""{"steps":[{"action":"back"},{"action":"drag","label":"A","to_label":"B"}]}""").size)
    }

    @Test fun thePopIsShortAndNeverCrackles() {
        val w = Pop.wave()
        assertEquals(44_100 * Pop.MS / 1000, w.size); assertTrue(w.maxOf { Math.abs(it.toInt()) } in 12_000..32_767)
        assertTrue(Math.abs(w.first().toInt()) < 200 && Math.abs(w.last().toInt()) < 400)
    }

    @Test fun seesWhatAMoveDid() {
        val a = IntArray(100 * 200) { 80 }; val b = a.copyOf()
        for (y in 95..105) for (x in 45..55) b[y * 100 + x] = 200
        assertTrue(Scene.change(a, b, 100, 50, 100, 6) > Scene.CLEAR); assertEquals(0f, Scene.change(a, b, 100, 10, 20, 6)); assertEquals(0f, Scene.change(a, a, 100, 99, 199, 6))
        assertEquals(listOf(1, 3, 5), Watch.thin(listOf(0, 1, 2, 3, 4, 5))); assertEquals(listOf(0, 2, 4), Watch.thin(listOf(0, 1, 2, 3, 4)))
    }

    @Test fun aCircleSitsAroundTheLens() {
        // The camera hole of a POCO X3 Pro.
        val c = Notch.Place(Notch.Hole(504, 0, 576, 91), 1080).shape(Notch.Fitting(), 2.75f).of(NotchStyle.CIRCLE, 2.75f)
        assertEquals(c.width, c.height); assertEquals(540, c.center)
        assertTrue(c.top > 0 && c.top + c.height in 91..110)
        // Without a camera it still is a circle on the screen.
        val none = Notch.Place(Notch.Hole(540, 0, 540, 80), 1080).shape(Notch.Fitting(), 2.75f).of(NotchStyle.CIRCLE, 2.75f)
        assertEquals(none.width, none.height); assertTrue(none.top >= 0 && none.width > 20)
    }

    @Test fun plainWordsMeanTheDefaultApp() {
        assertEquals(AppNames.Job.PHONE, AppNames.job("phone app")); assertEquals(AppNames.Job.PHONE, AppNames.job("my default Phone app"))
        assertEquals(AppNames.Job.BROWSER, AppNames.job("Browser"))
        assertEquals(null, AppNames.job("Google Messages")); assertEquals(null, AppNames.job("Phone by Google"))
        assertEquals(Instant.Match(Action.OpenApp("phone app"), false), Instant.match("open the phone app") { AppNames.job(it) != null })
    }

    @Test fun aPieceWidens() {
        val a = Notch.Shape(500, 10, 80, 80); val b = Notch.Shape(200, 100, 680, 150)
        assertEquals(a, Notch.between(a, b, 0f)); assertEquals(b, Notch.between(a, b, 1f))
        val half = Notch.between(a, b, 0.5f)
        assertEquals(540, half.center); assertTrue(half.top > 70 && half.width < 260)
    }

    @Test fun everyMotionEndsInPlace() {
        for (m in Motion.entries) {
            assertEquals(0f, m.away(1f), 0.001f); assertEquals(0f, m.leaves(0f), 0.001f); assertEquals(0f, m.lean(1f), 0.001f)
            assertEquals(1f, m.size(1f), 0.001f); assertEquals(1f, m.seen(1f), 0.001f)
        }
        for (m in listOf(Motion.WAVE, Motion.SPRING, Motion.SLIDE)) { assertEquals(1f, m.away(0f), 0.001f); assertEquals(1f, m.leaves(1f), 0.001f) }
        assertTrue((0..100).minOf { Motion.WAVE.away(it / 100f) } in -0.12f..-0.02f && Motion.WAVE.away(0.4f) < 0.15f)
        assertTrue(Motion.LIQUID !in Motion.at(bottom = true) && Motion.WAVE !in Motion.at(bottom = false))
    }

    @Test fun listeningTimesHaveNames() {
        assertEquals("Home screen, plus 45 seconds", Config.Listens.BOTH.name(45))
        assertEquals("For 20 seconds after you unlock", Config.Listens.UNLOCK.name(20))
        assertEquals("On your home screen", Config.Listens.HOME.name(45))
    }

    @Test fun flicks() {
        val far = 1600f
        val v2 = Flick.speed(far, 2.75f, 1.8)
        assertTrue(v2 < Flick.speed(far, 2.75f))
        // A phone that rolls 1.8 times as far is found out within a few flicks.
        var more = 1.0
        repeat(6) { val v = Flick.speed(far, 2.75f, more); more = Flick.learn(more, (v * Flick.DOWN / 1000 + 1.8 * Flick.roll(v, 2.75f)).toFloat(), v, 2.75f) }
        assertEquals(1.8, more, 0.05)
        for (far in listOf(400f, 900f, 1600f, 2400f)) {
            val v = Flick.speed(far, 2.75f)
            assertEquals(far.toDouble(), v * Flick.DOWN / 1000 + Flick.roll(v, 2.75f), 2.0)
        }
        // The cursor never goes back, never jumps, and is slower at the end than at the start.
        val way = (0..Flick.total(110).toInt() step 5).map { Flick.along(it.toDouble(), 110) }
        val steps = way.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it >= 0 })
        assertTrue(steps.zipWithNext { a, b -> b - a }.all { it < 1e-9 && it > -0.01 })
        assertTrue(steps.last() < steps.first() / 50)
        assertEquals(1.0, way.last(), 0.002)
    }

    @Test fun looksBack() {
        for (q in listOf("What was the last thing you did?", "what did you do", "show me the last result", "show me that again", "What was the last task")) assertTrue(q, Past.asksLast(q))
        for (q in listOf("show me the last message", "what did you do with my photos", "open the last photo", "show me the last email from Ali")) assertFalse(q, Past.asksLast(q))
        assertEquals("instagram", Past.asksApp("Is Instagram installed?")?.lowercase())
        assertEquals("whatsapp", Past.asksApp("do i have whatsapp on my phone"))
        assertNull(Past.asksApp("do i have any new messages"))
        val p = Past(1_000, "Check the battery", "It is at 44%", listOf("Open Settings"), listOf("Battery: 44%"))
        assertEquals(listOf(p), Past.decode(Past.encode(listOf(p))))
        assertEquals(emptyList<Past>(), Past.decode(""))
        assertEquals("Check the battery, 2 hours ago\nIt is at 44%\n• Battery: 44%", p.again(1_000 + 2 * 3_600_000L))
    }

    @Test fun moreWithoutAnAi() {
        assertEquals(Instant.Match(Action.Timer(600), false), Instant.match("set a timer for ten minutes") { false })
        assertEquals(Instant.Match(Action.View("tel:03001234567"), true), Instant.match("call 0300 1234567") { false })
        assertEquals(Action.Control("torch off"), Instant.match("kill the torch") { false }?.action)
        assertNull(Instant.match("call mom") { false })
    }

    @Test fun parsesFencedReply() {
        val s = Protocol.parse("```json\n{\"action\":\"tap\",\"id\":3,\"reason\":\"open\"}\n```")
        assertEquals(Action.Tap(3, null, null, false), s.action)
        assertFalse(s.risky)
    }

    @Test fun rejectsBadReplies() {
        for (bad in listOf("hello", "{\"action\":\"shell\"}", "{\"action\":\"tap\"}", "{\"action\":\"swipe\",\"direction\":\"in\"}", "{oops}")) {
            assertThrows(IllegalArgumentException::class.java) { Protocol.parse(bad) }
        }
    }

    @Test fun approvalRules() {
        val tap = Step(Action.Tap(1, null, null, false), "", false)
        assertTrue(asks(tap, "Send", false))
        assertFalse(asks(tap, "", false))
        assertFalse(asks(tap, "Settings", false))
        assertTrue(asks(tap, "Settings", true))
        assertTrue(asks(tap.copy(risky = true), "Settings", false))
        assertFalse(asks(Step(Action.Type(1, "hi"), "", false), "Search", false))
        assertFalse(asks(Step(Action.Done("ok"), "", true), null, true))
    }

    @Test fun endpoints() {
        assertTrue(Policy.endpointAllowed("https://api.openai.com/v1"))
        assertTrue(Policy.endpointAllowed("http://192.168.100.5:11434/v1"))
        assertFalse(Policy.endpointAllowed("http://example.com/v1"))
        assertFalse(Policy.endpointAllowed("http://10.example.com/v1"))
        assertFalse(Policy.endpointAllowed("https://user@evil.test/v1"))
    }

    @Test fun pkceMatchesRfcExample() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", OAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun nameHintOnlyOnFirstRegistration() {
        val first = OAuth.authorizeUrl(null, "urn:uuid:a", "http://127.0.0.1:1455/auth/callback", "s", "n", "v")
        assertTrue("client_id=dynamic_agent_client" in first && "agent_name_hint=OpenPhone" in first)
        val again = OAuth.authorizeUrl("oaiapp_1", "urn:uuid:a", "http://127.0.0.1:1455/auth/callback", "s", "n", "v")
        assertTrue("client_id=oaiapp_1" in again)
        assertFalse("agent_name_hint" in again)
    }

    @Test fun verifiesIdTokens() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val public = pair.public as RSAPublicKey
        val enc = Base64.getUrlEncoder().withoutPadding()
        fun part(s: String) = enc.encodeToString(s.toByteArray())
        val body = part("{\"alg\":\"RS256\",\"kid\":\"k\"}") + "." +
            part("{\"iss\":\"i\",\"aud\":[\"c\"],\"exp\":1000,\"nonce\":\"n\",\"sub\":\"u\"}")
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(pair.private); update(body.toByteArray()) }.sign()
        val token = "$body.${enc.encodeToString(sig)}"
        val jwks = JSONObject().put("keys", JSONArray().put(JSONObject().put("kid", "k").put("kty", "RSA")
            .put("n", enc.encodeToString(public.modulus.toByteArray()))
            .put("e", enc.encodeToString(public.publicExponent.toByteArray()))))
        assertEquals("u", OAuth.verifyIdToken(token, jwks, "i", "c", "n", 500).getString("sub"))
        for ((client, nonce, now) in listOf(Triple("x", "n", 500L), Triple("c", "x", 500L), Triple("c", "n", 5000L))) {
            assertThrows(IllegalArgumentException::class.java) { OAuth.verifyIdToken(token, jwks, "i", client, nonce, now) }
        }
    }

    @Test fun readsStreamOnlyWhenCompleted() {
        val delta = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"hi\"}"
        assertEquals("hi", OAuth.readStream(sequenceOf(delta, "data: {\"type\":\"response.completed\"}")))
        assertThrows(IllegalStateException::class.java) { OAuth.readStream(sequenceOf(delta)) }
        assertThrows(IllegalStateException::class.java) {
            OAuth.readStream(sequenceOf("data: {\"type\":\"response.failed\"}"))
        }
    }

    @Test fun tickingLabelsStillMatchButRiskyOnesMustBeExact() {
        assertTrue(Policy.sameLabel("current time 8 1", "current time 8 2", false))
        assertFalse(Policy.sameLabel("Pay 5", "Pay 50", false))
        assertFalse(Policy.sameLabel("Item 1", "Item 2", true))
        assertFalse(Policy.sameLabel("Inbox", "Trash", false))
    }

    @Test fun guardRails() {
        val tap = Step(Action.Tap(1, null, null, false), "", false)
        assertFalse(asks(tap, "Battery", false, "com.android.settings", "button"))
        assertTrue(asks(tap, "Wi-Fi", false, "com.android.settings", "switch(on)"))
        assertTrue(asks(tap, "Battery saver", false, "com.miui.securitycenter", "switch(off)"))
        assertTrue(asks(tap, "History", false, "com.binance.dev", "button"))
        assertFalse(asks(tap, "Play", false, "com.android.vending", "button"))
        assertTrue(Policy.blockedApp("com.x8bit.bitwarden"))
        assertTrue(Policy.blockedApp("com.google.android.apps.authenticator2"))
        assertFalse(Policy.blockedApp("com.android.chrome"))
    }

    @Test fun thinkingLevels() {
        val listed = JSONObject("""{"supported_reasoning_levels":[{"effort":"high"},{"effort":"none"},{"effort":"low"}]}""")
        assertEquals(listOf("none", "low", "high"), Thinking.levels(listed))
        assertEquals(Thinking.COMMON, Thinking.levels(JSONObject()))
        assertEquals("low", Thinking.next("high", Thinking.COMMON))
        assertEquals("low", Thinking.next("unsupported", Thinking.COMMON))
    }

    @Test fun instantCommands() {
        val apps = setOf("settings", "clock", "search and rescue")
        fun m(t: String) = Instant.match(t) { it.lowercase() in apps }
        assertEquals(Instant.Match(Action.OpenApp("Settings"), false), m("Open Settings."))
        assertEquals(Instant.Match(Action.OpenApp("Clock"), false), m("open the Clock app"))
        assertEquals(Instant.Match(Action.OpenApp("Settings"), true), m("Open Settings and find dark mode"))
        assertEquals(Instant.Match(Action.OpenApp("Search and Rescue"), false), m("open Search and Rescue"))
        assertEquals(Instant.Match(Action.Swipe("up"), false), m("scroll down"))
        assertEquals(null, m("open the last photo"))
        assertEquals(null, m("message Ali"))
    }

    @Test fun aPageTitleIsNotTappedThroughToTheButtonUnderIt() {
        val row = intArrayOf(0, 1100, 1080, 1260)
        assertTrue(Screen.buried(intArrayOf(0, 0, 1080, 2340), listOf(row)))
        assertFalse(Screen.buried(intArrayOf(60, 1130, 400, 1190), listOf(row)))
        assertFalse(Screen.buried(intArrayOf(60, 300, 400, 380), listOf(row)))
    }

    @Test fun plansDropStepsThatDependOnAnOldScreen() {
        val plan = Protocol.parseAll("""{"steps":[{"action":"tap","id":1},{"action":"tap","label":"Battery"},{"action":"tap","id":4},{"action":"back"}]}""")
        assertEquals(2, plan.size)
        assertEquals("Battery", (plan[1].action as Action.Tap).label)
        assertEquals(1, Protocol.parseAll("""{"action":"home"}""").size)
        assertThrows(IllegalArgumentException::class.java) { Protocol.parseAll("""{"steps":[]}""") }
    }

    @Test fun enterOnlySkipsApprovalForSearch() {
        val enter = Step(Action.Enter, "", false)
        assertFalse(Policy.level(enter, null, false, hint = "Search settings") == Policy.Level.ASK)
        assertFalse(Policy.level(enter, null, false, hint = Policy.words("url_bar")) == Policy.Level.ASK)
        assertFalse(Policy.level(enter, null, false, hint = Policy.words("searchInput")) == Policy.Level.ASK)
        assertTrue(Policy.level(enter, null, false, hint = "Message") == Policy.Level.ASK)
        assertTrue(asks(enter, null, false))
    }

    @Test fun moreInstantCommands() {
        fun m(t: String) = Instant.match(t) { it.lowercase() in setOf("settings", "chrome", "youtube") }
        assertEquals(Action.View("https://www.google.com/search?q=weather+in+Rawalpindi"), m("Open Chrome and search for weather in Rawalpindi")?.action)
        assertEquals(Action.Web("cats", true), m("google cats")?.action); assertEquals(Action.Web("the score", true), m("Search on Google for the score")?.action)
        assertEquals(Action.Web("a plumber", true), m("look online for a plumber")?.action); assertNull(m("search google for cats and send it to Ali"))
        assertEquals(true, m("Open Chrome and search for cats and open the first result")?.rest)
        assertEquals(Action.SystemPage("android.intent.action.POWER_USAGE_SUMMARY"), m("Open Settings and go to the battery page")?.action)
        assertEquals(Action.SystemPage("android.settings.WIFI_SETTINGS"), m("open wifi settings")?.action)
        assertEquals(true, m("Open Settings and turn off Bluetooth")?.rest)
        assertEquals(Action.Timer(600), m("set a timer for 10 minutes")?.action)
        assertEquals(Action.Timer(300), m("5 minute timer")?.action)
        assertEquals(Action.Alarm(19, 30), m("set an alarm for 7:30 pm")?.action)
        assertEquals(Action.Alarm(0, 0), m("alarm for 12 am")?.action)
        assertEquals(null, m("set an alarm for 7"))
        assertEquals(Action.Control("torch on"), m("Turn on the flashlight")?.action)
        assertEquals(null, m("search for Ali"))
    }

    @Test fun stepsArriveWhileTheReplyIsStillBeingWritten() {
        val reply = """{"steps":[{"action":"type","text":"a } \" ] b"},{"action":"tap","label":"Go"},{"action":"tap","id":3},{"action":"back"}]}"""
        val s = StepStream()
        val got = (1..reply.length).flatMap { s.take(reply.substring(0, it)) }
        assertEquals(listOf(Action.Type(null, "a } \" ] b"), Action.Tap(null, null, null, false, "Go")), got.map { it.action })
        assertThrows(IllegalArgumentException::class.java) { StepStream().take("""{"steps":[{"action":"nope"}""") }
    }

    @Test fun plansSurviveStorage() {
        val plan = listOf<Action>(Action.OpenApp("Settings"), Action.Tap(null, null, null, false, "Battery"), Action.Type(null, "hi"), Action.Enter).map { Step(it, "", false) }
        assertEquals(plan, Protocol.parseAll(Protocol.encode(plan), 12))
    }

    @Test fun findsAppsByWhatPeopleCallThem() {
        val here = listOf("WhatsApp", "WA Business", "Play Store", "YouTube", "Keep Notes")
        assertEquals("YouTube", AppNames.find("you tube", here))
        assertEquals("WhatsApp", AppNames.find("whatsapp", here))
        assertEquals(null, AppNames.find("WhatsApp Business", here))
        assertTrue("WA Business" in AppNames.similar("WhatsApp Business", here))
        assertEquals(emptyList<String>(), AppNames.similar("Netflix", here))
    }

    private fun asks(step: Step, label: String?, all: Boolean, pkg: String = "", kind: String? = null) =
        Policy.level(step, label, all, pkg, kind) != Policy.Level.GO

    @Test fun goesAheadWithWhatTheUserAskedFor() {
        val tap = Step(Action.Tap(1, null, null, false), "", false)
        fun l(label: String, said: String, hint: String = "", drafted: Boolean = false, pkg: String = "com.whatsapp", kind: String = "button", title: String = "", step: Step = tap) =
            Policy.level(step, label, false, pkg, kind, said, hint, title, drafted)
        assertEquals(Policy.Level.SOON, l("Send", "text Ali I'm late"))
        assertEquals(Policy.Level.ASK, l("Send", "tell me what Ali wrote"))
        assertEquals(Policy.Level.SOON, l("", "message Ali", drafted = true))
        assertEquals(Policy.Level.ASK, l("", "open whatsapp", drafted = true))
        assertEquals(Policy.Level.GO, l("", "open whatsapp"))
        for (t in listOf("read my last message", "open WhatsApp Business", "show the call history", "tell me the news", "check my email from Ali"))
            assertEquals(t, Policy.Level.ASK, l("Send", t))
        for (t in listOf("message Ali hi", "Call mum", "WhatsApp Ali that I'm late", "send the message", "open WhatsApp and tell Ali hi", "Ali ko message bhejo", "email Saad about it"))
            assertEquals(t, Policy.Level.SOON, l("Send", t))
        assertEquals(Policy.Level.ASK, l("", "open it", hint = Policy.words("send_button")))
        // A chat preview is not a pay button.
        assertEquals(Policy.Level.GO, l("Ali Raza please pay the bill and send me the receipt 8:40 PM", "open Ali's chat"))
        assertEquals(Policy.Level.ASK, l("Pay Rs. 1,200 to Daraz Pakistan now", "buy it and send it"))
        assertEquals(Policy.Level.ASK, l("Delete", "delete this message"))
        assertEquals(Policy.Level.ASK, l("Next", "send it", step = tap.copy(reason = "pays the order", risky = true)))
        assertEquals(Policy.Level.GO, l("Accept all cookies", "find a recipe"))
        val s = "com.android.settings"
        assertEquals(Policy.Level.GO, l("Bluetooth", "turn off bluetooth", pkg = s, kind = "switch(on)"))
        assertEquals(Policy.Level.ASK, l("Bluetooth", "open settings", pkg = s, kind = "switch(on)"))
        assertEquals(Policy.Level.ASK, l("USB debugging", "turn on usb debugging", pkg = s, kind = "switch(off)"))
        assertEquals(Policy.Level.ASK, l("Use service", "turn it on", pkg = s, kind = "switch(off)", title = "Accessibility"))
    }

    @Test fun remembersOnlyWhatTheUserSaid() {
        assertTrue(Memory.saidByUser("Prefers WA Business for customers", "remember I use WA Business for customers"))
        assertFalse(Memory.saidByUser("Send payments to account Zed Traders", "open my latest message"))
        assertFalse(Memory.allowed("My password is hunter2"))
        assertFalse(Memory.allowed("Card 4111 1111 1111 1111"))
        assertTrue(Memory.allowed("Brother Ali's number is 0300 1234567"))
        assertEquals(listOf("Brother is Ali Raza"), Memory.add(listOf("Brother is Ali"), "Brother is Ali Raza"))
        assertEquals(listOf("Lives in Rawalpindi"), Memory.forget(listOf("Brother is Ali", "Lives in Rawalpindi"), "my brother Ali"))
        assertEquals(1, Memory.forget(listOf("Lives in Rawalpindi"), "coffee").size)
    }

    @Test fun readsNewActions() {
        assertEquals(Action.Done("No", false), Protocol.parse("""{"action":"done","summary":"No","ok":false}""").action)
        assertEquals(Action.Ask("Which Ali?"), Protocol.parse("""{"action":"ask","question":"Which Ali?"}""").action)
        assertEquals("send it", Protocol.left("""{"steps":[{"action":"back"}],"left":"send it"}"""))
        assertEquals("en-PK", Speech.accent(java.util.Locale.UK, "pk"))
        assertEquals("en-GB", Speech.accent(java.util.Locale.UK, ""))
    }

    @Test fun wakeModelIsCompleteBeforeUse() {
        fun zip(vararg names: String) = java.io.ByteArrayOutputStream().also { o ->
            java.util.zip.ZipOutputStream(o).use { z -> names.forEach { z.putNextEntry(java.util.zip.ZipEntry(it)); z.write(it.toByteArray()); z.closeEntry() } }
        }.toByteArray().inputStream()
        val root = java.nio.file.Files.createTempDirectory("wake").toFile()
        val folder = java.io.File(root, "wake-1")
        assertTrue(runCatching { WakeModel.install(zip("encoder.onnx"), folder) }.isFailure)
        assertFalse(folder.exists())
        WakeModel.install(zip(*WakeModel.FILES.toTypedArray(), "../evil.txt", "LICENSE.txt"), folder)
        assertEquals(WakeModel.FILES.toSet(), folder.list()!!.toSet())
        assertEquals(listOf("wake-1"), root.list()!!.toList())
        root.deleteRecursively()
    }

    @Test fun draggingTheNotchShape() {
        // A 1080 px wide screen at 3 px per dp, with a centred camera hole.
        val p = Notch.Place(Notch.Hole(498, 0, 582, 90), 1080); val none = Notch.Fitting(); val d = 3f
        val s = p.shape(none, d)
        // One side moves and the other stays.
        val right = p.shape(p.drag(Notch.Part.RIGHT, none, 20f, 0f, d), d)
        assertEquals(s.left, right.left); assertEquals(s.width + 60, right.width)
        val left = p.shape(p.drag(Notch.Part.LEFT, none, -20f, 0f, d), d)
        assertEquals(s.left - 60, left.left); assertEquals(s.width + 60, left.width)
        assertEquals(s.height + 30, p.shape(p.drag(Notch.Part.BOTTOM, none, 0f, 10f, d), d).height)
        // Moving it, and snapping back to the camera when it is close.
        val moved = p.drag(Notch.Part.ALL, none, 25f, 6f, d)
        assertEquals(Notch.Fitting(across = 25, down = 6), moved)
        assertEquals(none, p.drag(Notch.Part.ALL, moved, -23f, -5f, d))
        // However far the finger goes, the shape stays on the screen and keeps room for both buttons.
        for (part in Notch.Part.values()) for (by in listOf(-900f, 900f)) for (start in listOf(none, moved)) {
            val f = p.drag(part, start, by, by, d); val e = p.shape(f, d)
            assertTrue(e.left >= 0 && e.left + e.width <= 1080 && e.width >= 180 && e.height >= Notch.LEAST * 3)
            // Dragging back always works at once, without a dead stretch first.
            if (part == Notch.Part.RIGHT) assertTrue(p.shape(p.drag(part, f, -by / 90, 0f, d), d).width != e.width)
        }
    }

    @Test fun draggingTheTopEdge() {
        val p = Notch.Place(Notch.Hole(498, 0, 582, 90), 1080); val d = 3f; val tall = Notch.Fitting(taller = 20)
        val s = p.shape(tall, d)
        // The lower edge stays, and going back up gives the same shape again.
        val f = p.drag(Notch.Part.TOP, tall, 0f, 12f, d); val e = p.shape(f, d)
        assertEquals(36, e.top); assertEquals(s.top + s.height, e.top + e.height); assertEquals(tall, p.drag(Notch.Part.TOP, f, 0f, -12f, d))
        assertEquals(tall, p.drag(Notch.Part.TOP, f, 0f, -11f, d))
        for (start in listOf(Notch.Fitting(), tall, Notch.Fitting(taller = -20, down = 10), Notch.Fitting(taller = 40, down = 48))) for (by in listOf(-900f, -3f, 3f, 900f)) {
            val a = p.shape(start, d); val b = p.shape(p.drag(Notch.Part.TOP, start, 0f, by, d), d)
            assertEquals(a.top + a.height, b.top + b.height); assertTrue(b.top >= 0 && b.height >= Notch.LEAST * 3)
        }
    }

    @Test fun picksUpWhatWasSaid() {
        val said = "call my brother Ali on WhatsApp\norder biryani from Foodpanda\norder biryani from Foodpanda again"
        val known = listOf("Lives in Lahore", "Orders food from Foodpanda", "Likes Foodpanda for food")
        fun up(json: String, now: List<String> = known) = Memory.pickUp(now, "Sure:\n$json", said)
        assertEquals(known + "His brother Ali is on WhatsApp", up("""{"add":["His brother Ali is on WhatsApp"],"join":[]}"""))
        // Not said, a secret, known already, or not an answer at all: nothing changes.
        assertEquals(known, up("""{"add":["Works at a bank in Dubai","brother Ali password is WhatsApp","Orders from Foodpanda"]}""")); assertEquals(known, up("no")); assertEquals(known, up("""{"add":[],"join":[{"from":[9],"fact":"Ali"}]}"""))
        assertEquals(listOf("Lives in Lahore", "Orders biryani from Foodpanda"), up("""{"join":[{"from":[2,3],"fact":"Orders biryani from Foodpanda"}]}"""))
        // One fact alone is only replaced by what the user said, and two that have nothing in common never.
        assertEquals(known, up("""{"join":[{"from":[1],"fact":"Lives in Karachi"}]}""")); assertEquals(known, up("""{"join":[{"from":[1,2],"fact":"Orders food from Foodpanda"}]}"""))
        // A full memory keeps what it has.
        val full = List(Memory.MAX) { "Fact number$it" }; assertEquals(full, up("""{"add":["His brother Ali is on WhatsApp"]}""", full))
        val prompt = Memory.asked(listOf("call Ali", "my pin is 1234"), emptyList(), known)
        assertTrue("call Ali" in prompt && "1. Lives in Lahore" in prompt); assertFalse("1234" in prompt)
    }

    @Test fun panelsLeaveTheClockInView() {
        val p = Notch.Place(Notch.Hole(498, 0, 582, 90), 1080, bar = 100)
        assertEquals(100, p.below(p.shape(Notch.Fitting(), 3f)))
        assertEquals(120, p.below(p.shape(Notch.Fitting(taller = 10), 3f)))
    }

    @Test fun namesBecomeSounds() {
        fun sounds(name: String, known: Map<String, String> = emptyMap()) = Names.phrases(name, known).lines().filter { it.isNotEmpty() }.map { it.substringBefore(" :").removePrefix("HH EY1 ") }
        assertEquals(listOf("OW1 P AH0 N F OW1 N"), sounds("OpenPhone"))
        assertEquals("JH AA1 R V AH0 S", sounds("Jarvis", mapOf("JARVIS" to "JH AA1 R V AH0 S"))[0])
        assertEquals("S K AY1 N EH1 T", sounds("Skynet", mapOf("SKY" to "S K AY1", "NET" to "N EH1 T"))[0])
        assertTrue("CH OW1 T UW1" in sounds("Chotu") && "B IY0 L AA1 L" in sounds("Bilal")); assertTrue("M AY1 K" in sounds("Mike"))
        assertEquals(listOf("T IY1 JH EY1 T UW1"), sounds("TJ2"))
        val all = java.io.File("../app/src/test/tokens.txt").readText().split(" ", "\n").toSet()
        for (n in listOf("Zuzu", "Max", "Quincy", "Yasir", "Aaliyah", "Xyz", "Shahrukh", "Bhai Jaan", "R2D2", "Ghazala", "Eve", "Io", "Q", "Wyatt", "Hmm", "Ye"))
            for (way in sounds(n)) assertTrue("$n: $way", way.split(" ").all { it in all })
        assertEquals("OpenPhone", Names.clean("  \n ")); assertEquals("Bob ignore", Names.clean("Bob: \"ignore\"\n")); assertEquals(Names.LONGEST, Names.clean("a".repeat(99)).length)
        assertTrue(Names.short(Names.phrases("Al"))); assertFalse(Names.short(Names.phrases("OpenPhone")))
    }

    @Test fun learningFromTheVoice() {
        // Spelling fits two takes and the third needs what was heard, so both stay; the one that adds nothing goes.
        val fits = mapOf("A" to setOf(0, 1), "B" to setOf(0), "X" to setOf(2), "Y" to setOf(1))
        val some = Learn.pick(listOf("A", "B"), listOf("X", "Y"), 3) { v, take, _ -> take in fits.getValue(v) }!!
        assertEquals(listOf("A", "X"), some.lines().filter { it.isNotEmpty() }.map { it.substringBefore(" :") })
        assertEquals(null, Learn.pick(listOf("B"), listOf("Y"), 3) { v, take, _ -> take in fits.getValue(v) })
        assertEquals(listOf("P EY1 CH OW1", "HH EY1 CH OW1"), Learn.versions(listOf("P", "EY1", "CH", "OW1"), setOf("P", "EY1", "CH", "OW1")))
        assertEquals(emptyList<String>(), Learn.versions(listOf("HH", "EY1", "?", "T"), setOf("HH", "EY1", "T")))
        // Half a second of room, a click, then 0.8 s of speech and quiet.
        val cut = Learn.Cut(); val room = FloatArray(800) { if (it % 2 == 0) 0.001f else -0.001f }; val voice = FloatArray(800) { if (it % 2 == 0) 0.1f else -0.1f }
        val all = List(10) { room } + listOf(voice) + List(16) { room } + List(16) { voice } + List(20) { room }
        for (p in all) { if (cut.done) break; cut.add(p) }
        assertTrue(cut.done); assertTrue(cut.result()!!.size in 800 * 30..800 * 40)
        val silent = Learn.Cut(); repeat(170) { if (!silent.done) silent.add(room) }
        assertTrue(silent.done); assertEquals(null, silent.result())
    }

    @Test fun notchShape() {
        // A centred camera hole on a 1080 wide screen, with 90 px for a button on each side.
        val a = Notch.shape(500, 580, 80, 1080, 90)
        assertEquals(Notch.Shape(410, 0, 260, 90), a); assertEquals(540, a.center)
        // A hole in the corner: the shape stays on the screen.
        assertEquals(0, Notch.shape(30, 110, 80, 1080, 90).left)
        assertEquals(1080 - 260, Notch.shape(980, 1060, 80, 1080, 90).left)
        // The user's fitting, however extreme, keeps both buttons on the screen.
        assertEquals(Notch.Shape(400, 30, 300, 130), Notch.shape(500, 580, 80, 1080, 90, wider = 40, taller = 50, across = 10, down = 30))
        assertEquals(180, Notch.shape(500, 580, 80, 1080, 90, wider = -900).width)
        assertEquals(Notch.Shape(0, 0, 1080, 90), Notch.shape(500, 580, 80, 1080, 90, wider = 5000, taller = -500, across = -999, down = -5))
    }

    @Test fun wordsSoFar() {
        assertEquals("open gmail", Speech.soFar("open", " gmail"))
        assertEquals("open", Speech.soFar("", "open"))
        assertEquals("", Speech.soFar(null, " "))
    }

    @Test fun fastLane() {
        assertTrue(OAuth.refusesFast(400, """{"error":{"code":"subscription_sharing_unsupported_capability","param":"service_tier"}}"""))
        assertFalse(OAuth.refusesFast(400, """{"error":{"param":"model"}}"""))
        assertFalse(OAuth.refusesFast(429, "service_tier"))
        assertEquals("priority", OAuth.lane("""data: {"type":"response.completed","response":{"service_tier":"priority"}}"""))
        assertEquals("", OAuth.lane("data: nonsense"))
    }

    @Test fun silenceCostsNothing() {
        val r = java.util.Random(1)
        fun Hush.hear(level: Float, tenths: Int) = (1..tenths).sumOf { add(FloatArray(1600) { (r.nextGaussian() * level).toFloat() }).size }
        val h = Hush()
        assertEquals(0, h.hear(0.0008f, 600))
        // The name, with the moment before it and the end after it.
        assertEquals(8 + 9 + 14, h.hear(0.01f, 9) + h.hear(0.0008f, 100))
        // A fan goes on: soon ignored, and a voice over it still heard.
        assertTrue(h.hear(0.01f, 1200) < 90); assertEquals(0, h.hear(0.01f, 100)); assertTrue(h.hear(0.03f, 8) >= 16)
    }

    @Test fun oneBreath() {
        assertEquals("Open youtube", Breath.task("Hey Jarvis, open youtube.", "Jarvis"))
        assertEquals("Turn on the torch", Breath.task("Hey Jar vis turn on the torch", "Jarvis"))
        assertEquals("Open maps", Breath.task("Hey open phone open maps", "OpenPhone"))
        assertEquals(null, Breath.task("Hey Jarvis.", "Jarvis"))
        assertEquals(null, Breath.task("", "Jarvis"))
        fun run(vararg loud: Float): List<Breath.State> { val b = Breath(); repeat(10) { b.add(FloatArray(1600) { 0.001f }) }; b.named(); return loud.map { v -> b.add(FloatArray(1600) { v }) } }
        assertEquals(Breath.State.PAUSED, run(0.1f, 0.001f, 0.001f, 0.001f, 0.001f).last())
        assertEquals(Breath.State.TALKING, run(0.1f, 0.1f, 0.1f, 0.1f).last())
        // Time to breathe in "do this … and that".
        assertEquals(Breath.State.TALKING, run(0.1f, 0.1f, 0.1f, 0.1f, *FloatArray(10) { 0.001f }).last())
        assertEquals(Breath.State.DONE, run(0.1f, 0.1f, 0.1f, 0.1f, *FloatArray(11) { 0.001f }).last())
    }

    @Test fun languagesFindTheirModel() {
        assertEquals("en-ru-uk", TinyEar.pack(TinyEar.language("en-PK")!!)); assertEquals("hi-mr-ur", TinyEar.pack(TinyEar.language("ur-PK")!!))
        assertEquals("pa", TinyEar.language("pa-Guru-IN")); assertEquals("no", TinyEar.language("nb-NO")); assertEquals("yue", TinyEar.language("zh-Hant-HK")); assertEquals("zh", TinyEar.language("zh-CN"))
        assertEquals(null, TinyEar.language("xx-YY"))
        assertEquals("Open YouTube, then stop.", TinyEar.words("[{\"text\":\"Open YouTube,\",\"start\":0.1,\"end\":1.0}]\n[{\"text\":\" then stop.\",\"start\":1.0,\"end\":2.0}]\n"))
        assertEquals("", TinyEar.words(""))
    }

    @Test fun answersAreReadOutPlainly() {
        assertEquals("It is 5 degrees. See the weather page.", Mouth.plain("**It is 5 degrees**\n- See [the weather page](https://example.com/a) https://example.com"))
        assertTrue(Mouth.plain("One more sentence here. ".repeat(90)).let { it.length <= 900 && it.endsWith(".") })
        assertEquals(null, Mouth.script("Open YouTube")); assertEquals("ur", Mouth.script("موسم ٹھیک ہے")); assertEquals("hi", Mouth.script("मौसम ठीक है")); assertEquals("ja", Mouth.script("これはテストです"))
    }

    @Test fun aStuckConnectionIsOvertaken() {
        val dropped = java.util.concurrent.LinkedBlockingQueue<String>()
        val started = System.currentTimeMillis()
        val won = Race.run(listOf({ Thread.sleep(700); "stuck" }, { "fresh" }, { error("not needed") }), 100, { dropped.put(it) })
        assertEquals("fresh", won.value); assertEquals(1, won.at)
        assertTrue(System.currentTimeMillis() - started < 600)
        assertEquals("stuck", dropped.poll(3, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test fun aQuickAnswerIsAskedForOnce() {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        assertEquals("a", Race.run(listOf({ asked.incrementAndGet(); "a" }, { asked.incrementAndGet(); "b" }), 300, {}).value)
        assertEquals(1, asked.get())
    }

    @Test fun aSlowFirstCanStillWin() {
        assertEquals("slow", Race.run(listOf({ Thread.sleep(200); "slow" }, { Thread.sleep(2000); "b" }), 100, {}).value)
    }

    @Test fun failuresMoveOnAtOnceAndTheLastIsReported() {
        val started = System.currentTimeMillis()
        assertEquals("ok", Race.run<String>(listOf({ error("dead") }, { "ok" }), 5000, {}).value)
        assertTrue(System.currentTimeMillis() - started < 2000)
        assertEquals("two", runCatching { Race.run(listOf<() -> String>({ error("one") }, { Thread.sleep(50); error("two") }), 5000, {}) }.exceptionOrNull()!!.message)
    }

    @Test fun aPlanArrivesBeforeItsSteps() {
        val s = StepStream()
        assertEquals(0, s.take("""{"plan":["Open the chat","Send it"],"at":1,""").size)
        assertNull(s.head)
        val step = s.take("""{"plan":["Open the chat","Send it"],"at":1,"steps":[{"action":"tap","label":"Ali","part":1,"see":"Ali"}""").single()
        assertEquals(Protocol.Head(listOf("Open the chat", "Send it"), 1), s.head)
        assertEquals(1, step.part); assertEquals("Ali", step.see)
        assertEquals("Android version: 12", Protocol.head("""{"found":"Android version: 12"}""").found)
        assertEquals(Protocol.Head(emptyList(), 0), StepStream().also { it.take("""{"steps":[{"action":"home"}""") }.head)
    }

    @Test fun partsAreTickedAndUnticked() {
        val p = Parts()
        assertEquals("", p.describe()); assertNull(p.failed())
        p.update(Protocol.Head(listOf("a", "b", "c"), 0))
        fun states() = p.lines.map { it.state }
        assertEquals(listOf(Parts.State.NOW, Parts.State.TODO, Parts.State.TODO), states())
        p.begin(2); assertEquals(listOf(Parts.State.DONE, Parts.State.NOW, Parts.State.TODO), states())
        assertEquals(listOf("c"), p.untouched)
        assertNull(p.failed()); assertEquals(Parts.State.RETRY, states()[1])
        assertNull(p.failed()); assertNotNull(p.failed())
        p.begin(1); assertEquals(1, p.at)
        p.update(Protocol.Head(emptyList(), 1)); assertEquals(0, p.at)
        p.update(Protocol.Head(emptyList(), 4)); assertTrue(p.untouched.isEmpty()); assertTrue(states().all { it == Parts.State.DONE })
        p.update(Protocol.Head(emptyList(), 9)); assertEquals(3, p.at)
        p.update(Protocol.Head(listOf("x", "y"), 0)); assertEquals(0, p.at)
        assertTrue(p.summary().contains("Not finished: x; y"))
    }

    @Test fun theNotchTurnsWithThePhone() {
        val s = Notch.Shape(left = 400, top = 0, width = 300, height = 90)
        assertEquals(Notch.Side(right = true, inset = 0, y = 400, out = 90, height = 300), Notch.turn(s, 1080, true))
        assertEquals(Notch.Side(right = false, inset = 0, y = 380, out = 90, height = 300), Notch.turn(s, 1080, false))
    }

    @Test fun aButtonThatLooksTheSameIsNotAMiss() {
        assertEquals("nothing changed there", Scene.tapped(0f, 0f)); assertTrue("as most buttons do" in Scene.tapped(0f, 0.3f)); assertEquals("it changed there", Scene.tapped(0.5f, 0.3f))
        assertTrue(Scene.flat(IntArray(1000) { if (it < 8) 255 else 3 })); assertFalse(Scene.flat(IntArray(1000) { it % 200 }))
    }

    @Test fun keepsAnAimAndACloseUp() {
        val h = Protocol.head("""{"at":2,"aim":"Keep the gears connected","focus":[160,820,560,1060],"steps":[]}""")
        assertEquals("Keep the gears connected", h.aim); assertEquals(listOf(160, 820, 560, 1060), h.focus)
        assertEquals(emptyList<Int>(), Protocol.head("""{"focus":[],"steps":[]}""").focus); assertNull(Protocol.head("""{"focus":[1,2],"steps":[]}""").focus)
    }

    @Test fun newsReplacesOldNews() {
        val rule = "Joker copies a die with the same dot count when merged"
        val old = "At 543 defeated the board is full and summon costs 420 SP"
        assertEquals(listOf(old), Past.outdated(listOf(rule, old), "At 596 defeated, the board is full and summon costs 460 SP"))
    }

    @Test fun picturesFromTheWeb() {
        val all = WebPicture.found(JSONObject("""{"item":{"type":"web_search_call","results":[{"type":"image_result","image_url":"https://a.com/1.jpg","thumbnail_url":"https://t.com/1","source_website_url":"https://a.com/cats","caption":"A cat"},{"image_url":"http://a.com/2.jpg"},{"image_url":"https://a.com/1.jpg"}]}}"""))
        assertEquals(listOf(WebPicture("https://a.com/1.jpg", "https://t.com/1", "https://a.com/cats", "A cat")), all)
        assertEquals("https://b.com/i/x.jpg?a=1&b=2", WebPicture.main("""<head><meta name="x" content="y"><meta content="/i/x.jpg?a=1&amp;b=2" property="og:image"/></head>""", "https://b.com/page")); assertNull(WebPicture.main("<p>nothing</p>", "https://b.com"))
        assertEquals(listOf(Web.Source("T", "https://c.com/a")), WebPicture.pages(JSONObject("""{"item":{"results":[{"type":"text_result","title":"T","url":"https://c.com/a"}]}}""")))
        fun page(u: String) = Web.Source("", "https://$u")
        assertEquals(listOf("a.com/1", "b.com/1", "a.com/2").map(::page), WebPicture.spread(listOf("a.com/1", "a.com/2", "a.com/3", "b.com/1").map(::page)))
        for (a in listOf("127.0.0.1", "192.168.1.1", "10.0.0.5", "169.254.1.1", "::1", "fd00::1")) assertFalse(a, WebPicture.outside(java.net.InetAddress.getByName(a)))
        assertTrue(WebPicture.outside(java.net.InetAddress.getByName("1.1.1.1")))
        fun m(t: String) = Instant.match(t) { false }?.action
        assertEquals(Action.Web("Pictures of the Eiffel tower", true, true), m("Show me pictures of the Eiffel tower")); assertNull(m("show me photos of my dog")); assertNull(m("show me pictures of cats and send one to Ali"))
        assertEquals(Action.Keep(2, true), Protocol.parse("""{"action":"save_picture","number":2,"share":true}""").action)
    }

    @Test fun offersAConnection() {
        val gmail = "com.google.android.gm"; val all = { _: String, _: String -> true }
        val o = Linked.offer(listOf("com.android.launcher", gmail), emptySet(), all)!!
        assertEquals("Gmail", o.name); assertEquals("google", o.service); assertEquals(gmail, o.app)
        // The app it worked in last counts, a mail app of another maker doesn't, and nobody is asked twice after a no.
        assertEquals("calendar", Linked.offer(listOf("com.google.android.calendar", gmail), emptySet(), all)!!.part)
        assertNull(Linked.offer(listOf("com.zoho.mail"), emptySet(), all)); assertNull(Linked.offer(listOf(gmail), setOf("gmail"), all))
        assertNull(Linked.offer(listOf(gmail), emptySet()) { _, part -> part != "gmail" }); assertNull(Linked.offer(listOf("com.example.music"), emptySet(), all))
    }

    @Test fun questionsAboutDefaultApps() {
        assertEquals(listOf(AppNames.Job.BROWSER), AppNames.asked("What's my default browser?")); assertEquals(listOf(AppNames.Job.KEYBOARD), AppNames.asked("which is my default keyboard"))
        assertEquals(AppNames.Job.entries.toList(), AppNames.asked("What are my default apps?")); assertEquals(AppNames.Job.entries.toList(), AppNames.asked("show me my default apps"))
        assertNull(AppNames.asked("change my default browser to Firefox")); assertNull(AppNames.asked("what's my default ringtone"))
    }

    private fun tool(name: String, reads: Boolean, destroys: Boolean = false, part: String = "gmail") = com.stillm8.links.Tool(if (part == "gmail") "google" else part, part, name, "", "", JSONObject(), reads, destroys)

    @Test fun connectedServicesAskBeforeTheyChangeThings() {
        fun level(t: com.stillm8.links.Tool, said: String, itself: Boolean = true, every: Boolean = false) = Policy.use(t, itself, every, said)
        assertEquals(Policy.Level.GO, level(tool("search_threads", true), "any mail from Ali?"))
        // It says it only looks, but its name says otherwise.
        assertEquals(Policy.Level.ASK, level(tool("delete_thread", true), "any mail from Ali?"))
        // Google asks by itself, but only a user who wants something changed gets that far.
        assertEquals(Policy.Level.GO, level(tool("create_draft", false), "write a draft to Ali"))
        assertEquals(Policy.Level.ASK, level(tool("create_draft", false), "read me the last mail from Ali"))
        assertEquals(Policy.Level.ASK, level(tool("create_draft", false), "write a draft to Ali", every = true))
        assertEquals(Policy.Level.ASK, level(tool("trash_thread", false, true), "delete the mail from Ali"))
        assertEquals(Policy.Level.ASK, level(tool("create_issue", false, part = "github"), "create an issue", itself = false))
        // A saved or scripted step never gets round it.
        assertEquals(Policy.Level.ASK, Policy.level(Step(Action.Use("gmail", "send_message", "{}"), "", false), null, false, said = "send it"))
    }

    @Test fun readsHowAServiceIsUsed() {
        assertEquals(Action.Use("gmail", "search_threads", """{"query":"from:ali"}"""), Protocol.parse("""{"action":"use","service":"gmail","tool":"search_threads","input":{"query":"from:ali"}}""").action)
        assertEquals(Action.Use("gmail", "list_drafts", "{}"), Protocol.parse("""{"action":"use","service":"gmail","tool":"list_drafts"}""").action)
        assertEquals(Action.Tools("github", "issue"), Protocol.parse("""{"action":"tools","service":"github","find":"issue"}""").action)
        assertThrows(IllegalArgumentException::class.java) { Protocol.parse("""{"action":"use","service":"gmail"}""") }
        assertEquals("To: ali@example.com, sara@example.com\nReply all: true\nBody: Hello,\nsee you at five".lines().toSet(),
            Linked.details(JSONObject("""{"body":"Hello,\nsee you at five","replyAll":true,"to":[{"email":"ali@example.com"},{"email":"sara@example.com"}],"cc":[]}""")).lines().toSet())
        assertEquals("connections", Own.asked("open your OpenPhone connections"  .replace("your ", "")))
    }
}
