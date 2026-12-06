package com.frogobox.appkeyboard.speech

import android.util.Log
import com.frogobox.appkeyboard.ai.UoaiApiException
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.util.AiTextTransformer
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Prepares and refines text for natural Text-to-Speech output using the on-device Gemma model
 * via [UoaiProviderClient] when available, with automatic local linguistic enhancement fallback.
 */
@Singleton
class AiSpeechEnhancer @Inject constructor(
    private val uoaiProviderClient: UoaiProviderClient
) {

    data class SpeechEnhanceResult(
        val originalText: String,
        val enhancedText: String,
        val usedOnDeviceLlm: Boolean,
        val modelName: String? = null,
        val errorNote: String? = null
    )

    private val cache = object : LinkedHashMap<String, SpeechEnhanceResult>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpeechEnhanceResult>?): Boolean {
            return size > 24
        }
    }

    suspend fun enhanceForSpeech(
        rawText: String,
        style: UoaiPromptEngine.SpeechEnhancementStyle,
        aiEnhanceEnabled: Boolean = true,
        forceRefresh: Boolean = false
    ): SpeechEnhanceResult {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return SpeechEnhanceResult(
                originalText = "",
                enhancedText = "",
                usedOnDeviceLlm = false
            )
        }

        if (!aiEnhanceEnabled || style == UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL) {
            val minimal = AiTextTransformer.prepareForSpeech(
                trimmed,
                if (aiEnhanceEnabled) style else UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL
            )
            return SpeechEnhanceResult(
                originalText = trimmed,
                enhancedText = minimal.ifBlank { trimmed },
                usedOnDeviceLlm = false
            )
        }

        val cacheKey = "${style.id}|${trimmed.hashCode()}|${trimmed.length}"
        if (!forceRefresh) {
            synchronized(cache) {
                cache[cacheKey]?.let { return it }
            }
        }

        val connection = try {
            uoaiProviderClient.checkConnection()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }

        if (connection is UoaiConnectionState.Connected) {
            val prompt = UoaiPromptEngine.buildSpeechEnhancementPrompt(
                rawText = trimmed,
                style = style,
                providerDefaultMaxTokens = connection.defaultMaxTokens,
                contextWindowTokens = connection.contextWindowTokens
            )
            try {
                val rawLlm = try {
                    uoaiProviderClient.completeChat(
                        systemPrompt = prompt.systemPrompt,
                        userPrompt = prompt.userPrompt,
                        temperature = prompt.temperature,
                        maxTokens = prompt.maxTokens
                    )
                } catch (apiErr: UoaiApiException) {
                    if (apiErr.httpCode == 403 && apiErr.errorCode == "permission_denied") {
                        val sb = StringBuilder()
                        uoaiProviderClient.streamChatCompletion(
                            systemPrompt = prompt.systemPrompt,
                            userPrompt = prompt.userPrompt,
                            temperature = prompt.temperature,
                            maxTokens = prompt.maxTokens
                        ).collect { chunk -> sb.append(chunk) }
                        sb.toString()
                    } else {
                        throw apiErr
                    }
                }

                val cleanLlm = UoaiPromptEngine.sanitizeOutput(rawLlm)
                if (cleanLlm.isNotBlank()) {
                    val result = SpeechEnhanceResult(
                        originalText = trimmed,
                        enhancedText = cleanLlm,
                        usedOnDeviceLlm = true,
                        modelName = connection.modelName
                    )
                    synchronized(cache) {
                        cache[cacheKey] = result
                    }
                    return result
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("AiSpeechEnhancer", "LLM speech enhance fallback triggered: ${e.message}")
                val fallback = AiTextTransformer.prepareForSpeech(trimmed, style).ifBlank { trimmed }
                return SpeechEnhanceResult(
                    originalText = trimmed,
                    enhancedText = fallback,
                    usedOnDeviceLlm = false,
                    errorNote = e.message
                )
            }
        }

        val fallback = AiTextTransformer.prepareForSpeech(trimmed, style).ifBlank { trimmed }
        return SpeechEnhanceResult(
            originalText = trimmed,
            enhancedText = fallback,
            usedOnDeviceLlm = false,
            errorNote = when (connection) {
                is UoaiConnectionState.NeedsRegistration -> "Approve AI permission to enable Gemma refinement (using offline enhancement)."
                is UoaiConnectionState.ModelNotReady -> "Model warming up (using offline speech enhancement)."
                else -> null
            }
        )
    }

    fun clearCache() {
        synchronized(cache) {
            cache.clear()
        }
    }
}

