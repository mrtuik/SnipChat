package com.metrolist.music.taste

import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.ListenSignal
import com.metrolist.music.db.entities.Song
import com.metrolist.music.db.entities.TasteWeight
import com.metrolist.music.models.MediaMetadata
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import kotlin.math.pow

/** Taste-relevant view of a song. [era] is a decade (e.g. 2010) and only known when a release year exists. */
data class SongFeatures(
    val id: String,
    val artists: List<String>,
    val language: String,
    val era: Int?,
    /** Mood guessed from the song title (null when unknown). Used for flow and mood-fit, never stored. */
    val mood: Mood? = null,
)

enum class SignalKind(val score: Double) {
    LISTEN(0.0),
    LIKE(2.0),
    UNLIKE(-1.5),
    DISLIKE(-3.0),
    DOWNLOAD(3.0),
    PLAYLIST_ADD(2.5),

    /** Weak signal from the YouTube Music account history (below 0.4, so it never counts as a "winner"). */
    IMPORT(0.3),
}

/**
 * On-device, rule-based taste model. Every signal is stored in `listen_signal`; per-artist /
 * language / era / time-of-day preferences live in `taste_weight` and decay with a half-life so a
 * new mood overrides old habits.
 */
class TasteEngine private constructor(private val database: MusicDatabase) {
    private val dao = database.tasteDao
    private val writeLock = Mutex()
    private var writeCount = 0

