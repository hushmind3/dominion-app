package com.dominion.mobile.ui.screens.settings

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dominion.mobile.DominionApplication
import com.dominion.mobile.data.model.CharacterShape
import com.dominion.mobile.data.model.Lang
import com.dominion.mobile.data.remote.DIRECT_PROVIDER_PRESETS
import com.dominion.mobile.data.remote.DirectAiConfig
import com.dominion.mobile.data.remote.sanitizeDirectConfig
import com.dominion.mobile.data.remote.engine.DiscoveredPc
import com.dominion.mobile.data.remote.engine.EngineUiState
import com.dominion.mobile.data.remote.engine.PairPayload
import com.dominion.mobile.data.remote.engine.PairQrCodec
import com.dominion.mobile.data.remote.engine.discoverLocalPcs
import com.dominion.mobile.data.remote.engine.sanitizeDeviceName
import com.dominion.mobile.platform.ContactQr
import com.dominion.mobile.platform.attachments.CameraCapture
import com.dominion.mobile.ui.AppViewModel
import com.dominion.mobile.ui.LocalLang
import com.dominion.mobile.ui.components.AppTextField
import com.dominion.mobile.ui.components.AssistantAvatar
import com.dominion.mobile.ui.components.LanguageToggle
import com.dominion.mobile.ui.components.ScreenTopBar
import com.dominion.mobile.ui.theme.LocalDominionPalette
import com.dominion.mobile.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun engineErrorText(lang: Lang, code: String): String = when (code) {
    "invalid_code" -> tr(lang, "연결 코드가 올바르지 않습니다. PC 화면에서 새 연결 코드를 만들어 주세요.", "That code is not valid. Create a new pairing code on your PC.")
    "code_expired", "expired", "expired_or_consumed" -> tr(lang, "코드가 만료되었습니다. PC 화면에서 새 연결 코드를 만들어 주세요.", "The code expired. Create a new pairing code on your PC.")
    "code_in_use" -> tr(lang, "이미 다른 기기에서 사용한 코드입니다. PC 화면에서 새 연결 코드를 만들어 주세요.", "That code was already used by another device. Create a new pairing code on your PC.")
    "denied" -> tr(lang, "집 PC에서 연결을 거부했습니다.", "The connection was denied on your PC.")
    "rate_limited" -> tr(lang, "시도가 너무 많습니다. 잠시 후 다시 시도해 주세요.", "Too many attempts. Please try again shortly.")
    "revoked" -> tr(lang, "집 PC에서 연결이 해제되었습니다. 다시 페어링하세요.", "This PC connection was revoked. Pair again.")
    "unauthorized" -> tr(lang, "연결 정보가 만료되었습니다. 다시 연결하세요.", "The connection is no longer authorized. Connect again.")
    "update_required" -> tr(lang, "PC 앱을 업데이트하세요.", "Please update the PC app.")
    "offline" -> tr(lang, "집 PC에 연결하지 못했습니다. 같은 네트워크와 PC 상태를 확인하세요.", "Could not reach your PC. Check the connection and that the PC is on.")
    "invalid_input", "invalid_token", "invalid_origin", "invalid_response" -> tr(lang, "주소와 연결 정보를 확인하세요.", "Check the address and connection details.")
    "pairing_disabled" -> tr(lang, "PC에서 새 기기 연결이 꺼져 있습니다.", "New device pairing is turned off on the PC.")
    else -> tr(lang, "연결하지 못했습니다. 다시 시도하세요.", "Could not connect. Please try again.")
}

/**
 * Consumer home-PC connection screen (docs/TAILSCALE-PLAN.md Step 1–2).
 * Entry copy stays consumer-friendly; infrastructure terminology appears only
 * in the collapsed advanced help.
 */
