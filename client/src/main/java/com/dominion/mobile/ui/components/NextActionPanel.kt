package com.dominion.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dominion.mobile.data.NextAction
import com.dominion.mobile.data.NextActions
import com.dominion.mobile.data.NextActionKind
import com.dominion.mobile.data.model.AppState
import com.dominion.mobile.ui.theme.LocalDominionPalette
import kotlinx.coroutines.delay

/** Category of a suggestion card. Only used to group local, explainable next actions. */
private enum class SuggestionFilter(val label: String) {
    ALL("전체"), SCHEDULE("일정"), WORK("작업"), CHAT("대화")
}

private fun NextActionKind.filter(): SuggestionFilter = when (this) {
    NextActionKind.UPCOMING -> SuggestionFilter.SCHEDULE
    NextActionKind.REVIEW, NextActionKind.CONTINUE_TASK -> SuggestionFilter.WORK
    else -> SuggestionFilter.CHAT
}

private fun NextActionKind.emoji(): String = when (this) {
    NextActionKind.UPCOMING -> "⏰"
    NextActionKind.REVIEW -> "🔎"
    NextActionKind.CONTINUE_TASK -> "🧩"
    NextActionKind.RETRY -> "🔁"
    NextActionKind.FINISH_DRAFT -> "✍️"
    NextActionKind.UNREAD -> "💬"
}

@Composable
fun NextActionPanel(state: AppState, onOpenChat: (String) -> Unit,
    onTasks: () -> Unit, onSchedules: () -> Unit) {
    val p = LocalDominionPalette.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(60_000L) }
    }
    var filter by remember { mutableStateOf(SuggestionFilter.ALL) }
    val actions = remember(state, now) { NextActions.build(state, now) }
    if (actions.isEmpty()) return
    val visible = if (filter == SuggestionFilter.ALL) actions else actions.filter { it.kind.filter() == filter }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        .clip(RoundedCornerShape(18.dp)).background(p.cardSoft).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text("지금 챙길 일", style = MaterialTheme.typography.titleMedium)
            Text("저장된 대화·작업·일정 기준", color = p.textSecondary, style = MaterialTheme.typography.labelSmall)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SuggestionFilter.entries.size) { index ->
                val option = SuggestionFilter.entries[index]
                FilterChipItem(option.label, filter == option, onClick = { filter = option })
            }
        }
        if (visible.isEmpty()) {
            Text("이 분류에 챙길 일은 없어요.", color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        visible.forEach { action ->
            SuggestionCard(action, onOpenChat = onOpenChat, onTasks = onTasks, onSchedules = onSchedules)
        }
        Text("추천을 선택해야 해당 화면이 열립니다. 새 요청은 자동 실행하지 않습니다.",
            color = p.textSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SuggestionCard(action: NextAction, onOpenChat: (String) -> Unit,
    onTasks: () -> Unit, onSchedules: () -> Unit) {
    val p = LocalDominionPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.raised).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(action.kind.emoji(), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(8.dp))
            Text(action.title, style = MaterialTheme.typography.titleSmall, color = p.textPrimary,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        Text(action.reason, color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(action.kind.filter().label, color = p.textTertiary,
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Button(
                onClick = {
                    when {
                        action.roomId != null -> onOpenChat(action.roomId)
                        action.kind == NextActionKind.UPCOMING -> onSchedules()
                        else -> onTasks()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
            ) { Text("시작") }
        }
    }
}