    companion object {
        const val DIM_ARTIST = "artist"
        const val DIM_LANG = "lang"
        const val DIM_ERA = "era"
        const val DIM_TIME_ARTIST = "time_artist"
        /** Context-aware weight: language preference per time of day (morning/day/evening/night). */
        const val DIM_TIME_LANG = "time_lang"

        /** Situation-aware weights (see [ContextSensor]): key = "<situation>|<artist | language | mood>". */
        const val DIM_CTX_ARTIST = "ctx_artist"
        const val DIM_CTX_LANG = "ctx_lang"
        const val DIM_CTX_MOOD = "ctx_mood"

        /** Bookkeeping row (never scored): set by [resetAll] so the library is not re-learned on the next start. */
        private const val DIM_META = "meta"
        private const val KEY_NO_BOOTSTRAP = "no_bootstrap"

        private const val HALF_LIFE_MS = 14.0 * 24 * 60 * 60 * 1000
        private const val MAX_WEIGHT = 10.0
        private const val SKIP_MS = 10_000L
        private const val SIGNAL_RETENTION_MS = 120L * 24 * 60 * 60 * 1000

        @Volatile
        private var instance: TasteEngine? = null

        fun get(database: MusicDatabase): TasteEngine =
            instance ?: synchronized(this) {
                instance ?: TasteEngine(database).also { instance = it }
            }

        fun featuresOf(meta: MediaMetadata): SongFeatures =
            SongFeatures(
                id = meta.id,
                artists = meta.artists.map { it.name.trim().lowercase() }.filter { it.isNotEmpty() },
                language = detectLanguage(meta.title + " " + meta.artists.joinToString(" ") { it.name }),
                era = null,
                mood = MoodDetector.fromText(meta.title),
            )

        fun featuresOf(song: Song): SongFeatures =
            SongFeatures(
                id = song.id,
                artists = song.artists.map { it.name.trim().lowercase() },
                language = detectLanguage(song.title + " " + song.artists.joinToString(" ") { it.name }),
                era = song.song.year?.let { it / 10 * 10 },
                mood = MoodDetector.fromText(song.title),
            )

        /** Script-based guess. Romanized Bangla/Hindi can't be told apart from English, so they land in "latin". */
        fun detectLanguage(text: String): String {
            val counts = HashMap<String, Int>()
            for (ch in text) {
                val block = Character.UnicodeBlock.of(ch) ?: continue
                val lang = when (block) {
                    Character.UnicodeBlock.BENGALI -> "bn"
                    Character.UnicodeBlock.DEVANAGARI -> "hi"
                    Character.UnicodeBlock.TAMIL -> "ta"
                    Character.UnicodeBlock.TELUGU -> "te"
                    Character.UnicodeBlock.GURMUKHI -> "pa"
                    Character.UnicodeBlock.HANGUL_SYLLABLES, Character.UnicodeBlock.HANGUL_JAMO -> "ko"
                    Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA -> "ja"
                    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS -> "zh"
                    Character.UnicodeBlock.ARABIC -> "ar"
                    Character.UnicodeBlock.CYRILLIC -> "ru"
                    Character.UnicodeBlock.BASIC_LATIN, Character.UnicodeBlock.LATIN_1_SUPPLEMENT -> if (ch.isLetter()) "latin" else null
                    else -> null
                } ?: continue
                counts[lang] = (counts[lang] ?: 0) + 1
            }
            val nonLatin = counts.filterKeys { it != "latin" }.maxByOrNull { it.value }
            return nonLatin?.key ?: romanizedLanguage(text)
        }

        private val BANGLA_WORDS = setOf(
            "ami", "tumi", "tomar", "amar", "tomake", "amake", "tomay", "amay", "bhalobasha", "bhalobashi",
            "valobasha", "valobashi", "bhalobese", "keno", "kothay", "nai", "moner", "bondhu", "jibon",
            "chokh", "shopno", "kemon", "achi", "ache", "cholo", "hobe", "amra", "tomra", "tui", "tor",
            "ekhon", "jodi", "tobe", "kintu", "brishti", "megh", "nodi", "pakhi", "rater", "bhor", "sondhya",
            "ekta", "ekti", "gaan", "praner", "dekhi", "bolo", "bol", "jaw", "jabo", "thakbo", "shono", "shunbo",
        )
        private val HINDI_WORDS = setOf(
            "tum", "tumhe", "tumhari", "tumhara", "mera", "meri", "mujhe", "main", "hum", "humko", "tera",
            "teri", "tujhe", "tujhse", "tumse", "pyaar", "pyar", "ishq", "mohabbat", "dil", "zindagi", "sapna",
            "kyun", "kyu", "kaise", "kahan", "nahi", "nahin", "hai", "hain", "tha", "thi", "bina", "saath",
            "raat", "aankhen", "ankhein", "yaar", "dost", "kabhi", "abhi", "phir", "mere", "humsafar", "sanam",
            "judaai", "barsaat", "jaan", "deewana", "aashiq", "tere", "teray", "kuch", "sab", "bhi", "woh", "wo",
        )

        /** Banglish -> "bn", Hinglish -> "hi" (shared with the native-script weights); needs a clear winner. */
        fun romanizedLanguage(text: String): String {
            val words = text.lowercase().split(Regex("[^a-z]+")).filter { it.length > 1 }
            val bn = words.count { it in BANGLA_WORDS }
            val hi = words.count { it in HINDI_WORDS }
            return when {
                bn > hi -> "bn"
                hi > bn -> "hi"
                else -> "latin"
            }
        }

        fun timeBucket(now: Long = System.currentTimeMillis()): String {
            val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
            return when (hour) {
                in 5..10 -> "morning"
                in 11..16 -> "day"
                in 17..21 -> "evening"
                else -> "night"
            }
        }

        private fun decayed(w: TasteWeight, now: Long): Double =
            w.weight * 0.5.pow((now - w.updatedAt).coerceAtLeast(0) / HALF_LIFE_MS)

        /** Score of one finished listen. Skip < 10s = negative, full play/repeat = strongly positive. */
        fun listenScore(listenedMs: Long, durationMs: Long): Double {
            if (durationMs <= 0) return if (listenedMs < SKIP_MS) -1.0 else 0.5
            val f = listenedMs.toDouble() / durationMs
            return when {
                listenedMs < SKIP_MS && f < 0.9 -> -1.0
                f >= 1.5 -> 1.5
                f >= 0.9 -> 1.0
                f < 0.3 -> -0.4
                else -> (f - 0.3) / 0.6 * 0.8
            }
        }
    }

    suspend fun recordListen(meta: MediaMetadata, listenedMs: Long) {
        if (meta.isEpisode) return
        val durationMs = meta.duration * 1000L
        var score = listenScore(listenedMs, durationMs)
        // Same song again and again = "this is my mood right now".
        if (score >= 0.5 && dao.goodListensSince(meta.id, System.currentTimeMillis() - 6 * 3_600_000L) >= 1) {
            score += 0.75
        }
        record(featuresOf(meta), SignalKind.LISTEN, score, listenedMs, durationMs)
    }

