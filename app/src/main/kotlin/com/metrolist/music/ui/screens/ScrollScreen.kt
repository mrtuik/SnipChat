package com.metrolist.music.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.metrolist.music.LocalDatabase
import com.metrolist.music.constants.ScrollSwipeHintShownKey
import com.metrolist.music.ui.menu.AddToPlaylistDialog
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.extensions.metadata
import com.metrolist.music.ui.utils.resize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.metrolist.music.taste.SignalKind
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.media3.common.Player
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.db.entities.ArtistEntity
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.LinearEasing
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import androidx.compose.material3.CircularProgressIndicator
import com.metrolist.music.LocalDownloadUtil
import com.metrolist.music.playback.ExoDownloadService
import com.metrolist.music.extensions.toggleRepeatMode
import com.metrolist.music.taste.TasteEngine
import com.metrolist.music.ui.theme.SpotifyGreen
import androidx.compose.foundation.layout.width

/**
 * Reels-style "Scroll" tab. It does NOT own a player: it is a vertical pager over the
 * existing playback queue, so audio keeps playing in the background with the normal
 * media notification. Swiping jumps to that queue item; the service already loads
 * more radio songs automatically when the queue runs low.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ScrollScreen(navController: NavController) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val windows by playerConnection.queueWindows.collectAsStateWithLifecycle()
    val currentIndex by playerConnection.currentWindowIndex.collectAsStateWithLifecycle()
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val song by playerConnection.currentSong.collectAsStateWithLifecycle()
    val liked = song?.song?.liked == true
    val context = LocalContext.current
    val database = LocalDatabase.current
    var showPlaylistDialog by remember { mutableStateOf(false) }
    val (hintShown, setHintShown) = rememberPreference(ScrollSwipeHintShownKey, defaultValue = false)

    val scope = rememberCoroutineScope()
    // Opening the tab always switches to the taste-based feed (keeps the current song, replaces what is upcoming).
    LaunchedEffect(Unit) { playerConnection.service.ensurePersonalFeed() }
    var pullProgress by remember { mutableFloatStateOf(0f) }
    var refreshing by remember { mutableStateOf(false) }
    val refreshFeed: (String?) -> Unit = { seedId ->
        refreshing = true
        playerConnection.service.startPersonalFeed(seedId)
        scope.launch {
            delay(1500)
            refreshing = false
        }
    }
    val taste = remember(database) { TasteEngine.get(database) }

    // Mood is inferred automatically inside the feed (listening behaviour + time of day); no UI for it.
    val repeatMode by playerConnection.repeatMode.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }

    if (windows.isEmpty()) {
        // If the feed is still empty after a while there is most likely no connection (and nothing downloaded).
        var tookLong by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(8000)
            tookLong = true
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text(
                text = if (tookLong) "Nothing to play yet. Check your internet connection." else "Building your feed…",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }

    // NOTE: rememberPagerState is rememberSaveable, so when coming back to this tab it restores the
    // OLD page (not the song playing now). We therefore always re-align the pager with the player
    // first, and only after that do we let swipes drive playback.
    val pagerState = rememberPagerState(
        initialPage = currentIndex.coerceIn(0, windows.lastIndex),
        pageCount = { windows.size },
    )
    val latestWindows by rememberUpdatedState(windows)
    val latestIndex by rememberUpdatedState(currentIndex)
    var aligned by remember { mutableStateOf(false) }

    // 1) Player -> pager: whenever the playing song / queue changes (mini player, notification,
    //    search, song ended, queue replaced...) the pager jumps to the current song.
    LaunchedEffect(currentIndex, windows) {
        if (currentIndex !in windows.indices) return@LaunchedEffect
        // Don't fight a finger that is still dragging.
        if (pagerState.isScrollInProgress) {
            snapshotFlow { pagerState.isScrollInProgress }.first { !it }
        }
        val target = latestIndex.coerceIn(0, latestWindows.lastIndex)
        if (pagerState.currentPage != target) {
            if (!aligned) {
                pagerState.scrollToPage(target) // first entry: no animation, no flash of old song
            } else if (kotlin.math.abs(pagerState.currentPage - target) > 1) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(target)
            }
        }
        aligned = true
    }

    // 2) Pager -> player: only a settled swipe that differs from what is playing changes the song.
    LaunchedEffect(pagerState, aligned) {
        if (!aligned) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val w = latestWindows.getOrNull(page) ?: return@collect
                val player = playerConnection.player
                if (page != playerConnection.currentWindowIndex.value) {
                    player.seekToDefaultPosition(w.firstPeriodIndex)
                    // Swiping always means "play this song", even when the previous one was paused
                    // (or the player was left idle after an error).
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    player.playWhenReady = true
                    player.play()
                    // Safety: if something paused it again right after the swipe, start it once more.
                    delay(400)
                    if (pagerState.settledPage == page && !player.playWhenReady) player.play()
                }
                // Re-picking after a song change is done by the service (MusicService.scheduleFeedRepick),
                // so swipes here and the mini player behave the same.
            }
    }

    // Endless feed: the service refills on every song change, but a refill can come back empty
    // (offline blip, everything filtered). So while the user is near the end we keep nudging it.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage to latestWindows.size }
            .collectLatest { (page, size) ->
                var tries = 0
                while (size - page - 1 < 6 && tries < 8) {
                    playerConnection.service.topUpFeed()
                    tries++
                    delay(2000)
                    if (latestWindows.size != size) break
                }
            }
    }

    // Progress polling (only the visible page uses it).
    var progress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying, currentIndex) {
        while (true) {
            val p = playerConnection.player
            val d = p.duration
            durationMs = if (d > 0) d else 0L
            if (!dragging) {
                positionMs = p.currentPosition.coerceAtLeast(0L)
                progress = if (d > 0) (positionMs.toFloat() / d).coerceIn(0f, 1f) else 0f
            }
            delay(250)
        }
    }
    // "Loading" = buffering, not started yet, duration unknown, or a playback (network) error: the timeline shimmers.
    val playbackState by playerConnection.playbackState.collectAsStateWithLifecycle()
    val playbackError by playerConnection.error.collectAsStateWithLifecycle()
    val songLoading = playbackState == Player.STATE_BUFFERING ||
        playbackState == Player.STATE_IDLE ||
        playbackError != null ||
        durationMs <= 0L

    // First swipe dismisses the hint for good.
    LaunchedEffect(pagerState, hintShown) {
        if (!hintShown) {
            snapshotFlow { pagerState.isScrollInProgress }.collect { scrolling ->
                if (scrolling) {
                    setHintShown(true)
                }
            }
        }
    }

    val currentMeta = windows.getOrNull(currentIndex)?.mediaItem?.metadata
    val latestMeta by rememberUpdatedState(currentMeta)
    val downloadUtil = LocalDownloadUtil.current
    val download by downloadUtil
        .getDownload(currentMeta?.id ?: "")
        .collectAsStateWithLifecycle(initialValue = null)
    AddToPlaylistDialog(
        isVisible = showPlaylistDialog && currentMeta != null,
        onGetSong = {
            currentMeta?.let { m -> database.withTransaction { insert(m) } }
            listOfNotNull(currentMeta?.id)
        },
        onGetSongIds = { listOfNotNull(currentMeta?.id) },
        onDismiss = { showPlaylistDialog = false },
    )

    val latestRefresh by rememberUpdatedState(refreshFeed)
    Box(
        Modifier
            .fillMaxSize()
            // Pull-to-refresh: a downward drag that STARTS in the top 30% of the screen refreshes the feed.
            // Everything else (swipes anywhere else, swipes up) still goes to the pager untouched.
            .pointerInput(Unit) {
                val threshold = 96.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.position.y > size.height * 0.30f) return@awaitEachGesture
                    var lastY = down.position.y
                    var total = 0f
                    var totalX = 0f
                    var lastX = down.position.x
                    var pulling = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        total += change.position.y - lastY
                        totalX += kotlin.math.abs(change.position.x - lastX)
                        lastY = change.position.y
                        lastX = change.position.x
                        if (!pulling) {
                            if (total < -viewConfiguration.touchSlop) break // upward: pager's job
                            if (total > viewConfiguration.touchSlop && total > totalX) pulling = true
                        }
                        if (pulling) {
                            change.consume()
                            pullProgress = (total / threshold).coerceIn(0f, 1f)
                        }
                    }
                    val fire = pulling && total >= threshold
                    pullProgress = 0f
                    if (fire) latestRefresh(latestMeta?.id)
                }
            },
    ) {
    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize().background(Color.Black),
        beyondViewportPageCount = 1,
    ) { page ->
        val meta = windows[page].mediaItem.metadata
        val isCurrent = page == currentIndex
        Box(
            Modifier
                .fillMaxSize()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (isCurrent) playerConnection.togglePlayPause() },
                    onDoubleClick = {
                        if (isCurrent && !liked) {
                            playerConnection.toggleLike()
                            scope.launch {
                                delay(700)
                                playerConnection.service.refreshFeedTail()
                            }
                        }
                    },
                ),
        ) {
            val art = meta?.thumbnailUrl?.resize(800, 800)
            val bgArt = meta?.thumbnailUrl?.resize(96, 96)
            // Blurred, darkened copy of the cover = the tinted background.
            AsyncImage(
                model = bgArt,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(24.dp).alpha(0.6f),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(0.85f), Color.Black.copy(0.35f), Color.Black.copy(0.9f)),
                    ),
                ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                    .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                    .padding(top = 56.dp, bottom = 8.dp),
            ) {
                Spacer(Modifier.weight(1f))

                // Cover card. A soft gradient on its lower half keeps the icon column readable on bright art.
                Box(
                    Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f),
                ) {
                    AsyncImage(
                        model = art,
                        contentDescription = meta?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.55f)
                            .clip(RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp))
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.55f)))),
                    )
                    if (isCurrent && !isPlaying) {
                        Icon(
                            painter = painterResource(R.drawable.play),
                            contentDescription = null,
                            tint = Color.White.copy(0.9f),
                            modifier = Modifier.align(Alignment.Center).size(72.dp),
                        )
                    }
                }

                Spacer(Modifier.height(36.dp))

                // Title, then the artists with an Instagram-style Follow button. Right side is left free
                // for the icon column.
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 72.dp)) {
                    Text(
                        meta?.title.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            meta?.artists?.joinToString { it.name }.orEmpty(),
                            color = Color.White.copy(0.7f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isCurrent && meta != null) {
                            Spacer(Modifier.width(10.dp))
                            FollowChip(meta)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Play / pause + thin timeline on one line, like Resso (the timeline shimmers while loading).
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp, end = 72.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isCurrent) {
                        IconButton(onClick = { playerConnection.togglePlayPause() }) {
                            Icon(
                                painter = painterResource(if (isPlaying) R.drawable.pause else R.drawable.play),
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        ThinTimeline(
                            modifier = Modifier.weight(1f),
                            progress = progress,
                            loading = songLoading,
                            onDrag = { f ->
                                dragging = true
                                progress = f
                            },
                            onSeek = { f ->
                                val d = playerConnection.player.duration
                                if (d > 0) playerConnection.seekTo((f * d).toLong())
                                dragging = false
                            },
                        )
                    }
                }
            }

            // Instagram-style vertical icon column on the right. Its last icon sits on the timeline level.
            if (isCurrent) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                        .padding(bottom = 8.dp, end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconButton(onClick = {
                        playerConnection.toggleLike()
                        scope.launch {
                            delay(700)
                            playerConnection.service.refreshFeedTail()
                        }
                    }) {
                        Icon(
                            painter = painterResource(if (liked) R.drawable.favorite else R.drawable.favorite_border),
                            contentDescription = "Like",
                            tint = if (liked) SpotifyGreen else Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    IconButton(onClick = {
                        meta?.id?.let { id ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=$id")
                            }
                            context.startActivity(Intent.createChooser(send, null))
                        }
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.share),
                            contentDescription = "Share",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    IconButton(onClick = { showPlaylistDialog = true }) {
                        Icon(
                            painter = painterResource(R.drawable.playlist_add),
                            contentDescription = "Add to playlist",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    // Download: tap to save, spinner while downloading (tap cancels), green check-circle when saved.
                    IconButton(onClick = {
                        val m = meta ?: return@IconButton
                        when (download?.state) {
                            Download.STATE_COMPLETED -> Unit
                            Download.STATE_QUEUED, Download.STATE_DOWNLOADING ->
                                DownloadService.sendRemoveDownload(context, ExoDownloadService::class.java, m.id, false)
                            else -> downloadUtil.download(m)
                        }
                    }) {
                        when (download?.state) {
                            Download.STATE_COMPLETED -> Icon(
                                painter = painterResource(R.drawable.offline),
                                contentDescription = "Downloaded",
                                tint = SpotifyGreen,
                                modifier = Modifier.size(26.dp),
                            )
                            Download.STATE_QUEUED, Download.STATE_DOWNLOADING -> CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            else -> Icon(
                                painter = painterResource(R.drawable.download),
                                contentDescription = "Download",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    IconButton(onClick = playerConnection.player::toggleRepeatMode) {
                        Icon(
                            painter = painterResource(if (repeatMode == Player.REPEAT_MODE_ONE) R.drawable.repeat_one else R.drawable.repeat),
                            contentDescription = "Repeat",
                            tint = if (repeatMode != Player.REPEAT_MODE_OFF) SpotifyGreen else Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    // More (vertical three dots): lowest icon, level with the timeline.
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                painter = painterResource(R.drawable.more_vert),
                                contentDescription = "More",
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Refresh feed") },
                                onClick = { menuOpen = false; refreshFeed(currentMeta?.id) },
                            )
                            DropdownMenuItem(
                                text = { Text("Not interested") },
                                onClick = {
                                    menuOpen = false
                                    currentMeta?.let { m ->
                                        scope.launch {
                                            withContext(Dispatchers.IO) { taste.recordEvent(m, SignalKind.DISLIKE) }
                                            playerConnection.service.refreshFeedTail()
                                        }
                                        playerConnection.player.seekToNextMediaItem()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (refreshing || pullProgress > 0f) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                .padding(top = 64.dp)
                .offset(y = (pullProgress * 28f).dp)
                .size(32.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            if (refreshing) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White,
                )
            } else {
                androidx.compose.material3.CircularProgressIndicator(
                    progress = { pullProgress }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White,
                )
            }
        }
    }

    // Top bar: back on the left, title in the middle, vertical three dots on the right.
    Row(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .height(56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = {
            if (!navController.popBackStack()) navController.navigate(Screens.Home.route)
        }) {
            Icon(
                painter = painterResource(R.drawable.arrow_back),
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            "For You",
            color = Color.White.copy(0.8f),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        // The three dots now live in the icon column (like Instagram); keep the title centred.
        Spacer(Modifier.size(48.dp))
    }

    AnimatedVisibility(
        visible = !hintShown,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp),
    ) {
        val t = rememberInfiniteTransition(label = "swipeHint")
        val lift by t.animateFloat(
            initialValue = 0f,
            targetValue = -18f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "lift",
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer { translationY = lift.dp.toPx() },
        ) {
            Icon(
                painter = painterResource(R.drawable.expand_less),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(36.dp),
            )
            Text("Swipe up", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
    }
}

/**
 * Thin (2dp) Resso-style timeline. Tap or drag to seek. While [loading] (buffering / not started / network error)
 * the bar shows a moving shimmer instead of progress.
 */
