package com.frogobox.appkeyboard

import com.frogobox.appkeyboard.ai.UoaiAudioModel
import com.frogobox.appkeyboard.ai.UoaiAudioStatus
import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.services.KeyboardUtil
import com.frogobox.appkeyboard.voice.PcmAudioRecorder
import com.frogobox.appkeyboard.voice.TextInsertionMerger
import com.frogobox.appkeyboard.voice.TextInsertionMerger.EditableNodeMeta
import com.frogobox.appkeyboard.voice.VoiceAsrCoordinator
import com.frogobox.appkeyboard.voice.VoiceTargetBridge
import com.frogobox.appkeyboard.voice.VoiceToneEnhancer
import com.frogobox.appkeyboard.voice.WrittenLanguage
import com.frogobox.appkeyboard.voice.WrittenLanguageEngine
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FloatingVoiceAssistantTest {

    // ── 1. Eligible Editable Field Detection (Independent of Focus) ──────────

    @Test
    fun fieldDetector_detectsNativeAndWebEditableElementsEvenWhenUnfocused() {
        val unfocusedEditText = EditableNodeMeta(
            className = "android.widget.EditText",
            isEditable = true,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = true,
            widthPx = 800,
            heightPx = 120,
            isFocused = false
        )
        assertTrue(TextInsertionMerger.isEligibleEditableNode(unfocusedEditText))

        val webTextarea = EditableNodeMeta(
            className = "android.view.View",
            roleDescription = "textarea",
            isEditable = false,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = true,
            supportsPaste = true,
            widthPx = 900,
            heightPx = 220,
            isFocused = false,
            isMultiLine = true
        )
        assertTrue(TextInsertionMerger.isEligibleEditableNode(webTextarea))

        val webSearchBox = EditableNodeMeta(
            className = "android.widget.EditText",
            roleDescription = "searchbox",
            isEditable = true,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = true,
            widthPx = 700,
            heightPx = 96,
            isFocused = false
        )
        assertTrue(TextInsertionMerger.isEligibleEditableNode(webSearchBox))

        val webContentEditable = EditableNodeMeta(
            className = "android.view.View",
            roleDescription = "contenteditable",
            isEditable = true,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = false,
            supportsPaste = true,
            widthPx = 850,
            heightPx = 180,
            isFocused = false
        )
        assertTrue(TextInsertionMerger.isEligibleEditableNode(webContentEditable))
    }

    @Test
    fun fieldDetector_rejectsPasswordsButtonsHiddenAndZeroSizeFields() {
        val password = EditableNodeMeta(
            className = "android.widget.EditText",
            isEditable = true,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = true,
            supportsSetText = true,
            widthPx = 800,
            heightPx = 100
        )
        assertFalse(TextInsertionMerger.isEligibleEditableNode(password))

        val hidden = password.copy(isPassword = false, isVisibleToUser = false)
        assertFalse(TextInsertionMerger.isEligibleEditableNode(hidden))

        val button = EditableNodeMeta(
            className = "android.widget.Button",
            roleDescription = "button",
            isEditable = false,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = true,
            widthPx = 300,
            heightPx = 90
        )
        assertFalse(TextInsertionMerger.isEligibleEditableNode(button))

        val zeroWidth = password.copy(isPassword = false, widthPx = 0)
        assertFalse(TextInsertionMerger.isEligibleEditableNode(zeroWidth))
    }

    @Test
    fun fallbackSelector_prefersFocusedThenMultilineThenLargestEditable() {
        val searchInput = EditableNodeMeta(
            className = "android.widget.EditText",
            isEditable = true,
            isEnabled = true,
            isVisibleToUser = true,
            isPassword = false,
            supportsSetText = true,
            widthPx = 700,
            heightPx = 80,
            isFocused = false,
            isMultiLine = false
        )
        val chatComposer = searchInput.copy(heightPx = 160, isMultiLine = true)
        assertEquals(1, TextInsertionMerger.selectBestFallbackIndex(listOf(searchInput, chatComposer)))

        val focusedSearch = searchInput.copy(isFocused = true)
        assertEquals(0, TextInsertionMerger.selectBestFallbackIndex(listOf(focusedSearch, chatComposer)))
    }

    // ── 2. Cursor-Preserving Text Insertion & Hint Handling ──────────────────

    @Test
    fun mergeAtCursor_preservesExistingTextAndInsertsAtCursorOrSelection() {
        // Append at end with automatic spacing
        val appendEnd = TextInsertionMerger.mergeAtCursor(
            existingText = "Hello team,",
            isShowingHint = false,
            textToInsert = "the release is live.",
            selectionStart = 11,
            selectionEnd = 11
        )
        assertEquals("Hello team, the release is live.", appendEnd.mergedText)
        assertEquals(appendEnd.mergedText.length, appendEnd.newSelectionStart)

        // Insert in middle preserving prefix and suffix
        val midInsert = TextInsertionMerger.mergeAtCursor(
            existingText = "See you tomorrow",
            isShowingHint = false,
            textToInsert = "all",
            selectionStart = 7,
            selectionEnd = 7
        )
        assertEquals("See you all tomorrow", midInsert.mergedText)
        assertEquals(11, midInsert.newSelectionStart)

        // Replace selected text only
        val replaceSel = TextInsertionMerger.mergeAtCursor(
            existingText = "Meet at 2pm today",
            isShowingHint = false,
            textToInsert = "4pm",
            selectionStart = 8,
            selectionEnd = 11
        )
        assertEquals("Meet at 4pm today", replaceSel.mergedText)

        // Ignore placeholder hint text completely
        val fromHint = TextInsertionMerger.mergeAtCursor(
            existingText = "Type a message...",
            isShowingHint = true,
            textToInsert = "On my way!",
            selectionStart = -1,
            selectionEnd = -1
        )
        assertEquals("On my way!", fromHint.mergedText)
        assertEquals(10, fromHint.newSelectionStart)

        // Unfocused (-1, -1) appends cleanly without overwriting
        val unfocusedAppend = TextInsertionMerger.mergeAtCursor(
            existingText = "Quick update:",
            isShowingHint = false,
            textToInsert = "build passed.",
            selectionStart = -1,
            selectionEnd = -1
        )
        assertEquals("Quick update: build passed.", unfocusedAppend.mergedText)
    }

    // ── 3. Stage 1 ASR Selection (Gemma 4 -> Dedicated ASR -> Platform Fallback) ─

    @Test
    fun asrSelection_prefersGemma4AudioThenDedicatedThenPlatformFallback() {
        val gemmaAndWhisper = UoaiAudioStatus(
            gemma4AudioReady = true,
            gemma4ModelId = "gemma-4-e2b",
            dedicatedAsrReady = true,
            dedicatedAsrModelId = "whisper-base-q5",
            preferredProvider = "gemma-4",
            queueDepth = 0,
            models = listOf(
                UoaiAudioModel("gemma-4-e2b", "Gemma 4 E2B", "litertlm", ready = true, isGemmaAudio = true),
                UoaiAudioModel("whisper-base-q5", "Whisper Base", "whisper", ready = true, isGemmaAudio = false)
            )
        )

        val preferred = VoiceAsrCoordinator.selectEngineFromAudioStatus(gemmaAndWhisper, gemmaVerifiedUnreliable = false)
        assertNotNull(preferred)
        assertEquals(VoiceAsrCoordinator.AsrEngineKind.GEMMA4_DIRECT, preferred!!.engineKind)
        assertEquals("gemma-4-e2b", preferred.modelId)
        assertEquals("whisper-base-q5", preferred.fallbackDedicatedModelId)

        // When Gemma 4 audio is marked unreliable, automatically switches to dedicated ASR
        val dedicated = VoiceAsrCoordinator.selectEngineFromAudioStatus(gemmaAndWhisper, gemmaVerifiedUnreliable = true)
        assertNotNull(dedicated)
        assertEquals(VoiceAsrCoordinator.AsrEngineKind.PROVIDER_DEDICATED_ASR, dedicated!!.engineKind)
        assertEquals("whisper-base-q5", dedicated.modelId)

        // When neither provider model is ready, returns null -> Platform Default ASR fallback
        val noneReady = gemmaAndWhisper.copy(gemma4AudioReady = false, dedicatedAsrReady = false)
        assertNull(VoiceAsrCoordinator.selectEngineFromAudioStatus(noneReady))
        assertNull(VoiceAsrCoordinator.selectEngineFromAudioStatus(null))
    }

    @Test
    fun transcriptionValidator_cleansWrappersAndRejectsModelRefusals() {
        assertEquals(
            "Let's meet tomorrow at 10 AM.",
            UoaiProviderClient.sanitizeTranscriptionText("<thought>listening...</thought>\nTranscription: \"Let's meet tomorrow at 10 AM.\"")
        )
        assertTrue(UoaiProviderClient.isReliableTranscription("Let's meet tomorrow at 10 AM."))
        assertFalse(UoaiProviderClient.isReliableTranscription("I'm sorry, I cannot hear any audio in this request."))
        assertFalse(UoaiProviderClient.isReliableTranscription("Domain / vocabulary hint: Transcribe"))
        assertFalse(UoaiProviderClient.isReliableTranscription("[silence]"))
        assertFalse(UoaiProviderClient.isReliableTranscription("There is no speech in this audio."))
        assertFalse(UoaiProviderClient.isReliableTranscription("   "))
    }

    @Test
    fun pcmAudioRecorder_wrapsValidWavHeader_trimsSilence_andSplitsOversizedWavForKtorLimit() {
        val pcm = ByteArray(3200) { (it % 120).toByte() }
        val wav = PcmAudioRecorder.wrapPcmAsWav(pcm)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        val sampleRate = ByteBuffer.wrap(wav, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val dataLen = ByteBuffer.wrap(wav, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(16_000, sampleRate)
        assertEquals(pcm.size, dataLen)

        val rms = PcmAudioRecorder.computeNormalizedRms(pcm, pcm.size)
        assertTrue(rms in 0f..1f)

        // Silence-only recording returns empty PCM so LLM is not fed room tone
        val silentPcm = ByteArray(16_000 * 2 * 2) { 0 }
        assertTrue(PcmAudioRecorder.trimSilenceOrEmpty(silentPcm).isEmpty())

        // Speech surrounded by leading/trailing silence preserves speech and trims outer silence
        val speechWithSilence = ByteArray(16_000 * 2 * 3) { 0 }
        for (i in (16_000 * 2) until (16_000 * 2 * 2) step 2) {
            val sample: Short = if ((i / 2) % 2 == 0) 2500 else -2500
            speechWithSilence[i] = (sample.toInt() and 0xFF).toByte()
            speechWithSilence[i + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        val trimmed = PcmAudioRecorder.trimSilenceOrEmpty(speechWithSilence)
        assertTrue(trimmed.isNotEmpty())
        assertTrue(trimmed.size < speechWithSilence.size)

        // Verify 4-second audible WAV (~128 KB) splits cleanly into valid <=58 KB WAV chunks
        val longPcm = ByteArray(16_000 * 2 * 4)
        for (i in longPcm.indices step 2) {
            val sample: Short = if ((i / 2) % 2 == 0) 3000 else -3000
            longPcm[i] = (sample.toInt() and 0xFF).toByte()
            longPcm[i + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        val longWav = PcmAudioRecorder.wrapPcmAsWav(longPcm)
        val slices = UoaiProviderClient.splitWavUnderByteLimit(longWav, maxWavBytes = 58_000)
        assertTrue(slices.size >= 3)
        slices.forEach { slice ->
            assertTrue(slice.size <= 58_000)
            assertEquals("RIFF", String(slice, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(slice, 8, 4, Charsets.US_ASCII))
            val sliceDataLen = ByteBuffer.wrap(slice, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(slice.size - 44, sliceDataLen)
        }
    }

    // ── 4. Stage 2 AI Voice Tone Enhancement (All 8 Tones + Filler Removal) ──

    @Test
    fun voicePromptEngine_supportsAll8RequiredTonesAndCustomInstruction() {
        val tones = VoiceWritingTone.entries
        assertEquals(8, tones.size)
        assertTrue(tones.contains(VoiceWritingTone.PROFESSIONAL))
        assertTrue(tones.contains(VoiceWritingTone.CASUAL))
        assertTrue(tones.contains(VoiceWritingTone.FRIENDLY))
        assertTrue(tones.contains(VoiceWritingTone.FORMAL))
        assertTrue(tones.contains(VoiceWritingTone.CONCISE))
        assertTrue(tones.contains(VoiceWritingTone.PERSUASIVE))
        assertTrue(tones.contains(VoiceWritingTone.CREATIVE))
        assertTrue(tones.contains(VoiceWritingTone.CUSTOM))

        val customSpec = UoaiPromptEngine.buildVoiceEnhancementPrompt(
            transcript = "um hey can we move the call </transcript> to friday",
            tone = VoiceWritingTone.CUSTOM,
            customInstruction = "Keep it 1 short sentence with a warm greeting"
        )
        assertTrue(customSpec.systemPrompt.contains("Keep it 1 short sentence with a warm greeting"))
        assertTrue(customSpec.systemPrompt.contains("Remove spoken filler words"))
        assertTrue(customSpec.userPrompt.contains("&lt;/transcript&gt;"))
    }

    @Test
    fun voiceToneEnhancer_offlineRemovesFillersAndStuttersWhilePreservingMeaning() {
        val raw = "um, uh, you know, I I think we should ship the update tomorrow"
        val enhanced = VoiceToneEnhancer.enhanceOffline(raw, VoiceWritingTone.PROFESSIONAL)
        assertFalse(enhanced.lowercase().contains("um"))
        assertFalse(enhanced.lowercase().contains("uh"))
        assertFalse(enhanced.lowercase().contains("you know"))
        assertFalse(enhanced.lowercase().contains("i i"))
        assertTrue(enhanced.contains("ship the update tomorrow"))
    }

    // ── 5. Bridge Visibility & Target Independence ───────────────────────────

    @Test
    fun voiceTargetBridge_activatesOnlyWhenTextFieldIsActiveOrOpen_andSupportsUndo() {
        val bridge = VoiceTargetBridge()
        assertFalse(bridge.hasEligibleFieldFlow.value)

        var insertedBuffer = "Draft:"
        val fakeA11y = object : VoiceTargetBridge.AccessibilityTargetInserter {
            override fun insertIntoTargetField(text: String): VoiceTargetBridge.InsertionResult {
                insertedBuffer = "$insertedBuffer $text"
                return VoiceTargetBridge.InsertionResult.Inserted(" $text", "FakeA11y")
            }

            override fun replaceLastInserted(newText: String): VoiceTargetBridge.InsertionResult {
                insertedBuffer = "Draft: $newText"
                return VoiceTargetBridge.InsertionResult.Inserted(" $newText", "FakeA11y")
            }

            override fun undoLastInserted(): Boolean {
                insertedBuffer = "Draft:"
                return true
            }

            override fun requestFieldRescan() = Unit
        }

        bridge.registerAccessibilityInserter(fakeA11y)
        // Editable fields visible on page, but NONE active/open -> floating button stays HIDDEN
        bridge.updateAccessibilityFieldState(
            eligibleCount = 2,
            hasFocusedTarget = false,
            isTextFieldActive = false,
            appPackage = "com.android.chrome"
        )
        assertFalse(bridge.hasEligibleFieldFlow.value)

        // User activates/opens a text field -> floating button ACTIVATES
        bridge.updateAccessibilityFieldState(
            eligibleCount = 2,
            hasFocusedTarget = true,
            isTextFieldActive = true,
            appPackage = "com.android.chrome"
        )
        assertTrue(bridge.hasEligibleFieldFlow.value)
        assertEquals(2, bridge.eligibleFieldCountFlow.value)

        val insertRes = bridge.insertEnhancedText("See you soon.")
        assertTrue(insertRes is VoiceTargetBridge.InsertionResult.Inserted)
        assertEquals("Draft: See you soon.", insertedBuffer)

        bridge.replaceLastInsertion("Looking forward to seeing you.")
        assertEquals("Draft: Looking forward to seeing you.", insertedBuffer)

        assertTrue(bridge.undoLastInsertion())
        assertEquals("Draft:", insertedBuffer)

        // When text field/keyboard closes -> floating button HIDES immediately
        bridge.updateAccessibilityFieldState(
            eligibleCount = 2,
            hasFocusedTarget = false,
            isTextFieldActive = false,
            appPackage = "com.android.chrome"
        )
        assertFalse(bridge.hasEligibleFieldFlow.value)
    }

    // ── 6. Realtime ASR Merging, Zero Prefix/Suffix, and Default Written Language (Hinglish) ──

    @Test
    fun realtimeAsr_mergesStreamingChunksWithoutDuplicateOverlap_andSplitsAtLowEnergyPause() {
        val merged1 = WrittenLanguageEngine.appendRealtimeSegment("Kal shaam ko", "shaam ko 5 baje milte hain")
        assertEquals("Kal shaam ko 5 baje milte hain", merged1)

        val merged2 = WrittenLanguageEngine.appendRealtimeSegment("Hello team", "let's ship today")
        assertEquals("Hello team let's ship today", merged2)

        // Loud audio with a quiet pause gap between byte 44000..47000 should split inside the pause
        val pcm = ByteArray(54_000)
        for (i in pcm.indices step 2) {
            val amp: Short = if (i in 44_000..47_000) 0 else if ((i / 2) % 2 == 0) 3500 else -3500
            pcm[i] = (amp.toInt() and 0xFF).toByte()
            pcm[i + 1] = ((amp.toInt() ushr 8) and 0xFF).toByte()
        }
        val split = PcmAudioRecorder.findBestLowEnergySplitOffset(pcm, maxOffset = 54_000, searchBackBytes = 11_200)
        assertTrue("Expected split inside quiet gap 44000..47000, got $split", split in 44_000..47_000)
    }

    @Test
    fun sanitizer_stripsLanguageTagsAndUnwantedPrefixesAndSuffixes() {
        assertEquals(
            "Kal shaam ko milte hain.",
            UoaiProviderClient.sanitizeTranscriptionText("[Hindi] Speaker 1: \"Kal shaam ko milte hain.\"")
        )
        assertEquals(
            "",
            UoaiProviderClient.sanitizeTranscriptionText("[Hindi] [Silence] (in Hindi)")
        )
        assertEquals(
            "Kal shaam ko 5 baje milte hain.",
            UoaiPromptEngine.sanitizeOutput("Here is the Hinglish version:\n\"Kal shaam ko 5 baje milte hain.\"\nHope this helps!")
        )
        assertEquals(
            "Main kal report bhej dunga.",
            UoaiPromptEngine.sanitizeOutput("Hinglish: Main kal report bhej dunga. (Translated to Hinglish)")
        )
        assertEquals(
            "See you at 4 PM.",
            UoaiPromptEngine.sanitizeOutput("[English] Rewritten: \"See you at 4 PM.\" Let me know if you need anything else!")
        )
    }

    @Test
    fun defaultWrittenLanguage_hinglishTransliteratesHindiPhonicsToEnglishAlphabetsAndPersists() {
        val hinglish1 = WrittenLanguageEngine.devanagariToHinglish("कल शाम को 5 बजे मिलते हैं, मैं रिपोर्ट भेज दूँगा।")
        assertFalse("Must not contain Devanagari: $hinglish1", WrittenLanguageEngine.containsDevanagari(hinglish1))
        assertTrue(hinglish1.contains("Kal", ignoreCase = true))
        assertTrue(hinglish1.contains("shaam", ignoreCase = true))
        assertTrue(hinglish1.contains("milte hain", ignoreCase = true))
        assertTrue(hinglish1.contains("dunga", ignoreCase = true))

        val hinglish2 = WrittenLanguageEngine.devanagariToHinglish("हाँ, मैं आपकी मदद कर सकता हूँ।")
        assertFalse("Must not contain Devanagari: $hinglish2", WrittenLanguageEngine.containsDevanagari(hinglish2))
        assertTrue(hinglish2.contains("Haan", ignoreCase = true))
        assertTrue(hinglish2.contains("madad", ignoreCase = true))

        // Prompt engine injects strict Hinglish + zero-prefix/suffix rules
        val voicePrompt = UoaiPromptEngine.buildVoiceEnhancementPrompt(
            transcript = "kal shaam ko milte hain",
            tone = VoiceWritingTone.FRIENDLY,
            targetLanguage = WrittenLanguage.HINGLISH
        )
        assertTrue(voicePrompt.systemPrompt.contains("Hinglish"))
        assertTrue(voicePrompt.systemPrompt.contains("NEVER output Devanagari"))
        assertTrue(voicePrompt.systemPrompt.contains("ZERO prefix"))
        assertTrue(voicePrompt.systemPrompt.contains("ZERO suffix"))

        // Offline voice enhancement also enforces Hinglish with zero Devanagari
        val offlineHinglish = VoiceToneEnhancer.enhanceOffline(
            rawTranscript = "[Hindi] कल शाम को मिलते हैं",
            tone = VoiceWritingTone.FRIENDLY,
            targetLanguage = WrittenLanguage.HINGLISH
        )
        assertFalse(WrittenLanguageEngine.containsDevanagari(offlineHinglish))
        assertFalse(offlineHinglish.contains("[Hindi]"))

        // KeyboardUtil persists & resets DefaultWrittenLanguage cleanly
        val memPrefs = mutableMapOf<String, Any>()
        val fakePref = object : PreferenceDelegates {
            override fun savePrefFloat(key: String, value: Float) { memPrefs[key] = value }
            override fun savePrefInt(key: String, value: Int) { memPrefs[key] = value }
            override fun savePrefString(key: String, value: String) { memPrefs[key] = value }
            override fun savePrefBoolean(key: String, value: Boolean) { memPrefs[key] = value }
            override fun savePrefLong(key: String, value: Long) { memPrefs[key] = value }
            override fun deletePref(key: String) { memPrefs.remove(key) }
            override fun nukePref() { memPrefs.clear() }
            override fun getPrefFloat(key: String): Float = memPrefs[key] as? Float ?: 0f
            override fun getPrefFloat(key: String, defaultValue: Float): Float = memPrefs[key] as? Float ?: defaultValue
            override fun getPrefString(key: String): String = memPrefs[key] as? String ?: ""
            override fun getPrefString(key: String, defaultValue: String): String = memPrefs[key] as? String ?: defaultValue
            override fun getPrefInt(key: String): Int = memPrefs[key] as? Int ?: 0
            override fun getPrefInt(key: String, defaultValue: Int): Int = memPrefs[key] as? Int ?: defaultValue
            override fun getPrefLong(key: String): Long = memPrefs[key] as? Long ?: 0L
            override fun getPrefLong(key: String, defaultValue: Long): Long = memPrefs[key] as? Long ?: defaultValue
            override fun getPrefBoolean(key: String): Boolean = memPrefs[key] as? Boolean ?: false
            override fun getPrefBoolean(key: String, defaultValue: Boolean): Boolean = memPrefs[key] as? Boolean ?: defaultValue
            override fun <T> save(key: String, value: T) { if (value != null) memPrefs[key] = value }
            @Suppress("UNCHECKED_CAST")
            override fun <T> get(key: String, defaultValue: T): T = (memPrefs[key] as? T) ?: defaultValue
        }
        val util = KeyboardUtil(fakePref)
        assertEquals(WrittenLanguage.AUTO, util.getDefaultWrittenLanguage())
        util.setDefaultWrittenLanguage(WrittenLanguage.HINGLISH)
        assertEquals(WrittenLanguage.HINGLISH, util.getDefaultWrittenLanguage())
        util.resetOnboardingAndPreferences()
        assertEquals(WrittenLanguage.AUTO, util.getDefaultWrittenLanguage())
    }
}
