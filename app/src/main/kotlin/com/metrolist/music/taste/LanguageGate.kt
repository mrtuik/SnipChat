package com.metrolist.music.taste

/**
 * Keeps recommendations inside the languages the user actually listens to (pure logic, unit-testable).
 *
 * Someone who plays Hindi songs gets Hindi (and the styles they like inside it) and does not suddenly get a
 * Korean or Tamil song in the feed. "latin" is never blocked: it covers English and also romanized Hindi /
 * Bangla titles that cannot be told apart by script.
 */
object LanguageGate {
    /** Total positive language weight needed before the gate switches on (a new user is never gated). */
    const val MIN_EVIDENCE = 2.0

    /** A language counts as "preferred" when it has at least this share of the strongest language's weight. */
    private const val RELATIVE_SHARE = 0.25

    /**
     * @param weights decayed language weights (language -> weight), as stored by [TasteEngine].
     * @return the preferred languages, or an empty set while there is too little evidence (= gate off).
     */
    fun preferred(weights: Map<String, Double>): Set<String> {
        val positive = weights.filterValues { it > 0.0 }
        if (positive.values.sum() < MIN_EVIDENCE) return emptySet()
        val top = positive.values.maxOrNull() ?: return emptySet()
        return positive.filterValues { it >= top * RELATIVE_SHARE }.keys
    }

    /** True when [songLanguage] is clearly outside what the user listens to. */
    fun isOffLanguage(songLanguage: String, preferred: Set<String>): Boolean {
        if (preferred.isEmpty()) return false
        if (songLanguage == "latin") return false
        return songLanguage !in preferred
    }

    /** Drops off-language songs, but never returns an empty list when the input was not empty. */
    fun <T> filter(items: List<T>, preferred: Set<String>, languageOf: (T) -> String): List<T> {
        if (preferred.isEmpty()) return items
        val ok = items.filter { !isOffLanguage(languageOf(it), preferred) }
        return ok.ifEmpty { items }
    }
}
