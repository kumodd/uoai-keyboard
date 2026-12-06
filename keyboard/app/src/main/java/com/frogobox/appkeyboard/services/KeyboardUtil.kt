package com.frogobox.appkeyboard.services

import com.frogobox.appkeyboard.model.KeyboardFeatureModel
import com.frogobox.appkeyboard.model.KeyboardFeatureType
import com.frogobox.appkeyboard.model.KeyboardThemeModel
import com.frogobox.appkeyboard.model.KeyboardThemeType
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Created by Faisal Amir on 11/03/23
 * https://github.com/amirisback
 */

@Singleton
class KeyboardUtil @Inject constructor(
    private val pref: PreferenceDelegates
) {

    companion object {
        const val KEYBOARD_TYPE = "KEYBOARD_TYPE"
        const val KEYBOARD_LAYOUT_NAME = "KEYBOARD_LAYOUT_NAME"
        const val KEYBOARD_COLOR = "KEYBOARD_COLOR"
        const val KEYBOARD_COLOR_TYPE = "KEYBOARD_COLOR_TYPE"
        const val KEYBOARD_SUGGESTION_ENABLED = "KEYBOARD_SUGGESTION_ENABLED"
        const val KEY_ALWAYS_SHOW_FEATURE = "KEY_ALWAYS_SHOW_FEATURE"
        const val KEY_FEATURE_ORDER = "KEY_FEATURE_ORDER"
        const val KEY_NUMBER_ROW_ENABLED = "KEY_NUMBER_ROW_ENABLED"
        const val KEY_ONE_HANDED_MODE = "KEY_ONE_HANDED_MODE"
        const val KEY_SYMBOL_HINTS_ENABLED = "KEY_SYMBOL_HINTS_ENABLED"
        const val KEY_DYNAMIC_THEME_ENABLED = "KEY_DYNAMIC_THEME_ENABLED"
        const val KEY_SPLIT_MODE_ENABLED = "KEY_SPLIT_MODE_ENABLED"
        const val KEY_HAPTIC_INTENSITY = "KEY_HAPTIC_INTENSITY"
        const val KEY_SMART_PUNCTUATION_ENABLED = "KEY_SMART_PUNCTUATION_ENABLED"
        const val KEY_ACTIVE_LANGUAGE = "KEY_ACTIVE_LANGUAGE"
        const val KEY_HEIGHT_SCALE = "KEY_HEIGHT_SCALE"
        const val KEY_BOTTOM_CHIN_OFFSET = "KEY_BOTTOM_CHIN_OFFSET"
        const val KEY_FLOATING_MODE_ENABLED = "KEY_FLOATING_MODE_ENABLED"
        const val KEY_HAPTIC_DURATION_MS = "KEY_HAPTIC_DURATION_MS"
        const val KEY_SOUND_VOLUME_PERCENT = "KEY_SOUND_VOLUME_PERCENT"
        const val KEY_GESTURE_TYPING_ENABLED = "KEY_GESTURE_TYPING_ENABLED"
        const val KEY_GESTURE_SWIPE_SHORTCUTS_ENABLED = "KEY_GESTURE_SWIPE_SHORTCUTS_ENABLED"
        const val KEY_USER_DICTIONARY_LEARNING_ENABLED = "KEY_USER_DICTIONARY_LEARNING_ENABLED"
        const val KEY_SMART_CALCULATOR_ENABLED = "KEY_SMART_CALCULATOR_ENABLED"
        const val KEY_AI_LAST_MODE = "KEY_AI_LAST_MODE"
        const val KEY_ONBOARDING_COMPLETED = "KEY_ONBOARDING_COMPLETED"
        const val KEY_APP_USAGE_MODE = "KEY_APP_USAGE_MODE"
        const val KEY_FLOATING_TTS_OVERLAY_ENABLED = "KEY_FLOATING_TTS_OVERLAY_ENABLED"
        const val KEY_TTS_AI_ENHANCE_ENABLED = "KEY_TTS_AI_ENHANCE_ENABLED"
        const val KEY_TTS_SPEECH_STYLE = "KEY_TTS_SPEECH_STYLE"
        const val KEY_TTS_SPEECH_RATE = "KEY_TTS_SPEECH_RATE"
        const val KEY_VOICE_WRITING_TONE = "KEY_VOICE_WRITING_TONE"
        const val KEY_VOICE_CUSTOM_INSTRUCTION = "KEY_VOICE_CUSTOM_INSTRUCTION"
        const val KEY_DEFAULT_WRITTEN_LANGUAGE = "KEY_DEFAULT_WRITTEN_LANGUAGE"

        val DEFAULT_DISABLED_FEATURE_IDS = setOf(
            KeyboardFeatureType.NUMBER_ROW.id,
            KeyboardFeatureType.GESTURE_SWIPE.id,
            KeyboardFeatureType.AUTO_TEXT.id,
            KeyboardFeatureType.FORM.id,
            KeyboardFeatureType.CHANGE_KEYBOARD.id
        )

        val DEFAULT_FEATURE_TYPES = listOf(
            KeyboardFeatureType.SUGGESTION,
            KeyboardFeatureType.AI_ASSISTANT,
            KeyboardFeatureType.VOICE_TYPING,
            KeyboardFeatureType.CLIPBOARD,
            KeyboardFeatureType.TEXT_EDIT,
            KeyboardFeatureType.THEME,
            KeyboardFeatureType.ONE_HANDED,
            KeyboardFeatureType.SETTING,
            KeyboardFeatureType.NUMBER_ROW,
            KeyboardFeatureType.GESTURE_SWIPE,
            KeyboardFeatureType.AUTO_TEXT,
            KeyboardFeatureType.FORM,
            KeyboardFeatureType.CHANGE_KEYBOARD
        )
    }

    enum class AppUsageMode(
        val id: String,
        val title: String,
        val subtitle: String
    ) {
        AI_KEYBOARD(
            id = "ai_keyboard",
            title = "AI Keyboard",
            subtitle = "On-device writing assistant, grammar fix, emails, tone rewrites & smart predictions."
        ),
        VOICE_TYPING(
            id = "voice_typing",
            title = "Voice Typing",
            subtitle = "Voice dictation input and floating AI-enhanced Text-to-Speech speech overlay."
        ),
        BOTH(
            id = "both",
            title = "Both",
            subtitle = "Full AI Keyboard + Voice Typing + floating AI-enhanced Text-to-Speech overlay."
        );

        companion object {
            fun fromId(id: String?): AppUsageMode {
                return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BOTH
            }
        }
    }

    fun getStateToggle(key: String): Boolean {
        return pref.getPrefBoolean(key, key !in DEFAULT_DISABLED_FEATURE_IDS)
    }

    fun setStateToggle(key: String, enabled: Boolean) {
        pref.savePrefBoolean(key, enabled)
    }

    fun isOnboardingCompleted(): Boolean {
        return pref.getPrefBoolean(KEY_ONBOARDING_COMPLETED, false)
    }

    fun setOnboardingCompleted(completed: Boolean) {
        pref.savePrefBoolean(KEY_ONBOARDING_COMPLETED, completed)
    }

    fun getAppUsageMode(): AppUsageMode {
        return AppUsageMode.fromId(pref.getPrefString(KEY_APP_USAGE_MODE, AppUsageMode.BOTH.id))
    }

    fun isAiKeyboardFeatureEnabled(): Boolean {
        return when (getAppUsageMode()) {
            AppUsageMode.AI_KEYBOARD, AppUsageMode.BOTH -> true
            AppUsageMode.VOICE_TYPING -> false
        }
    }

    fun isVoiceSpeechFeatureEnabled(): Boolean {
        return when (getAppUsageMode()) {
            AppUsageMode.VOICE_TYPING, AppUsageMode.BOTH -> true
            AppUsageMode.AI_KEYBOARD -> false
        }
    }

    /**
     * Configures keyboard & overlay features cleanly according to the selected [AppUsageMode].
     */
    fun applyUsageMode(mode: AppUsageMode, markOnboardingComplete: Boolean = true) {
        pref.savePrefString(KEY_APP_USAGE_MODE, mode.id)
        when (mode) {
            AppUsageMode.AI_KEYBOARD -> {
                setStateToggle(KeyboardFeatureType.SUGGESTION.id, true)
                setStateToggle(KeyboardFeatureType.AI_ASSISTANT.id, true)
                setStateToggle(KeyboardFeatureType.VOICE_TYPING.id, false)
                setFloatingTtsOverlayEnabled(false)
            }
            AppUsageMode.VOICE_TYPING -> {
                setStateToggle(KeyboardFeatureType.VOICE_TYPING.id, true)
                setStateToggle(KeyboardFeatureType.AI_ASSISTANT.id, false)
                setFloatingTtsOverlayEnabled(true)
            }
            AppUsageMode.BOTH -> {
                setStateToggle(KeyboardFeatureType.SUGGESTION.id, true)
                setStateToggle(KeyboardFeatureType.AI_ASSISTANT.id, true)
                setStateToggle(KeyboardFeatureType.VOICE_TYPING.id, true)
                setFloatingTtsOverlayEnabled(true)
            }
        }
        if (markOnboardingComplete) {
            setOnboardingCompleted(true)
        }
    }

    fun isFloatingTtsOverlayEnabled(): Boolean {
        val defaultEnabled = isVoiceSpeechFeatureEnabled()
        return pref.getPrefBoolean(KEY_FLOATING_TTS_OVERLAY_ENABLED, defaultEnabled)
    }

    fun setFloatingTtsOverlayEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_FLOATING_TTS_OVERLAY_ENABLED, enabled)
    }

    fun isTtsAiEnhanceEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_TTS_AI_ENHANCE_ENABLED, true)
    }

    fun setTtsAiEnhanceEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_TTS_AI_ENHANCE_ENABLED, enabled)
    }

    fun getTtsSpeechStyle(): String {
        return pref.getPrefString(
            KEY_TTS_SPEECH_STYLE,
            com.frogobox.appkeyboard.ai.UoaiPromptEngine.SpeechEnhancementStyle.NATURAL.id
        )
    }

    fun setTtsSpeechStyle(styleId: String) {
        pref.savePrefString(KEY_TTS_SPEECH_STYLE, styleId)
    }

    fun getTtsSpeechRate(): Float {
        return pref.getPrefString(KEY_TTS_SPEECH_RATE, "1.0").toFloatOrNull()?.coerceIn(0.6f, 1.5f) ?: 1.0f
    }

    fun setTtsSpeechRate(rate: Float) {
        pref.savePrefString(KEY_TTS_SPEECH_RATE, rate.coerceIn(0.6f, 1.5f).toString())
    }

    fun getVoiceWritingTone(): com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone {
        return com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone.fromId(
            pref.getPrefString(
                KEY_VOICE_WRITING_TONE,
                com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone.FRIENDLY.id
            )
        )
    }

    fun setVoiceWritingTone(tone: com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone) {
        pref.savePrefString(KEY_VOICE_WRITING_TONE, tone.id)
    }

    fun getVoiceCustomInstruction(): String {
        return pref.getPrefString(KEY_VOICE_CUSTOM_INSTRUCTION, "")
    }

    fun setVoiceCustomInstruction(instruction: String) {
        pref.savePrefString(KEY_VOICE_CUSTOM_INSTRUCTION, instruction.trim().take(240))
    }

    fun getDefaultWrittenLanguage(): com.frogobox.appkeyboard.voice.WrittenLanguage {
        return com.frogobox.appkeyboard.voice.WrittenLanguage.fromId(
            pref.getPrefString(
                KEY_DEFAULT_WRITTEN_LANGUAGE,
                com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO.id
            )
        )
    }

    fun setDefaultWrittenLanguage(language: com.frogobox.appkeyboard.voice.WrittenLanguage) {
        pref.savePrefString(KEY_DEFAULT_WRITTEN_LANGUAGE, language.id)
    }

    fun resetOnboardingAndPreferences() {
        applyUsageMode(AppUsageMode.BOTH, markOnboardingComplete = false)
        setOnboardingCompleted(false)
        setTtsAiEnhanceEnabled(true)
        setTtsSpeechStyle(com.frogobox.appkeyboard.ai.UoaiPromptEngine.SpeechEnhancementStyle.NATURAL.id)
        setTtsSpeechRate(1.0f)
        setVoiceWritingTone(com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone.FRIENDLY)
        setVoiceCustomInstruction("")
        setDefaultWrittenLanguage(com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO)
    }

    fun isNumberRowEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_NUMBER_ROW_ENABLED, false)
    }

    fun setNumberRowEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_NUMBER_ROW_ENABLED, enabled)
    }

    fun getOneHandedMode(): String {
        return pref.getPrefString(KEY_ONE_HANDED_MODE, "OFF")
    }

    fun setOneHandedMode(mode: String) {
        pref.savePrefString(KEY_ONE_HANDED_MODE, mode)
    }

    fun isSymbolHintsEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_SYMBOL_HINTS_ENABLED, true)
    }

    fun setSymbolHintsEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_SYMBOL_HINTS_ENABLED, enabled)
    }

    fun isDynamicThemeEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_DYNAMIC_THEME_ENABLED, false)
    }

    fun setDynamicThemeEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_DYNAMIC_THEME_ENABLED, enabled)
    }

    fun isSplitModeEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_SPLIT_MODE_ENABLED, false)
    }

    fun setSplitModeEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_SPLIT_MODE_ENABLED, enabled)
    }

    fun getHapticIntensity(): String {
        return pref.getPrefString(KEY_HAPTIC_INTENSITY, "MEDIUM")
    }

    fun setHapticIntensity(intensity: String) {
        pref.savePrefString(KEY_HAPTIC_INTENSITY, intensity)
    }

    fun isSmartPunctuationEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_SMART_PUNCTUATION_ENABLED, true)
    }

    fun setSmartPunctuationEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_SMART_PUNCTUATION_ENABLED, enabled)
    }

    fun getActiveLanguage(): String {
        return pref.getPrefString(KEY_ACTIVE_LANGUAGE, "EN")
    }

    fun setActiveLanguage(lang: String) {
        pref.savePrefString(KEY_ACTIVE_LANGUAGE, lang)
    }

    fun getKeyboardLayoutXml(): Int {
        val layoutName = pref.getPrefString(KEYBOARD_LAYOUT_NAME, "")
        return resolveKeyboardLayoutXml(layoutName)
    }

    fun setKeyboardLayoutXml(xmlRes: Int) {
        pref.savePrefString(KEYBOARD_LAYOUT_NAME, getLayoutNameForXml(xmlRes))
        pref.savePrefInt(KEYBOARD_TYPE, xmlRes)
    }

    fun resolveKeyboardLayoutXml(layoutName: String): Int {
        return when (layoutName) {
            "keys_letters_qwerty" -> com.frogobox.libkeyboard.R.xml.keys_letters_qwerty
            "keys_letters_programmer" -> com.frogobox.libkeyboard.R.xml.keys_letters_programmer
            "keys_letters_english_qwertz" -> com.frogobox.libkeyboard.R.xml.keys_letters_english_qwertz
            "keys_letters_english_dvorak" -> com.frogobox.libkeyboard.R.xml.keys_letters_english_dvorak
            "keys_letters_hindi" -> com.frogobox.libkeyboard.R.xml.keys_letters_hindi
            "keys_letters_sanskrit" -> com.frogobox.libkeyboard.R.xml.keys_letters_sanskrit
            "keys_letters_marathi" -> com.frogobox.libkeyboard.R.xml.keys_letters_marathi
            "keys_letters_bengali" -> com.frogobox.libkeyboard.R.xml.keys_letters_bengali
            "keys_letters_tamil" -> com.frogobox.libkeyboard.R.xml.keys_letters_tamil
            "keys_letters_telugu" -> com.frogobox.libkeyboard.R.xml.keys_letters_telugu
            "keys_letters_gujarati" -> com.frogobox.libkeyboard.R.xml.keys_letters_gujarati
            "keys_letters_punjabi" -> com.frogobox.libkeyboard.R.xml.keys_letters_punjabi
            "keys_letters_urdu" -> com.frogobox.libkeyboard.R.xml.keys_letters_urdu
            "keys_letters_arabic" -> com.frogobox.libkeyboard.R.xml.keys_letters_arabic
            "keys_letters_chinese" -> com.frogobox.libkeyboard.R.xml.keys_letters_chinese
            "keys_letters_japanese" -> com.frogobox.libkeyboard.R.xml.keys_letters_japanese
            "keys_letters_korean" -> com.frogobox.libkeyboard.R.xml.keys_letters_korean
            "keys_letters_bulgarian" -> com.frogobox.libkeyboard.R.xml.keys_letters_bulgarian
            "keys_letters_french" -> com.frogobox.libkeyboard.R.xml.keys_letters_french
            "keys_letters_german" -> com.frogobox.libkeyboard.R.xml.keys_letters_german
            "keys_letters_greek" -> com.frogobox.libkeyboard.R.xml.keys_letters_greek
            "keys_letters_lithuanian" -> com.frogobox.libkeyboard.R.xml.keys_letters_lithuanian
            "keys_letters_romanian" -> com.frogobox.libkeyboard.R.xml.keys_letters_romanian
            "keys_letters_russian" -> com.frogobox.libkeyboard.R.xml.keys_letters_russian
            "keys_letters_slovenian" -> com.frogobox.libkeyboard.R.xml.keys_letters_slovenian
            "keys_letters_spanish_qwerty" -> com.frogobox.libkeyboard.R.xml.keys_letters_spanish_qwerty
            "keys_letters_turkish_q" -> com.frogobox.libkeyboard.R.xml.keys_letters_turkish_q
            "keys_letter_persian" -> com.frogobox.libkeyboard.R.xml.keys_letter_persian
            else -> com.frogobox.libkeyboard.R.xml.keys_letters_qwerty
        }
    }

    fun getLayoutNameForXml(xmlRes: Int): String {
        return when (xmlRes) {
            com.frogobox.libkeyboard.R.xml.keys_letters_qwerty -> "keys_letters_qwerty"
            com.frogobox.libkeyboard.R.xml.keys_letters_programmer -> "keys_letters_programmer"
            com.frogobox.libkeyboard.R.xml.keys_letters_english_qwertz -> "keys_letters_english_qwertz"
            com.frogobox.libkeyboard.R.xml.keys_letters_english_dvorak -> "keys_letters_english_dvorak"
            com.frogobox.libkeyboard.R.xml.keys_letters_hindi -> "keys_letters_hindi"
            com.frogobox.libkeyboard.R.xml.keys_letters_sanskrit -> "keys_letters_sanskrit"
            com.frogobox.libkeyboard.R.xml.keys_letters_marathi -> "keys_letters_marathi"
            com.frogobox.libkeyboard.R.xml.keys_letters_bengali -> "keys_letters_bengali"
            com.frogobox.libkeyboard.R.xml.keys_letters_tamil -> "keys_letters_tamil"
            com.frogobox.libkeyboard.R.xml.keys_letters_telugu -> "keys_letters_telugu"
            com.frogobox.libkeyboard.R.xml.keys_letters_gujarati -> "keys_letters_gujarati"
            com.frogobox.libkeyboard.R.xml.keys_letters_punjabi -> "keys_letters_punjabi"
            com.frogobox.libkeyboard.R.xml.keys_letters_urdu -> "keys_letters_urdu"
            com.frogobox.libkeyboard.R.xml.keys_letters_arabic -> "keys_letters_arabic"
            com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> "keys_letters_chinese"
            com.frogobox.libkeyboard.R.xml.keys_letters_japanese -> "keys_letters_japanese"
            com.frogobox.libkeyboard.R.xml.keys_letters_korean -> "keys_letters_korean"
            com.frogobox.libkeyboard.R.xml.keys_letters_bulgarian -> "keys_letters_bulgarian"
            com.frogobox.libkeyboard.R.xml.keys_letters_french -> "keys_letters_french"
            com.frogobox.libkeyboard.R.xml.keys_letters_german -> "keys_letters_german"
            com.frogobox.libkeyboard.R.xml.keys_letters_greek -> "keys_letters_greek"
            com.frogobox.libkeyboard.R.xml.keys_letters_lithuanian -> "keys_letters_lithuanian"
            com.frogobox.libkeyboard.R.xml.keys_letters_romanian -> "keys_letters_romanian"
            com.frogobox.libkeyboard.R.xml.keys_letters_russian -> "keys_letters_russian"
            com.frogobox.libkeyboard.R.xml.keys_letters_slovenian -> "keys_letters_slovenian"
            com.frogobox.libkeyboard.R.xml.keys_letters_spanish_qwerty -> "keys_letters_spanish_qwerty"
            com.frogobox.libkeyboard.R.xml.keys_letters_turkish_q -> "keys_letters_turkish_q"
            com.frogobox.libkeyboard.R.xml.keys_letter_persian -> "keys_letter_persian"
            else -> "keys_letters_qwerty"
        }
    }

    fun resolveLayoutXmlForLocale(localeTag: String): Int? {
        val lang = localeTag.lowercase().replace('_', '-').substringBefore('-')
        return when (lang) {
            "hi" -> com.frogobox.libkeyboard.R.xml.keys_letters_hindi
            "sa" -> com.frogobox.libkeyboard.R.xml.keys_letters_sanskrit
            "mr" -> com.frogobox.libkeyboard.R.xml.keys_letters_marathi
            "bn" -> com.frogobox.libkeyboard.R.xml.keys_letters_bengali
            "ta" -> com.frogobox.libkeyboard.R.xml.keys_letters_tamil
            "te" -> com.frogobox.libkeyboard.R.xml.keys_letters_telugu
            "gu" -> com.frogobox.libkeyboard.R.xml.keys_letters_gujarati
            "pa" -> com.frogobox.libkeyboard.R.xml.keys_letters_punjabi
            "ur" -> com.frogobox.libkeyboard.R.xml.keys_letters_urdu
            "ar" -> com.frogobox.libkeyboard.R.xml.keys_letters_arabic
            "zh" -> com.frogobox.libkeyboard.R.xml.keys_letters_chinese
            "ja" -> com.frogobox.libkeyboard.R.xml.keys_letters_japanese
            "ko" -> com.frogobox.libkeyboard.R.xml.keys_letters_korean
            "bg" -> com.frogobox.libkeyboard.R.xml.keys_letters_bulgarian
            "fr" -> com.frogobox.libkeyboard.R.xml.keys_letters_french
            "de" -> com.frogobox.libkeyboard.R.xml.keys_letters_german
            "el" -> com.frogobox.libkeyboard.R.xml.keys_letters_greek
            "lt" -> com.frogobox.libkeyboard.R.xml.keys_letters_lithuanian
            "ro" -> com.frogobox.libkeyboard.R.xml.keys_letters_romanian
            "ru" -> com.frogobox.libkeyboard.R.xml.keys_letters_russian
            "sl" -> com.frogobox.libkeyboard.R.xml.keys_letters_slovenian
            "es" -> com.frogobox.libkeyboard.R.xml.keys_letters_spanish_qwerty
            "tr" -> com.frogobox.libkeyboard.R.xml.keys_letters_turkish_q
            "fa" -> com.frogobox.libkeyboard.R.xml.keys_letter_persian
            "en" -> com.frogobox.libkeyboard.R.xml.keys_letters_qwerty
            else -> null
        }
    }

    fun getHeightScale(): String {
        return pref.getPrefString(KEY_HEIGHT_SCALE, "NORMAL")
    }

    fun setHeightScale(scale: String) {
        pref.savePrefString(KEY_HEIGHT_SCALE, scale)
    }

    fun getBottomChinOffset(): String {
        return pref.getPrefString(KEY_BOTTOM_CHIN_OFFSET, "NONE")
    }

    fun setBottomChinOffset(offset: String) {
        pref.savePrefString(KEY_BOTTOM_CHIN_OFFSET, offset)
    }

    fun isFloatingModeEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_FLOATING_MODE_ENABLED, false)
    }

    fun setFloatingModeEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_FLOATING_MODE_ENABLED, enabled)
    }

    fun getHapticDurationMs(): Long {
        return pref.getPrefString(KEY_HAPTIC_DURATION_MS, "20").toLongOrNull() ?: 20L
    }

    fun setHapticDurationMs(durationMs: Long) {
        pref.savePrefString(KEY_HAPTIC_DURATION_MS, durationMs.toString())
    }

    fun getSoundVolumePercent(): Int {
        return pref.getPrefString(KEY_SOUND_VOLUME_PERCENT, "100").toIntOrNull() ?: 100
    }

    fun setSoundVolumePercent(volume: Int) {
        pref.savePrefString(KEY_SOUND_VOLUME_PERCENT, volume.toString())
    }

    fun isGestureTypingEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_GESTURE_TYPING_ENABLED, false)
    }

    fun setGestureTypingEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_GESTURE_TYPING_ENABLED, enabled)
    }

    fun isGestureSwipeShortcutsEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_GESTURE_SWIPE_SHORTCUTS_ENABLED, false)
    }

    fun setGestureSwipeShortcutsEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_GESTURE_SWIPE_SHORTCUTS_ENABLED, enabled)
    }

    fun getLastAiMode(): String {
        return pref.getPrefString(KEY_AI_LAST_MODE, com.frogobox.appkeyboard.ai.UoaiPromptEngine.AiAssistantMode.GRAMMAR_FIX.id)
    }

    fun setLastAiMode(modeId: String) {
        pref.savePrefString(KEY_AI_LAST_MODE, modeId)
    }

    fun isUserDictionaryLearningEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_USER_DICTIONARY_LEARNING_ENABLED, true)
    }

    fun setUserDictionaryLearningEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_USER_DICTIONARY_LEARNING_ENABLED, enabled)
    }

    fun isSmartCalculatorEnabled(): Boolean {
        return pref.getPrefBoolean(KEY_SMART_CALCULATOR_ENABLED, true)
    }

    fun setSmartCalculatorEnabled(enabled: Boolean) {
        pref.savePrefBoolean(KEY_SMART_CALCULATOR_ENABLED, enabled)
    }

    fun isSuggestionEnabled(): Boolean {
        return getStateToggle(KeyboardFeatureType.SUGGESTION.id)
    }

    fun isClipboardEnabled(): Boolean {
        return getStateToggle(KeyboardFeatureType.CLIPBOARD.id)
    }

    fun getAlwaysShowFeature(): String? {
        val featureId = pref.getPrefString(KEY_ALWAYS_SHOW_FEATURE, "")
        return if (featureId.isBlank()) null else featureId
    }

    fun setAlwaysShowFeature(featureId: String?) {
        pref.savePrefString(KEY_ALWAYS_SHOW_FEATURE, featureId ?: "")
    }

    fun isAlwaysShowFeature(featureId: String): Boolean {
        return getAlwaysShowFeature() == featureId
    }

    fun getFeatureOrder(): List<String> {
        val raw = pref.getPrefString(KEY_FEATURE_ORDER, "")
        val defaultIds = DEFAULT_FEATURE_TYPES.map { it.id }
        if (raw.isBlank()) return defaultIds
        val saved = raw.split(",").filter { it.isNotBlank() }
        val validSaved = saved.filter { id -> defaultIds.contains(id) }.toMutableList()
        defaultIds.forEach { id ->
            if (!validSaved.contains(id)) {
                validSaved.add(id)
            }
        }
        return validSaved
    }

    fun saveFeatureOrder(order: List<String>) {
        pref.savePrefString(KEY_FEATURE_ORDER, order.joinToString(","))
    }

    fun resetFeatureOrder() {
        pref.savePrefString(KEY_FEATURE_ORDER, "")
    }

    fun menuToggle(): List<KeyboardFeatureModel> {
        val order = getFeatureOrder()
        val map = DEFAULT_FEATURE_TYPES.associateBy { it.id }
        return order.mapNotNull { id -> map[id]?.mapToModel() }
    }

    fun menuKeyboard(): List<KeyboardFeatureModel> {
        val listFeature = mutableListOf<KeyboardFeatureModel>()
        menuToggle().forEach { data ->
            if (getStateToggle(data.id)) {
                listFeature.add(data)
            }
        }
        return listFeature
    }

    fun keyboardTheme(): List<KeyboardThemeModel> {
        return KeyboardThemeType.entries.map { it.mapToModel() }
    }

}