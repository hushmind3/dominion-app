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
import com.dominion.mobile.data.remote.engine.EngineUiState
import com.dominion.mobile.data.remote.engine.EngineUrlPolicy
import com.dominion.mobile.data.remote.engine.PairPayload
import com.dominion.mobile.data.remote.engine.PairQrCodec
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
    "invalid_code" -> tr(lang, "연결 코드가 올바르지 않습니다. 새 QR 코드를 만들어 주세요.", "That code is not valid. Create a new QR code on your PC.")
    "code_expired", "expired", "expired_or_consumed" -> tr(lang, "코드가 만료되었습니다. 새 QR 코드를 만들어 주세요.", "The code expired. Create a new QR code on your PC.")
    "code_in_use" -> tr(lang, "이미 다른 기기에서 사용한 코드입니다. 새 QR 코드를 만들어 주세요.", "That code was already used by another device. Create a new QR code on your PC.")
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
    onAccountChanged: () -> Unit = {}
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
    var showManual by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var manualUrl by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    var advancedUrl by remember { mutableStateOf("") }
    var advancedToken by remember { mutableStateOf("") }
    var lanEnabled by remember { mutableStateOf(false) }

    suspend fun reloadAccount(afterConnect: Boolean) {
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

    fun handleQrText(text: String) {
        val parsed = PairQrCodec.parse(text)
        parsed.onSuccess { startPairing(it) }
            .onFailure {
                message = if (it.message == "unsupported_pair_version") {
                    tr(lang, "PC 앱을 업데이트하세요.", "Please update the PC app.")
                } else {
                    tr(lang, "집 PC 연결 QR이 아닙니다.", "That is not a home-PC connection QR code.")
                }
            }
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
            try {
                val text = ContactQr.readImage(context, target.uri)
                handleQrText(text)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = tr(lang, "QR이 선명하게 나오도록 다시 촬영하세요.", "Take the photo again so the QR code is sharp.")
            } finally {
                CameraCapture.discard(context, target.key)
                busy = false
            }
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
                try {
                    PairQrCodec.decodeImage(context, uri)
                        .onSuccess { startPairing(it) }
                        .onFailure {
                            message = tr(lang, "사진에서 QR 코드를 읽지 못했습니다.", "Could not read a QR code from that photo.")
                        }
                } finally {
                    busy = false
                }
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

    fun pairManualCode() {
        if (busy) return
        val origin = runCatching { EngineUrlPolicy.normalize(manualUrl.trim()) }.getOrElse {
            message = tr(lang, "PC 주소를 확인하세요.", "Check the PC address.")
            return
        }
        val code = manualCode.trim()
        if (!Regex("^pair_[A-Za-z0-9_-]{43}$").matches(code)) {
            message = tr(lang, "연결 코드를 확인하세요.", "Check the connection code.")
            return
        }
        val now = System.currentTimeMillis() / 1000
        startPairing(PairPayload(1, origin, code, now + 300, "집 PC"))
    }

    fun connectWithToken() {
        if (busy) return
        message = ""
        scope.launch {
            busy = true
            try {
                val ok = repo.connectManual(advancedUrl.trim(), advancedToken.trim(), lanEnabled, allowCustomHttps = true)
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
                    tr(lang, "가입 없이 집 PC에 바로 연결", "Connect directly to your home PC, no sign-up"),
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
                        Text(EngineUrlPolicy.hostOf(s.origin), style = MaterialTheme.typography.bodySmall, color = p.textTertiary)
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

            if (cloud.savedAccountId() != null) androidx.compose.runtime.key(engineState) {
                NotebookSettings(cloud.notebook, lang)
            }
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
                    Button(onClick = { openCamera() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(lang, "QR 스캔", "Scan QR"))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { photo.launch("image/*") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(lang, "사진에서 QR 읽기", "Read QR from photo"))
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { showManual = !showManual }, enabled = !busy) {
                        Text(tr(lang, "주소 직접 입력", "Enter address manually"))
                    }
                    if (showManual) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppTextField(manualUrl, { manualUrl = it.take(200) }, label = tr(lang, "PC 주소", "PC address"), placeholder = "https://…ts.net")
                            AppTextField(manualCode, { manualCode = it.take(80) }, label = tr(lang, "연결 코드", "Connection code"), placeholder = "pair_…")
                            Button(
                                onClick = { pairManualCode() },
                                enabled = !busy && manualUrl.isNotBlank() && manualCode.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(tr(lang, "코드로 연결", "Connect with code")) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { showAdvanced = !showAdvanced }, enabled = !busy) {
                        Text(tr(lang, "고급 연결", "Advanced connection"))
                    }
                    if (showAdvanced) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                tr(lang, "PC에서 발급한 기기 토큰을 사용합니다. PC 관리 화면에서 주소와 토큰을 준비하세요.",
                                    "Use a device token issued on your PC. Copy the address and token from the PC's management screen."),
                                style = MaterialTheme.typography.bodySmall, color = p.textTertiary
                            )
                            AppTextField(advancedUrl, { advancedUrl = it.take(200) }, label = tr(lang, "PC 주소", "PC address"), placeholder = "https://…ts.net")
                            AppTextField(advancedToken, { advancedToken = it.take(80) }, label = tr(lang, "기기 토큰", "Device token"), isPassword = true)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Switch(checked = lanEnabled, onCheckedChange = { lanEnabled = it }, enabled = !busy)
                                Text(
                                    tr(lang, "같은 네트워크의 사설 주소 허용", "Allow a private LAN address"),
                                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary, modifier = Modifier.weight(1f)
                                )
                            }
                            Button(
                                onClick = { connectWithToken() },
                                enabled = !busy && advancedUrl.isNotBlank() && advancedToken.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(tr(lang, "연결", "Connect")) }
                        }
                    }
                }
            }

            if (message.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(message, color = p.danger, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            TextButton(onClick = onCloudAccount, enabled = !busy) {
                Text(tr(lang, "DOMINION Cloud 계정으로 계속하기", "Continue with a DOMINION Cloud account"))
            }
            Text(
                tr(lang, "가입 없이 집 PC에 바로 연결할 수 있고, 기존 Cloud 로그인도 그대로 사용할 수 있습니다.",
                    "Connect straight to your home PC without sign-up, or keep using your existing Cloud sign-in."),
                style = MaterialTheme.typography.bodySmall, color = p.textTertiary, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun NotebookSettings(service: com.dominion.mobile.data.remote.DeviceNotebook, lang: Lang) {
    var open by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<com.dominion.mobile.data.remote.DeviceNotebook.View?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun runChange(sync: Boolean, edit: (com.dominion.mobile.data.remote.NotebookReplica) ->
        com.dominion.mobile.data.remote.NotebookReplica = { it }) {
        val expected = view
        busy = true
        scope.launch {
            try {
                view = service.change(expected, edit = edit)
                status = ""
                if (sync && view?.book?.enabled == true) {
                    try { view = service.change(sync = true) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) {
                        status = tr(lang, "폰에 보관 중 · PC 연결 또는 허가를 확인하세요.", "Saved locally. Check the PC connection and permission.")
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                status = tr(lang, "저장 실패 또는 문서 변경 · 초안을 복사한 뒤 다시 여세요.", "Save failed or data changed. Copy your draft before reopening.")
            } finally { busy = false }
        }
    }
    OutlinedButton(onClick = {
        open = !open
        view = null
        if (open) runChange(false)
    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text(tr(lang, "기억·스킬 동기화", "Notebook sync"))
    }
    if (!open) return
    if (status.isNotBlank()) Text(status)
    val current = view ?: return
    val book = current.book
    if (current.code.isNotBlank()) {
        Text(tr(lang, "새 PC에 연결하면 폰의 문서를 전송합니다. 양쪽 내용이 다르면 선택 전까지 보류됩니다.",
            "Linking a new PC sends phone documents. Conflicting edits require a choice."))
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(tr(lang, "PC의 원하는 대화에서 입력", "Enter in the chosen PC chat") + (if (book.allDocs) "\n/md linkall " else "\n/md link ") + current.code)
        }
        Text(if (book.allDocs) tr(lang,"현재 공간의 기존·신규 문서 전체를 공유합니다.","All current and future documents in this scope.")
            else tr(lang,"기억·선호·말투·shared 스킬만 공유합니다.","Only memory, preferences, persona and shared skill."))
        OutlinedButton(onClick = { runChange(false) { it.copy(allDocs = !it.allDocs, enabled = false, useInChat = false) } },enabled = !busy) {
            Text(if (book.allDocs) tr(lang,"기본 공유로 변경","Use basic sync") else tr(lang,"전체 문서 공유 설정","Set up full sync"))
        }
        Text(tr(lang,"범위 변경 후 PC에서 위 명령을 다시 입력하세요. /md unlink 코드로 연결을 해제해도 사본은 유지됩니다.",
            "Repeat the command after changes. /md unlink CODE stops access but keeps copies."))
        OutlinedButton(onClick = { runChange(!book.enabled) { it.copy(enabled = !it.enabled) } }, enabled = !busy) {
            Text(if (book.enabled) tr(lang,"자동 동기화 끄기","Pause sync") else tr(lang,"자동 동기화 켜기","Enable sync"))
        }
        if (book.enabled) OutlinedButton(onClick = { runChange(true) }, enabled = !busy) {
            Text(tr(lang, "지금 동기화", "Sync now"))
        }
    }
    Text(book.scope.ifBlank { tr(lang,"기기 보관","On device") } + " · " + tr(lang, "미전송", "Pending") + " " + book.edits.size)
    Text(tr(lang, "아래 옵션은 이 계정의 도구 없는 모바일 AI 요청 전체에 관련 문서 최대 4개의 앞 300자를 포함합니다. 클라우드에도 전송될 수 있습니다.",
        "Optional. Include up to 300 characters per document in all tool-free mobile AI requests for this account, including cloud requests."))
    OutlinedButton(onClick = { runChange(false) { it.copy(useInChat = !it.useInChat) } }, enabled = !busy) {
        Text(if (book.useInChat) tr(lang,"AI 참조 끄기","Disable AI access") else tr(lang,"AI 참조 허용","Allow AI access"))
    }
    Text(tr(lang, "완료된 클라우드 조사에서 성공한 도구 순서만 학습합니다. 원문과 답변은 제외됩니다.",
        "Learn successful tool sequences from completed cloud research, excluding source text and answers."))
    OutlinedButton(onClick = { runChange(false) { it.copy(learn = !it.learn) } },enabled = !busy) {
        Text(if (book.learn) tr(lang,"업무 학습 끄기","Stop learning") else tr(lang,"업무 학습 켜기","Enable learning"))
    }
    var selected by remember { mutableStateOf("MEMORY.md") }
    var newPath by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = !expanded },enabled = !busy) { Text("▾  " + selected) }
    androidx.compose.material3.DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        for (item in book.paths()) androidx.compose.material3.DropdownMenuItem(text = { Text(item) },
            onClick = { selected = item; expanded = false })
    }
    androidx.compose.material3.OutlinedTextField(value = newPath, onValueChange = { newPath = it.take(160) },
        label = { Text(tr(lang,"새 문서 경로","New document path")) }, singleLine = true)
    Text("notes/주제.md · skills/분석/SKILL.md · projects/앱/TASKS.md")
    OutlinedButton(onClick = { selected = newPath; newPath = "" },
        enabled = !busy && com.dominion.mobile.data.remote.validNote(newPath)) { Text(tr(lang,"열기","Open")) }
    val drafts = remember { androidx.compose.runtime.mutableStateMapOf<String,String>() }
    val path = selected
    androidx.compose.runtime.key(path) {
        val draft = drafts[path] ?: book.text(path)
        LaunchedEffect(path,book.text(path)) { if (drafts[path]?.trim() == book.text(path)) drafts.remove(path) }
        Text(path)
        if (book.conflict(path)) {
            Text(tr(lang,"양쪽에서 변경됨 · PC 내용","Conflict · PC copy") + "\n" + book.remote.getValue(path).text)
            OutlinedButton(onClick = { drafts.remove(path); runChange(false) { it.copy(edits = it.edits - path) } }, enabled = !busy) {
                Text(tr(lang,"PC 내용 채택","Keep PC copy"))
            }
        }
        androidx.compose.material3.OutlinedTextField(value = draft, onValueChange = { if (it.length <= 12000) drafts[path] = it },
            enabled = !busy, maxLines = 6, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = { runChange(true) { it.edit(path, draft) } },
            enabled = !busy && (book.conflict(path) || draft != book.text(path))) {
            Text(if (book.conflict(path)) tr(lang,"편집본으로 교체","Replace with draft") else tr(lang,"저장","Save"))
        }
    }
}
