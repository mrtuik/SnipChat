package com.metrolist.music.taste

import android.content.Context
import androidx.datastore.preferences.core.edit
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.MediaItem
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.music.db.entities.Song
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.constants.LastHistoryImportKey
import com.metrolist.music.constants.RecentSearchedSongsKey
import com.metrolist.music.playback.RadioFilter
import com.metrolist.music.utils.RecentSearchedSongs
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Builds a batch of songs for the Scroll feed from on-device taste data:
 * ~70% taste match, ~20% explore (unseen artists), ~10% trending. Explore grows to 40% after a
 * skip streak. Offline (or when the network fetch fails) it ranks downloaded + liked songs instead.
 */
class FeedBuilder(private val engine: TasteEngine) {
    private data class Candidate(val item: SongItem?, val song: Song?, val f: SongFeatures) {
        fun asMediaItem(): MediaItem = item?.toMediaItem() ?: song!!.toMediaItem()
    }

    private companion object {
        /** Chance (per slot after the first) that a narrow batch gets a trending / new-artist song: about 1 in 10. */
        const val SPICE_RATIO = 0.10

        /** This many skips in a row = the narrow feed is wrong, so go back to a wide probe. */
        const val SKIP_STREAK_PROBE = 3

        /** No reaction for this long = a new listening session (app opened again): blend in past favourites more. */
        const val NEW_SESSION_MS = 6L * 3_600_000L
    }

    private var trendingCache: Pair<Long, List<SongItem>>? = null

    private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var importing = false
    @Volatile private var lastImportTryAt = 0L

    /**
     * When the user is signed in to YouTube Music, learns from the account history in the background (at most
     * every 12 hours, each song once). It is a weak signal that starts the taste model on day one; the user's
     * own reactions in this app always outweigh it.
     */
    private fun maybeImportHistory(context: Context) {
        val now = System.currentTimeMillis()
        if (importing || YouTube.cookie.isNullOrEmpty() || now - lastImportTryAt < 10 * 60_000L) return
        importing = true
        lastImportTryAt = now
        importScope.launch {
            try {
                val last = context.dataStore.get(LastHistoryImportKey, 0L)
                if (now - last < 12 * 3_600_000L) return@launch
                val page = YouTube.musicHistory().getOrNull() ?: return@launch
                val known = engine.importedIds()
                val entries = ArrayList<Pair<SongFeatures, Double>>()
                for (section in page.sections.orEmpty()) {
                    val recent = section.title.contains("today", ignoreCase = true) ||
                        section.title.contains("yesterday", ignoreCase = true)
                    val score = if (recent) 0.35 else 0.25
                    for (song in section.songs) {
                        if (entries.size >= 80) break
                        if (song.id in known || !RadioFilter.isMusicCandidate(song)) continue
                        entries += featuresOf(song) to score
                    }
                }
                if (entries.isNotEmpty()) engine.importExternalHistory(entries)
                context.dataStore.edit { it[LastHistoryImportKey] = System.currentTimeMillis() }
            } catch (e: Throwable) {
                // Best effort only: the feed works without it.
            } finally {
                importing = false
            }
        }
    }

    /** query text -> id of its top song result, so each search word costs one request only once. */
    private val querySeedCache = ConcurrentHashMap<String, String>()

