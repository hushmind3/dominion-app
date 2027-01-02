package com.dominion.mobile.data.local

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.dominion.mobile.data.remote.CloudChatMessage
import com.dominion.mobile.data.remote.CloudCompletion
import com.dominion.mobile.data.remote.CloudCompletionRequest
import com.dominion.mobile.data.remote.engine.EngineRequestException
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Contents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/** On-device model categories. NPU variants are only usable on the matching SoC. */
enum class LocalModelCategory(val ko: String, val en: String) {
    UNIVERSAL("범용 · CPU", "Universal · CPU"),
    GPU("GPU 최적화", "GPU optimized"),
    NPU("NPU 전용", "NPU only")
}

data class LocalModelSpec(
    val id: String,
    val name: String,
    val descriptionKo: String,
    val descriptionEn: String,
    val sizeBytes: Long,
    val url: String,
    val category: LocalModelCategory,
    val quantization: String,
    val backend: String,
    val minimumRamGb: Int,
    val socTokens: List<String> = emptyList()
)

/** Public, non-gated LiteRT-LM models. NPU entries list the SoC they were compiled for. */
object LocalModelCatalog {
    private const val E2B = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/"
    private const val E4B = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/"
    val models: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            "qwen3-0.6b-fast", "Qwen3 0.6B · 빠른 대화",
            "0.35GB 초소형 고속 모델. 비행기 모드의 짧은 대화·질문·요약에 가장 빠르게 답합니다. (GPU 시도 후 CPU 자동 폴백)",
            "The 0.35 GB ultra-light fast model for quick chat, questions and summaries in airplane mode (GPU first, CPU fallback).",
            347_251_840L,
            "https://huggingface.co/litert-community/Qwen3-0.6B-int4/resolve/main/qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm",
            LocalModelCategory.UNIVERSAL, "int4", "gpu", 4
        ),
        LocalModelSpec(
            "gemma-4-e2b-sm8750", "Gemma 4 E2B · Snapdragon 8 Elite NPU",
            "Snapdragon 8 Elite(SM8750, Galaxy S25 등) Hexagon NPU 전용 컴파일 모델. 이 기기의 NPU에서 가장 빠르게 답합니다.",
            "Compiled for the Snapdragon 8 Elite (SM8750) Hexagon NPU (Galaxy S25 etc.); fastest on this device.",
            3_016_294_400L,
            "https://huggingface.co/HeaPPor/gemma_4_E2B_it_qualcomm_sm8750/resolve/main/gemma-4-E2B-it_qualcomm_sm8750.litertlm",
            LocalModelCategory.NPU, "int4", "npu", 8, listOf("sm8750")
        ),
        LocalModelSpec(
            "gemma-4-e2b", "Gemma 4 E2B",
            "휴대폰에서 가장 무난한 2.4GB 모델. 비행기 모드에서도 대화·요약·번역을 처리합니다.",
            "The balanced 2.4 GB model for phones. Chat, summaries and translation in airplane mode.",
            2_481_831_936L, E2B + "gemma-4-E2B-it.litertlm", LocalModelCategory.UNIVERSAL, "int4", "cpu", 8
        ),
        LocalModelSpec(
            "gemma-4-e2b-gpu", "Gemma 4 E2B GPU",
            "같은 E2B를 GPU 가속용으로 변환한 버전. GPU를 못 쓰면 자동으로 CPU로 내려갑니다.",
            "E2B converted for GPU acceleration; falls back to CPU automatically.",
            2_386_877_044L, E2B + "gemma-4-E2B-it-gpu.litertlm", LocalModelCategory.GPU, "int4", "gpu", 8
        ),
        LocalModelSpec(
            "gemma-4-e4b", "Gemma 4 E4B",
            "더 똑똑한 3.5GB 모델. 12GB 이상 RAM 기기에서 권장합니다.",
            "The smarter 3.5 GB model, recommended for devices with 12 GB RAM or more.",
            3_486_040_064L, E4B + "gemma-4-E4B-it.litertlm", LocalModelCategory.UNIVERSAL, "int4", "cpu", 12
        ),
        LocalModelSpec(
            "gemma-4-e4b-gpu", "Gemma 4 E4B GPU",
            "E4B의 GPU 가속 버전. GPU 초기화에 실패하면 CPU로 자동 전환합니다.",
            "GPU-accelerated E4B; automatically switches to CPU if GPU initialization fails.",
            3_357_796_980L, E4B + "gemma-4-E4B-it-gpu.litertlm", LocalModelCategory.GPU, "int4", "gpu", 12
        ),
        LocalModelSpec(
            "gemma-4-e2b-tensor-g5", "Gemma 4 E2B · Tensor G5 NPU",
            "Google Tensor G5 NPU 전용 컴파일 모델.",
            "Compiled for Google Tensor G5 NPU.",
            3_206_299_658L, E2B + "gemma-4-E2B-it_Google_Tensor_G5.litertlm", LocalModelCategory.NPU, "int4", "npu", 8,
            listOf("tensor g5")
        ),
        LocalModelSpec(
            "gemma-4-e2b-tensor-g6", "Gemma 4 E2B · Tensor G6 NPU",
            "Google Tensor G6 NPU 전용 컴파일 모델.",
            "Compiled for Google Tensor G6 NPU.",
            3_453_960_202L, E2B + "gemma-4-E2B-it_Google_Tensor_G6.litertlm", LocalModelCategory.NPU, "int4", "npu", 8,
            listOf("tensor g6")
        ),
        LocalModelSpec(
            "gemma-4-e2b-qcs8275", "Gemma 4 E2B · Qualcomm QCS8275 NPU",
            "Qualcomm QCS8275 NPU 전용 컴파일 모델.",
            "Compiled for Qualcomm QCS8275 NPU.",
            2_722_352_245L, E2B + "gemma-4-E2B-it_Qualcomm_QCS8275.litertlm", LocalModelCategory.NPU, "int4", "npu", 8,
            listOf("qcs8275")
        )
    )

    fun spec(id: String): LocalModelSpec? = models.firstOrNull { it.id == id }

    fun socText(): String {
        val manufacturer = Build.SOC_MANUFACTURER.orEmpty()
        val model = Build.SOC_MODEL.orEmpty()
        return "$manufacturer $model".trim()
    }

    fun compatible(spec: LocalModelSpec): Boolean =
        if (spec.category == LocalModelCategory.NPU) spec.socTokens.any { socText().contains(it, ignoreCase = true) }
        else true

    fun totalRamGb(context: Context): Int {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return (info.totalMem / (1024L * 1024L * 1024L)).toInt()
    }

    fun sizeLabel(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f GB", gb)
    }
}

