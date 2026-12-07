/**
 * Snipchat in-app updater.
 * Reads the latest release (APK) + README.md (changelog) from github.com/mrtuik/LoveMusicUpdates.
 * Public repo -> no token needed.
 */

package com.metrolist.music.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.metrolist.music.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class LoveUpdateInfo(
    val tag: String,
    val version: String,
    val changelog: String,
    val apkUrl: String,
    val apkSize: Long,
    val date: String,
)

sealed interface LoveInstallState {
    data object Idle : LoveInstallState

    data class Downloading(val progress: Float, val doneBytes: Long = 0L, val totalBytes: Long = 0L) : LoveInstallState

    data class Ready(val file: File) : LoveInstallState

    data class Error(val message: String) : LoveInstallState
}

object LoveUpdater {
    // Change only these two if the updates repo ever moves.
    private const val OWNER = "mrtuik"
    private const val REPO = "LoveMusicUpdates"

    private const val CHECK_INTERVAL_MS = 5 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _update = MutableStateFlow<LoveUpdateInfo?>(null)
    val update: StateFlow<LoveUpdateInfo?> = _update

    private val _installState = MutableStateFlow<LoveInstallState>(LoveInstallState.Idle)
    val installState: StateFlow<LoveInstallState> = _installState

    /** Short human-readable result of the last update check (shown in Settings > Changelog). */
    private val _status = MutableStateFlow("Not checked yet")
    val status: StateFlow<String> = _status

    private var lastCheck = 0L

    private fun open(url: String, accept: String = "application/vnd.github+json"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Snipchat-Updater")
            setRequestProperty("Accept", accept)
        }

    private fun httpGet(url: String, accept: String = "application/vnd.github+json"): String {
        val c = open(url, accept)
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private data class Found(val tag: String, val apkUrl: String, val apkSize: Long, val date: String, val body: String)

    /**
     * Newest published release that has an APK. We do NOT use GitHub's "releases/latest": it sorts by commit
     * date and honours the "Latest" flag, so re-tagged / duplicate releases could hide the newest build.
     */
    private fun fromApi(): Found? {
        val arr = JSONArray(httpGet("https://api.github.com/repos/$OWNER/$REPO/releases?per_page=30"))
        var best: Found? = null
        var bestTime = ""
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft", false)) continue
            val assets = r.optJSONArray("assets") ?: continue
            var apkUrl: String? = null
            var apkSize = 0L
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.getString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.getString("browser_download_url")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl == null) continue
            val published = r.optString("published_at", "").ifBlank { r.optString("created_at", "") }
            if (best == null || published > bestTime) {
                bestTime = published
                best = Found(r.getString("tag_name"), apkUrl, apkSize, published.take(10), r.optString("body", ""))
            }
        }
        return best
    }

    /** Fallback when the GitHub API refuses (rate limit 403 on shared mobile IPs): plain pages have no such limit. */
    private fun fromWeb(): Found? {
        val html = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        val atom = httpGet("https://github.com/$OWNER/$REPO/releases.atom", html)
        val tags =
            Regex("""/$OWNER/$REPO/releases/tag/([^"<\s]+)""")
                .findAll(atom).map { it.groupValues[1] }.distinct().take(8).toList()
        for (tag in tags) {
            val page = httpGet("https://github.com/$OWNER/$REPO/releases/expanded_assets/$tag", html)
            val href =
                Regex("""href="(/$OWNER/$REPO/releases/download/[^"]+\.apk)"""", RegexOption.IGNORE_CASE)
                    .find(page)?.groupValues?.get(1) ?: continue
            return Found(tag, "https://github.com$href", 0L, "", "")
        }
        return null
    }

    /** Looks at GitHub; sets [update] only when a NEWER version than the installed one exists. */
    suspend fun check(force: Boolean = false) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!force && now - lastCheck < CHECK_INTERVAL_MS) return@withContext
            val installed = BuildConfig.BASE_VERSION_NAME
            runCatching {
                val found = runCatching { fromApi() }.getOrElse { fromWeb() }
                lastCheckDone(now)
                if (found == null) {
                    _update.value = null
                    _status.value = "Installed $installed - no release with an APK found"
                    return@runCatching
                }
                if (Updater.compareVersions(found.tag, installed) <= 0) {
                    _update.value = null
                    _status.value = "Installed $installed - latest ${found.tag} (up to date)"
                    return@runCatching
                }
                // Changelog comes from README.md (repo details are never shown). Fallback: release notes.
                val readme =
                    runCatching {
                        httpGet("https://raw.githubusercontent.com/$OWNER/$REPO/HEAD/README.md?t=$now")
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                val newInfo =
                    LoveUpdateInfo(
                        tag = found.tag,
                        version = found.tag.removePrefix("v").removePrefix("V"),
                        changelog = (readme ?: found.body).trim(),
                        apkUrl = found.apkUrl,
                        apkSize = found.apkSize,
                        date = found.date,
                    )
                if (_update.value?.tag != newInfo.tag) _installState.value = LoveInstallState.Idle
                _update.value = newInfo
                _status.value = "Installed $installed - update ${found.tag} available"
            }.onFailure {
                _status.value = "Installed $installed - update check failed: ${it.message ?: it::class.simpleName}"
            }
        }

    /** Changelog text (README.md of the updates repo) for the Settings > Changelog sheet. */
    suspend fun fetchChangelog(): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                _update.value?.changelog?.takeIf { it.isNotBlank() }
                    ?: httpGet("https://raw.githubusercontent.com/$OWNER/$REPO/HEAD/README.md?t=${System.currentTimeMillis()}")
                        .trim()
            }
        }

    private fun lastCheckDone(t: Long) {
        lastCheck = t
    }

    fun startDownload(context: Context) {
        val info = _update.value ?: return
        if (_installState.value is LoveInstallState.Downloading) return
        val appCtx = context.applicationContext
        _installState.value = LoveInstallState.Downloading(0f)
        scope.launch {
            runCatching {
                val dir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "Snipchat-${info.tag}.apk")
                val c = open(info.apkUrl)
                try {
                    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
                    val total = c.contentLengthLong.takeIf { it > 0 } ?: info.apkSize
                    c.inputStream.use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(128 * 1024)
                            var done = 0L
                            var lastEmitAt = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                // Time-based updates (~10/s) so the bar glides instead of jumping in 1% steps.
                                val t = System.nanoTime() / 1_000_000L
                                if (total > 0 && t - lastEmitAt >= 100L) {
                                    lastEmitAt = t
                                    _installState.value =
                                        LoveInstallState.Downloading((done.toFloat() / total).coerceIn(0f, 1f), done, total)
                                }
                            }
                        }
                    }
                } finally {
                    c.disconnect()
                }
                _installState.value = LoveInstallState.Ready(out)
                install(appCtx, out)
            }.onFailure {
                _installState.value = LoveInstallState.Error(it.message ?: "Download failed")
            }
        }
    }

    fun install(context: Context, file: File) {
        val ctx = context.applicationContext
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            // User must allow "Install unknown apps" for Snipchat once, then tap Install again.
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.FileProvider", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