    /**
     * Turns 2 random recent search queries (like "90s songs" or "naina banjare slowed reverb") into song ids
     * that can seed a radio. Resolved results are cached, so only the first use of a query hits the network.
     */
    private suspend fun querySeedIds(): List<String> = coroutineScope {
        engine.recentSearchQueries(15).filter { it.length > 2 }.shuffled().take(2).map { q ->
            async {
                querySeedCache[q] ?: withTimeoutOrNull(2500) {
                    runCatching {
                        YouTube.search(q, YouTube.SearchFilter.FILTER_SONG)
                            .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>().firstOrNull()?.id
                    }.getOrNull()
                }?.also { querySeedCache[q] = it }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * Never-ending batch. Tries the strict filters first and relaxes step by step so a batch is
     * (almost) always found:
     *  1. taste filters + served + queued + played
     *  2. only dislikes + served + queued + played
     *  3. only dislikes + queued           (played songs may come back, old ones first)
     *  4. offline liked/downloaded, not queued
     *  5. offline liked/downloaded, anything
     */
    suspend fun nextBatch(
        context: Context,
        size: Int,
        served: Set<String>,
        queued: Set<String>,
        played: Set<String>,
        fallbackSeedId: String? = null,
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        // Let the app read the mood from recent behaviour before picking (a user pick still wins).
        MoodState.setAuto(runCatching { engine.inferMood() }.getOrNull())
        val online = isOnline(context)
        val strict = engine.blockedIds() + served + queued + played
        val disliked = engine.dislikedOnlyIds()

        runCatching { engine.bootstrapFromLibrary() }
        if (online) maybeImportHistory(context)

        // Instagram-style narrowing: once the user has embraced a song (finished most of it, liked, downloaded...),
        // the batch follows THAT song's vibe only. 1 song in ~10 is spice (trending / new artist). After a
        // skip streak ("this isn't working") we fall through to the wide probe below, which tries a fresh mix.
        if (online) {
            // Newest winner always leads; the second one rotates among the last few so the feed doesn't circle
            // around the same two songs (and their identical radios) forever.
            val recentWinners = runCatching { engine.winnerSongIds(6) }.getOrDefault(emptyList())
            val winners = if (recentWinners.size <= 2) recentWinners else listOf(recentWinners.first(), recentWinners.drop(1).random())
            val streak = runCatching { engine.skipStreak() }.getOrDefault(0)
            if (winners.isNotEmpty() && streak < SKIP_STREAK_PROBE) {
                val narrow = runCatching { narrowBatch(size, strict, winners) }.getOrDefault(emptyList())
                if (narrow.size >= minOf(3, size)) return@withContext narrow.map { it.asMediaItem() }
            }
        }
        // Seeds mix every source of real taste: what the user embraced in Scroll, their likes, play history,
        // playlists, most played, songs opened from search and the words they searched for. Each batch picks
        // a different random handful, and the song playing now is only one seed, so the feed neither loops
        // nor drifts away with whatever happens to be on.
        runCatching { engine.bootstrapFromLibrary() }
        val primary = engine.seedSongIds()
        val library = runCatching { engine.seedSources().mapNotNull { it.firstOrNull() } }.getOrDefault(emptyList())
        val searchedSongs = runCatching {
            RecentSearchedSongs.decode(context.dataStore.get(RecentSearchedSongsKey, "")).map { it.id }.shuffled().take(1)
        }.getOrDefault(emptyList())
        val queryIds = querySeedIds()
        val others = (library + searchedSongs + queryIds).distinct().shuffled().take(3)
        val base = (primary.take(2) + others + primary.drop(2)).distinct().take(5)
        val seeds = (base + listOfNotNull(fallbackSeedId)).distinct().take(6)

        var batch: List<Candidate> = emptyList()
        if (online) {
            batch = onlineBatch(size, strict, seeds)
            if (batch.isEmpty()) batch = onlineBatch(size, disliked + served + queued + played, seeds)
            // Played songs may only come back when they are NOT among the most recent ones (no 4-5 song loop).
            if (batch.isEmpty()) batch = onlineBatch(size, disliked + queued + recentPlayed(played, 80), seeds)
            if (batch.isEmpty()) batch = onlineBatch(size, disliked + queued + recentPlayed(played, 20), seeds)
        }
        if (batch.isEmpty()) batch = offlineBatch(size, strict)
        if (batch.isEmpty()) batch = offlineBatch(size, disliked + served + queued + played)
        if (batch.isEmpty()) batch = offlineBatch(size, disliked + queued + recentPlayed(played, 80))
        if (batch.isEmpty()) batch = offlineBatch(size, disliked + queued + recentPlayed(played, 20))
        if (batch.isEmpty()) batch = offlineBatch(size, emptySet())
        shape(batch).map { it.asMediaItem() }
    }

    /** The last [n] played song ids (the service keeps [played] in play order). */
    private fun recentPlayed(played: Set<String>, n: Int): Set<String> = played.toList().takeLast(n).toSet()

    /**
     * Narrow batch around the newest winner song [winners].first(): its YouTube radio (most similar first),
     * the radio of the second winner (a little), and more songs by the winner's artist. Ranked by position in
     * the radio, same artist / language / mood as the winner and the learned taste; at most 2 per artist.
     * Each slot after the first has a [SPICE_RATIO] chance to be spice (trending or a new artist) instead.
     */
    private suspend fun narrowBatch(size: Int, blocked: Set<String>, winners: List<String>): List<Candidate> = coroutineScope {
        val lead = winners.first()
        val second = winners.getOrNull(1)
        val leadFeat = engine.featuresOfId(lead)
        val leadArtist = leadFeat?.artists?.firstOrNull()

        val radio1Job = async {
            runCatching { YouTube.next(WatchEndpoint(videoId = lead, playlistId = "RDAMVM$lead")).getOrNull()?.items.orEmpty() }
                .getOrDefault(emptyList<SongItem>())
        }
        val radio2Job = async {
            if (second == null) emptyList<SongItem>() else {
                runCatching { YouTube.next(WatchEndpoint(videoId = second, playlistId = "RDAMVM$second")).getOrNull()?.items.orEmpty() }
                    .getOrDefault(emptyList<SongItem>())
            }
        }
        val artistJob = async {
            if (leadArtist == null) emptyList<SongItem>() else {
                runCatching {
                    YouTube.search(leadArtist, YouTube.SearchFilter.FILTER_SONG)
                        .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>().take(8)
                }.getOrDefault(emptyList<SongItem>())
            }
        }
        val trendJob = async { trending() }

        // Hall of fame: the user's best songs from earlier days (stored on the phone, so they survive restarts).
        // Inside an active session one of them just adds a little variety; when the app is opened again after
        // a while (new session) three of them lead the feed together with the newest winner.
        val freshSession = runCatching { engine.winnerAgeMs() }.getOrDefault(0L) < NEW_SESSION_MS
        val fame = runCatching { engine.hallOfFameIds(10) }.getOrDefault(emptyList())
            .filter { it != lead && it != second }
            .shuffled()
            .take(if (freshSession) 1 else 3)
        val fameJobs = fame.map { id ->
            async {
                runCatching { YouTube.next(WatchEndpoint(videoId = id, playlistId = "RDAMVM$id")).getOrNull()?.items.orEmpty() }
                    .getOrDefault(emptyList<SongItem>())
            }
        }

        val seeds = setOfNotNull(lead, second) + fame
        val radio1 = RadioFilter.filter(radio1Job.await(), blocked + seeds)
        val radio2 = RadioFilter.filter(radio2Job.await(), blocked + seeds + radio1.map { it.id })
        val fameRaw = fameJobs.map { it.await() }
        val fameMerged = ArrayList<SongItem>()
        for (i in 0 until (fameRaw.maxOfOrNull { it.size } ?: 0)) {
            fameRaw.forEach { l -> l.getOrNull(i)?.let { fameMerged += it } }
        }
        val fameRadio = RadioFilter.filter(
            fameMerged,
            blocked + seeds + radio1.map { it.id } + radio2.map { it.id },
        )
        val sameArtist = RadioFilter.filter(
            artistJob.await(),
            blocked + seeds + radio1.map { it.id } + radio2.map { it.id } + fameRadio.map { it.id },
        )
        val known = (radio1 + radio2 + fameRadio + sameArtist).map { it.id }.toSet()
        val trend = RadioFilter.filter(trendJob.await(), blocked + seeds + known)

        // Thin pool = the same few songs keep coming back. Widen it instead of looping: radios of a few
        // songs from the pool itself (a second hop, so the feed drifts to new songs of the same vibe),
        // other artists the user likes, and songs for the predicted mood.
        var wide: List<SongItem> = emptyList()
        if (radio1.size + radio2.size + fameRadio.size + sameArtist.size < 24) {
            val hopSeeds = (radio1.take(8) + radio2.take(6) + sameArtist.take(3)).shuffled().take(3)
            val hopJobs = hopSeeds.map { h ->
                async {
                    runCatching { YouTube.next(WatchEndpoint(videoId = h.id, playlistId = "RDAMVM${h.id}")).getOrNull()?.items.orEmpty() }
                        .getOrDefault(emptyList<SongItem>())
                }
            }
            val favJob = async { runCatching { favoriteArtistSongs() }.getOrDefault(emptyList<SongItem>()) }
            val moodNow = MoodState.active()
            val moodWideJob = async { if (moodNow == null) emptyList<SongItem>() else runCatching { moodSongs(moodNow) }.getOrDefault(emptyList<SongItem>()) }
            val raw = hopJobs.flatMap { it.await() } + favJob.await() + moodWideJob.await()
            wide = RadioFilter.filter(raw.distinctBy { it.id }, blocked + seeds + known + trend.map { it.id })
        }
        if (radio1.isEmpty() && radio2.isEmpty() && fameRadio.isEmpty() && sameArtist.isEmpty() && wide.isEmpty()) return@coroutineScope emptyList()

        val scores = engine.scoreAll((radio1 + radio2 + fameRadio + sameArtist + trend + wide).map { featuresOf(it) })
        // Language lock: a Hindi listener keeps getting Hindi, other languages never flood in suddenly.
        val preferredLangs = runCatching { engine.preferredLanguages() }.getOrDefault(emptySet())

        // The mood the app predicts for this situation (recent reactions + what fits this time / earphones / charging).
        val activeMood = MoodState.active()

        fun rate(item: SongItem, base: Double, matchLead: Boolean = true): Pair<Candidate, Double>? {
            val f = featuresOf(item)
            val taste = scores[f.id] ?: 0.0
            if (taste <= -2.0) return null // clearly turned against this kind of song
            if (LanguageGate.isOffLanguage(f.language, preferredLangs)) return null
            var s = base + 0.5 * taste.coerceIn(-2.0, 6.0) + Math.random() * 0.3
            if (matchLead && leadFeat != null) {
                val sameLang = f.language == leadFeat.language
                s += when {
                    sameLang -> 0.5
                    f.language == "latin" || leadFeat.language == "latin" -> -0.2
                    else -> -0.8
                }
                if (f.mood != null && f.mood == leadFeat.mood) s += 0.4
                if (leadArtist != null && f.artists.contains(leadArtist)) s += 0.9
            }
            if (activeMood != null && f.mood == activeMood) s += 0.5
            return Candidate(item, null, f) to s
        }

        val rated = ArrayList<Pair<Candidate, Double>>()
        val n1 = radio1.size.coerceAtLeast(1).toDouble()
        radio1.forEachIndexed { i, it -> rate(it, 2.0 * (1.0 - i / n1))?.let { r -> rated += r } }
        val n2 = radio2.size.coerceAtLeast(1).toDouble()
        radio2.forEachIndexed { i, it -> rate(it, 1.0 * (1.0 - i / n2))?.let { r -> rated += r } }
        // Past favourites: small spread in an active session, equal footing with the newest winner in a new one.
        val nf = fameRadio.size.coerceAtLeast(1).toDouble()
        val fameBase = if (freshSession) 0.8 else 1.7
        fameRadio.forEachIndexed { i, it -> rate(it, fameBase * (1.0 - i / nf), matchLead = freshSession)?.let { r -> rated += r } }
        sameArtist.forEach { rate(it, 1.0)?.let { r -> rated += r } }
        val nw = wide.size.coerceAtLeast(1).toDouble()
        wide.forEachIndexed { i, it -> rate(it, 0.9 * (1.0 - i / nw))?.let { r -> rated += r } }

        // Best first, at most 2 songs per artist (extras only if nothing else is left).
        val sorted = rated.sortedByDescending { it.second }.map { it.first }.distinctBy { it.f.id }
        val perArtist = HashMap<String, Int>()
        val kept = ArrayList<Candidate>()
        val extra = ArrayList<Candidate>()
        for (c in sorted) {
            val a = c.f.artists.firstOrNull()
            if (a == null || (perArtist[a] ?: 0) < 2) {
                if (a != null) perArtist[a] = (perArtist[a] ?: 0) + 1
                kept += c
            } else extra += c
        }
        val narrow = (kept + extra).toMutableList()
        if (narrow.isEmpty()) return@coroutineScope emptyList()

        // Spice: trending + artists the user has never seen (from the second winner's radio).
        val unseen = engine.unseenArtists(radio2.map { featuresOf(it) })
        val spice = (
            trend.filter { (scores[it.id] ?: 0.0) > -2.0 }.map { Candidate(it, null, featuresOf(it)) } +
                radio2.filter { it.id in unseen }.map { Candidate(it, null, featuresOf(it)) }
            ).filter { !LanguageGate.isOffLanguage(it.f.language, preferredLangs) }.shuffled().toMutableList()

        val out = ArrayList<Candidate>(size)
        while (out.size < size && (narrow.isNotEmpty() || spice.isNotEmpty())) {
            // The first card is always a close match.
            val useSpice = out.isNotEmpty() && spice.isNotEmpty() && (narrow.isEmpty() || Math.random() < SPICE_RATIO)
            val pick = if (useSpice) {
                val p = spice.removeAt(0)
                narrow.removeAll { it.f.id == p.f.id }
                p
            } else {
                narrow.removeAt(0)
            }
            if (out.none { it.f.id == pick.f.id }) out += pick
        }
        out
    }

    private suspend fun onlineBatch(size: Int, blocked: Set<String>, seeds: List<String>): List<Candidate> = coroutineScope {
        // Brand-new user (no signals, no library, no search, nothing playing): there is nothing personal to seed
        // from yet, so start from what is popular in the user's region (the charts) and learn from there.
        // The first likes / skips / full plays then steer the very next batches (see refreshFeedTail).
        val radioSeeds = if (seeds.isNotEmpty()) seeds else {
            trending().map { it.id }.filter { it !in blocked }.shuffled().take(3)
        }
        if (radioSeeds.isEmpty()) return@coroutineScope emptyList()
        val radios = radioSeeds.map { seed ->
            async { runCatching { YouTube.next(WatchEndpoint(videoId = seed, playlistId = "RDAMVM$seed")).getOrNull()?.items.orEmpty() }.getOrDefault(emptyList()) }
        }
        val trendingJob = async { trending() }
        val artistJob = async { favoriteArtistSongs() }
        val mood = MoodState.active()
        val moodJob = async { if (mood == null) emptyList() else moodSongs(mood) }
        val radioOnly = RadioFilter.filter(radios.awaitAll().flatten(), blocked + seeds)
        // Extra recall channel (like Embeat's "same artist"): songs by the artists the user favours right now.
        val artistItems = RadioFilter.filter(artistJob.await(), blocked + seeds + radioOnly.map { it.id })
        val radio = radioOnly + artistItems
        val trendingItems = RadioFilter.filter(trendingJob.await(), blocked + radio.map { it.id })
        val moodItems = RadioFilter.filter(moodJob.await(), blocked + seeds + radio.map { it.id } + trendingItems.map { it.id })
        if (radio.isEmpty() && trendingItems.isEmpty() && moodItems.isEmpty()) return@coroutineScope emptyList()

        val radioC = radio.map { Candidate(it, null, featuresOf(it)) }
        val trendC = trendingItems.map { Candidate(it, null, featuresOf(it)) }
        if (moodItems.isEmpty()) return@coroutineScope mix(radioC, trendC, size)

        // Mood picked: ~60% songs that fit the mood (in the user's language), the rest from taste + radio.
        // Mood songs the user has clearly turned against are dropped, same as in the taste list.
        val moodScores = engine.scoreAll(moodItems.map { featuresOf(it) })
        val moodC = moodItems.map { Candidate(it, null, featuresOf(it)) }
            .filter { (moodScores[it.f.id] ?: 0.0) > -2.0 }
            .let { list -> LanguageGate.filter(list, runCatching { engine.preferredLanguages() }.getOrDefault(emptySet())) { it.f.language } }
            .shuffled()
        val moodN = (size * 0.6).roundToInt().coerceAtMost(moodC.size)
        val rest = mix(radioC, trendC, (size - moodN).coerceAtLeast(0))
        val out = ArrayList<Candidate>(size)
        val mq = moodC.take(moodN).toMutableList()
        val rq = rest.toMutableList()
        // The first card already fits the mood, then they alternate.
        while (mq.isNotEmpty() || rq.isNotEmpty()) {
            if (mq.isNotEmpty() && (out.isEmpty() || rq.isEmpty() || Math.random() < 0.6)) out += mq.removeAt(0) else out += rq.removeAt(0)
        }
        out
    }

    private suspend fun offlineBatch(size: Int, blocked: Set<String>): List<Candidate> {
        val pool = engine.offlineCandidates().filter { it.id !in blocked }
        return mix(pool.map { Candidate(null, it, TasteEngine.featuresOf(it)) }, emptyList(), size)
    }

    private suspend fun mix(pool: List<Candidate>, trending: List<Candidate>, size: Int): List<Candidate> {
        val scores = engine.scoreAll(pool.map { it.f } + trending.map { it.f })
        val unseen = engine.unseenArtists(pool.map { it.f })
        val exploreRatio = if (engine.skipStreak() >= 3) 0.4 else 0.2

        // Anything the user clearly turned against (-2 or lower) is dropped from the taste lists.
        val preferredLangs = runCatching { engine.preferredLanguages() }.getOrDefault(emptySet())
        val eligible = LanguageGate.filter(pool.filter { (scores[it.f.id] ?: 0.0) > -2.0 }, preferredLangs) { it.f.language }
        val exploreList = eligible.filter { it.f.id in unseen }.shuffled()
        val activeMood = MoodState.active()
        // A song whose title fits the inferred mood gets a small bump (context-aware ranking).
        fun moodFit(c: Candidate) = if (activeMood != null && c.f.mood == activeMood) 0.6 else 0.0
        val tasteList = eligible.filter { it.f.id !in unseen }.sortedByDescending { (scores[it.f.id] ?: 0.0) + moodFit(it) + Math.random() * 0.8 }

        val exploreN = (size * exploreRatio).roundToInt()
        // Strategy by history size (hybrid recommender idea): no history -> lean on trending/popular,
        // little history -> mixed, rich history -> mostly taste.
        val history = engine.positiveCount()
        val trendRatio = when {
            history == 0 -> 0.25
            history < 5 -> 0.15
            else -> 0.1
        }
        val trendN = if (trending.isEmpty()) 0 else (size * trendRatio).roundToInt().coerceAtLeast(1)
        val tasteN = (size - exploreN - trendN).coerceAtLeast(0)

        val taste = tasteList.take(tasteN).toMutableList()
        val explore = exploreList.take(exploreN).toMutableList()
        val trend = trending.filter { (scores[it.f.id] ?: 0.0) > -2.0 && !LanguageGate.isOffLanguage(it.f.language, preferredLangs) }
            .shuffled().take(trendN).toMutableList()

        // Shortfalls are filled from whatever is left, best taste match first.
        var missing = size - taste.size - explore.size - trend.size
        if (missing > 0) {
            val used = (taste + explore + trend).map { it.f.id }.toSet()
            val rest = (tasteList + exploreList).filter { it.f.id !in used }.take(missing)
            taste += rest
            missing -= rest.size
        }
        val result = interleave(taste, explore, trend)
        if (result.isEmpty() && (pool.isNotEmpty() || trending.isNotEmpty())) {
            return (pool + trending).shuffled().take(size)
        }
        return result
    }

    /** Spreads explore/trending picks through the batch instead of clumping them at the end. */
    private fun interleave(taste: MutableList<Candidate>, explore: MutableList<Candidate>, trend: MutableList<Candidate>): List<Candidate> {
        val out = ArrayList<Candidate>()
        while (taste.isNotEmpty() || explore.isNotEmpty() || trend.isNotEmpty()) {
            val total = taste.size + explore.size + trend.size
            val r = Math.random() * total
            val src = when {
                r < taste.size -> taste
                r < taste.size + explore.size -> explore
                else -> trend
            }
            // The very first card should be a taste match when we have one.
            val pick = if (out.isEmpty() && taste.isNotEmpty()) taste else src
            out += pick.removeAt(0)
        }
        return out
    }

    /** Songs for the picked mood, searched in the user's main language. Two queries so batches differ. */
    private suspend fun moodSongs(mood: Mood): List<SongItem> = coroutineScope {
        val lang = engine.topLanguage()
        (1..2).map {
            async {
                runCatching {
                    YouTube.search(MoodState.queryFor(mood, lang), YouTube.SearchFilter.FILTER_SONG)
                        .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>()
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().distinctBy { it.id }
    }

    /** Songs of the user's favourite artists plus the artists that usually follow the current one (empty until there is history). */
    private suspend fun favoriteArtistSongs(): List<SongItem> = coroutineScope {
        (engine.topArtists(2) + engine.likelyNextArtists(2)).distinct().take(3).map { name ->
            async {
                runCatching {
                    YouTube.search(name, YouTube.SearchFilter.FILTER_SONG)
                        .getOrNull()?.items.orEmpty().filterIsInstance<SongItem>().take(8)
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().distinctBy { it.id }
    }

    /**
     * Final shaping of a batch (ideas from For You's diversity limits, Embeat's same-artist ratio control
     * and the sequence-aware "flow" of the RNN recommender):
     *  1. at most 2 songs per artist in one batch, the extras move to the end;
     *  2. the order is smoothed greedily: next song = the one (among the next 4) that is not the same
     *     artist as the previous one and is closest in language / mood, so the feed flows instead of jumping.
     * The first card never changes.
     */
    private fun shape(batch: List<Candidate>): List<Candidate> {
        if (batch.size < 3) return batch
        val counts = HashMap<String, Int>()
        val kept = ArrayList<Candidate>()
        val extra = ArrayList<Candidate>()
        for (c in batch) {
            val a = c.f.artists.firstOrNull()
            if (a == null || (counts[a] ?: 0) < 2) {
                if (a != null) counts[a] = (counts[a] ?: 0) + 1
                kept += c
            } else extra += c
        }
        val pool = (kept + extra).toMutableList()
        val out = ArrayList<Candidate>(pool.size)
        out += pool.removeAt(0)
        while (pool.isNotEmpty()) {
            val prev = out.last().f
            val window = pool.take(4)
            val best = window.withIndex().minByOrNull { (i, c) ->
                var penalty = 0.15 * i
                if (c.f.artists.firstOrNull() != null && c.f.artists.firstOrNull() == prev.artists.firstOrNull()) penalty += 2.0
                if (c.f.language != prev.language) penalty += 1.0
                if (c.f.mood != null && prev.mood != null && c.f.mood != prev.mood) penalty += 0.5
                penalty
            }!!.index
            out += pool.removeAt(best)
        }
        return out
    }

    private suspend fun trending(): List<SongItem> {
        val cached = trendingCache
        if (cached != null && System.currentTimeMillis() - cached.first < 30 * 60_000L) return cached.second
        val items = runCatching {
            YouTube.getChartsPage().getOrNull()?.sections.orEmpty().flatMap { it.items }.filterIsInstance<SongItem>()
        }.getOrDefault(emptyList())
        if (items.isNotEmpty()) trendingCache = System.currentTimeMillis() to items
        return items
    }

    private fun featuresOf(item: SongItem) = SongFeatures(
        id = item.id,
        artists = item.artists.map { it.name.trim().lowercase() },
        language = TasteEngine.detectLanguage(item.title + " " + item.artists.joinToString(" ") { it.name }),
        era = null,
        mood = MoodDetector.fromText(item.title),
    )

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
