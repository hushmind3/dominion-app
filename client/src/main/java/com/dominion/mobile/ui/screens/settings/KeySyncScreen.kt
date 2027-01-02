package com.dominion.mobile.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dominion.mobile.DominionApplication
import com.dominion.mobile.data.remote.engine.KeySync
import com.dominion.mobile.data.remote.engine.KeySyncState
import com.dominion.mobile.ui.LocalLang
import com.dominion.mobile.ui.components.AppTextField
import com.dominion.mobile.ui.components.Hairline
import com.dominion.mobile.ui.components.ScreenTopBar
import com.dominion.mobile.ui.theme.LocalDominionPalette
import com.dominion.mobile.ui.tr
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Opt-in import of PC provider API keys, sealed end-to-end with a recovery key. */
@Composable
fun KeySyncScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lang = LocalLang.current
    val p = LocalDominionPalette.current
    val scope = rememberCoroutineScope()
    val container = remember(context.applicationContext) {
        (context.applicationContext as DominionApplication).container
    }
    val cloud = container.cloudAccount
    var state by remember { mutableStateOf(cloud.keySyncState()) }
    var keyInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var direct by remember { mutableStateOf(cloud.directInfo()) }

    suspend fun syncNow() {
        val result = runCatching { cloud.syncKeysFromEngine() }.getOrNull()
        if (result != null) state = result
        else if (state.enabled) message = tr(lang, "PC에 연결하지 못했습니다. 나중에 다시 시도합니다.", "Could not reach the PC. It will retry later.")
    }

    LaunchedEffect(Unit) {
        if (state.enabled) {
            busy = true
            try { syncNow() } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().background(p.screen)) {
        ScreenTopBar(title = tr(lang, "API 키 동기화", "API key sync"), onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                tr(lang,
                    "PC에 저장된 AI 서비스 API 키를 종단간 암호화해 이 폰으로 가져옵니다. PC와 이 폰 밖으로는 암호문만 오가며, 복구 키는 PC 설정에만 표시됩니다.",
                    "Imports AI provider API keys from your PC sealed end-to-end. Only ciphertext leaves the PC and this phone; the recovery key is shown only in PC settings."),
                style = MaterialTheme.typography.bodySmall, color = p.textTertiary
            )
            Spacer(Modifier.height(14.dp))

            if (!state.enabled) {
                AppTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it.take(96) },
                    label = tr(lang, "복구 키 (56자리 그룹 코드)", "Recovery key (56-character grouped code)"),
                    placeholder = tr(lang, "PC 설정의 복구 키를 붙여넣으세요 (예: 000G-40R4-…)", "Paste the recovery key from PC settings (e.g. 000G-40R4-…)"),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                    maxLines = 3,
                    isPassword = false,
                    enabled = !busy
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val normalized = cloud.enableKeySync(keyInput)
                        if (normalized == null) {
                            message = tr(lang, "복구 키가 올바르지 않습니다. 56자리 그룹 코드의 오타(체크섬 불일치)를 확인하세요.", "That recovery key is not valid. Check the 56-character grouped code for a typo (checksum mismatch).")
                            return@Button
                        }
                        message = ""
                        state = cloud.keySyncState()
                        keyInput = ""
                        busy = true
                        scope.launch {
                            try {
                                syncNow()
                                if (state.enabled && !state.pcEnabled && state.items.isEmpty() && message.isBlank()) {
                                    message = tr(lang, "PC에서 아직 키 동기화가 켜져 있지 않습니다. PC 설정에서 먼저 켜세요.", "Key sync is not enabled on the PC yet. Turn it on in PC settings first.")
                                }
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && KeySync.normalizeKey(keyInput) != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr(lang, "이 복구 키로 동기화 켜기", "Enable with this recovery key")) }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            state.keyMismatch -> tr(lang, "복구 키가 PC와 다르거나 일부 항목을 복호화하지 못했습니다.", "The recovery key does not match the PC, or some items could not be decrypted.")
                            !state.pcEnabled && state.syncedAt > 0 -> tr(lang, "PC에서 키 동기화가 꺼져 있습니다.", "Key sync is turned off on the PC.")
                            state.syncedAt > 0 -> tr(lang, "암호화 키 동기화 켜짐", "Encrypted key sync is on")
                            else -> tr(lang, "복구 키가 저장되었습니다. 아직 PC와 동기화하지 않았습니다.", "Recovery key saved. Not synced with the PC yet.")
                        },
                        style = MaterialTheme.typography.titleSmall, color = p.textPrimary, fontWeight = FontWeight.SemiBold
                    )
                    if (state.syncedAt > 0) {
                        val stamp = remember(state.syncedAt) {
                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(state.syncedAt))
                        }
                        Text(
                            tr(lang, "마지막 동기화 $stamp · 키 ${state.items.size}개", "Last sync $stamp · ${state.items.size} keys"),
                            style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            busy = true; message = ""
                            scope.launch {
                                try { syncNow() } finally { busy = false }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) { Text(tr(lang, "지금 동기화", "Sync now")) }
                    Spacer(Modifier.height(0.dp))
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        cloud.disableKeySync()
                        state = cloud.keySyncState()
                        message = ""
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr(lang, "이 폰에서 동기화 끄기 · 키 삭제", "Turn off on this phone · delete keys")) }

                if (state.keyMismatch || (!state.pcEnabled && state.syncedAt > 0)) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        tr(lang, "PC 설정에서 새 복구 키를 확인한 뒤, 위의 '이 폰에서 동기화 끄기'를 누르고 새 키로 다시 켜세요.",
                            "Check the new recovery key in PC settings, turn off sync on this phone, then enable it again with the new key."),
                        style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                    )
                }

                if (!state.keyMismatch) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        tr(lang, "폰 → PC 키 보내기", "Phone → PC key upload"),
                        style = MaterialTheme.typography.titleSmall, color = p.textPrimary, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    val directNow = direct
                    Text(
                        if (directNow != null) tr(lang,
                            "이 폰의 Direct AI 키(${directNow.label} · ${directNow.model})를 암호화해 PC로 보냅니다. PC에서 같은 주소의 제공자 키가 갱신되거나 새 제공자로 추가됩니다.",
                            "Encrypts and uploads this phone's Direct AI key (${directNow.label} · ${directNow.model}) to the PC. The matching provider key is updated or a new provider is added.")
                        else tr(lang,
                            "Direct AI 키를 설정하면 이 폰의 키를 PC로 보낼 수 있습니다. (PC 연결 → 직접 AI)",
                            "Set up a Direct AI key to upload it to the PC. (PC connection → Direct AI)"),
                        style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                    )
                    if (directNow != null) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                busy = true; message = ""
                                scope.launch {
                                    val ok = runCatching { cloud.pushDirectKeyToPc() }.getOrDefault(false)
                                    state = cloud.keySyncState()
                                    message = if (ok) tr(lang,
                                        "폰의 API 키를 PC로 보냈습니다. PC에서 같은 주소의 제공자 키가 갱신되거나 새 제공자로 추가되었습니다.",
                                        "Uploaded this phone's API key to the PC. The matching provider key was updated or a new provider was added.")
                                    else tr(lang,
                                        "PC로 보내지 못했습니다. 키 동기화가 켜져 있고 이 폰에 Direct AI 키가 설정되어 있는지 확인하세요.",
                                        "Could not upload to the PC. Check that key sync is on and Direct AI is configured on this phone.")
                                    busy = false
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tr(lang, "이 폰의 API 키를 PC로 보내기", "Upload this phone's API key to the PC")) }
                    }
                }

                if (state.items.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        tr(lang, "가져온 API 키", "Synced API keys"),
                        style = MaterialTheme.typography.titleSmall, color = p.textPrimary, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    state.items.forEach { key ->
                        val config = remember(key) { KeySync.directConfigFor(key) }
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(key.name.ifBlank { key.providerId }, style = MaterialTheme.typography.titleSmall, color = p.textPrimary)
                            Text(
                                listOf(key.model, key.baseUrl).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                            )
                            Spacer(Modifier.height(6.dp))
                            if (config != null) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            cloud.saveDirectAi(config)
                                            direct = cloud.directInfo()
                                            message = tr(lang, "${key.name.ifBlank { "PC" }} 키를 직접 AI에 적용했습니다.", "Applied ${key.name.ifBlank { "PC" }} key to Direct AI.")
                                        }.onFailure {
                                            message = tr(lang, "키를 적용하지 못했습니다.", "Could not apply the key.")
                                        }
                                    },
                                    enabled = !busy
                                ) { Text(tr(lang, "이 키를 직접 AI에 사용", "Use this key for Direct AI")) }
                            } else {
                                Text(
                                    tr(lang, "이 제공자는 폰 직접 AI에 적용할 수 없습니다(https 주소·모델 필요).", "This provider cannot be applied to phone Direct AI (needs an https URL and model)."),
                                    style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                                )
                            }
                        }
                        Hairline()
                    }
                }
            }

            if (message.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(message, style = MaterialTheme.typography.bodySmall, color = p.danger)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
