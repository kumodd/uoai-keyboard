package com.frogobox.appkeyboard.voice

import android.util.Log
import com.frogobox.appkeyboard.ai.UoaiApiException
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.util.AiTextTransformer
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decoupled Stage-2 AI Text Enhancement Engine for voice-to-text transcripts.
 *
 * Refines raw speech transcripts using the user's selected [VoiceWritingTone] (or custom instruction)
 * via on-device Gemma 4 (`com.uoai.provider`), with fast deterministic offline cleanup fallback
 * removing spoken fillers, repetitions, and punctuation issues while preserving meaning.
 */
@Singleton
class VoiceToneEnhancer @Inject constructor(
    private val uoaiProviderClient: UoaiProviderClient
) {

    data class EnhanceResult(
        val rawTranscript: String,
        val enhancedText: String,
        val tone: VoiceWritingTone,
        val usedOnDeviceLlm: Boolean,
        val modelName: String? = null
    )

    private val cache = object : LinkedHashMap<String, EnhanceResult>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EnhanceResult>?): Boolean {
            return size > 24
        }
    }

    suspend fun enhanceTranscript(
        transcript: String,
        tone: VoiceWritingTone,
        customInstruction: String? = null,
        forceRefresh: Boolean = false,
        targetLanguage: WrittenLanguage = WrittenLanguage.AUTO
    ): EnhanceResult {
        val raw = UoaiProviderClient.sanitizeTranscriptionText(transcript)
        if (raw.isEmpty()) {
            return EnhanceResult(
                rawTranscript = "",
                enhancedText = "",
                tone = tone,
                usedOnDeviceLlm = false
            )
        }

        val normCustom = if (tone == VoiceWritingTone.CUSTOM) customInstruction?.trim().orEmpty() else ""
        val cacheKey = "${tone.id}|${targetLanguage.id}|${normCustom.hashCode()}|${raw.hashCode()}|${raw.length}"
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
            val prompt = UoaiPromptEngine.buildVoiceEnhancementPrompt(
                transcript = raw,
                tone = tone,
                customInstruction = normCustom.ifBlank { null },
                providerDefaultMaxTokens = connection.defaultMaxTokens,
                contextWindowTokens = connection.contextWindowTokens,
                targetLanguage = targetLanguage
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

                val clean = WrittenLanguageEngine.postProcessForLanguage(
                    UoaiPromptEngine.sanitizeOutput(rawLlm),
                    targetLanguage
                )
                if (clean.isNotBlank()) {
                    val res = EnhanceResult(
                        rawTranscript = raw,
                        enhancedText = clean,
                        tone = tone,
                        usedOnDeviceLlm = true,
                        modelName = connection.modelName
                    )
                    synchronized(cache) {
                        cache[cacheKey] = res
                    }
                    return res
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "LLM voice enhancement fallback triggered: ${e.message}")
            }
        }

        val offline = enhanceOffline(raw, tone, targetLanguage)
        return EnhanceResult(
            rawTranscript = raw,
            enhancedText = offline.ifBlank { WrittenLanguageEngine.postProcessForLanguage(raw, targetLanguage) },
            tone = tone,
            usedOnDeviceLlm = false
        )
    }

    /**
     * Converts dictation into the user's configured [targetLanguage] (e.g. Hinglish)
     * with zero extraneous prefix/suffix for Keyboard toolbar voice typing.
     */
    suspend fun convertToWrittenLanguage(
        transcript: String,
        targetLanguage: WrittenLanguage
    ): String {
        val raw = UoaiProviderClient.sanitizeTranscriptionText(transcript)
        if (raw.isEmpty()) return ""
        if (targetLanguage == WrittenLanguage.AUTO) return raw

        val connection = try {
            uoaiProviderClient.checkConnection()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }

        if (connection is UoaiConnectionState.Connected) {
            val prompt = UoaiPromptEngine.buildWrittenLanguageConversionPrompt(
                transcript = raw,
                targetLanguage = targetLanguage,
                providerDefaultMaxTokens = connection.defaultMaxTokens,
                contextWindowTokens = connection.contextWindowTokens
            )
            try {
                val rawLlm = uoaiProviderClient.completeChat(
                    systemPrompt = prompt.systemPrompt,
                    userPrompt = prompt.userPrompt,
                    temperature = prompt.temperature,
                    maxTokens = prompt.maxTokens
                )
                val clean = WrittenLanguageEngine.postProcessForLanguage(
                    UoaiPromptEngine.sanitizeOutput(rawLlm),
                    targetLanguage
                )
                if (clean.isNotBlank()) return clean
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "LLM written language conversion fallback: ${e.message}")
            }
        }

        return WrittenLanguageEngine.postProcessForLanguage(raw, targetLanguage)
    }

    fun clearCache() {
        synchronized(cache) {
            cache.clear()
        }
    }

    companion object {
        private const val TAG = "VoiceToneEnhancer"

        private val SPOKEN_FILLERS = listOf(
            Regex("\\b(um+|uh+|er+|ah+|hmm+)\\b,?\\s*", RegexOption.IGNORE_CASE),
            Regex("\\b(you know|i mean|sort of|kind of)\\b,?\\s*", RegexOption.IGNORE_CASE)
        )
        private val REPEATED_WORD = Regex("\\b([a-zA-Z']+)\\s+\\1\\b", RegexOption.IGNORE_CASE)
        private val MULTI_SPACE = Regex("\\s+")

        /**
         * Fast deterministic offline cleanup removing spoken fillers/stutters and applying
         * the selected [VoiceWritingTone] and [targetLanguage] with ZERO extraneous prefixes/suffixes.
         */
        fun enhanceOffline(
            rawTranscript: String,
            tone: VoiceWritingTone,
            targetLanguage: WrittenLanguage = WrittenLanguage.AUTO
        ): String {
            var cleaned = UoaiProviderClient.sanitizeTranscriptionText(rawTranscript)
            if (cleaned.isEmpty()) return ""

            for (regex in SPOKEN_FILLERS) {
                cleaned = cleaned.replace(regex, " ")
            }
            cleaned = cleaned.replace(REPEATED_WORD, "$1")
            cleaned = cleaned.replace(MULTI_SPACE, " ").trim()
            cleaned = cleaned.trimStart(',', ';', ' ')
            if (cleaned.isEmpty()) cleaned = rawTranscript.trim()

            cleaned = WrittenLanguageEngine.postProcessForLanguage(cleaned, targetLanguage)

            val transformed = when (tone) {
                VoiceWritingTone.PROFESSIONAL,
                VoiceWritingTone.FORMAL ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.FORMAL)
                VoiceWritingTone.CASUAL ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.HUMANIZE)
                VoiceWritingTone.FRIENDLY ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.HUMANIZE)
                VoiceWritingTone.CONCISE ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.CONCISE)
                VoiceWritingTone.PERSUASIVE ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.DIRECT)
                VoiceWritingTone.CREATIVE,
                VoiceWritingTone.CUSTOM ->
                    AiTextTransformer.transformForMode(cleaned, UoaiPromptEngine.AiAssistantMode.POLISH)
            }
            return WrittenLanguageEngine.postProcessForLanguage(
                UoaiPromptEngine.sanitizeOutput(transformed),
                targetLanguage
            )
        }
    }
}
