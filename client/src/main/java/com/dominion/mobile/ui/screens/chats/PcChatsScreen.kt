package com.dominion.mobile.ui.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dominion.mobile.data.model.AppState
import com.dominion.mobile.data.model.ConversationKind
import com.dominion.mobile.ui.LocalLang
import com.dominion.mobile.ui.components.EmptyState
import com.dominion.mobile.ui.components.Glyph
import com.dominion.mobile.ui.theme.LocalDominionPalette
import com.dominion.mobile.ui.tr
import com.dominion.mobile.util.asRelative

/** PC-originated sessions synced to the phone live here, not in the main chat list. */
@Composable
fun PcChatsScreen(
    state: AppState,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit
) {
    val p = LocalDominionPalette.current
    val lang = LocalLang.current
    val pcChats = state.conversations
        .filter { it.tab == "pc" && !it.request && it.kind != ConversationKind.TASK }
        .sortedByDescending { it.updatedAt }

    Column(Modifier.fillMaxSize().background(p.screen).statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.ArrowBack, contentDescription = tr(lang, "뒤로", "Back"), tint = p.textPrimary)
            }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    tr(lang, "PC 대화", "PC chats"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = p.textPrimary
                )
                Text(
                    tr(lang, "PC에서 이어서 대화할 수 있는 세션입니다", "Sessions you can continue on your PC"),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.textTertiary
                )
            }
        }
        if (pcChats.isEmpty()) {
            EmptyState(
                glyph = Glyph.SEARCH,
                title = tr(lang, "PC 대화가 없어요", "No PC chats yet"),
                body = tr(lang, "PC의 DOMINION과 연결되면 PC에서 하던 대화가 여기에 표시됩니다.", "Link DOMINION on your PC and its conversations will appear here.")
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(pcChats, key = { it.id }) { conv ->
                    val preview = conv.lastMessage()?.text?.takeIf { it.isNotBlank() }
                        ?: tr(lang, "PC에서 이어서 대화", "Continue this conversation on your PC")
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(conv.id) }
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                conv.title(state.characters),
                                style = MaterialTheme.typography.titleSmall,
                                color = p.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.padding(horizontal = 4.dp))
                            Text(
                                conv.updatedAt.asRelative(lang),
                                style = MaterialTheme.typography.labelSmall,
                                color = p.textTertiary
                            )
                        }
                        Text(
                            preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    HorizontalDivider(color = p.cardSoft, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
}