    suspend fun recordEvent(meta: MediaMetadata, kind: SignalKind) {
        if (meta.isEpisode) return
        record(featuresOf(meta), kind, kind.score, 0, meta.duration * 1000L)
    }

    suspend fun recordEventById(songId: String, kind: SignalKind) {
        database.getSongById(songId)?.let { recordEvent(it, kind) }
    }

    suspend fun recordEvent(song: Song, kind: SignalKind) {
        if (song.song.isEpisode) return
        record(featuresOf(song), kind, kind.score, 0, song.song.duration * 1000L)
    }

    /**
     * @param contextual false for history imported from elsewhere: it did not happen in the user's current
     * situation, so it only feeds the general weights.
     */
    private suspend fun record(f: SongFeatures, kind: SignalKind, score: Double, listenedMs: Long, durationMs: Long, contextual: Boolean = true) {
        val now = System.currentTimeMillis()
        writeLock.withLock {
            dao.insertSignal(ListenSignal(songId = f.id, kind = kind.name, score = score, timestamp = now, listenedMs = listenedMs, durationMs = durationMs))
            val bucket = timeBucket(now)
            val ctx = ContextSensor.snapshot(now)
            val deltas = ArrayList<Triple<String, String, Double>>()
            f.artists.forEachIndexed { i, a ->
                val share = if (i == 0) 1.0 else 0.5
                deltas += Triple(DIM_ARTIST, a, score * share)
                if (contextual) {
                    deltas += Triple(DIM_TIME_ARTIST, "$bucket|$a", score * 0.5 * share)
                    deltas += Triple(DIM_CTX_ARTIST, "${ctx.fine}|$a", score * 0.6 * share)
                }
            }
            deltas += Triple(DIM_LANG, f.language, score * 0.5)
            f.era?.let { deltas += Triple(DIM_ERA, it.toString(), score * 0.3) }
            if (contextual) {
                deltas += Triple(DIM_TIME_LANG, "$bucket|${f.language}", score * 0.3)
                deltas += Triple(DIM_CTX_LANG, "${ctx.fine}|${f.language}", score * 0.4)
                // Which mood the user embraces in THIS situation (late night + earphones -> sad songs, ...).
                f.mood?.let {
                    deltas += Triple(DIM_CTX_MOOD, "${ctx.fine}|${it.name}", score * 0.6)
                    deltas += Triple(DIM_CTX_MOOD, "${ctx.coarse}|${it.name}", score * 0.4)
                }
            }
            applyDeltas(deltas, now)
            if (++writeCount % 50 == 0) {
                dao.pruneSignals(now - SIGNAL_RETENTION_MS)
                dao.pruneWeights(now - 60L * 24 * 60 * 60 * 1000)
            }
        }
    }

    private suspend fun applyDeltas(deltas: List<Triple<String, String, Double>>, now: Long) {
        val out = ArrayList<TasteWeight>()
        for ((dim, group) in deltas.groupBy { it.first }) {
            val existing = dao.getWeights(dim, group.map { it.second }.distinct()).associateBy { it.key }
            val merged = HashMap<String, Double>()
            for ((_, key, delta) in group) {
                val base = merged[key] ?: existing[key]?.let { decayed(it, now) } ?: 0.0
                merged[key] = (base + delta).coerceIn(-MAX_WEIGHT, MAX_WEIGHT)
            }
            merged.forEach { (k, w) -> out += TasteWeight(dim, k, w, now) }
        }
        if (out.isNotEmpty()) dao.upsertWeights(out)
    }

