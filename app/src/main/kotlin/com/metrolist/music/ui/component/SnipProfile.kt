/**
 * Snipchat (C) 2026
 * Based on Metrolist (GPL-3.0). Licensed under GPL-3.0.
 *
 * One round profile picture used everywhere (stories row, chat list, chat header, story viewer),
 * Instagram / WhatsApp style: single circle, optional story ring, optional online dot.
 * If [imageUrl] is null the gradient + initial is shown.
 */

package com.metrolist.music.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

@Composable
fun SnipProfileAvatar(
    name: String,
    color: Color,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    hasStory: Boolean = false,
    storySeen: Boolean = false,
    online: Boolean = false,
) {
    val cutout = MaterialTheme.colorScheme.background
    val ringWidth = 2.5.dp
    val ringGap = 3.dp
    // With a story ring the picture shrinks inside it, so total size stays the same.
    val photoSize = if (hasStory) size - (ringWidth + ringGap) * 2 else size

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        if (hasStory) {
            val ringBrush =
                if (storySeen) {
                    Brush.linearGradient(listOf(Color.White.copy(alpha = 0.3f), Color.White.copy(alpha = 0.3f)))
                } else {
                    Brush.linearGradient(listOf(lerp(color, Color.White, 0.35f), color, lerp(color, Color.Black, 0.25f)))
                }
            Box(Modifier.size(size).border(ringWidth, ringBrush, CircleShape))
        }

        Box(
            modifier =
                Modifier
                    .size(photoSize)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(color, lerp(color, Color.Black, 0.45f)))),
            contentAlignment = Alignment.Center,
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(photoSize),
                )
            } else {
                Text(
                    text = name.take(1).uppercase(),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (photoSize.value / 2.3f).sp,
                )
            }
        }

        if (online) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.27f)
                        .border(2.dp, cutout, CircleShape)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2ED573)),
            )
        }
    }
}
