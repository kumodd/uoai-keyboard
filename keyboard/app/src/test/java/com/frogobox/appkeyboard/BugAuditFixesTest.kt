package com.frogobox.appkeyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.frogobox.appkeyboard.input.HangulComposer
import com.frogobox.appkeyboard.input.PinyinEngine
import com.frogobox.appkeyboard.input.RomajiKanaEngine
import com.frogobox.appkeyboard.services.KeyboardUtil
import com.frogobox.appkeyboard.suggestion.WordSuggestionEngine
import com.frogobox.appkeyboard.util.KeyboardPrivacyHelper
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class BugAuditFixesTest {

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

    private class RecordingInputConnection {
        val committed = StringBuilder()
        var composing: String = ""

        val proxy: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "setComposingText" -> {
                    composing = args?.getOrNull(0)?.toString().orEmpty()
                    true
                }
                "finishComposingText" -> {
                    committed.append(composing)
                    composing = ""
                    true
                }
                "commitText" -> {
                    val text = args?.getOrNull(0)?.toString().orEmpty()
                    composing = ""
                    committed.append(text)
                    true
                }
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> true
                    Int::class.javaPrimitiveType -> 0
                    else -> null
                }
            }
        } as InputConnection

        fun currentBuffer(): String = committed.toString() + composing
    }

    @Test
    fun privacyHelper_disablesPredictionsAndAiForNoSuggestionsCodeAndNumeric() {
        val noSuggestions = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val devCodeField = EditorInfo().apply {
            inputType = 0x000A0001 // TYPE_CLASS_TEXT | MULTI_LINE | NO_SUGGESTIONS
        }
        val numberField = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val phoneField = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_PHONE
        }
        val normalText = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }

        assertTrue(KeyboardPrivacyHelper.shouldDisablePredictions(noSuggestions))
        assertTrue(KeyboardPrivacyHelper.shouldDisablePredictions(devCodeField))
        assertTrue(KeyboardPrivacyHelper.shouldDisablePredictions(numberField))
        assertTrue(KeyboardPrivacyHelper.shouldDisablePredictions(phoneField))
        assertFalse(KeyboardPrivacyHelper.shouldDisablePredictions(normalText))

        assertTrue(KeyboardPrivacyHelper.shouldDisableAiAssistant(noSuggestions))
        assertTrue(KeyboardPrivacyHelper.shouldDisableAiAssistant(devCodeField))
        assertTrue(KeyboardPrivacyHelper.shouldDisableAiAssistant(numberField))
        assertFalse(KeyboardPrivacyHelper.shouldDisableAiAssistant(normalText))
    }

    @Test
    fun privacyHelper_blocksAutoCapitalizationForEmailUriPasswordAndNoSuggestions() {
        val email = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val webEmail = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        }
        val uri = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val noSuggestions = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val normal = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }

        assertFalse(KeyboardPrivacyHelper.isAutoCapitalizationAllowed(email))
        assertFalse(KeyboardPrivacyHelper.isAutoCapitalizationAllowed(webEmail))
        assertFalse(KeyboardPrivacyHelper.isAutoCapitalizationAllowed(uri))
        assertFalse(KeyboardPrivacyHelper.isAutoCapitalizationAllowed(noSuggestions))
        assertTrue(KeyboardPrivacyHelper.isAutoCapitalizationAllowed(normal))
    }

    @Test
    fun suggestionEngine_forceAllCapsUppercasesSingleAndMultiCharSuggestions() {
        val engine = WordSuggestionEngine()

        val singleCaps = engine.getSuggestions("d", forceAllCaps = true)
        assertEquals("D", singleCaps.userWord)
        assertEquals(singleCaps.predictedWord.uppercase(), singleCaps.predictedWord)
        assertEquals(singleCaps.autoCorrectWord.uppercase(), singleCaps.autoCorrectWord)

        val multiCaps = engine.getSuggestions("Th", forceAllCaps = true)
        assertEquals("TH", multiCaps.userWord)
        if (multiCaps.predictedWord.isNotEmpty()) {
            assertEquals(multiCaps.predictedWord.uppercase(), multiCaps.predictedWord)
        }
        if (multiCaps.autoCorrectWord.isNotEmpty()) {
            assertEquals(multiCaps.autoCorrectWord.uppercase(), multiCaps.autoCorrectWord)
        }

        val normal = engine.getSuggestions("d", forceAllCaps = false)
        assertEquals("d", normal.userWord)
        assertEquals(normal.predictedWord.lowercase(), normal.predictedWord)
    }

    @Test
    fun keyboardUtil_mapsAll28LanguagesAndLocales() {
        val util = KeyboardUtil(FakePreferenceDelegates())
        val expectedLayouts = listOf(
            "keys_letters_qwerty",
            "keys_letters_programmer",
            "keys_letters_english_qwertz",
            "keys_letters_english_dvorak",
            "keys_letters_hindi",
            "keys_letters_sanskrit",
            "keys_letters_marathi",
            "keys_letters_bengali",
            "keys_letters_tamil",
            "keys_letters_telugu",
            "keys_letters_gujarati",
            "keys_letters_punjabi",
            "keys_letters_urdu",
            "keys_letters_arabic",
            "keys_letters_chinese",
            "keys_letters_japanese",
            "keys_letters_korean",
            "keys_letters_bulgarian",
            "keys_letters_french",
            "keys_letters_german",
            "keys_letters_greek",
            "keys_letters_lithuanian",
            "keys_letters_romanian",
            "keys_letters_russian",
            "keys_letters_slovenian",
            "keys_letters_spanish_qwerty",
            "keys_letters_turkish_q",
            "keys_letter_persian"
        )
        assertEquals(28, expectedLayouts.size)
        expectedLayouts.forEach { name ->
            val xml = util.resolveKeyboardLayoutXml(name)
            assertEquals(name, util.getLayoutNameForXml(xml))
        }

        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_hindi, util.resolveLayoutXmlForLocale("hi-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_sanskrit, util.resolveLayoutXmlForLocale("sa"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_marathi, util.resolveLayoutXmlForLocale("mr-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_tamil, util.resolveLayoutXmlForLocale("ta-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_telugu, util.resolveLayoutXmlForLocale("te-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_gujarati, util.resolveLayoutXmlForLocale("gu-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_punjabi, util.resolveLayoutXmlForLocale("pa-IN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_urdu, util.resolveLayoutXmlForLocale("ur-PK"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_arabic, util.resolveLayoutXmlForLocale("ar-SA"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_chinese, util.resolveLayoutXmlForLocale("zh-CN"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_japanese, util.resolveLayoutXmlForLocale("ja-JP"))
        assertEquals(com.frogobox.libkeyboard.R.xml.keys_letters_korean, util.resolveLayoutXmlForLocale("ko-KR"))
    }

    @Test
    fun hangulComposer_composesAndDecomposesSyllables() {
        val ic = RecordingInputConnection()
        val composer = HangulComposer()

        assertTrue(composer.processChar('ㄱ', false, ic.proxy))
        assertEquals("ㄱ", ic.currentBuffer())

        assertTrue(composer.processChar('ㅏ', false, ic.proxy))
        assertEquals("가", ic.currentBuffer())

        assertTrue(composer.processChar('ㄴ', false, ic.proxy))
        assertEquals("간", ic.currentBuffer())

        assertTrue(composer.handleBackspace(ic.proxy))
        assertEquals("가", ic.currentBuffer())

        assertTrue(composer.handleBackspace(ic.proxy))
        assertEquals("ㄱ", ic.currentBuffer())

        composer.reset()
        val icShift = RecordingInputConnection()
        assertTrue(composer.processChar('ㅂ', true, icShift.proxy))
        assertTrue(composer.processChar('ㅏ', false, icShift.proxy))
        assertEquals("빠", icShift.currentBuffer())
    }

    @Test
    fun romajiKanaEngine_convertsRomajiAndOffersKanjiCandidates() {
        val ic = RecordingInputConnection()
        val engine = RomajiKanaEngine()

        "nihon".forEach { ch ->
            assertTrue(engine.processChar(ch, ic.proxy))
        }
        val candidates = engine.getCandidates()
        assertTrue("Expected 日本 candidate, got $candidates", candidates.contains("日本"))
        assertTrue(candidates.contains("にほん"))

        engine.commitCandidate("日本", ic.proxy)
        assertEquals("日本", ic.committed.toString())
        assertFalse(engine.isComposing())
    }

    @Test
    fun pinyinEngine_convertsPinyinAndCommitsTopCandidate() {
        val ic = RecordingInputConnection()
        val engine = PinyinEngine()

        "nihao".forEach { ch ->
            assertTrue(engine.processChar(ch, ic.proxy))
        }
        val candidates = engine.getCandidates()
        assertTrue("Expected 你好 candidate, got $candidates", candidates.contains("你好"))

        engine.commitTopCandidate(ic.proxy)
        assertEquals("你好", ic.committed.toString())
        assertFalse(engine.isComposing())
    }
}
