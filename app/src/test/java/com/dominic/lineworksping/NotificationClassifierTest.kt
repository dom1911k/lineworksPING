package com.dominic.lineworksping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The titles and texts marked "real" are copied from actual LINE WORKS notifications. */
class NotificationClassifierTest {

    private fun dm(title: String, text: String, isGroup: Boolean? = null) = isDirectMessage(title, text, isGroup)

    private fun mention(text: String, requireAt: Boolean = false) =
        mentions(splitSender(text).second, listOf("Dom"), requireAt)

    @Test
    fun directMessages() {
        assertTrue(dm("[Message] Kai Brieske", "Kai Brieske : 🫠")) // real
        assertTrue(dm("[Message] Anna Mamontova", "Anna Mamontova : Dom will we have 2 BTA in July?")) // real
        assertFalse(dm("[Message] EU Brand and Performance", "Anna Mamontova : do we expect those invoices?")) // real
        assertFalse( // real
            dm(
                "[NAVER WORKS] Friend added to Bot chat list",
                "[RATEL 대화 수집 봇] has been added to the members list."
            )
        )
        assertTrue(dm("Kai", "hi", isGroup = false))
        assertFalse(dm("Kai", "Kai: hi", isGroup = true))
    }

    @Test
    fun mentionsOnlyInTheMessage() {
        assertTrue(mention("Anna Mamontova : Dom will we have 2 BTA in July?")) // real
        assertTrue(mention("Anna : thanks @dom!"))
        assertTrue(mention("Kim : Dom님 확인 부탁드려요"))
        assertTrue(mention("Sato : Domさん、お願いします"))
        assertFalse(mention("Dom Smith : lunch?"))
        assertFalse(mention("Anna : freedom, domain, random, Dom2"))
        assertFalse(mention("Anna : ask Dom", requireAt = true))
        assertTrue(mention("Anna : ask @Dom", requireAt = true))
    }

    @Test
    fun mentionsWithoutTheName() {
        assertTrue(isBuiltInMention("@All please check"))
        assertTrue(isBuiltInMention("You've been mentioned."))
        assertFalse(isBuiltInMention("all good, @Allen is in"))
    }

    @Test
    fun unclearMessagesPing() {
        assertTrue(isUnclear("[Message] Kai Brieske", "Photo"))
        assertTrue(isUnclear("[Message] Kai Brieske", "at 10:30"))
        assertFalse(isUnclear("[Message] EU Brand and Performance", "Anna Mamontova : lunch")) // real
        assertFalse(isUnclear("[NAVER WORKS] Friend added to Bot chat list", "[RATEL 대화 수집 봇] has been added")) // real
    }

    @Test
    fun senderSplitsAtTheFirstColon() {
        assertEquals("Kai" to "at 10:30", splitSender("Kai : at 10:30"))
        assertEquals("" to "no sender here", splitSender("no sender here"))
    }
}
