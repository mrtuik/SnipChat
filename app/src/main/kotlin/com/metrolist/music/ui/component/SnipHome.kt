/**
 * Snipchat (C) 2026
 * Based on Metrolist (GPL-3.0). Licensed under GPL-3.0.
 *
 * Home-screen pieces copied from the reference design: story row, big rounded song cards.
 * Stories are a DEMO for now (no backend): they only exist so the UI can be tested.
 */

package com.metrolist.music.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.metrolist.music.R

private val SnipGlass = Color.White.copy(alpha = 0.07f)
private val SnipGlassBorder = Color.White.copy(alpha = 0.12f)

private data class SnipStory(
    val nameA: String,
    val nameB: String,
    val ring: Color,
    val song: String,
    val artist: String,
    val top: Color,
    val bottom: Color,
)

private val demoStories =
    listOf(
        SnipStory("A", "R", Color(0xFF3B6CFF), "505", "Arctic Monkeys", Color(0xFF1F3A8A), Color(0xFF0B1020)),
        SnipStory("S", "M", Color(0xFFDDDDDD), "Ocean Eyes", "Billie Eilish", Color(0xFF3A3A44), Color(0xFF0D0D10)),
        SnipStory("K", "J", Color(0xFF2ED573), "Sunflower", "Post Malone", Color(0xFF136B3C), Color(0xFF07140D)),
        SnipStory("N", "P", Color(0xFFB36BFF), "Midnight City", "M83", Color(0xFF5B2A99), Color(0xFF120A1F)),
    )

@Composable
private fun SnipAvatar(
    letter: String,
    color: Color,
    size: Int = 38,
) {
    Box(
        modifier =
            Modifier
                .size(size.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.45f)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.4f).sp)
    }
}

/** Top row from the reference: "add story" circle + pill-shaped rings holding two avatars each. */
@Composable
fun SnipStoriesRow(modifier: Modifier = Modifier) {
    var openStory by remember { mutableStateOf<SnipStory?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(SnipGlass)
                    .border(1.dp, SnipGlassBorder, CircleShape)
                    .clickable { showAdd = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.add),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }

        demoStories.forEach { story ->
            Row(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .border(2.dp, story.ring, RoundedCornerShape(50))
                        .background(SnipGlass)
                        .clickable { openStory = story }
                        .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SnipAvatar(story.nameA, story.ring)
                SnipAvatar(story.nameB, story.top)
            }
        }
    }

    openStory?.let { SnipStoryViewer(story = it, onDismiss = { openStory = null }) }
    if (showAdd) SnipAddStoryDialog(onDismiss = { showAdd = false })
}

@Composable
private fun SnipStoryViewer(
    story: SnipStory,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(story.top, story.bottom)))
                    .clickable(onClick = onDismiss),
        ) {
            Column(
                modifier = Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.4f)
                                .fillMaxHeight()
                                .background(Color.White),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SnipAvatar(story.nameA, story.ring, 36)
                    Spacer(Modifier.width(6.dp))
                    SnipAvatar(story.nameB, story.top, 36)
                    Spacer(Modifier.width(10.dp))
                    Text("Listening now", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(36.dp))
                            .background(Brush.linearGradient(listOf(story.ring, story.top))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.music_note),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(84.dp),
                    )
                }
                Spacer(Modifier.height(22.dp))
                Text(story.song, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(story.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
            }

            Text(
                text = "Demo story  -  chat and reactions come in the next version",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = 36.dp, start = 24.dp, end = 24.dp),
            )
        }
    }
}

@Composable
private fun SnipAddStoryDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF16161C))
                    .border(1.dp, SnipGlassBorder, RoundedCornerShape(28.dp))
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Share a story", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Post the song you are listening to as a story. Friends will see it for 24 hours.",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF2F5BFF))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 28.dp, vertical = 12.dp),
            ) {
                Text("Coming soon", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * Big rounded card from the reference (artwork, chip top-left, round icon top-right, big title,
 * address-style row + pill button underneath). Fed with a real song.
 */
@Composable
fun SnipSongCard(
    title: String,
    artist: String,
    album: String?,
    thumbnailUrl: String?,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(34.dp)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(cardShape)
                .background(SnipGlass)
                .border(1.dp, SnipGlassBorder, cardShape)
                .padding(10.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.05f)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color(0xFF1C1C24))
                    .clickable(onClick = onPlay),
        ) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.45f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.72f),
                            ),
                        ),
            )
            if (!album.isNullOrBlank()) {
                Text(
                    text = album,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .widthIn(max = 220.dp),
                )
            }
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.music_note),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = title,
                color = Color.White,
                fontSize = 26.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp)
                        .fillMaxWidth(0.85f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.play),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = artist,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable(onClick = onPlay)
                        .padding(horizontal = 20.dp, vertical = 11.dp),
            ) {
                Text("Play", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