/** Model files live in app-private storage; the selection is just a preference. */
object LocalModelStore {
    private const val PREFS = "dominion_local_models"
    private const val KEY_SELECTED = "selected_model"
    private const val DIR = "local_models"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun directory(context: Context): File =
        File(context.applicationContext.filesDir, DIR).apply { mkdirs() }

    fun fileFor(context: Context, spec: LocalModelSpec): File = File(directory(context), spec.id + ".litertlm")
    fun partFor(context: Context, spec: LocalModelSpec): File = File(directory(context), spec.id + ".litertlm.part")

    fun isInstalled(context: Context, spec: LocalModelSpec): Boolean {
        val file = fileFor(context, spec)
        if (!file.isFile) return false
        return spec.sizeBytes <= 0L || file.length() == spec.sizeBytes
    }

    fun installed(context: Context): List<LocalModelSpec> = LocalModelCatalog.models.filter { isInstalled(context, it) }

    fun selectedId(context: Context): String? = prefs(context).getString(KEY_SELECTED, null)

    fun selected(context: Context): LocalModelSpec? {
        val spec = selectedId(context)?.let(LocalModelCatalog::spec) ?: return null
        return spec.takeIf { isInstalled(context, it) }
    }

    fun select(context: Context, spec: LocalModelSpec?) {
        prefs(context).edit().apply {
            if (spec == null) remove(KEY_SELECTED) else putString(KEY_SELECTED, spec.id)
        }.apply()
    }

    fun delete(context: Context, spec: LocalModelSpec) {
        if (selectedId(context) == spec.id) select(context, null)
        fileFor(context, spec).delete()
        partFor(context, spec).delete()
    }
}

object LocalModelDownloader {
    private val http = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun download(
        context: Context,
        spec: LocalModelSpec,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val part = LocalModelStore.partFor(context, spec)
        val target = LocalModelStore.fileFor(context, spec)
        if (LocalModelStore.isInstalled(context, spec)) return@withContext target
        var existing = if (part.isFile) part.length() else 0L
        if (spec.sizeBytes > 0 && existing > spec.sizeBytes) {
            part.delete()
            existing = 0L
        }
        val builder = Request.Builder().url(spec.url)
        if (existing > 0) builder.header("Range", "bytes=$existing-")
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("다운로드 실패 (HTTP ${response.code})")
            val append = existing > 0 && response.code == 206
            val start = if (append) existing else 0L
            if (!append) part.delete()
            val body = response.body ?: throw java.io.IOException("응답 본문이 비어 있습니다.")
            val total = when {
                append -> existing + body.contentLength().coerceAtLeast(0L)
                body.contentLength() > 0 -> body.contentLength()
                else -> spec.sizeBytes
            }
            var done = start
            onProgress(done, total)
            body.byteStream().use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
        }
        if (spec.sizeBytes > 0 && part.length() != spec.sizeBytes) {
            throw java.io.IOException("모델 파일 크기가 예상과 다릅니다 (${part.length()} / ${spec.sizeBytes})")
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw java.io.IOException("모델 파일을 저장하지 못했습니다.")
        target
    }
}

