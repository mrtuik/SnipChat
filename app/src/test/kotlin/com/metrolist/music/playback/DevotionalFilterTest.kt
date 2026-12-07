package com.metrolist.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevotionalFilterTest {
    @Test
    fun catchesBhaktiAndMataTitles() {
        assertTrue(RadioFilter.isDevotional("Hanuman Chalisa"))
        assertTrue(RadioFilter.isDevotional("Jai Mata Di | Mata Rani Bhajan"))
        assertTrue(RadioFilter.isDevotional("Maa Durga Aarti"))
        assertTrue(RadioFilter.isDevotional("Shyama Sangeet Collection"))
        assertTrue(RadioFilter.isDevotional("दुर्गा आरती"))
        assertTrue(RadioFilter.isDevotional("ভক্তি গান"))
        assertTrue(RadioFilter.isDevotional("Track 1", listOf("T-Series Bhakti Sagar")))
    }

    @Test
    fun normalSongsAreNotCaught() {
        assertFalse(RadioFilter.isDevotional("Tum Hi Ho"))
        assertFalse(RadioFilter.isDevotional("Party All Night"))
        assertFalse(RadioFilter.isDevotional("Blinding Lights", listOf("The Weeknd")))
        assertFalse(RadioFilter.isDevotional("Tumi Amar Bhalobasha"))
    }
}
