package com.stillm8.openphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(Policy.needsApproval(tap, "Send", false))
        assertTrue(Policy.needsApproval(tap, "", false))
        assertFalse(Policy.needsApproval(tap, "Settings", false))
        assertTrue(Policy.needsApproval(tap, "Settings", true))
        assertTrue(Policy.needsApproval(tap.copy(risky = true), "Settings", false))
        assertFalse(Policy.needsApproval(Step(Action.Type(1, "hi"), "", false), "Search", false))
        assertFalse(Policy.needsApproval(Step(Action.Done("ok"), "", true), null, true))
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
        assertFalse(Policy.needsApproval(tap, "Battery", false, "com.android.settings", "button"))
        assertTrue(Policy.needsApproval(tap, "Wi-Fi", false, "com.android.settings", "switch(on)"))
        assertTrue(Policy.needsApproval(tap, "Battery saver", false, "com.miui.securitycenter", "switch(off)"))
        assertTrue(Policy.needsApproval(tap, "History", false, "com.binance.dev", "button"))
        assertFalse(Policy.needsApproval(tap, "Play", false, "com.android.vending", "button"))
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

    @Test fun plansDropStepsThatDependOnAnOldScreen() {
        val plan = Protocol.parseAll("""{"steps":[{"action":"tap","id":1},{"action":"tap","label":"Battery"},{"action":"tap","id":4},{"action":"back"}]}""")
        assertEquals(2, plan.size)
        assertEquals("Battery", (plan[1].action as Action.Tap).label)
        assertEquals(1, Protocol.parseAll("""{"action":"home"}""").size)
        assertThrows(IllegalArgumentException::class.java) { Protocol.parseAll("""{"steps":[]}""") }
    }

    @Test fun enterOnlySkipsApprovalForSearch() {
        val enter = Step(Action.Enter, "", false)
        assertFalse(Policy.needsApproval(enter, "Search settings", false))
        assertFalse(Policy.needsApproval(enter, Policy.words("url_bar"), false))
        assertFalse(Policy.needsApproval(enter, Policy.words("searchInput"), false))
        assertTrue(Policy.needsApproval(enter, "Message", false))
        assertTrue(Policy.needsApproval(enter, null, false))
    }

    @Test fun moreInstantCommands() {
        fun m(t: String) = Instant.match(t) { it.lowercase() in setOf("settings", "chrome", "youtube") }
        assertEquals(Action.View("https://www.google.com/search?q=weather+in+Rawalpindi"), m("Open Chrome and search for weather in Rawalpindi")?.action)
        assertEquals(Action.View("https://www.google.com/search?q=cats"), m("google cats")?.action)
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
}