/** On-device inference with LiteRT-LM. The engine stays loaded between turns. */
object LocalLlmEngine {
    private val mutex = Mutex()
    private var loadedId: String? = null
    private var engine: Engine? = null

    private fun openEngine(context: Context, spec: LocalModelSpec, file: File): Engine {
        val cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath
        val desired = when (spec.backend) {
            "gpu" -> Backend.GPU()
            "npu" -> Backend.NPU(context.applicationInfo.nativeLibraryDir)
            else -> Backend.CPU()
        }
        fun create(backend: Backend): Engine = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = backend,
                cacheDir = cacheDir
            )
        ).also { it.initialize() }
        return try {
            create(desired)
        } catch (error: Throwable) {
            android.util.Log.w("DominionLocalLlm", "backend ${spec.backend} init failed, falling back to CPU", error)
            if (spec.backend == "cpu") throw error
            // GPU/NPU libraries vary by vendor; CPU always works on arm64.
            create(Backend.CPU())
        }
    }

    private data class LocalPrompt(val system: String, val user: String)

    private fun buildPrompt(request: CloudCompletionRequest, spec: LocalModelSpec): LocalPrompt {
        val compact = spec.id.startsWith("qwen3") || spec.sizeBytes < 500_000_000L
        val systemBudget = if (compact) 620 else 5200
        val transcriptBudget = if (compact) 420 else 5000
        val rawIdentity = request.identity?.trim().orEmpty()
        // Drop the LocalIdentityDocs wrapper explanation; smaller models take
        // that meta sentence literally as their persona.
        val identity = rawIdentity.lineSequence()
            .dropWhile { it.startsWith("[Persistent device identity documents") }
            .joinToString("\n").trim()
        val concise = "You are DOMINION, the user's own personal AI assistant. Keep the persona, memory and skills below. Reply naturally in the user's language. Remember previous turns and never act like you are meeting the user for the first time. Do not output JSON or tool calls."
        val system = (concise + (if (identity.isNotBlank()) "\n\n" + identity else "")).take(systemBudget)
        val turns = request.messages.filter { it.role != "system" }
        val maxTurns = if (compact) 4 else 8
        val perTurn = if (compact) 220 else 900
        val transcript = StringBuilder()
        turns.takeLast(maxTurns).forEach { message ->
            val text = message.content.trim().take(perTurn)
            if (text.isEmpty()) return@forEach
            if (transcript.isNotEmpty()) transcript.append('\n')
            transcript.append(if (message.role == "assistant") "Assistant: " else "User: ").append(text)
        }
        transcript.append("\nAssistant:")
        return LocalPrompt(system, transcript.toString().take(transcriptBudget))
    }

    suspend fun complete(
        context: Context,
        spec: LocalModelSpec,
        request: CloudCompletionRequest
    ): CloudCompletion = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = LocalModelStore.fileFor(context, spec)
            if (!file.isFile) throw EngineRequestException(0, "local_model_missing")
            try {
                if (loadedId != spec.id || engine == null) {
                    runCatching { engine?.close() }
                    engine = null
                    if (loadedId == null) runCatching { Engine.setNativeMinLogSeverity(LogSeverity.ERROR) }
                    engine = openEngine(context, spec, file)
                    loadedId = spec.id
                }
                val active = engine ?: throw EngineRequestException(0, "local_model_unavailable")
                val prompt = buildPrompt(request, spec)
                val conversation = active.createConversation(
                    com.google.ai.edge.litertlm.ConversationConfig(
                        systemInstruction = prompt.system.takeIf { it.isNotBlank() }?.let { Contents.of(it) }
                    )
                )
                val reply = conversation.use { session ->
                    val message = session.sendMessage(prompt.user)
                    message.contents.contents.mapNotNull { (it as? Content.Text)?.text }.joinToString("").trim()
                }
                if (reply.isEmpty()) throw EngineRequestException(0, "local_model_empty")
                CloudCompletion(spec.id, reply.take(16000))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: EngineRequestException) {
                throw error
            } catch (error: OutOfMemoryError) {
                runCatching { engine?.close() }
                engine = null
                loadedId = null
                throw EngineRequestException(0, "local_model_memory")
            } catch (error: Throwable) {
                if (error is Error) throw error
                android.util.Log.e("DominionLocalLlm", "on-device inference failed", error)
                throw EngineRequestException(0, "local_model_error")
            }
        }
    }

    fun unload() {
        runCatching { engine?.close() }
        engine = null
        loadedId = null
    }
}