@Composable
fun EngineConnectScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)? = null,
    onCloudAccount: () -> Unit = {},
    onAccountChanged: () -> Unit = {},
    onSkip: (() -> Unit)? = null,
    onOpenLocalModels: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lang = LocalLang.current
    val p = LocalDominionPalette.current
    val scope = rememberCoroutineScope()
    val container = remember(context.applicationContext) {
        (context.applicationContext as DominionApplication).container
    }
    val repo = container.engineConnection
    val cloud = container.cloudAccount
    val engineState by repo.state.collectAsStateWithLifecycle()

    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pairingJob by remember { mutableStateOf<Job?>(null) }
    var captureTarget by remember { mutableStateOf<CameraCapture.Target?>(null) }
    var discovered by remember { mutableStateOf<List<DiscoveredPc>>(emptyList()) }
    var showPcConnect by remember { mutableStateOf(false) }
    var showModelConnect by remember { mutableStateOf(false) }
    var showApiSheet by remember { mutableStateOf(false) }
    var apiProvider by remember { mutableStateOf(DIRECT_PROVIDER_PRESETS.first().id) }
    var apiKeyInput by remember { mutableStateOf("") }
    var apiModelInput by remember { mutableStateOf(DIRECT_PROVIDER_PRESETS.first().defaultModel) }
    var apiBaseUrlInput by remember { mutableStateOf(DIRECT_PROVIDER_PRESETS.first().baseUrl) }
    var directBusy by remember { mutableStateOf(false) }

    val discoverActive = engineState !is EngineUiState.Connected &&
        engineState !is EngineUiState.Pending && !busy
    LaunchedEffect(discoverActive) {
        if (!discoverActive) {
            discovered = emptyList()
            return@LaunchedEffect
        }
        discoverLocalPcs(context).collect { discovered = it }
    }

    suspend fun reloadAccount(afterConnect: Boolean) {
        runCatching { cloud.syncIdentityFromEngine() }
        val accountId = cloud.savedAccountId()
        val changed = withContext(Dispatchers.IO) {
            accountId != null && container.switchCloudAccount(accountId)
        }
        if (changed) {
            // Clear the prior scope's ViewModel/Compose tree, like CloudAccountScreen.
            var candidate: Context = context
            while (candidate is ContextWrapper) {
                if (candidate is com.dominion.mobile.MainActivity) {
                    candidate.recreateForCloudAccount()
                    break
                }
                candidate = candidate.baseContext
            }
        } else if (afterConnect) {
            onAccountChanged()
        }
    }

    fun startOpenRouterGoogle() {
        if (busy || directBusy) return
        message = ""
        scope.launch {
            directBusy = true
            try {
                container.cloudAccount.connectOpenRouterWithGoogle()
                reloadAccount(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = tr(lang, "Google 계정으로 OpenRouter를 연결하지 못했습니다. 브라우저에서 승인을 마친 뒤 다시 시도해 주세요.",
                    "Could not connect OpenRouter with Google. Finish approval in the browser and try again.")
            } finally {
                directBusy = false
            }
        }
    }

    fun selectApiProvider(presetId: String) {
        val preset = DIRECT_PROVIDER_PRESETS.firstOrNull { it.id == presetId } ?: return
        val previous = DIRECT_PROVIDER_PRESETS.firstOrNull { it.id == apiProvider }
        apiProvider = preset.id
        if (preset.needsBaseUrl) {
            if (apiBaseUrlInput.trim() == previous?.baseUrl || apiBaseUrlInput.isBlank()) apiBaseUrlInput = ""
        } else {
            apiBaseUrlInput = preset.baseUrl
        }
        if (apiModelInput.isBlank() || apiModelInput == previous?.defaultModel) apiModelInput = preset.defaultModel
    }

    fun saveDirectApi() {
        if (busy || directBusy) return
        val preset = DIRECT_PROVIDER_PRESETS.firstOrNull { it.id == apiProvider } ?: return
        val config = DirectAiConfig(
            provider = preset.id,
            label = preset.label,
            baseUrl = apiBaseUrlInput.trim(),
            model = apiModelInput.trim(),
            apiKey = apiKeyInput.trim()
        )
        if (sanitizeDirectConfig(config) == null) {
            message = tr(lang, "API 키와 모델·주소를 확인해 주세요. 주소는 https://로 시작해야 합니다.",
                "Check the API key, model and address. The address must start with https://.")
            return
        }
        message = ""
        scope.launch {
            directBusy = true
            try {
                container.cloudAccount.saveDirectAi(config)
                apiKeyInput = ""
                reloadAccount(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = tr(lang, "API 키를 저장하지 못했습니다.", "Could not save the API key.")
            } finally {
                directBusy = false
            }
        }
    }

    fun startPairing(payload: PairPayload) {
        if (busy || pairingJob?.isActive == true) return
        message = ""
        val deviceName = (android.os.Build.MODEL ?: "Android").let { sanitizeDeviceName(it) ?: "Android" }
        pairingJob = scope.launch {
            busy = true
            try {
                val ok = repo.pair(payload, deviceName)
                if (ok) reloadAccount(true)
                else message = engineErrorText(lang, (repo.state.value as? EngineUiState.Error)?.code.orEmpty())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = engineErrorText(lang, "offline")
            } finally {
                busy = false
            }
        }
    }

    fun startDiscoveredPairing(pc: DiscoveredPc) {
        if (busy || pairingJob?.isActive == true) return
        message = ""
        val deviceName = (android.os.Build.MODEL ?: "Android").let { sanitizeDeviceName(it) ?: "Android" }
        pairingJob = scope.launch {
            busy = true
            try {
                val ok = repo.pairDiscovered(pc.origin, pc.code, pc.exp, pc.name, deviceName, pc.fallbackOrigin)
                if (ok) reloadAccount(true)
                else message = engineErrorText(lang, (repo.state.value as? EngineUiState.Error)?.code.orEmpty())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = engineErrorText(lang, "offline")
            } finally {
                busy = false
            }
        }
    }

    fun qrErrorMessage(error: Throwable?): String =
        if (error?.message == "unsupported_pair_version") {
            tr(lang, "PC 앱을 업데이트하세요.", "Please update the PC app.")
        } else {
            tr(lang, "집 PC 연결 QR이 아닙니다.", "That is not a home-PC connection QR code.")
        }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val target = captureTarget
        captureTarget = null
        if (target == null) return@rememberLauncherForActivityResult
        if (!ok) {
            CameraCapture.discard(context, target.key)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            busy = true
            var payload: PairPayload? = null
            var failure: String? = null
            try {
                val text = ContactQr.readImage(context, target.uri)
                PairQrCodec.parse(text)
                    .onSuccess { payload = it }
                    .onFailure { failure = qrErrorMessage(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = tr(lang, "QR이 선명하게 나오도록 다시 촬영하세요.", "Take the photo again so the QR code is sharp.")
            } finally {
                CameraCapture.discard(context, target.key)
                busy = false
            }
            payload?.let { startPairing(it) } ?: failure?.let { message = it }
        }
    }

    fun launchCamera() {
        runCatching {
            val target = CameraCapture.create(context)
            captureTarget = target
            camera.launch(target.uri)
        }.onFailure {
            message = tr(lang, "카메라를 열지 못했습니다.", "Could not open the camera.")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera()
        else message = tr(lang, "카메라 권한이 필요합니다.", "Camera permission is required to scan a QR code.")
    }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                var payload: PairPayload? = null
                var failure: String? = null
                try {
                    PairQrCodec.decodeImage(context, uri)
                        .onSuccess { payload = it }
                        .onFailure {
                            failure = tr(lang, "사진에서 QR 코드를 읽지 못했습니다.", "Could not read a QR code from that photo.")
                        }
                } finally {
                    // Release the busy gate before startPairing: it rejects a
                    // second launch while a decode is still marked in flight.
                    busy = false
                }
                payload?.let { startPairing(it) } ?: failure?.let { message = it }
            }
        }
    }

    fun openCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCamera()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    fun disconnect() {
        if (busy) return
        message = ""
        scope.launch {
            busy = true
            try {
                repo.disconnect()
                onAccountChanged()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = tr(lang, "연결을 해제하지 못했습니다.", "Could not disconnect.")
            } finally {
                busy = false
            }
        }
    }

    fun checkAgain() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                when (repo.probe()) {
                    com.dominion.mobile.data.remote.engine.ProbeResult.Connected -> message = tr(lang, "집 PC에 연결되어 있습니다.", "Connected to your home PC.")
                    com.dominion.mobile.data.remote.engine.ProbeResult.Offline -> message = engineErrorText(lang, "offline")
                    com.dominion.mobile.data.remote.engine.ProbeResult.Revoked -> {
                        message = engineErrorText(lang, "revoked")
                        onAccountChanged()
                    }
                    com.dominion.mobile.data.remote.engine.ProbeResult.Unpaired -> onAccountChanged()
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(engineState) {
        if (engineState is EngineUiState.Connected) message = ""
    }

    Column(
        Modifier.fillMaxSize().background(p.screen)
            .statusBarsPadding().navigationBarsPadding().imePadding()
    ) {
        if (onBack != null) {
            ScreenTopBar(title = tr(lang, "집 PC 연결", "Connect home PC"), onBack = onBack)
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.End
            ) { LanguageToggle(lang, vm::setLanguage) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (onBack == null) {
                Spacer(Modifier.height(12.dp))
                AssistantAvatar(p.blue, CharacterShape.BLOB, size = 72.dp)
                Spacer(Modifier.height(12.dp))
                Text("Dominion", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = p.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    tr(lang, "PC 연결도, AI 모델 연결도 선택하면 됩니다", "Connect a PC or an AI model — your choice"),
                    style = MaterialTheme.typography.titleSmall, color = p.textSecondary, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
            }

            Column(
                Modifier.fillMaxWidth().background(p.raised, RoundedCornerShape(18.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (val s = engineState) {
                    is EngineUiState.Connected -> {
                        Text(tr(lang, "연결됨", "Connected"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(s.name, style = MaterialTheme.typography.bodyMedium, color = p.textPrimary)
                    }
                    is EngineUiState.Pending -> {
                        Text(tr(lang, "승인 대기 중", "Waiting for approval"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(tr(lang, "집 PC 화면에서 승인하세요", "Approve this phone on your PC screen"), style = MaterialTheme.typography.bodyMedium, color = p.textPrimary)
                        if (s.name.isNotBlank()) Text(s.name, style = MaterialTheme.typography.bodySmall, color = p.textTertiary)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is EngineUiState.Checking -> {
                        Text(tr(lang, "연결 확인 중", "Checking connection"), style = MaterialTheme.typography.bodyMedium, color = p.textPrimary)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is EngineUiState.Error -> {
                        Text(tr(lang, "연결되지 않음", "Not connected"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(engineErrorText(lang, s.code), style = MaterialTheme.typography.bodySmall, color = p.danger)
                    }
                    EngineUiState.Unpaired -> {
                        Text(tr(lang, "연결 안 됨", "Not connected"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(
                            tr(lang, "PC 화면의 QR 코드를 스캔하면 바로 연결됩니다.", "Scan the QR code on your PC screen to connect."),
                            style = MaterialTheme.typography.bodySmall, color = p.textSecondary
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            when (engineState) {
                is EngineUiState.Connected -> {
                    if (cloud.hybridAvailable()) {
                        var hybrid by remember(engineState) { mutableStateOf(cloud.hybridEnabled()) }
                        Text(tr(lang, "켜면 이 계정의 AI 대화를 연결된 PC로 먼저 보냅니다. 연결되지 않으면 무료 클라우드를 사용하고 30초 뒤 PC를 다시 시도합니다.",
                            "Send AI chats to this PC first. If unreachable, use free cloud inference and retry the PC after 30 seconds."),
                            style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                        OutlinedButton(onClick = {
                            runCatching { cloud.setHybrid(!hybrid); hybrid = cloud.hybridEnabled() }
                                .onFailure { message = tr(lang, "전환 설정을 저장하지 못했습니다.", "Could not save routing preference.") }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (hybrid) tr(lang, "PC 우선 끄기", "Disable PC first") else tr(lang, "PC 우선 켜기", "Enable PC first"))
                        }
                    }
                    OutlinedButton(onClick = { checkAgain() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(lang, "연결 확인", "Check connection"))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { disconnect() }, enabled = !busy && vm.state.value.call == null, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(lang, "연결 해제", "Disconnect"))
                    }
                }
                is EngineUiState.Pending -> {
                    OutlinedButton(onClick = { pairingJob?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(lang, "취소", "Cancel"))
                    }
                }
                else -> {
                    val anyBusy = busy || directBusy
                    Text(
                        tr(lang, "어떻게 시작할까요?", "How do you want to start?"),
                        style = MaterialTheme.typography.titleSmall,
                        color = p.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showModelConnect = !showModelConnect
                            showPcConnect = false
                            if (!showModelConnect) showApiSheet = false
                        },
                        enabled = !anyBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(tr(lang, "AI 모델 연결", "Connect an AI model")) }
                    if (showModelConnect) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            tr(lang, "원하는 업체를 고르세요. OpenRouter는 Google 계정 간편 로그인을 지원합니다.",
                                "Choose a provider. OpenRouter supports quick Google sign-in."),
                            style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { startOpenRouterGoogle() },
                                enabled = !anyBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("OpenRouter")
                                    Text(tr(lang, "간편 로그인", "Quick sign-in"), style = MaterialTheme.typography.labelSmall, color = p.textTertiary)
                                }
                            }
                            OutlinedButton(
                                onClick = { selectApiProvider("groq"); showApiSheet = true },
                                enabled = !anyBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Groq")
                                    Text(tr(lang, "API 키", "API key"), style = MaterialTheme.typography.labelSmall, color = p.textTertiary)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { selectApiProvider("gemini"); showApiSheet = true },
                                enabled = !anyBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Google Gemini")
                                    Text(tr(lang, "API 키", "API key"), style = MaterialTheme.typography.labelSmall, color = p.textTertiary)
                                }
                            }
                            OutlinedButton(
                                onClick = { selectApiProvider("deepseek"); showApiSheet = true },
                                enabled = !anyBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("DeepSeek")
                                    Text(tr(lang, "API 키", "API key"), style = MaterialTheme.typography.labelSmall, color = p.textTertiary)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { selectApiProvider("custom"); showApiSheet = true },
                            enabled = !anyBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tr(lang, "직접 입력 (OpenAI 호환)", "Custom (OpenAI-compatible)")) }
                        TextButton(
                            onClick = { selectApiProvider("openrouter"); showApiSheet = true },
                            enabled = !anyBusy
                        ) { Text(tr(lang, "OpenRouter API 키 직접 입력", "Enter an OpenRouter API key")) }
                        if (onOpenLocalModels != null) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { onOpenLocalModels() },
                                enabled = !anyBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(tr(lang, "기기 내 로컬 모델 (오프라인)", "On-device local model (offline)")) }
                        }
                        if (directBusy && !busy) {
                            Text(
                                tr(lang, "브라우저에서 Google 계정 승인을 기다리는 중…", "Waiting for Google approval in the browser…"),
                                style = MaterialTheme.typography.bodySmall, color = p.textSecondary, textAlign = TextAlign.Center
                            )
                        }
                        Text(
                            tr(lang, "무료 모델은 제공자 정책에 따라 대화 내용이 학습에 쓰일 수 있습니다. 키는 이 휴대폰에만 암호화 저장됩니다.",
                                "Free models may use content for training under the provider's policy. Keys stay encrypted on this phone."),
                            style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    if (showApiSheet) {
                        Spacer(Modifier.height(8.dp))
                        Column(
                            Modifier.fillMaxWidth().background(p.screen, RoundedCornerShape(14.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(tr(lang, "업체 선택", "Provider"), style = MaterialTheme.typography.labelMedium, color = p.textSecondary)
                            DIRECT_PROVIDER_PRESETS.chunked(2).forEach { rowPresets ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowPresets.forEach { preset ->
                                        val selected = apiProvider == preset.id
                                        if (selected) {
                                            Button(onClick = { selectApiProvider(preset.id) }, enabled = !anyBusy,
                                                modifier = Modifier.weight(1f)) { Text(preset.label, maxLines = 2) }
                                        } else {
                                            OutlinedButton(onClick = { selectApiProvider(preset.id) }, enabled = !anyBusy,
                                                modifier = Modifier.weight(1f)) { Text(preset.label, maxLines = 2) }
                                        }
                                    }
                                    if (rowPresets.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            val preset = DIRECT_PROVIDER_PRESETS.firstOrNull { it.id == apiProvider }
                            AppTextField(apiKeyInput, { apiKeyInput = it.take(512) }, label = tr(lang, "API 키", "API key"),
                                placeholder = tr(lang, "붙여넣기", "Paste here"), isPassword = true, enabled = !anyBusy)
                            if (preset?.needsBaseUrl == true) {
                                AppTextField(apiBaseUrlInput, { apiBaseUrlInput = it.take(300) }, label = tr(lang, "API 주소 (https)", "API base URL (https)"),
                                    placeholder = "https://api.example.com/v1", enabled = !anyBusy)
                            } else if (preset != null) {
                                Text(preset.baseUrl, style = MaterialTheme.typography.bodySmall, color = p.textTertiary)
                            }
                            AppTextField(apiModelInput, { apiModelInput = it.take(160) }, label = tr(lang, "모델 ID", "Model ID"),
                                placeholder = preset?.defaultModel?.ifBlank { "model-id" } ?: "model-id", enabled = !anyBusy)
                            if (!preset?.note.isNullOrBlank()) {
                                Text(preset!!.note, style = MaterialTheme.typography.bodySmall, color = p.textTertiary)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { saveDirectApi() }, enabled = !anyBusy && apiKeyInput.isNotBlank(),
                                    modifier = Modifier.weight(1f)) { Text(tr(lang, "이 키로 시작", "Start with this key")) }
                                OutlinedButton(onClick = { showApiSheet = false }, enabled = !anyBusy,
                                    modifier = Modifier.weight(1f)) { Text(tr(lang, "닫기", "Close")) }
                            }
                            Text(tr(lang, "키는 이 휴대폰에만 암호화 저장되며 선택한 업체로만 전송됩니다.",
                                "The key is stored encrypted only on this phone and sent only to the selected provider."),
                                style = MaterialTheme.typography.bodySmall, color = p.textTertiary)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { showPcConnect = !showPcConnect; showModelConnect = false; showApiSheet = false },
                        enabled = !anyBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(tr(lang, "내 PC 연결 (Wi-Fi 자동 · QR)", "Connect my PC (Wi-Fi auto · QR)")) }
                    if (showPcConnect) {
                        Spacer(Modifier.height(8.dp))
                        if (discovered.isNotEmpty()) {
                            Text(
                                tr(lang, "같은 Wi-Fi의 PC", "PCs on this Wi-Fi"),
                                style = MaterialTheme.typography.titleSmall,
                                color = p.textSecondary
                            )
                            Spacer(Modifier.height(6.dp))
                            discovered.forEach { pc ->
                                Button(
                                    onClick = { startDiscoveredPairing(pc) },
                                    enabled = !anyBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(pc.name) }
                                Spacer(Modifier.height(6.dp))
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                        OutlinedButton(onClick = { openCamera() }, enabled = !anyBusy, modifier = Modifier.fillMaxWidth()) {
                            Text(tr(lang, "QR 스캔", "Scan QR"))
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { photo.launch("image/*") }, enabled = !anyBusy, modifier = Modifier.fillMaxWidth()) {
                            Text(tr(lang, "사진에서 QR 읽기", "Read QR from photo"))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            tr(lang, "같은 Wi-Fi의 PC는 자동으로 찾습니다. 외부에서는 폰에 Tailscale 앱을 설치·로그인한 뒤 PC 화면의 QR 코드를 스캔하세요.",
                                "PCs on the same Wi-Fi are found automatically. Away from home, install and sign in to Tailscale on this phone and scan the QR code on your PC."),
                            style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
                        )
                    }
                    if (onSkip != null) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onSkip, enabled = !anyBusy, modifier = Modifier.fillMaxWidth()) {
                            Text(tr(lang, "건너뛰기 · 앱 먼저 둘러보기", "Skip · explore the app first"))
                        }
                        Text(
                            tr(lang, "나중에 설정에서 PC 연결이나 API 키를 설정할 수 있습니다.",
                                "You can set up a PC connection or API key later in Settings."),
                            style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
                        )
                    }
                }
            }

            if (message.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(message, color = p.danger, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            if (cloud.cloudConfigured()) {
                TextButton(onClick = onCloudAccount, enabled = !busy) {
                    Text(tr(lang, "DOMINION Cloud 계정으로 계속하기", "Continue with a DOMINION Cloud account"))
                }
                Text(
                    tr(lang, "가입 없이 집 PC에 바로 연결할 수 있고, 기존 Cloud 로그인도 그대로 사용할 수 있습니다.",
                        "Connect straight to your home PC without sign-up, or keep using your existing Cloud sign-in."),
                    style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
