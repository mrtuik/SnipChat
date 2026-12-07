package com.metrolist.music.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageGateTest {
    @Test
    fun newUserIsNeverGated() {
        val preferred = LanguageGate.preferred(mapOf("hi" to 0.8))
        assertTrue(preferred.isEmpty())
        assertFalse(LanguageGate.isOffLanguage("ko", preferred))
    }

    @Test
    fun hindiListenerDoesNotGetKoreanOrTamil() {
        val preferred = LanguageGate.preferred(mapOf("hi" to 6.0, "latin" to 1.0, "ko" to 0.2))
        assertEquals(setOf("hi"), preferred)
        assertTrue(LanguageGate.isOffLanguage("ko", preferred))
        assertTrue(LanguageGate.isOffLanguage("ta", preferred))
    }

    @Test
    fun latinIsNeverBlocked() {
        // Romanized Hindi titles look like English, so "latin" must always pass.
        val preferred = LanguageGate.preferred(mapOf("hi" to 6.0))
        assertFalse(LanguageGate.isOffLanguage("latin", preferred))
    }

    @Test
    fun twoLanguageListenerKeepsBoth() {
        val preferred = LanguageGate.preferred(mapOf("hi" to 6.0, "bn" to 3.0))
        assertEquals(setOf("hi", "bn"), preferred)
    }

    @Test
    fun negativeWeightsDoNotCount() {
        val preferred = LanguageGate.preferred(mapOf("hi" to 5.0, "ko" to -4.0))
        assertEquals(setOf("hi"), preferred)
    }

    @Test
    fun filterNeverReturnsEmpty() {
        val songs = listOf("ko", "ta")
        val out = LanguageGate.filter(songs, setOf("hi")) { it }
        assertEquals(songs, out)
    }

    @Test
    fun filterDropsOffLanguageWhenOthersRemain() {
        val out = LanguageGate.filter(listOf("hi", "ko", "latin"), setOf("hi")) { it }
        assertEquals(listOf("hi", "latin"), out)
    }
}
