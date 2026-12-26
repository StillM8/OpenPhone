package com.stillm8.openphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertTrue(Policy.needsApproval(Step(Action.Type(1, "hi"), "", false), "Search", false))
        assertFalse(Policy.needsApproval(Step(Action.Done("ok"), "", true), null, true))
    }

    @Test fun endpoints() {
        assertTrue(Policy.endpointAllowed("https://api.openai.com/v1"))
        assertTrue(Policy.endpointAllowed("http://192.168.100.5:11434/v1"))
        assertFalse(Policy.endpointAllowed("http://example.com/v1"))
        assertFalse(Policy.endpointAllowed("http://10.example.com/v1"))
        assertFalse(Policy.endpointAllowed("https://user@evil.test/v1"))
    }
}
