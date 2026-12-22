package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's side of smart defaults; the rule itself is checked in SharedRulesTest. */
class IntakeTest {
    private val rules = IntakeRules()
    private val entry = LinkLook.Entry(1, "https://v.example/1", "One", 60.0)

    @Test
    fun whatALookStarts() {
        assertTrue(Intake.starts(LinkLook.File("a.pdf", "application/pdf", 10), rules))
        assertTrue(Intake.starts(LinkLook.Single("A clip", 42.0, "Vimeo"), rules))
        assertFalse(Intake.starts(LinkLook.Single("A stream", null, "Twitch", live = true), rules))
        assertFalse(Intake.starts(LinkLook.Gallery("@a 1", 3, 1), rules))
        val list = LinkLook.Collection("Talks", "YoutubeTab", listOf(entry), truncated = false)
        assertFalse(Intake.starts(list, rules))
        val remembered = IntakeRules(starts = mapOf(LinkKind.PLAYLIST to true, LinkKind.OTHER to true))
        assertTrue(Intake.starts(list, remembered))
        assertFalse("more on the site than was listed", Intake.starts(list.copy(truncated = true), remembered))
        assertFalse("nothing to queue", Intake.starts(list.copy(entries = emptyList()), remembered))
        assertFalse("nothing was learned", Intake.starts(LinkLook.Unknown, remembered))
        assertFalse(Intake.starts(LinkLook.Looking, remembered))
    }

    @Test
    fun onlyAFreshShareOfOneLinkMayStart() {
        val one = "Watch this https://v.example/1"
        assertTrue(Intake.mayStart(shared = true, redelivered = false, text = one))
        assertFalse("a web page can open a VIEW link by itself", Intake.mayStart(shared = false, redelivered = false, text = one))
        assertFalse("a rotation delivers the share again", Intake.mayStart(shared = true, redelivered = true, text = one))
        assertFalse(Intake.mayStart(shared = true, redelivered = false, text = "$one and https://v.example/2"))
        assertFalse(Intake.mayStart(shared = true, redelivered = false, text = null))
        assertTrue("the same link twice is one", Intake.mayStart(shared = true, redelivered = false, text = "https://v.example/1 https://v.example/1"))
    }

    @Test
    fun liveIsReadFromTheListing() {
        assertTrue((LinkLooks.parse("""{"title":"Now","live_status":"is_live"}""") as LinkLook.Single).live)
        assertTrue((LinkLooks.parse("""{"title":"Now","is_live":true}""") as LinkLook.Single).live)
        assertFalse((LinkLooks.parse("""{"title":"Then","live_status":"was_live","is_live":false}""") as LinkLook.Single).live)
        assertEquals("Then", LinkLooks.parse("""{"title":"Then"}""").name)
    }
}
