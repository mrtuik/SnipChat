package com.metrolist.music.taste

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class Mood(val emoji: String, val label: String, val keywords: List<String>) {
    HAPPY("😊", "Happy", listOf("happy upbeat", "feel good", "cheerful")),
    SAD("😢", "Sad", listOf("sad emotional", "heartbreak", "dard bhare")),
    CHILL("😌", "Chill", listOf("chill relax", "lofi", "soft calm")),
    ENERGY("🔥", "Energy", listOf("energetic party", "dance workout", "high energy")),
    ROMANTIC("❤", "Romantic", listOf("romantic love", "love songs", "pyar premer")),
}

/**
 * The mood the app infers on its own from listening behaviour (see [TasteEngine.inferMood]).
 * There is no user input for it: no chips, voice or camera. [FeedBuilder] reads it on every batch.
 */
object MoodState {
    private val _mood = MutableStateFlow<Mood?>(null)
    val mood: StateFlow<Mood?> = _mood.asStateFlow()

    /** Called by the feed with what the listening behaviour says. */
    fun setAuto(m: Mood?) {
        _mood.value = m
    }

    /** Current inferred mood, or null when there is not enough evidence yet. */
    fun active(): Mood? = _mood.value

    /** Search query for the mood in the user's main language (from taste data). */
    fun queryFor(mood: Mood, lang: String): String {
        val langName = when (lang) {
            "bn" -> "bengali"
            "hi" -> "hindi"
            "ta" -> "tamil"
            "te" -> "telugu"
            "pa" -> "punjabi"
            "ko" -> "korean"
            "ja" -> "japanese"
            "ar" -> "arabic"
            "ru" -> "russian"
            else -> "english"
        }
        return "${mood.keywords.random()} $langName songs"
    }
}

/** Rule-based mood detection. No AI model, no network. */
object MoodDetector {
    private val sadWords = listOf("sad", "cry", "crying", "alone", "lonely", "miss", "broken", "hurt", "depress",
        "koshto", "kosto", "mon kharap", "kharap", "dukkho", "dukho", "eka", "udas", "dard", "tanha", "judai", "bhenge")
    private val happyWords = listOf("happy", "good", "great", "awesome", "fun", "joy", "excited", "khushi", "khushi",
        "bhalo", "valo", "moja", "maza", "mast", "badhiya")
    private val chillWords = listOf("chill", "relax", "calm", "sleep", "tired", "lofi", "peace", "shanti", "ghum",
        "ghumabo", "aram", "sukoon")
    private val energyWords = listOf("party", "dance", "gym", "workout", "energy", "energetic", "run", "pump", "naach", "nachbo")
    private val romanticWords = listOf("love", "romantic", "crush", "date", "bhalobasha", "valobasha", "pyar", "pyaar", "ishq", "prem")

    /** How many mood keywords of each kind appear in [text] (song titles, speech, ...). */
    fun scoreText(text: String): Map<Mood, Int> {
        val t = text.lowercase(Locale.ROOT)
        return mapOf(
            Mood.SAD to (sadWords + sadTitleWords).count { t.contains(it) },
            Mood.HAPPY to happyWords.count { t.contains(it) },
            Mood.CHILL to (chillWords + chillTitleWords).count { t.contains(it) },
            Mood.ENERGY to (energyWords + energyTitleWords).count { t.contains(it) },
            Mood.ROMANTIC to (romanticWords + romanticTitleWords).count { t.contains(it) },
        )
    }

    fun fromText(text: String): Mood? {
        val best = scoreText(text).maxByOrNull { it.value } ?: return null
        return if (best.value > 0) best.key else null
    }

    // Words that show up in SONG TITLES of each mood (Bangla / Hindi / English, romanized).
    private val sadTitleWords = listOf("bewafa", "bewafaa", "tanhai", "alvida", "rula", "rulana", "juda", "bichhad", "yaadon",
        "aansu", "ashru", "hariye", "bhule", "vuley", "bhulbo", "ektu", "goodbye", "lost", "tears", "without you", "lonely")
    private val chillTitleWords = listOf("slowed", "reverb", "acoustic", "unplugged", "lofi", "lo-fi", "mashup chill", "sleep", "rain",
        "brishti", "barsaat", "raat", "night", "sukoon", "piano")
    private val energyTitleWords = listOf("remix", "bass", "beat", "dj ", "party", "club", "gym", "sprint", "thunder", "fire", "rap")
    private val romanticTitleWords = listOf("tum ", "tumhe", "tere", "tujhe", "sanam", "humsafar", "tomake", "tomar", "bhalobese", "kiss", "heart", "dil ")
}
