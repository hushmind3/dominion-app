package com.dominion.mobile.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dominion.mobile.data.local.LocalLlmEngine
import com.dominion.mobile.data.local.LocalModelCatalog
import com.dominion.mobile.data.local.LocalModelCategory
import com.dominion.mobile.data.local.LocalModelDownloader
import com.dominion.mobile.data.local.LocalModelSpec
import com.dominion.mobile.data.local.LocalModelStore
import com.dominion.mobile.ui.LocalLang
import com.dominion.mobile.ui.components.ScreenTopBar
import com.dominion.mobile.ui.theme.LocalDominionPalette
import com.dominion.mobile.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** On-device model manager: download once, then run on the phone in airplane mode. */
@Composable
fun LocalModelScreen(onBack: () -> Unit) {
    val p = LocalDominionPalette.current
    val lang = LocalLang.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(LocalModelStore.installed(context).map { it.id }.toSet()) }
    var selected by remember { mutableStateOf(LocalModelStore.selectedId(context)) }
    var filter by remember { mutableStateOf("all") }
    var downloading by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0L to 0L) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf("") }
    val soc = LocalModelCatalog.socText().ifBlank { "알 수 없는 칩" }
    val ram = LocalModelCatalog.totalRamGb(context)
    fun refresh() {
        installed = LocalModelStore.installed(context).map { it.id }.toSet()
        selected = LocalModelStore.selectedId(context)
    }
    val filters = listOf(
        "all" to tr(lang, "전체", "All"),
        "universal" to tr(lang, "범용", "Universal"),
        "gpu" to tr(lang, "GPU", "GPU"),
        "npu" to tr(lang, "NPU", "NPU")
    )
    val visible = LocalModelCatalog.models.filter { spec ->
        when (filter) {
            "universal" -> spec.category == LocalModelCategory.UNIVERSAL
            "gpu" -> spec.category == LocalModelCategory.GPU
            "npu" -> spec.category == LocalModelCategory.NPU
            else -> true
        }
    }.sortedWith(compareBy<LocalModelSpec> { spec ->
        when {
            spec.id == "qwen3-0.6b-fast" -> -1
            spec.category == LocalModelCategory.NPU && LocalModelCatalog.compatible(spec) -> 0
            spec.category == LocalModelCategory.NPU -> 1
            spec.category == LocalModelCategory.GPU -> 2
            else -> 3
        }
    })
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().background(p.screen)) {
        ScreenTopBar(title = tr(lang, "기기 내 로컬 모델", "On-device local models"), onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                tr(
                    lang,
                    "인터넷 없이 이 휴대폰에서 도는 AI 모델입니다. 한 번 내려받으면 비행기 모드에서도 대화할 수 있고, SOUL과 기억은 그대로 주입됩니다. 기기 내 모델이 선택돼 있으면 PC·직접 API·클라우드보다 먼저 이 모델로 답합니다.",
                    "AI models that run on this phone without the internet. Download once and chat in airplane mode; SOUL and memories are still injected. When an on-device model is selected, it answers before a paired PC, a direct API key or the cloud."
                ),
                color = p.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall
            )
            Text(
                tr(lang, "이 기기 · $soc · RAM ${ram}GB", "This device · $soc · RAM ${ram}GB"),
                color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall
            )
            if (error.isNotBlank()) {
                Text(error, color = androidx.compose.ui.graphics.Color(0xFFB3261E), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { (id, label) ->
                    if (filter == id) Button(onClick = { filter = id }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(label) }
                    else OutlinedButton(onClick = { filter = id }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(label) }
                }
            }
            if (filter == "npu") {
                val compatibleNpu = LocalModelCatalog.models.count { it.category == LocalModelCategory.NPU && LocalModelCatalog.compatible(it) }
                if (compatibleNpu == 0) {
                    Text(
                        tr(
                            lang,
                            "이 기기($soc)용으로 컴파일된 공개 NPU 모델은 아직 없습니다. NPU 모델은 칩별 전용이라 다른 기기용은 받아도 실행되지 않습니다. 범용·GPU 모델을 쓰세요.",
                            "No public NPU model compiled for this device ($soc) yet. NPU models are chip-specific, so models for other devices will not run. Use a Universal or GPU model."
                        ),
                        color = p.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                    )
                }
            }
            visible.forEach { spec ->
                val compatible = LocalModelCatalog.compatible(spec)
                val isInstalled = spec.id in installed
                val isSelected = spec.id == selected
                val isDownloading = downloading == spec.id
                Column(
                    Modifier.fillMaxWidth().border(1.dp, p.border, RoundedCornerShape(16.dp)).background(p.card, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(spec.name, color = p.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${spec.category.let { if (lang == com.dominion.mobile.data.model.Lang.KO) it.ko else it.en }} · ${spec.quantization} · ${LocalModelCatalog.sizeLabel(spec.sizeBytes)}",
                                color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                            )
                        }
                        if (isSelected) Text(tr(lang, "사용 중", "Active"), color = p.blue, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        if (lang == com.dominion.mobile.data.model.Lang.KO) spec.descriptionKo else spec.descriptionEn,
                        color = p.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                    )
                    if (!compatible) {
                        Text(
                            tr(lang, "이 기기에서는 사용할 수 없음 · ${spec.socTokens.joinToString(", ")} 전용", "Not usable on this device · only for ${spec.socTokens.joinToString(", ")}"),
                            color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                        )
                    }
                    if (isDownloading) {
                        val total = progress.second.takeIf { it > 0 } ?: spec.sizeBytes
                        val fraction = if (total > 0) (progress.first.toFloat() / total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                tr(
                                    lang,
                                    "다운로드 중 ${LocalModelCatalog.sizeLabel(progress.first)} / ${LocalModelCatalog.sizeLabel(total)} (${(fraction * 100).toInt()}%)",
                                    "Downloading ${LocalModelCatalog.sizeLabel(progress.first)} / ${LocalModelCatalog.sizeLabel(total)} (${(fraction * 100).toInt()}%)"
                                ),
                                color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { activeJob?.cancel() }) { Text(tr(lang, "취소", "Cancel")) }
                        }
                    } else if (isInstalled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!isSelected) {
                                Button(onClick = {
                                    LocalLlmEngine.unload()
                                    LocalModelStore.select(context, spec)
                                    refresh()
                                }) { Text(tr(lang, "이 모델 사용", "Use this model")) }
                            } else {
                                OutlinedButton(onClick = {
                                    LocalModelStore.select(context, null)
                                    LocalLlmEngine.unload()
                                    refresh()
                                }) { Text(tr(lang, "사용 끄기", "Stop using")) }
                            }
                            TextButton(onClick = {
                                if (downloading != null) return@TextButton
                                LocalModelStore.delete(context, spec)
                                LocalLlmEngine.unload()
                                refresh()
                            }) { Text(tr(lang, "삭제", "Delete")) }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                enabled = compatible && downloading == null,
                                onClick = {
                                    if (downloading != null) return@Button
                                    error = ""
                                    downloading = spec.id
                                    progress = 0L to spec.sizeBytes
                                    activeJob = scope.launch {
                                        try {
                                            LocalModelDownloader.download(context, spec) { done, total ->
                                                progress = done to total
                                            }
                                            LocalModelStore.select(context, spec)
                                            refresh()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Exception) {
                                            error = tr(lang, "다운로드 실패: ${failure.message ?: "오류"}", "Download failed: ${failure.message ?: "error"}")
                                        } finally {
                                            downloading = null
                                            activeJob = null
                                        }
                                    }
                                }
                            ) { Text(tr(lang, "다운로드", "Download")) }
                            Text(
                                tr(lang, "${spec.sizeBytes / (1024 * 1024)} MB · Wi-Fi 권장", "${spec.sizeBytes / (1024 * 1024)} MB · Wi-Fi recommended"),
                                color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    if (isInstalled && selected != spec.id && LocalModelStore.selectedId(context) != null) {
                        // another model is active; this one stays downloaded for later.
                    }
                }
            }
            if (selected != null) {
                Text(
                    tr(lang, "기기 내 모델이 선택되어 있습니다. PC·직접 API 키·클라우드보다 우선 사용됩니다.", "An on-device model is selected. It is used before a paired PC, a direct API key and the cloud."),
                    color = p.textTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
