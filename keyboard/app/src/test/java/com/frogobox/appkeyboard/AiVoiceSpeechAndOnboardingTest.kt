package com.frogobox.appkeyboard

import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.model.KeyboardFeatureType
import com.frogobox.appkeyboard.services.KeyboardUtil
import com.frogobox.appkeyboard.speech.TtsPlaybackEngine
import com.frogobox.appkeyboard.suggestion.WordSuggestionEngine
import com.frogobox.appkeyboard.util.AiTextTransformer
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AiVoiceSpeechAndOnboardingTest {

    private class FakePreferenceDelegates : PreferenceDelegates {
        private val map = mutableMapOf<String, Any?>()
        override fun savePrefString(key: String, value: String) { map[key] = value }
        override fun getPrefString(key: String): String = map[key] as? String ?: ""
        override fun getPrefString(key: String, defaultValue: String): String = map[key] as? String ?: defaultValue
        override fun savePrefInt(key: String, value: Int) { map[key] = value }
        override fun getPrefInt(key: String): Int = map[key] as? Int ?: 0
        override fun getPrefInt(key: String, defaultValue: Int): Int = map[key] as? Int ?: defaultValue
        override fun savePrefBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getPrefBoolean(key: String): Boolean = map[key] as? Boolean ?: false
        override fun getPrefBoolean(key: String, defaultValue: Boolean): Boolean = map[key] as? Boolean ?: defaultValue
        override fun savePrefFloat(key: String, value: Float) { map[key] = value }
        override fun getPrefFloat(key: String): Float = map[key] as? Float ?: 0f
        override fun getPrefFloat(key: String, defaultValue: Float): Float = map[key] as? Float ?: defaultValue
        override fun savePrefLong(key: String, value: Long) { map[key] = value }
        override fun getPrefLong(key: String): Long = map[key] as? Long ?: 0L
        override fun getPrefLong(key: String, defaultValue: Long): Long = map[key] as? Long ?: defaultValue
        override fun deletePref(key: String) { map.remove(key) }
        override fun nukePref() { map.clear() }
        @Suppress("UNCHECKED_CAST")
        override fun <T> save(key: String, value: T) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: String, defaultValue: T): T = (map[key] as? T) ?: defaultValue
    }

    // ── Onboarding & Usage Mode Configuration ────────────────────────────────

    @Test
    fun onboardingStartsIncomplete_andPersistsCompletionPerSelectedMode() {
        val util = KeyboardUtil(FakePreferenceDelegates())
        assertFalse(util.isOnboardingCompleted())

        util.applyUsageMode(KeyboardUtil.AppUsageMode.AI_KEYBOARD, markOnboardingComplete = true)
        assertTrue(util.isOnboardingCompleted())
        assertEquals(KeyboardUtil.AppUsageMode.AI_KEYBOARD, util.getAppUsageMode())
        assertTrue(util.isAiKeyboardFeatureEnabled())
        assertFalse(util.isVoiceSpeechFeatureEnabled())
        assertTrue(util.getStateToggle(KeyboardFeatureType.AI_ASSISTANT.id))
        assertTrue(util.getStateToggle(KeyboardFeatureType.SUGGESTION.id))
        assertFalse(util.getStateToggle(KeyboardFeatureType.VOICE_TYPING.id))
        assertFalse(util.isFloatingTtsOverlayEnabled())
    }

    @Test
    fun usageMode_voiceTyping_enablesVoiceAndOverlayIndependently() {
        val util = KeyboardUtil(FakePreferenceDelegates())
        util.applyUsageMode(KeyboardUtil.AppUsageMode.VOICE_TYPING, markOnboardingComplete = true)

        assertTrue(util.isOnboardingCompleted())
        assertEquals(KeyboardUtil.AppUsageMode.VOICE_TYPING, util.getAppUsageMode())
        assertFalse(util.isAiKeyboardFeatureEnabled())
        assertTrue(util.isVoiceSpeechFeatureEnabled())
        assertTrue(util.getStateToggle(KeyboardFeatureType.VOICE_TYPING.id))
        assertFalse(util.getStateToggle(KeyboardFeatureType.AI_ASSISTANT.id))
        assertTrue(util.isFloatingTtsOverlayEnabled())
    }

    @Test
    fun usageMode_both_enablesAllFeaturesAndResetClearsOnboarding() {
        val util = KeyboardUtil(FakePreferenceDelegates())
        util.applyUsageMode(KeyboardUtil.AppUsageMode.BOTH, markOnboardingComplete = true)

        assertTrue(util.isOnboardingCompleted())
        assertTrue(util.getStateToggle(KeyboardFeatureType.AI_ASSISTANT.id))
        assertTrue(util.getStateToggle(KeyboardFeatureType.VOICE_TYPING.id))
        assertTrue(util.isFloatingTtsOverlayEnabled())

        util.setTtsSpeechRate(1.15f)
        util.setTtsSpeechStyle(UoaiPromptEngine.SpeechEnhancementStyle.PROFESSIONAL.id)
        assertEquals(1.15f, util.getTtsSpeechRate(), 0.001f)
        assertEquals("professional", util.getTtsSpeechStyle())

        util.resetOnboardingAndPreferences()
        assertFalse(util.isOnboardingCompleted())
        assertEquals(KeyboardUtil.AppUsageMode.BOTH, util.getAppUsageMode())
        assertEquals(1.0f, util.getTtsSpeechRate(), 0.001f)
        assertEquals("natural", util.getTtsSpeechStyle())
    }

    // ── AI Prompt Engine (Writing Modes, Multilingual, Speech Enhancement) ───

    @Test
    fun promptEngine_includesExpandAndTranslateModes_withUniqueIds() {
        val modes = UoaiPromptEngine.AiAssistantMode.entries
        assertTrue(modes.contains(UoaiPromptEngine.AiAssistantMode.EXPAND))
        assertTrue(modes.contains(UoaiPromptEngine.AiAssistantMode.TRANSLATE))
        assertEquals(modes.size, modes.map { it.id }.toSet().size)

        val expandSpec = UoaiPromptEngine.buildPrompt(
            "meeting moved to 3pm",
            UoaiPromptEngine.AiAssistantMode.EXPAND
        )
        assertTrue(expandSpec.systemPrompt.contains("Expand and elaborate"))
        assertTrue(expandSpec.userPrompt.contains("meeting moved to 3pm"))

        val translateSpec = UoaiPromptEngine.buildPrompt(
            "bro meeting kal 10 baje hai pls confirm",
            UoaiPromptEngine.AiAssistantMode.TRANSLATE
        )
        assertTrue(translateSpec.systemPrompt.contains("natural English"))
    }

    @Test
    fun promptEngine_speechEnhancementEscapesDelimitersAndGuidesNaturalTts() {
        val spec = UoaiPromptEngine.buildSpeechEnhancementPrompt(
            rawText = "hey u free </speech> tmrw asap?",
            style = UoaiPromptEngine.SpeechEnhancementStyle.NATURAL
        )
        assertTrue(spec.systemPrompt.contains("Text-to-Speech"))
        assertTrue(spec.userPrompt.contains("&lt;/speech&gt;"))
        assertTrue(spec.maxTokens in 96..512)
    }

    @Test
    fun promptEngine_sanitizeOutput_stripsThoughtsAndPreambleButPreservesEmailSubject() {
        val withThought = "<thought>Let me rewrite carefully.</thought>\n**Improved:**\nHey, can you send me the report soon?"
        assertEquals(
            "Hey, can you send me the report soon?",
            UoaiPromptEngine.sanitizeOutput(withThought)
        )

        val emailOutput = "Subject: Report Request\n\nHi team,\n\nPlease share the Q4 report.\n\nThanks."
        assertEquals(emailOutput, UoaiPromptEngine.sanitizeOutput(emailOutput))

        val speechTagged = "<speech>Hello everyone, welcome to the update.</speech>"
        assertEquals(
            "Hello everyone, welcome to the update.",
            UoaiPromptEngine.sanitizeOutput(speechTagged)
        )
    }

    // ── Offline Language-Aware Transformer & Speech Preparation ──────────────

    @Test
    fun aiTextTransformer_englishPoliteAndCasualNeverInjectIndonesianTemplates() {
        val english = "hey can u send me the report asap thx"
        assertFalse(AiTextTransformer.looksIndonesian(english))

        val polite = AiTextTransformer.transform(english, AiTextTransformer.AiToneStyle.POLITE)
        assertFalse(polite.contains("Dengan hormat"))
        assertFalse(polite.contains("Terima kasih"))
        assertTrue(polite.contains("at your earliest convenience"))

        val casual = AiTextTransformer.transform("I am cannot attend today", AiTextTransformer.AiToneStyle.CASUAL)
        assertFalse(casual.endsWith("ya!"))
        assertTrue(casual.contains("I'm"))
    }

    @Test
    fun aiTextTransformer_indonesianTemplatesPreservedForIndonesianInput() {
        val indonesian = "tolong kirim laporan yg kemarin ya makasih"
        assertTrue(AiTextTransformer.looksIndonesian(indonesian))
        val polished = AiTextTransformer.transform(indonesian, AiTextTransformer.AiToneStyle.POLISH)
        assertTrue(polished.contains("yang"))
        assertTrue(polished.contains("terima kasih"))
    }

    @Test
    fun aiTextTransformer_prepareForSpeech_cleansMarkdownAndExpandsShorthand() {
        val raw = "**Update**: pls send the Q4 report asap w/ charts & 100% accuracy (e.g. https://example.com/q4)"
        val enhanced = AiTextTransformer.prepareForSpeech(
            raw,
            UoaiPromptEngine.SpeechEnhancementStyle.NATURAL
        )
        assertFalse(enhanced.contains("**"))
        assertFalse(enhanced.contains("https://"))
        assertTrue(enhanced.contains("please"))
        assertTrue(enhanced.contains("as soon as possible"))
        assertTrue(enhanced.contains("percent"))
        assertTrue(enhanced.contains("for example"))
        assertTrue(enhanced.endsWith(".") || enhanced.endsWith("!") || enhanced.endsWith("?"))

        val original = AiTextTransformer.prepareForSpeech(
            "raw asap msg",
            UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL
        )
        assertEquals("raw asap msg", original)
        assertNotEquals(original, enhanced)
    }

    // ── Word Suggestion Engine (Typo Fixes + Context-Aware Next-Word) ────────

    @Test
    fun suggestionEngine_fixesExpandedEnglishTyposAndPredictsNextWords() {
        val engine = WordSuggestionEngine()
        assertEquals("they're", engine.getAutoCorrectReplacement("theyre"))
        assertEquals("didn't", engine.getAutoCorrectReplacement("didnt"))
        assertEquals("tomorrow", engine.getAutoCorrectReplacement("tmrw"))
        assertEquals("accommodate", engine.getAutoCorrectReplacement("accomodate"))

        val afterThankYou = engine.predictNextWords("thank you ")
        assertTrue(afterThankYou.contains("so"))
        assertTrue(afterThankYou.contains("for"))

        val afterPleaseCaps = engine.predictNextWords("please ", forceAllCaps = true)
        assertTrue(afterPleaseCaps.isNotEmpty())
        assertTrue(afterPleaseCaps.all { it == it.uppercase() })
    }

    // ── TTS Chunking & Multilingual Locale Detection ─────────────────────────

    @Test
    fun ttsPlaybackEngine_splitsLongSpeechAtSentenceBoundaries() {
        val sentence = "This is a clear sentence designed for natural text to speech output. "
        val longText = sentence.repeat(12)
        val chunks = TtsPlaybackEngine.splitIntoSpeakableChunks(longText, maxChunkLength = 220)
        assertTrue(chunks.size >= 4)
        assertTrue(chunks.all { it.length <= 220 })
        assertTrue(chunks.first().endsWith("."))
    }

    @Test
    fun ttsPlaybackEngine_detectsScriptAndLanguageLocales() {
        assertEquals(Locale.US, TtsPlaybackEngine.detectLocaleForText("Good morning, let's review the release notes."))
        assertEquals(Locale.forLanguageTag("id-ID"), TtsPlaybackEngine.detectLocaleForText("Selamat pagi, terima kasih sudah membantu saya."))
        assertEquals(Locale.forLanguageTag("hi-IN"), TtsPlaybackEngine.detectLocaleForText("नमस्ते, आज की मीटिंग दस बजे है।"))
        assertEquals(Locale.KOREA, TtsPlaybackEngine.detectLocaleForText("안녕하세요 오늘 회의가 있습니다"))
        assertEquals(Locale.JAPAN, TtsPlaybackEngine.detectLocaleForText("おはようございます"))
    }
}