    /** Taste score per song id, using decayed weights and the current time of day. Higher = better match. */
    suspend fun scoreAll(songs: List<SongFeatures>): Map<String, Double> {
        if (songs.isEmpty()) return emptyMap()
        val now = System.currentTimeMillis()
        val bucket = timeBucket(now)
        val artists = songs.flatMap { it.artists }.distinct()
        val artistW = if (artists.isEmpty()) emptyMap() else dao.getWeights(DIM_ARTIST, artists).associate { it.key to decayed(it, now) }
        val timeW = if (artists.isEmpty()) emptyMap() else dao.getWeights(DIM_TIME_ARTIST, artists.map { "$bucket|$it" }).associate { it.key to decayed(it, now) }
        val langW = dao.getAllWeights(DIM_LANG).associate { it.key to decayed(it, now) }
        val eraW = dao.getAllWeights(DIM_ERA).associate { it.key to decayed(it, now) }
        val timeLangW = dao.getAllWeights(DIM_TIME_LANG).associate { it.key to decayed(it, now) }
        // Short-term profile (blended with the long-term weights above): artists of the last few songs
        // the user embraced. This is what makes the feed follow the current session.
        val session = recentPositiveArtists(6).filterNotNull().toSet()
        // Situation-aware part: what this user embraced in the same situation (time, weekday / weekend,
        // speaker / earphones / car, charging) counts extra.
        val ctx = ContextSensor.snapshot(now)
        val ctxArtistW = if (artists.isEmpty()) emptyMap() else dao.getWeights(DIM_CTX_ARTIST, artists.map { "${ctx.fine}|$it" }).associate { it.key to decayed(it, now) }
        val ctxLangW = dao.getAllWeights(DIM_CTX_LANG).associate { it.key to decayed(it, now) }
        val ctxMoodW = dao.getAllWeights(DIM_CTX_MOOD).associate { it.key to decayed(it, now) }
        return songs.associate { s ->
            val a = s.artists.maxOfOrNull { artistW[it] ?: 0.0 } ?: 0.0
            val t = s.artists.maxOfOrNull { timeW["$bucket|$it"] ?: 0.0 } ?: 0.0
            val l = langW[s.language] ?: 0.0
            val e = s.era?.let { eraW[it.toString()] } ?: 0.0
            val tl = timeLangW["$bucket|${s.language}"] ?: 0.0
            val st = if (s.artists.any { it in session }) 0.6 else 0.0
            val ca = s.artists.maxOfOrNull { ctxArtistW["${ctx.fine}|$it"] ?: 0.0 } ?: 0.0
            val cl = ctxLangW["${ctx.fine}|${s.language}"] ?: 0.0
            val cm = s.mood?.let { (ctxMoodW["${ctx.fine}|${it.name}"] ?: 0.0) + 0.5 * (ctxMoodW["${ctx.coarse}|${it.name}"] ?: 0.0) } ?: 0.0
            s.id to (a + 0.5 * t + 0.5 * l + 0.3 * e + 0.3 * tl + st + 0.4 * ca + 0.25 * cl + 0.35 * cm)
        }
    }

    /**
     * The app's own guess of the user's mood, no input needed. Evidence = the songs the user just
     * embraced (liked / listened fully / repeated, newest count most): their titles are matched to
     * mood keywords. Time of day only nudges, it never decides alone, so no evidence = no mood.
     */
    suspend fun inferMood(): Mood? {
        val ids = dao.recentPositiveSongIds(0.8, 8) // newest first
        if (ids.isEmpty()) return null
        val scores = HashMap<Mood, Double>()
        ids.forEachIndexed { i, id ->
            val song = database.getSongById(id) ?: return@forEachIndexed
            val weight = 1.0 - i * 0.1
            val text = song.title + " " + song.artists.joinToString(" ") { it.name }
            MoodDetector.scoreText(text).forEach { (m, c) ->
                if (c > 0) scores[m] = (scores[m] ?: 0.0) + weight * c
            }
        }
        when (timeBucket()) {
            "night" -> scores[Mood.CHILL] = (scores[Mood.CHILL] ?: 0.0) + 0.6
            "morning" -> scores[Mood.HAPPY] = (scores[Mood.HAPPY] ?: 0.0) + 0.4
            "evening" -> scores[Mood.ENERGY] = (scores[Mood.ENERGY] ?: 0.0) + 0.3
        }
        // Learned situation prior: the mood this user usually embraces right now (same time, earphones, charging...).
        val ctx = ContextSensor.snapshot()
        val now = System.currentTimeMillis()
        val ctxMoodW = dao.getAllWeights(DIM_CTX_MOOD).associate { it.key to decayed(it, now) }
        for (m in Mood.values()) {
            val w = (ctxMoodW["${ctx.fine}|${m.name}"] ?: 0.0) + 0.5 * (ctxMoodW["${ctx.coarse}|${m.name}"] ?: 0.0)
            if (w > 0) scores[m] = (scores[m] ?: 0.0) + 0.4 * w
        }
        val best = scores.maxByOrNull { it.value } ?: return null
        return if (best.value >= 1.5) best.key else null
    }

