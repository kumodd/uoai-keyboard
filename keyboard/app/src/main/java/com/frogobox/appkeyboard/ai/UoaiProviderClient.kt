package com.frogobox.appkeyboard.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Connection state for Universal Offline AI Provider (com.uoai.provider).
 */
sealed interface UoaiConnectionState {
    data object ProviderNotInstalled : UoaiConnectionState

    data class NeedsRegistration(val registrationIntent: Intent) : UoaiConnectionState

    data class ProviderNotRunning(val launchProviderIntent: Intent?) : UoaiConnectionState

    data class ModelNotReady(
        val modelState: String,
        val modelError: String?,
        val launchProviderIntent: Intent?
    ) : UoaiConnectionState

    data class Connected(
        val modelId: String,
        val modelName: String,
        val contextWindowTokens: Int,
        val defaultMaxTokens: Int,
        val supportsStreaming: Boolean
    ) : UoaiConnectionState

    data class Error(val message: String) : UoaiConnectionState
}

sealed interface UoaiRegistrationResult {
    data object Approved : UoaiRegistrationResult
    data class Denied(val code: String, val message: String) : UoaiRegistrationResult
}

data class UoaiAudioModel(
    val id: String,
    val name: String,
    val engine: String,
    val ready: Boolean,
    val isGemmaAudio: Boolean
)

data class UoaiAudioStatus(
    val gemma4AudioReady: Boolean,
    val gemma4ModelId: String?,
    val dedicatedAsrReady: Boolean,
    val dedicatedAsrModelId: String?,
    val preferredProvider: String?,
    val queueDepth: Int,
    val models: List<UoaiAudioModel>
)

data class UoaiTranscriptionResult(
    val text: String,
    val model: String,
    val engine: String,
    val language: String? = null
)

class UoaiApiException(
    val httpCode: Int,
    val errorCode: String,
    override val message: String
) : Exception(message)

/**
 * Direct Loopback HTTP/SSE client for Universal Offline AI Provider (com.uoai.provider).
 * Communicates strictly over http://127.0.0.1:8765/v1 with Keystore-encrypted Bearer token auth.
 */
