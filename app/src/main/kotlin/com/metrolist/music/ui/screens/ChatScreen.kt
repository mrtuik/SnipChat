/**
 * Snipchat (C) 2026
 * Based on Metrolist (GPL-3.0). Licensed under GPL-3.0.
 *
 * Chat tab: conversation list + thread. Friends are the same demo pairs as the home stories.
 * Messages live in memory only (no backend yet), so the screen stays light and instant.
 */

package com.metrolist.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R

private data class ChatFriend(
    val id: Int,
    val nameA: String,
    val nameB: String,
    val ring: Color,
    val tint: Color,
) {
    val title: String get() = "$nameA & $nameB"
}

private data class ChatMessage(
    val text: String,
    val mine: Boolean,
)

private val chatFriends =
    listOf(
        ChatFriend(0, "A", "R", Color(0xFF3B6CFF), Color(0xFF1F3A8A)),
        ChatFriend(1, "S", "M", Color(0xFFDDDDDD), Color(0xFF3A3A44)),
        ChatFriend(2, "K", "J", Color(0xFF2ED573), Color(0xFF136B3C)),
        ChatFriend(3, "N", "P", Color(0xFFB36BFF), Color(0xFF5B2A99)),
    )

private val chatThreads = HashMap<Int, SnapshotStateList<ChatMessage>>()

private const val CHAT_PREFS = "snip_chat"
private const val NEWLINE_MARK = '\u0001'

/** Messages are kept on this device: one line per message, first char = 1 (mine) or 0 (theirs). */
private fun threadFor(
    context: Context,
    id: Int,
): SnapshotStateList<ChatMessage> =
    chatThreads.getOrPut(id) {
        val list = mutableStateListOf<ChatMessage>()
        val raw = context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE).getString("t$id", "").orEmpty()
        raw.split('\n').filter { it.length > 1 }.forEach { line ->
            list.add(ChatMessage(line.substring(1).replace(NEWLINE_MARK, '\n'), line[0] == '1'))
        }
        list
    }

private fun saveThread(
    context: Context,
    id: Int,
    messages: List<ChatMessage>,
) {
    val raw = messages.takeLast(300).joinToString("\n") { (if (it.mine) "1" else "0") + it.text.replace('\n', NEWLINE_MARK) }
    context.getSharedPreferences(CHAT_PREFS, Context.MODE_PRIVATE).edit().putString("t$id", raw).apply()
}

@Composable
private fun ChatAvatar(
    letter: String,
    color: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    // Fully opaque gradient so overlapping circles never show through each other.
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(color, lerp(color, Color.Black, 0.4f)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value / 2.3f).sp)
    }
}

/**
 * Instagram / iMessage style pair avatar: two round photos overlapping diagonally inside one
 * square, with a cut-out border (matches the background) and a small green "online" dot.
 */
@Composable
private fun ChatPairAvatar(
    friend: ChatFriend,
    size: Dp = 58.dp,
    showOnline: Boolean = true,
) {
    val cutout = MaterialTheme.colorScheme.background
    val circle = size * 0.68f
    Box(modifier = Modifier.size(size)) {
        ChatAvatar(
            letter = friend.nameA,
            color = friend.ring,
            size = circle,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            ChatAvatar(
                letter = friend.nameB,
                color = friend.tint,
                size = circle,
                modifier = Modifier.border(2.5.dp, cutout, CircleShape),
            )
        }
        if (showOnline) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.26f)
                        .border(2.dp, cutout, CircleShape)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2ED573)),
            )
        }
    }
}

@Composable
fun ChatListScreen(navController: NavController) {
    val context = LocalContext.current
    val bottomPadding = LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom).asPaddingValues()
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = chatFriends.filter { filter.isBlank() || it.title.contains(filter.trim(), ignoreCase = true) }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Chat",
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            modifier =
                Modifier
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp),
        )

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            if (filter.isEmpty()) {
                Text("Search friends", color = Color.White.copy(alpha = 0.45f), fontSize = 15.sp)
            }
            BasicTextField(
                value = filter,
                onValueChange = { filter = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = bottomPadding,
        ) {
            items(shown, key = { it.id }) { friend ->
                val last = threadFor(context, friend.id).lastOrNull()
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { navController.navigate("chat/${friend.id}") }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatPairAvatar(friend)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            friend.title,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = last?.let { (if (it.mine) "You: " else "") + it.text.replace('\n', ' ') } ?: "Tap to start chatting",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChatThreadScreen(
    navController: NavController,
    chatId: Int,
) {
    val context = LocalContext.current
    val friend = chatFriends.firstOrNull { it.id == chatId } ?: chatFriends[0]
    val messages = remember(chatId) { threadFor(context, chatId) }
    var input by rememberSaveable(chatId) { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    val send = {
        val text = input.trim()
        if (text.isNotEmpty()) {
            messages.add(ChatMessage(text, mine = true))
            saveThread(context, chatId, messages)
            input = ""
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { navController.navigateUp() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.arrow_back),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Spacer(Modifier.width(4.dp))
            ChatPairAvatar(friend, size = 42.dp, showOnline = false)
            Spacer(Modifier.width(10.dp))
            Text(
                friend.title,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Say hi to ${friend.title}",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Messages are saved on this device. Online chat comes with the backend.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(messages.size, key = { it }) { index ->
                        val msg = messages[index]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .widthIn(max = 280.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(if (msg.mine) Color(0xFF2F5BFF) else Color.White.copy(alpha = 0.1f))
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                            ) {
                                Text(msg.text, color = Color.White, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                if (input.isEmpty()) {
                    Text("Message", color = Color.White.copy(alpha = 0.45f), fontSize = 15.sp)
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(Color.White),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2F5BFF))
                        .clickable { send() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.send),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