    /** Languages the user listens to (empty while there is too little data), see [LanguageGate]. */
    suspend fun preferredLanguages(): Set<String> {
        val now = System.currentTimeMillis()
        return LanguageGate.preferred(dao.getAllWeights(DIM_LANG).associate { it.key to decayed(it, now) })
    }

    /** Privacy control: forgets everything the app learned (signals + weights) and starts from a clean slate. */
    suspend fun resetAll() {
        writeLock.withLock {
            dao.clearSignals()
            dao.clearWeights()
            dao.upsertWeights(listOf(TasteWeight(DIM_META, KEY_NO_BOOTSTRAP, 1.0, System.currentTimeMillis())))
        }
        bootstrapped = true
        MoodState.setAuto(null)
    }

    /** Language the user currently leans to most ("latin" when nothing is learned yet). */
    suspend fun topLanguage(): String {
        val now = System.currentTimeMillis()
        return dao.getAllWeights(DIM_LANG)
            .map { it.key to decayed(it, now) }
            .filter { it.second > 0.0 }
            .maxByOrNull { it.second }?.first ?: "latin"
    }

    /** True when we have never seen this artist (candidate for the "explore" slice). */
    suspend fun unseenArtists(songs: List<SongFeatures>): Set<String> {
        val artists = songs.flatMap { it.artists }.distinct()
        if (artists.isEmpty()) return emptySet()
        val known = dao.getWeights(DIM_ARTIST, artists).map { it.key }.toSet()
        return songs.filter { s -> s.artists.isNotEmpty() && s.artists.none { it in known } }.map { it.id }.toSet()
    }

    /** Last 2-4 songs the user liked / listened to fully, newest first. */
    suspend fun seedSongIds(): List<String> {
        // Latest positive song always seeds; the rest are random picks from a bigger recent pool,
        // so every batch explores a different corner of the user's taste (no same-4-seeds loop).
        val pool = dao.recentPositiveSongIds(0.8, 30)
        if (pool.size <= 4) return pool
        return listOf(pool.first()) + pool.drop(1).shuffled().take(3)
    }

    /**
     * Where the user's real taste lives outside the Scroll tab, one shuffled list per source:
     * liked songs, play history, playlists and most played. Each list is capped at 30 song ids.
     */
    suspend fun seedSources(): List<List<String>> {
        val liked = runCatching {
            database.likedSongsByCreateDateDesc(30, 0).filter { !it.song.isEpisode }.map { it.id }
        }.getOrDefault(emptyList())
        val history = runCatching { dao.recentHistorySongIds(30) }.getOrDefault(emptyList())
        val playlists = runCatching { dao.randomPlaylistSongIds(30) }.getOrDefault(emptyList())
        val mostPlayed = runCatching {
            database.mostPlayedSongs(LocalDateTime.of(2000, 1, 1, 0, 0), limit = 30).first()
                .filter { !it.song.isEpisode }.map { it.id }
        }.getOrDefault(emptyList())
        val imported = runCatching { dao.recentImportedSongIds(30) }.getOrDefault(emptyList())
        return listOf(liked, history, playlists, mostPlayed, imported).filter { it.isNotEmpty() }.map { it.shuffled() }
    }

    /** What the user typed into search recently, newest first. */
    suspend fun recentSearchQueries(limit: Int): List<String> =
        runCatching { database.searchHistory().first().map { it.query.trim() }.filter { it.isNotEmpty() }.take(limit) }
            .getOrDefault(emptyList())

    /** Songs from all those sources, used once to bootstrap the taste weights. */
    private suspend fun libraryTasteSongs(): List<Song> {
        val ids = seedSources().flatMap { it.take(8) }.distinct()
        return ids.mapNotNull { id -> runCatching { database.getSongById(id) }.getOrNull() }
            .filter { !it.song.isEpisode }
    }

    private var bootstrapped = false

    /**
     * One time, when the taste model is still empty: learn from the library (liked + most played),
     * so the very first Scroll feed already matches the user's style instead of starting generic.
     */
    suspend fun bootstrapFromLibrary() {
        if (bootstrapped) return
        bootstrapped = true
        if (dao.getAllWeights(DIM_ARTIST).isNotEmpty()) return
        if (dao.getWeights(DIM_META, listOf(KEY_NO_BOOTSTRAP)).isNotEmpty()) return // user reset: start clean
        libraryTasteSongs().take(25).forEach {
            record(featuresOf(it), SignalKind.LIKE, 1.0, 0, it.song.duration * 1000L)
        }
    }