@Singleton
class UoaiProviderClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokenStore: UoaiTokenStore
) {

    companion object {
        const val PROVIDER_PACKAGE = "com.uoai.provider"
        const val PROVIDER_PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=com.uoai.provider"
        const val ACTION_REGISTER = "com.uoai.provider.action.REGISTER"
        const val BASE_URL = "http://127.0.0.1:8765/v1"
        const val DEFAULT_MODEL = "auto"

        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_HEALTH_MS = 5_000
        private const val READ_TIMEOUT_GENERATION_MS = 300_000
        private const val READ_TIMEOUT_TRANSCRIPTION_MS = 120_000

        /**
         * Validates that an audio transcription output is actual transcribed speech rather than
         * a blank string or a model refusal/capability disclaimer.
         */
        fun isReliableTranscription(rawText: String): Boolean {
            val cleaned = sanitizeTranscriptionText(rawText)
            if (cleaned.isBlank()) return false
            val lower = cleaned.lowercase()
            val refusalPatterns = listOf(
                "i cannot hear",
                "i can't hear",
                "i don't have access to audio",
                "i cannot process audio",
                "no audio provided",
                "please provide an audio",
                "unable to transcribe",
                "no speech detected",
                "there is no speech",
                "no audible speech",
                "domain / vocabulary hint",
                "domain/vocabulary hint",
                "as an ai",
                "i am an ai"
            )
            return refusalPatterns.none { lower.contains(it) }
        }

        /**
         * Strips wrapper tags, language annotations (e.g. `[Hindi]`, `(in English)`),
         * speaker/LLM prefixes, trailing meta-suffixes, and wrapping quotes emitted by
         * multimodal LLM transcription so only direct spoken content remains.
         */
        fun sanitizeTranscriptionText(rawText: String): String {
            var text = rawText.trim()
            if (text.isEmpty()) return ""
            text = text
                .replace(Regex("<(thought|thinking)>.*?</\\1>\\s*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                .replace(Regex("<(thought|thinking)>.*$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                // Remove bracketed/parenthesized audio, silence, or language tags like [Hindi], [English], [BLANK_AUDIO]
                .replace(
                    Regex(
                        "\\[(silence|no speech|inaudible|background noise|noise|music|applause|laughter|laughing|blank_audio|audio|speech|hindi|english|hinglish|urdu|tamil|telugu|marathi|bengali|gujarati|punjabi|indonesian|spanish|french|german|arabic|unknown|foreign)\\]",
                        RegexOption.IGNORE_CASE
                    ),
                    " "
                )
                .replace(
                    Regex(
                        "\\((silence|no speech|inaudible|background noise|noise|music|applause|laughter|blank_audio|in\\s+[a-z]+|hindi|english|hinglish|urdu|tamil|telugu|marathi|bengali|gujarati|punjabi|indonesian|spanish|french|german|arabic)\\)",
                        RegexOption.IGNORE_CASE
                    ),
                    " "
                )
                .replace(Regex("\\bBLANK_AUDIO\\b", RegexOption.IGNORE_CASE), " ")
                .trim()
                // Strip leading LLM chatter / label prefixes
                .replace(
                    Regex(
                        "^(sure[!.,]?\\s*)?(here\\s+(is|'s)\\s+the\\s+(exact\\s+)?(transcription|transcript|text|audio\\s+transcript)\\s*:\\s*)",
                        RegexOption.IGNORE_CASE
                    ),
                    ""
                )
                .replace(
                    Regex(
                        "^(transcription|transcript|spoken\\s+text|audio|speaker\\s*\\d*|user|text|output|result|hinglish|hindi|english)\\s*:\\s*",
                        RegexOption.IGNORE_CASE
                    ),
                    ""
                )
                // Strip trailing note/chatter suffixes
                .replace(
                    Regex(
                        "\\s*(?:\\n+\\s*)?(note\\s*:.*|hope\\s+this\\s+helps[!.]*|let\\s+me\\s+know\\s+if\\s+you\\s+need\\s+anything\\s+else[!.]*)$",
                        RegexOption.IGNORE_CASE
                    ),
                    ""
                )
                .replace(Regex("\\s{2,}"), " ")
                .trim()
            // Strip matching outer quotation marks ("...", '...', “...”)
            if (text.length >= 2) {
                val first = text.first()
                val last = text.last()
                val wrapped = (first == '"' && last == '"' && text.count { it == '"' } == 2) ||
                    (first == '\'' && last == '\'' && text.count { it == '\'' } == 2) ||
                    (first == '“' && last == '”')
                if (wrapped) {
                    text = text.substring(1, text.length - 1).trim()
                }
            }
            return text
        }

        /**
         * Splits a 16-bit mono RIFF WAV payload into valid WAV slices strictly under [maxWavBytes]
         * (default 58 KB < 64 KB Ktor multipart scan limit), preferring natural low-energy pause
         * boundaries in the final ~400ms of each window and skipping completely silent chunks.
         */
        fun splitWavUnderByteLimit(
            wavBytes: ByteArray,
            maxWavBytes: Int = 58_000,
            skipSilentChunks: Boolean = true
        ): List<ByteArray> {
            if (wavBytes.size <= maxWavBytes || wavBytes.size <= 44) return listOf(wavBytes)
            val safeMaxPcm = ((maxWavBytes - 44).coerceAtLeast(3200) / 2) * 2
            val searchWindowBytes = 12_800 // ~400ms lookback at 16kHz 16-bit mono
            val frameBytes = 960 // 30ms window
            val chunks = mutableListOf<ByteArray>()
            var offset = 44
            while (offset < wavBytes.size) {
                val remaining = wavBytes.size - offset
                val sliceLen = if (remaining <= safeMaxPcm) {
                    (remaining / 2) * 2
                } else {
                    // Find quietest 30ms pause near the ceiling to avoid cutting mid-word
                    val minSplit = (safeMaxPcm - searchWindowBytes).coerceAtLeast(safeMaxPcm / 2)
                    var bestSplit = safeMaxPcm
                    var lowestRms = Double.MAX_VALUE
                    var probe = minSplit
                    while (probe + frameBytes <= safeMaxPcm) {
                        val rms = com.frogobox.appkeyboard.voice.PcmAudioRecorder.computeFrameRms(
                            wavBytes,
                            offset + probe,
                            frameBytes
                        )
                        if (rms < lowestRms) {
                            lowestRms = rms
                            bestSplit = probe + frameBytes / 2
                        }
                        probe += frameBytes / 2
                    }
                    ((bestSplit / 2) * 2).coerceIn(3200, safeMaxPcm)
                }
                if (sliceLen < 1600 && chunks.isNotEmpty()) break

                val slicePeakRms = if (skipSilentChunks) {
                    var peak = 0.0
                    var p = 0
                    while (p < sliceLen) {
                        val len = minOf(frameBytes, sliceLen - p)
                        val r = com.frogobox.appkeyboard.voice.PcmAudioRecorder.computeFrameRms(
                            wavBytes,
                            offset + p,
                            len
                        )
                        if (r > peak) peak = r
                        p += frameBytes
                    }
                    peak
                } else {
                    Double.MAX_VALUE
                }

                if (!skipSilentChunks || slicePeakRms >= 150.0) {
                    val slice = ByteArray(44 + sliceLen)
                    System.arraycopy(wavBytes, 0, slice, 0, 44)
                    System.arraycopy(wavBytes, offset, slice, 44, sliceLen)
                    // Patch RIFF chunk size (offset 4) and data subchunk size (offset 40) little-endian
                    val riffSize = 36 + sliceLen
                    slice[4] = (riffSize and 0xFF).toByte()
                    slice[5] = ((riffSize ushr 8) and 0xFF).toByte()
                    slice[6] = ((riffSize ushr 16) and 0xFF).toByte()
                    slice[7] = ((riffSize ushr 24) and 0xFF).toByte()
                    slice[40] = (sliceLen and 0xFF).toByte()
                    slice[41] = ((sliceLen ushr 8) and 0xFF).toByte()
                    slice[42] = ((sliceLen ushr 16) and 0xFF).toByte()
                    slice[43] = ((sliceLen ushr 24) and 0xFF).toByte()
                    chunks.add(slice)
                }
                offset += sliceLen
            }
            return chunks
        }
    }

    fun isProviderInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    PROVIDER_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(PROVIDER_PACKAGE, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Registration Intent for ActivityResultContracts.StartActivityForResult().
     * Never add FLAG_ACTIVITY_NEW_TASK so Android preserves OS callingPackage identity.
     */
    fun registrationIntent(): Intent {
        return Intent(ACTION_REGISTER).setPackage(PROVIDER_PACKAGE)
    }

    fun openProviderIntent(): Intent? {
        return context.packageManager.getLaunchIntentForPackage(PROVIDER_PACKAGE)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openProviderPlayStoreIntent(): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(PROVIDER_PLAY_STORE_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun handleRegistrationResult(resultCode: Int, data: Intent?): UoaiRegistrationResult {
        if (resultCode == Activity.RESULT_OK) {
            val token = data?.getStringExtra("token").orEmpty()
            val clientId = data?.getStringExtra("client_id")
            if (token.isNotBlank()) {
                tokenStore.saveCredentials(token, clientId)
                return UoaiRegistrationResult.Approved
            }
            return UoaiRegistrationResult.Denied("invalid_response", "Provider returned an empty token.")
        }
        val code = data?.getStringExtra("error_code") ?: "cancelled"
        val message = data?.getStringExtra("error") ?: "Registration cancelled."
        return UoaiRegistrationResult.Denied(code, message)
    }

    fun clearCredentials() {
        tokenStore.clear()
    }

    fun hasToken(): Boolean = !tokenStore.getToken().isNullOrBlank()

    /**
     * Full preflight check:
     * 1. Provider package installed
     * 2. Saved Bearer token present
     * 3. GET /v1/health (unauthenticated)
     * 4. GET /v1/models + GET /v1/capabilities (authenticated)
     */
    suspend fun checkConnection(): UoaiConnectionState = withContext(Dispatchers.IO) {
        if (!isProviderInstalled()) {
            return@withContext UoaiConnectionState.ProviderNotInstalled
        }

        val token = tokenStore.getToken()
        if (token.isNullOrBlank()) {
            return@withContext UoaiConnectionState.NeedsRegistration(registrationIntent())
        }

        // 1. Check /v1/health (unauthenticated)
        val healthResp = try {
            httpGet("$BASE_URL/health", token = null, readTimeoutMs = READ_TIMEOUT_HEALTH_MS)
        } catch (_: ConnectException) {
            return@withContext UoaiConnectionState.ProviderNotRunning(openProviderIntent())
        } catch (_: SocketTimeoutException) {
            return@withContext UoaiConnectionState.ProviderNotRunning(openProviderIntent())
        } catch (e: Exception) {
            return@withContext UoaiConnectionState.Error(e.message ?: "Failed to reach provider.")
        }

        if (healthResp.code !in 200..299) {
            return@withContext UoaiConnectionState.ProviderNotRunning(openProviderIntent())
        }

        val healthJson = runCatching { JSONObject(healthResp.body) }.getOrNull()
        val modelLoaded = healthJson?.optBoolean("model_loaded", false) ?: false
        val modelState = healthJson?.optString("model_state", "UNKNOWN") ?: "UNKNOWN"
        val modelError = healthJson?.optString("model_error", "").takeIf { !it.isNullOrBlank() }

        if (!modelLoaded || (modelState != "READY" && modelState != "GENERATING")) {
            return@withContext UoaiConnectionState.ModelNotReady(
                modelState = modelState,
                modelError = modelError,
                launchProviderIntent = openProviderIntent()
            )
        }

        // 2. Validate Bearer token & read /v1/capabilities
        val capResp = try {
            httpGet("$BASE_URL/capabilities", token = token, readTimeoutMs = READ_TIMEOUT_HEALTH_MS)
        } catch (_: ConnectException) {
            return@withContext UoaiConnectionState.ProviderNotRunning(openProviderIntent())
        } catch (e: Exception) {
            return@withContext UoaiConnectionState.Error(e.message ?: "Capabilities check failed.")
        }

        if (capResp.code == 401) {
            tokenStore.clear()
            return@withContext UoaiConnectionState.NeedsRegistration(registrationIntent())
        }
        if (capResp.code == 403) {
            return@withContext UoaiConnectionState.Error("Permission denied. Enable chat/streaming in UOAI Provider → Clients.")
        }
        if (capResp.code !in 200..299) {
            return@withContext UoaiConnectionState.Error(parseErrorMessage(capResp.body, capResp.code))
        }

        val capJson = runCatching { JSONObject(capResp.body) }.getOrNull()
        val ctxWindow = capJson?.optInt("context_window_tokens", 8192) ?: 8192
        val defaultMaxTokens = capJson?.optInt("default_max_tokens", 1024) ?: 1024
        val featuresArray = capJson?.optJSONArray("features")
        val supportsStreaming = buildList {
            if (featuresArray != null) {
                for (i in 0 until featuresArray.length()) {
                    add(featuresArray.optString(i))
                }
            }
        }.contains("streaming")

        // 3. Query /v1/models for active model name
        var modelId = DEFAULT_MODEL
        var modelName = "Offline Gemma"
        runCatching {
            val modelsResp = httpGet("$BASE_URL/models", token = token, readTimeoutMs = READ_TIMEOUT_HEALTH_MS)
            if (modelsResp.code in 200..299) {
                val dataArr = JSONObject(modelsResp.body).optJSONArray("data")
                if (dataArr != null && dataArr.length() > 0) {
                    val first = dataArr.optJSONObject(0)
                    modelId = first?.optString("id").takeIf { !it.isNullOrBlank() } ?: DEFAULT_MODEL
                    modelName = first?.optString("name").takeIf { !it.isNullOrBlank() } ?: modelId
                }
            }
        }

        UoaiConnectionState.Connected(
            modelId = modelId,
            modelName = modelName,
            contextWindowTokens = ctxWindow,
            defaultMaxTokens = defaultMaxTokens,
            supportsStreaming = supportsStreaming
        )
    }

    /**
     * Streams chat completion tokens via SSE (`POST /v1/chat/completions`, `stream: true`).
     * Automatically calls `POST /v1/cancel` if collection is cancelled mid-stream.
     */
    fun streamChatCompletion(
        systemPrompt: String,
        userPrompt: String,
        temperature: Float = 0.4f,
        maxTokens: Int = 512
    ): Flow<String> = flow {
        val token = tokenStore.getToken()
            ?: throw UoaiApiException(401, "missing_token", "Not registered with UOAI Provider.")

        val payload = JSONObject().apply {
            put("model", DEFAULT_MODEL)
            put("stream", true)
            put("temperature", temperature.toDouble())
            put("max_tokens", maxTokens.coerceIn(1, 32768))
            put("messages", JSONArray().apply {
                if (systemPrompt.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }

        val conn = (URL("$BASE_URL/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_GENERATION_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }

        var requestId: String? = null
        var finishedCleanly = false

        // Unblock readLine() immediately when the collector cancels the stream
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { conn.disconnect() }
            }
        }

        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            requestId = conn.getHeaderField("X-Request-Id")

            if (code !in 200..299) {
                val errBody = runCatching {
                    conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                }.getOrDefault("")
                if (code == 401) {
                    tokenStore.clear()
                }
                val errCode = parseErrorCode(errBody)
                val errMsg = parseErrorMessage(errBody, code)
                throw UoaiApiException(code, errCode, errMsg)
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (line.isBlank() || !line.startsWith("data:")) continue

                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") {
                        finishedCleanly = true
                        break
                    }

                    val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    if (json.has("error")) {
                        val errObj = json.optJSONObject("error")
                        val errCode = errObj?.optString("code") ?: "stream_error"
                        val errMsg = errObj?.optString("message") ?: "Generation error."
                        throw UoaiApiException(500, errCode, errMsg)
                    }

                    val choices = json.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val choice = choices.optJSONObject(0) ?: continue
                    val finishReason = choice.optString("finish_reason", "")
                    if (finishReason == "cancelled") {
                        finishedCleanly = true
                        throw CancellationException("Generation cancelled by provider.")
                    }

                    val delta = choice.optJSONObject("delta")
                    val content = delta?.optString("content", "")
                    if (!content.isNullOrEmpty()) {
                        emit(content)
                    }
                    if (finishReason == "stop" || finishReason == "length") {
                        finishedCleanly = true
                    }
                }
            }
            finishedCleanly = true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancelHandle.dispose()
            runCatching { conn.disconnect() }
            if (!finishedCleanly && !requestId.isNullOrBlank()) {
                withContext(NonCancellable + Dispatchers.IO) {
                    cancel(requestId)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Non-streaming chat completion fallback (`POST /v1/chat/completions`, `stream: false`).
     * Used automatically when the provider has streaming disabled for this client.
     */
    suspend fun completeChat(
        systemPrompt: String,
        userPrompt: String,
        temperature: Float = 0.4f,
        maxTokens: Int = 512
    ): String = withContext(Dispatchers.IO) {
        val token = tokenStore.getToken()
            ?: throw UoaiApiException(401, "missing_token", "Not registered with UOAI Provider.")

        val payload = JSONObject().apply {
            put("model", DEFAULT_MODEL)
            put("stream", false)
            put("temperature", temperature.toDouble())
            put("max_tokens", maxTokens.coerceIn(1, 32768))
            put("messages", JSONArray().apply {
                if (systemPrompt.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }

        val conn = (URL("$BASE_URL/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_GENERATION_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
        }

        var requestId: String? = null
        var finishedCleanly = false
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { conn.disconnect() }
            }
        }

        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            requestId = conn.getHeaderField("X-Request-Id")
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                if (code == 401) tokenStore.clear()
                throw UoaiApiException(code, parseErrorCode(body), parseErrorMessage(body, code))
            }

            finishedCleanly = true
            val json = JSONObject(body)
            val choices = json.optJSONArray("choices")
            val firstChoice = choices?.optJSONObject(0)
            firstChoice?.optJSONObject("message")?.optString("content").orEmpty()
        } finally {
            cancelHandle.dispose()
            runCatching { conn.disconnect() }
            if (!finishedCleanly && !requestId.isNullOrBlank()) {
                withContext(NonCancellable + Dispatchers.IO) {
                    cancel(requestId)
                }
            }
        }
    }

    suspend fun cancel(requestId: String): Boolean = withContext(Dispatchers.IO) {
        val token = tokenStore.getToken() ?: return@withContext false
        return@withContext try {
            val conn = (URL("$BASE_URL/cancel").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_HEALTH_MS
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(JSONObject().put("request_id", requestId).toString())
                    writer.flush()
                }
                val body = if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else ""
                runCatching { JSONObject(body).optBoolean("cancelled", false) }.getOrDefault(false)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Queries `GET /v1/audio/status` and `GET /v1/audio/models` on `com.uoai.provider`
     * to determine whether Gemma 4 native audio transcription or a dedicated local/external
     * ASR model is ready. Returns null if provider is unreachable, unauthenticated, or lacks audio API.
     */
    suspend fun checkAudioStatus(): UoaiAudioStatus? = withContext(Dispatchers.IO) {
        if (!isProviderInstalled()) return@withContext null
        val token = tokenStore.getToken() ?: return@withContext null

        val statusResp = try {
            httpGet("$BASE_URL/audio/status", token = token, readTimeoutMs = READ_TIMEOUT_HEALTH_MS)
        } catch (_: Exception) {
            return@withContext null
        }

        if (statusResp.code == 401) {
            tokenStore.clear()
            return@withContext null
        }
        if (statusResp.code !in 200..299) {
            return@withContext null
        }

        val statusJson = runCatching { JSONObject(statusResp.body) }.getOrNull() ?: return@withContext null
        var gemma4Ready = statusJson.optBoolean("gemma4_audio_ready", false) ||
            statusJson.optBoolean("gemma_audio_ready", false)
        val preferredProvider = statusJson.optString("preferred_provider", "")
            .ifBlank { statusJson.optString("active_provider", "") }
            .ifBlank { null }
        val queueDepth = statusJson.optInt("queue_depth", 0)
        var gemma4ModelId: String? = statusJson.optString("gemma4_model_id", "")
            .ifBlank { statusJson.optString("active_llm_model", "") }
            .ifBlank { null }
        var dedicatedReady = statusJson.optBoolean("asr_ready", false) ||
            statusJson.optBoolean("whisper_ready", false) ||
            statusJson.optBoolean("dedicated_asr_ready", false)
        var dedicatedModelId: String? = statusJson.optString("active_asr_model", "")
            .ifBlank { statusJson.optString("asr_model", "") }
            .ifBlank { null }

        val parsedModels = mutableListOf<UoaiAudioModel>()
        runCatching {
            val modelsResp = httpGet("$BASE_URL/audio/models", token = token, readTimeoutMs = READ_TIMEOUT_HEALTH_MS)
            if (modelsResp.code in 200..299) {
                val root = JSONObject(modelsResp.body)
                val arr = root.optJSONArray("data") ?: root.optJSONArray("models")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").ifBlank { obj.optString("model", "") }
                        if (id.isBlank()) continue
                        val name = obj.optString("name", id).ifBlank { id }
                        val engine = obj.optString("engine", obj.optString("provider", "local"))
                        val ready = obj.optBoolean("ready", false) ||
                            obj.optBoolean("loaded", false) ||
                            obj.optString("status", "").equals("ready", ignoreCase = true)
                        val isGemma = id.contains("gemma", ignoreCase = true) ||
                            name.contains("gemma", ignoreCase = true) ||
                            engine.contains("gemma", ignoreCase = true) ||
                            engine.contains("litert", ignoreCase = true)
                        val model = UoaiAudioModel(
                            id = id,
                            name = name,
                            engine = engine,
                            ready = ready,
                            isGemmaAudio = isGemma
                        )
                        parsedModels.add(model)
                        if (isGemma && ready) {
                            gemma4Ready = true
                            if (gemma4ModelId == null) gemma4ModelId = id
                        } else if (!isGemma && ready) {
                            dedicatedReady = true
                            if (dedicatedModelId == null) dedicatedModelId = id
                        }
                    }
                }
            }
        }

        android.util.Log.d(
            "UoaiProviderClient",
            "Audio status: gemma4Ready=$gemma4Ready($gemma4ModelId), dedicatedReady=$dedicatedReady($dedicatedModelId), models=${parsedModels.size}"
        )

        UoaiAudioStatus(
            gemma4AudioReady = gemma4Ready,
            gemma4ModelId = gemma4ModelId,
            dedicatedAsrReady = dedicatedReady,
            dedicatedAsrModelId = dedicatedModelId,
            preferredProvider = preferredProvider,
            queueDepth = queueDepth,
            models = parsedModels
        )
    }

    @Volatile
    private var useChunkedMultipartUpload = false

    /**
     * Transcribes 16kHz mono PCM WAV audio via `POST /v1/audio/transcriptions` using
     * multipart/form-data (`file`, `model`, optional `language`, optional `prompt`).
     * Automatically chunks >58 KB payloads on pause boundaries when the provider enforces
     * Ktor's 64 KB multipart part scan limit.
     */
    suspend fun transcribeAudioWav(
        wavBytes: ByteArray,
        model: String = DEFAULT_MODEL,
        language: String? = null,
        prompt: String? = null
    ): UoaiTranscriptionResult = withContext(Dispatchers.IO) {
        if (useChunkedMultipartUpload && wavBytes.size > 58_000) {
            return@withContext transcribeWavInChunks(wavBytes, model, language, prompt)
        }
        try {
            transcribeSingleWav(wavBytes, model, language, prompt)
        } catch (e: UoaiApiException) {
            val hitMultipartLimit = e.httpCode == 500 &&
                (e.message.contains("65536", ignoreCase = true) || e.message.contains("Limit of", ignoreCase = true))
            if (hitMultipartLimit && wavBytes.size > 58_000) {
                useChunkedMultipartUpload = true
                android.util.Log.w(
                    "UoaiProviderClient",
                    "Provider hit 64KB multipart limit for ${wavBytes.size}B WAV; switching to <=58KB pause-aligned chunks"
                )
                transcribeWavInChunks(wavBytes, model, language, prompt)
            } else {
                throw e
            }
        }
    }

    private suspend fun transcribeWavInChunks(
        wavBytes: ByteArray,
        model: String,
        language: String?,
        prompt: String?
    ): UoaiTranscriptionResult {
        val slices = splitWavUnderByteLimit(wavBytes, maxWavBytes = 58_000, skipSilentChunks = true)
        if (slices.isEmpty()) {
            return UoaiTranscriptionResult(text = "", model = model, engine = model, language = language)
        }
        val combined = StringBuilder()
        var lastModel = model
        var lastEngine = model
        var lastLang: String? = language
        for ((idx, slice) in slices.withIndex()) {
            currentCoroutineContext().ensureActive()
            val part = transcribeSingleWav(slice, model, language, prompt)
            lastModel = part.model
            lastEngine = part.engine
            if (!part.language.isNullOrBlank()) lastLang = part.language
            if (isReliableTranscription(part.text)) {
                if (combined.isNotEmpty()) combined.append(' ')
                combined.append(part.text)
            }
            android.util.Log.d(
                "UoaiProviderClient",
                "Chunk ${idx + 1}/${slices.size} transcribed len=${part.text.length}"
            )
        }
        return UoaiTranscriptionResult(
            text = sanitizeTranscriptionText(combined.toString()),
            model = lastModel,
            engine = lastEngine,
            language = lastLang
        )
    }

    private suspend fun transcribeSingleWav(
        wavBytes: ByteArray,
        model: String,
        language: String?,
        prompt: String?
    ): UoaiTranscriptionResult {
        val token = tokenStore.getToken()
            ?: throw UoaiApiException(401, "missing_token", "Not registered with UOAI Provider.")

        val boundary = "----UoaiAudioBoundary${System.currentTimeMillis()}"
        val conn = (URL("$BASE_URL/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_TRANSCRIPTION_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
        }

        var requestId: String? = null
        var finishedCleanly = false
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { conn.disconnect() }
            }
        }

        return try {
            val fileHeader = buildString {
                append("--$boundary\r\n")
                append("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n")
                append("Content-Type: audio/wav\r\n")
                append("Content-Length: ${wavBytes.size}\r\n\r\n")
            }

            val payloadStream = java.io.ByteArrayOutputStream(wavBytes.size + 1024)
            fun writeTextPartToBuf(name: String, value: String) {
                val part = buildString {
                    append("--$boundary\r\n")
                    append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    append(value)
                    append("\r\n")
                }
                payloadStream.write(part.toByteArray(Charsets.UTF_8))
            }

            writeTextPartToBuf("model", model.ifBlank { DEFAULT_MODEL })
            if (!language.isNullOrBlank() && !language.equals("auto", ignoreCase = true)) {
                writeTextPartToBuf("language", language)
            }
            if (!prompt.isNullOrBlank()) {
                writeTextPartToBuf("prompt", prompt)
            }
            payloadStream.write(fileHeader.toByteArray(Charsets.UTF_8))
            payloadStream.write(wavBytes)
            payloadStream.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))

            val bodyBytes = payloadStream.toByteArray()
            conn.setFixedLengthStreamingMode(bodyBytes.size)
            conn.outputStream.use { out ->
                out.write(bodyBytes)
                out.flush()
            }

            val code = conn.responseCode
            requestId = conn.getHeaderField("X-Request-Id")
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            android.util.Log.d(
                "UoaiProviderClient",
                "transcribeAudioWav HTTP $code bytes=${wavBytes.size} model=$model respLen=${body.length}"
            )

            if (code !in 200..299) {
                if (code == 401) tokenStore.clear()
                throw UoaiApiException(code, parseErrorCode(body), parseErrorMessage(body, code))
            }

            finishedCleanly = true
            val parsedText = runCatching {
                val json = JSONObject(body)
                json.optString("text", "")
                    .ifBlank { json.optString("transcript", "") }
                    .ifBlank { json.optString("result", "") }
                    .ifBlank {
                        json.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            .orEmpty()
                    }
            }.getOrElse { body.trim() }

            val jsonObj = runCatching { JSONObject(body) }.getOrNull()
            val resolvedModel = jsonObj?.optString("model", "").takeIf { !it.isNullOrBlank() } ?: model
            val resolvedEngine = jsonObj?.optString("engine", "")
                ?.ifBlank { jsonObj.optString("provider", "") }
                .takeIf { !it.isNullOrBlank() } ?: resolvedModel
            val detectedLang = jsonObj?.optString("language", "").takeIf { !it.isNullOrBlank() }

            UoaiTranscriptionResult(
                text = sanitizeTranscriptionText(parsedText),
                model = resolvedModel,
                engine = resolvedEngine,
                language = detectedLang
            )
        } finally {
            cancelHandle.dispose()
            runCatching { conn.disconnect() }
            if (!finishedCleanly && !requestId.isNullOrBlank()) {
                withContext(NonCancellable + Dispatchers.IO) {
                    cancel(requestId)
                }
            }
        }
    }

    private data class HttpResp(val code: Int, val body: String)

    private fun httpGet(url: String, token: String?, readTimeoutMs: Int): HttpResp {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            if (!token.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResp(code, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseErrorCode(body: String): String {
        return runCatching {
            JSONObject(body).optJSONObject("error")?.optString("code")
        }.getOrNull().takeIf { !it.isNullOrBlank() } ?: "api_error"
    }

    private fun parseErrorMessage(body: String, httpCode: Int): String {
        val parsed = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()
        if (!parsed.isNullOrBlank()) return parsed
        return when (httpCode) {
            401 -> "Authentication failed. Please re-approve UOAI Provider access."
            403 -> "Permission denied. Enable chat/streaming in UOAI Provider."
            413 -> "Prompt is too large (max 2 MiB)."
            429 -> "Provider queue is full. Please try again in a moment."
            503 -> "Model is not ready. Open UOAI Provider and load a model."
            504 -> "Generation timed out."
            else -> "Provider error (HTTP $httpCode)."
        }
    }
}
