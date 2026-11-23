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
