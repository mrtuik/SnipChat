/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.constants.RecentSearchedSongsKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Songs the user opened from search, kept as a small JSON list in DataStore (newest first). */
object RecentSearchedSongs {
    data class Entry(
        val id: String,
        val title: String,
        val artist: String,
        val thumbnail: String,
    )

    private const val MAX = 15

    fun decode(raw: String): List<Entry> =
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.getString("id"), o.optString("title"), o.optString("artist"), o.optString("thumb"))
            }
        }.getOrDefault(emptyList())

    fun encode(list: List<Entry>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("artist", it.artist)
                    .put("thumb", it.thumbnail),
            )
        }
        return arr.toString()
    }

    fun withSong(raw: String, item: SongItem): String {
        val entry = Entry(item.id, item.title, item.artists.joinToString { it.name }, item.thumbnail)
        return encode((listOf(entry) + decode(raw).filter { it.id != entry.id }).take(MAX))
    }

    fun moveToFront(raw: String, id: String): String {
        val list = decode(raw)
        val hit = list.firstOrNull { it.id == id } ?: return raw
        return encode(listOf(hit) + list.filter { it.id != id })
    }

    fun without(raw: String, id: String): String = encode(decode(raw).filter { it.id != id })

    /** Fire-and-forget: remember that [item] was opened from search. */
    fun record(context: Context, item: SongItem) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                app.dataStore.edit { prefs ->
                    prefs[RecentSearchedSongsKey] = withSong(prefs[RecentSearchedSongsKey].orEmpty(), item)
                }
            }
        }
    }
}