    /** Ids already imported from the YouTube Music history. */
    suspend fun importedIds(): Set<String> = runCatching { dao.importedSongIds().toSet() }.getOrDefault(emptySet())

    /** Learns from the YouTube Music account history: weak signals (general weights only, never a "winner"). */
    suspend fun importExternalHistory(entries: List<Pair<SongFeatures, Double>>) {
        for ((f, score) in entries) record(f, SignalKind.IMPORT, score.coerceAtMost(0.39), 0, 0, contextual = false)
    }

    /** Only songs the user explicitly disliked. Used when the normal block list leaves nothing. */
    suspend fun dislikedOnlyIds(): Set<String> = dao.dislikedSongIds().toSet()

    /** Songs that must not show up again: disliked forever, skipped in 14d, heard in 3d. */
    suspend fun blockedIds(): Set<String> {
        val now = System.currentTimeMillis()
        val day = 24L * 3_600_000L
        return (dao.dislikedSongIds() + dao.recentlySkippedSongIds(now - 14 * day) + dao.recentlyHeardSongIds(now - 3 * day)).toSet()
    }

    /**
     * The "winners": songs the user reacted well to most recently, newest first. The feed narrows
     * around the newest one (Instagram-style: like one reel, get more like it).
     */
    suspend fun winnerSongIds(limit: Int): List<String> = dao.recentEmbracedSongIds(0.4, limit)

    /** The user's best songs of the last 60 days (strongest / most repeated reactions first). Survives app restarts. */
    suspend fun hallOfFameIds(limit: Int): List<String> =
        dao.topEmbracedSongIds(System.currentTimeMillis() - 60L * 24 * 3_600_000L, limit)

    /** Milliseconds since the user last reacted well to a song ([Long.MAX_VALUE] when never). */
    suspend fun winnerAgeMs(): Long =
        dao.lastEmbracedAt(0.4)?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: Long.MAX_VALUE

    /** Taste features of a song in the library (null when it is unknown). */
    suspend fun featuresOfId(songId: String): SongFeatures? =
        runCatching { database.getSongById(songId)?.let { featuresOf(it) } }.getOrNull()

    /** Number of consecutive skips at the head of the history ("this type isn't working"). */
    suspend fun skipStreak(): Int = dao.recentListenScores(8).takeWhile { it < 0 }.size

    /** Primary artist (lowercase) of the last [limit] liked / fully-played songs, newest first. */
    private suspend fun recentPositiveArtists(limit: Int): List<String?> =
        dao.recentPositiveSongIds(0.8, limit).map { id ->
            database.getSongById(id)?.artists?.firstOrNull()?.name?.trim()?.lowercase()
        }

    /** How many liked / fully-played songs we know (capped at 10). Decides cold-start vs. rich-history behaviour. */
    suspend fun positiveCount(): Int = dao.recentPositiveSongIds(0.8, 10).size

    /**
     * Lightweight sequential model (the idea behind SASRec / item-item recommenders, on-device):
     * from the order in which the user embraced songs, count which artist tends to follow which, and
     * return the artists that usually come after the one playing now.
     */
    suspend fun likelyNextArtists(n: Int): List<String> {
        val artists = recentPositiveArtists(40) // newest first
        val current = artists.firstOrNull() ?: return emptyList()
        if (artists.size < 3) return emptyList()
        val counts = HashMap<String, Int>()
        for (i in 1 until artists.size) {
            val newer = artists[i - 1] ?: continue
            val older = artists[i]
            if (older == current && newer != current) counts[newer] = (counts[newer] ?: 0) + 1
        }
        return counts.entries.sortedByDescending { it.value }.take(n).map { it.key }
    }

    /** Names of the artists the user currently favours most (decayed weight > 0), best first. */
    suspend fun topArtists(n: Int): List<String> {
        val now = System.currentTimeMillis()
        return dao.getAllWeights(DIM_ARTIST)
            .map { it.key to decayed(it, now) }
            .filter { it.second > 1.0 }
            .sortedByDescending { it.second }
            .take(n)
            .map { it.first }
    }

    suspend fun offlineCandidates(): List<Song> = dao.likedOrDownloadedSongs()
}