@Composable
private fun ThinTimeline(
    modifier: Modifier = Modifier,
    progress: Float,
    loading: Boolean,
    onDrag: (Float) -> Unit,
    onSeek: (Float) -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "timelineShimmer")
    val shimmer by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "shimmerX",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(Unit) {
                detectTapGestures { off -> onSeek((off.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                var last = 0f
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        last = (off.x / size.width).coerceIn(0f, 1f)
                        onDrag(last)
                    },
                    onDragEnd = { onSeek(last) },
                    onDragCancel = { onSeek(last) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        last = (change.position.x / size.width).coerceIn(0f, 1f)
                        onDrag(last)
                    },
                )
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(24.dp)) {
            val h = 2.dp.toPx()
            val y = (size.height - h) / 2f
            val radius = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(Color.White.copy(0.22f), Offset(0f, y), Size(size.width, h), radius)
            if (loading) {
                val w = size.width * 0.35f
                val x = -w + (size.width + w) * shimmer
                val brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(0.85f), Color.Transparent),
                    startX = x,
                    endX = x + w,
                )
                drawRoundRect(brush, Offset(0f, y), Size(size.width, h), radius)
            } else {
                val aw = size.width * progress.coerceIn(0f, 1f)
                drawRoundRect(Color.White, Offset(0f, y), Size(aw, h), radius)
                drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(aw, size.height / 2f))
            }
        }
    }
}


/** Instagram-style outlined "Follow" button for the song's first artist (same library logic as the mini player). */
@Composable
private fun FollowChip(meta: MediaMetadata) {
    val database = LocalDatabase.current
    val artistInfo = meta.artists.firstOrNull() ?: return
    val artistId = artistInfo.id ?: return
    val libraryArtist by database.artist(artistId).collectAsStateWithLifecycle(initialValue = null)
    val followed = libraryArtist?.artist?.bookmarkedAt != null
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = if (followed) 0.35f else 0.8f), shape)
            .clickable {
                database.transaction {
                    val artist = libraryArtist?.artist
                    if (artist != null) {
                        update(artist.toggleLike())
                    } else {
                        insert(
                            ArtistEntity(
                                id = artistId,
                                name = artistInfo.name,
                                channelId = null,
                                thumbnailUrl = null,
                            ).toggleLike(),
                        )
                    }
                }
            }
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(
            text = if (followed) "Following" else "Follow",
            color = if (followed) SpotifyGreen else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
