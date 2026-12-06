package com.frogobox.appkeyboard.services

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.EditText
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.frogobox.appkeyboard.input.HangulComposer
import com.frogobox.appkeyboard.input.PinyinEngine
import com.frogobox.appkeyboard.input.RomajiKanaEngine
import com.frogobox.appkeyboard.util.DirectBootSafePreferenceDelegates
import com.frogobox.appkeyboard.util.KeyboardPrivacyHelper
import com.frogobox.appkeyboard.util.VoiceTypingHelper
import com.frogobox.libkeyboard.ui.emoji.RichMediaAsset
import com.frogobox.libkeyboard.ui.emoji.RichMediaKind
import java.io.File
import java.io.FileOutputStream
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.emoji2.text.EmojiCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.frogobox.appkeyboard.R
import com.frogobox.appkeyboard.ai.UoaiApiException
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.model.AutoTextEntity
import com.frogobox.appkeyboard.model.ClipboardItem
import com.frogobox.appkeyboard.model.KeyboardFeatureModel
import com.frogobox.appkeyboard.model.KeyboardFeatureType
import com.frogobox.appkeyboard.model.ThemeType
import com.frogobox.appkeyboard.repository.autotext.AutoTextRepository
import com.frogobox.appkeyboard.repository.clipboard.ClipboardRepository
import com.frogobox.appkeyboard.suggestion.SuggestionResult
import com.frogobox.appkeyboard.suggestion.WordSuggestionEngine
import com.frogobox.appkeyboard.ui.autotext.AutoTextActivity
import com.frogobox.appkeyboard.ui.keyboard.textedit.TextEditAction
import com.frogobox.appkeyboard.ui.keyboard.root.KeyboardImeRootScreen
import com.frogobox.appkeyboard.ui.keyboard.root.KeyboardPanelState
import com.frogobox.appkeyboard.ui.main.MainActivity
import com.frogobox.appkeyboard.ui.theme.compose.FrogoKeyboardTheme
import com.frogobox.libkeyboard.common.core.BaseKeyboardIME
import com.frogobox.libkeyboard.common.sound.MechanicalSoundManager
import com.frogobox.libkeyboard.common.sound.MechanicalSoundType
import com.frogobox.libkeyboard.ui.emoji.EmojiCategoryType
import com.frogobox.libkeyboard.ui.emoji.getEmojiCategory
import com.frogobox.libkeyboard.ui.emoji.parseRawEmojiSpecsFile
import com.frogobox.libkeyboard.ui.main.ItemMainKeyboard
import com.frogobox.libkeyboard.ui.main.MainKeyboard
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import androidx.core.graphics.toColorInt

/**
 * Modern 100% Full Pure Jetpack Compose InputMethodService.
 * Uses a unified ComposeView, reactive panel navigation, and direct Compose feature integrations.
 */
@AndroidEntryPoint
class KeyboardIME : BaseKeyboardIME() {

    private val imeLifecycleOwner = ImeLifecycleOwner()

    @Inject
    lateinit var pref: PreferenceDelegates

    @Inject
    lateinit var keyboardUtil: KeyboardUtil

    @Inject
    lateinit var suggestionEngine: WordSuggestionEngine

    @Inject
    lateinit var autoTextRepository: AutoTextRepository

    @Inject
    lateinit var clipboardRepository: ClipboardRepository

    @Inject
    lateinit var uoaiProviderClient: UoaiProviderClient

    @Inject
    lateinit var voiceTargetBridge: com.frogobox.appkeyboard.voice.VoiceTargetBridge

    @Inject
    lateinit var voiceAsrCoordinator: com.frogobox.appkeyboard.voice.VoiceAsrCoordinator

    @Inject
    lateinit var voiceToneEnhancer: com.frogobox.appkeyboard.voice.VoiceToneEnhancer

    private var imeVoiceObserverJob: Job? = null
    private var imeVoiceFinalizeJob: Job? = null
    private var hasActiveVoiceComposing: Boolean = false
    private var voiceLeadingSpacePrefix: String = ""

    private val imeVoiceBridge = object : com.frogobox.appkeyboard.voice.VoiceTargetBridge.ImeInsertBridge {
        override fun hasLiveEditableConnection(): Boolean {
            val info = currentInputEditorInfo ?: return false
            if (info.inputType == android.text.InputType.TYPE_NULL) return false
            if (KeyboardPrivacyHelper.isIncognitoOrPassword(info)) return false
            return currentInputConnection != null && isInputViewShown
        }

        override fun insertAtCursor(text: String): com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult {
            val ic = currentInputConnection
                ?: return com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.NoTargetAvailable
            val before = ic.getTextBeforeCursor(8, 0)?.toString()
            val after = ic.getTextAfterCursor(8, 0)?.toString()
            val prepared = com.frogobox.appkeyboard.voice.TextInsertionMerger.prepareForInputConnection(before, after, text)
            if (prepared.isEmpty()) {
                return com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.Failed("Nothing to insert.")
            }
            val ok = ic.commitText(prepared, 1)
            return if (ok) {
                com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.Inserted(prepared, "Keyboard IME")
            } else {
                com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.Failed("Editor rejected text commit.")
            }
        }

        override fun replaceLastInserted(
            previousInserted: String,
            newText: String
        ): com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult {
            val ic = currentInputConnection
                ?: return com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.NoTargetAvailable
            val before = ic.getTextBeforeCursor(previousInserted.length + 2, 0)?.toString().orEmpty()
            ic.beginBatchEdit()
            try {
                if (before.endsWith(previousInserted)) {
                    ic.deleteSurroundingText(previousInserted.length, 0)
                }
                val newBefore = ic.getTextBeforeCursor(8, 0)?.toString()
                val newAfter = ic.getTextAfterCursor(8, 0)?.toString()
                val prepared = com.frogobox.appkeyboard.voice.TextInsertionMerger.prepareForInputConnection(newBefore, newAfter, newText)
                val ok = ic.commitText(prepared, 1)
                return if (ok) {
                    com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.Inserted(prepared, "Keyboard IME (Re-tone)")
                } else {
                    com.frogobox.appkeyboard.voice.VoiceTargetBridge.InsertionResult.Failed("Editor rejected replacement.")
                }
            } finally {
                ic.endBatchEdit()
            }
        }

        override fun undoLastInserted(previousInserted: String): Boolean {
            val ic = currentInputConnection ?: return false
            val before = ic.getTextBeforeCursor(previousInserted.length + 2, 0)?.toString().orEmpty()
            if (before.endsWith(previousInserted)) {
                return ic.deleteSurroundingText(previousInserted.length, 0)
            }
            return false
        }
    }

    // Reactive State Holders
    private val activePanelStateFlow = MutableStateFlow(KeyboardPanelState.MAIN)
    private val themeTypeFlow = MutableStateFlow(ThemeType.COLOR)
    private val themeBackgroundResFlow = MutableStateFlow(R.color.color_bg_keyboard_default)
    private val featuresFlow = MutableStateFlow<List<KeyboardFeatureModel>>(emptyList())
    private val isSuggestionVisibleFlow = MutableStateFlow(false)
    private val suggestionResultFlow = MutableStateFlow(SuggestionResult.EMPTY)
    private val alwaysShowFeatureFlow = MutableStateFlow<String?>(null)
    private val isIncognitoModeFlow = MutableStateFlow(false)
    private val isPredictionSuppressedFlow = MutableStateFlow(false)
    private val isAiDisabledForFieldFlow = MutableStateFlow(false)
    private val disabledFeatureIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val inlineSuggestionViewsFlow = MutableStateFlow<List<View>>(emptyList())
    private val acceptsGifFlow = MutableStateFlow(false)
    private val acceptsStickerFlow = MutableStateFlow(false)

    // Offline CJK Composition Engines
    private val hangulComposer = HangulComposer()
    private val romajiKanaEngine = RomajiKanaEngine()
    private val pinyinEngine = PinyinEngine()
    private var loadedLettersXml: Int = 0
    private var loadedHeightScale: String = "NORMAL"

    // Sub-Screen Reactive Data Flows
    private val autoTextListFlow = MutableStateFlow<List<AutoTextEntity>>(emptyList())

    // Clipboard & Text Editing State Flows
    private val clipboardItemsFlow = MutableStateFlow<List<ClipboardItem>>(emptyList())
    private val recentClipFlow = MutableStateFlow<String?>(null)
    private val isSelectionModeFlow = MutableStateFlow(false)
    private var selectionAnchor = -1
    private var clipboardManager: ClipboardManager? = null
    private val clipChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        checkAndCaptureClipboard()
    }

    // Ergonomics & Theming State Flows
    private val isNumberRowEnabledFlow = MutableStateFlow(false)
    private val oneHandedModeFlow = MutableStateFlow("OFF")
    private val isDynamicThemeEnabledFlow = MutableStateFlow(false)
    private val isSplitModeEnabledFlow = MutableStateFlow(false)
    private val activeLanguageFlow = MutableStateFlow("EN")
    private val textExpansionMatchFlow = MutableStateFlow<com.frogobox.appkeyboard.util.InlineTextExpanderHelper.TextExpansionMatch?>(null)
    private val mathCalculationResultFlow = MutableStateFlow<com.frogobox.appkeyboard.util.SmartCalculatorHelper.MathResult?>(null)
    private val isFloatingModeFlow = MutableStateFlow(false)
    private val heightScaleFlow = MutableStateFlow("NORMAL")
    private val bottomChinOffsetFlow = MutableStateFlow("NONE")
    private val hasImeErrorFlow = MutableStateFlow(false)
    private val imeErrorMessageFlow = MutableStateFlow<String?>(null)
    private val undoStack = mutableListOf<String>()
    private val redoStack = mutableListOf<String>()

    // AI Assistant & Voice Typing State Flows (Tier 3)
    private sealed interface AiInputSource {
        data object SelectedText : AiInputSource
        data class AroundCursor(val beforeLength: Int, val afterLength: Int) : AiInputSource
        data object Clipboard : AiInputSource
        data object None : AiInputSource
    }

    private val aiAssistantInitialTextFlow = MutableStateFlow("")
    private val aiAssistantSourceLabelFlow = MutableStateFlow("Draft")
    private val aiSelectedModeFlow = MutableStateFlow(com.frogobox.appkeyboard.ai.UoaiPromptEngine.AiAssistantMode.GRAMMAR_FIX)
    private var aiInputSource: AiInputSource = AiInputSource.None
    private val aiResponseCache = LinkedHashMap<String, String>(16, 0.75f, true)
    private val aiConnectionStateFlow = MutableStateFlow<UoaiConnectionState?>(null)
    private val aiStreamedOutputFlow = MutableStateFlow("")
    private val isAiStreamingFlow = MutableStateFlow(false)
    private val aiErrorMessageFlow = MutableStateFlow<String?>(null)
    private var voiceTypingHelper: VoiceTypingHelper? = null
    private val isVoiceTypingActiveFlow = MutableStateFlow(false)
    private val isVoiceListeningFlow = MutableStateFlow(false)
    private val voiceAmplitudeFlow = MutableStateFlow(0f)
    private val voiceStatusTextFlow = MutableStateFlow("")
    private val voiceErrorMessageFlow = MutableStateFlow<String?>(null)

    // Emoji State Flows
    private val emojisFlow = MutableStateFlow<List<String>>(emptyList())
    private val selectedEmojiCategoryFlow = MutableStateFlow(EmojiCategoryType.GENERAL)
    private val isEmojiLoadingFlow = MutableStateFlow(false)
    private val emojiCache = mutableMapOf<String, List<String>>()
    private val systemFontPaint = Paint().apply { typeface = Typeface.DEFAULT }
    private val emojiCompatMetadataVersion = 0

    // Coroutine Scope & Managed Jobs
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    private var autoTextJob: Job? = null
    private var suggestionJob: Job? = null
    private var clipboardJob: Job? = null
    private var aiStreamJob: Job? = null

    // Interop MainKeyboard Instance
    private var mainKeyboardInstance: MainKeyboard? = null
    private val currentKeyboardFlow = MutableStateFlow<ItemMainKeyboard?>(null)
    private var keyConsumer: ((Int, Boolean) -> Boolean)? = null
    private val imeNavBarHeightPxFlow = MutableStateFlow(0)
    private var decorLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null

    // Gesture Glide Typing & Swipe Shortcuts State Flows
    private val isGestureTypingEnabledFlow = MutableStateFlow(false)
    private val isSwipeShortcutsEnabledFlow = MutableStateFlow(false)
    private var lastGestureWord: String? = null

    override fun onCreate() {
        super.onCreate()
        imeLifecycleOwner.onCreate()
        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
    }

    override fun onWindowShown() {
        super.onWindowShown()
        imeLifecycleOwner.onStart()
        imeLifecycleOwner.onResume()
        applySoundAndHapticSettings()
        setupTheme()
        setupFeatureKeyboard()
        isNumberRowEnabledFlow.value = keyboardUtil.isNumberRowEnabled()
        oneHandedModeFlow.value = keyboardUtil.getOneHandedMode()
        isDynamicThemeEnabledFlow.value = keyboardUtil.isDynamicThemeEnabled()
        isSplitModeEnabledFlow.value = keyboardUtil.isSplitModeEnabled()
        activeLanguageFlow.value = keyboardUtil.getActiveLanguage()
        isGestureTypingEnabledFlow.value = keyboardUtil.isGestureTypingEnabled()
        isSwipeShortcutsEnabledFlow.value = keyboardUtil.isGestureSwipeShortcutsEnabled()

        val currentHeightScale = keyboardUtil.getHeightScale()
        heightScaleFlow.value = currentHeightScale
        val targetXml = getKeyboardLayoutXML()
        if (keyboardMode == KEYBOARD_LETTERS && (targetXml != loadedLettersXml || currentHeightScale != loadedHeightScale)) {
            loadedLettersXml = targetXml
            loadedHeightScale = currentHeightScale
            val editorInfo = currentInputEditorInfo
            val forceAscii = ((editorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_FORCE_ASCII) != 0
            val xmlToLoad = if (forceAscii) getAsciiKeyboardLayoutXML() else targetXml
            keyboard = ItemMainKeyboard(this, xmlToLoad, enterKeyType, getHeightMultiplier()).apply {
                configureForInputType(editorInfo?.inputType ?: 0)
            }
            initialSetupKeyboard()
            updateShiftKeyState()
        }

        if (isDeviceUnlocked()) {
            loadAutoText()
            val isClipboardActive = keyboardUtil.isClipboardEnabled()
            if (isClipboardActive) {
                loadClipboardItems()
                try {
                    clipboardManager?.addPrimaryClipChangedListener(clipChangedListener)
                } catch (_: Exception) {}
                checkAndCaptureClipboard()
            } else {
                recentClipFlow.value = null
                clipboardItemsFlow.value = emptyList()
                try {
                    clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
                } catch (_: Exception) {}
            }
        } else {
            autoTextListFlow.value = emptyList()
            recentClipFlow.value = null
            clipboardItemsFlow.value = emptyList()
        }

        val alwaysShowId = keyboardUtil.getAlwaysShowFeature()
        alwaysShowFeatureFlow.value = alwaysShowId

        val activeFeatures = keyboardUtil.menuKeyboard()
        val defaultFeature = if (!alwaysShowId.isNullOrEmpty()) {
            activeFeatures.firstOrNull { it.id == alwaysShowId }
        } else null

        if (defaultFeature != null) {
            handleFeatureClick(defaultFeature)
        } else {
            showMainKeyboard()
        }

        val info = currentInputEditorInfo
        val hasEditableImeField = info != null &&
            info.inputType != android.text.InputType.TYPE_NULL &&
            !KeyboardPrivacyHelper.isIncognitoOrPassword(info) &&
            currentInputConnection != null
        voiceTargetBridge.registerImeBridge(imeVoiceBridge, hasEditableImeField)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        stopVoiceTyping()
        voiceTargetBridge.registerImeBridge(null, false)
        imeLifecycleOwner.onPause()
        imeLifecycleOwner.onStop()
        autoTextJob?.cancel()
        suggestionJob?.cancel()
        clipboardJob?.cancel()
        stopAiStreaming()
        try {
            clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
        } catch (_: Exception) {}
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val editorInfo = currentInputEditorInfo
        val targetXml = when (keyboardMode) {
            KEYBOARD_NUMBER -> com.frogobox.libkeyboard.R.xml.keys_number
            KEYBOARD_PHONE -> com.frogobox.libkeyboard.R.xml.keys_phone
            KEYBOARD_SYMBOLS -> com.frogobox.libkeyboard.R.xml.keys_symbols
            KEYBOARD_SYMBOLS_SHIFT -> com.frogobox.libkeyboard.R.xml.keys_symbols_shift
            else -> {
                val forceAscii = ((editorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_FORCE_ASCII) != 0
                if (forceAscii) getAsciiKeyboardLayoutXML() else getKeyboardLayoutXML()
            }
        }
        val prevShift = keyboard?.mShiftState ?: ItemMainKeyboard.SHIFT_OFF
        keyboard = ItemMainKeyboard(this, targetXml, enterKeyType, getHeightMultiplier()).apply {
            configureForInputType(editorInfo?.inputType ?: 0)
            mShiftState = prevShift
        }
        initialSetupKeyboard()
        updateShiftKeyState()
        window?.window?.decorView?.let { decor ->
            val navH = findImeNavigationBarFrameHeight(decor)
            if (imeNavBarHeightPxFlow.value != navH) {
                imeNavBarHeightPxFlow.value = navH
            }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun getHeightMultiplier(): Float {
        return com.frogobox.appkeyboard.util.KeyboardHeightHelper.HeightScale.fromString(
            keyboardUtil.getHeightScale()
        ).scaleFactor
    }

    override fun shouldAllowDoubleSpacePeriod(): Boolean {
        return super.shouldAllowDoubleSpacePeriod() &&
            !isIncognitoModeFlow.value &&
            keyboardUtil.isSmartPunctuationEnabled()
    }

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val localeTag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            newSubtype?.languageTag?.ifBlank { newSubtype.locale } ?: newSubtype?.locale
        } else {
            @Suppress("DEPRECATION")
            newSubtype?.locale
        } ?: return
        val xmlRes = keyboardUtil.resolveLayoutXmlForLocale(localeTag) ?: return
        if (xmlRes != keyboardUtil.getKeyboardLayoutXml()) {
            keyboardUtil.setKeyboardLayoutXml(xmlRes)
            loadedLettersXml = xmlRes
            if (keyboardMode == KEYBOARD_LETTERS) {
                val editorInfo = currentInputEditorInfo
                val forceAscii = ((editorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_FORCE_ASCII) != 0
                val target = if (forceAscii) getAsciiKeyboardLayoutXML() else xmlRes
                keyboard = ItemMainKeyboard(this, target, enterKeyType, getHeightMultiplier()).apply {
                    configureForInputType(editorInfo?.inputType ?: 0)
                }
                initialSetupKeyboard()
                updateShiftKeyState()
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        if (!restarting) {
            resetTransientInputState()
        }
        loadedLettersXml = getKeyboardLayoutXML()
        loadedHeightScale = keyboardUtil.getHeightScale()
        super.onStartInput(attribute, restarting)
        updateFieldRestrictions(attribute)
        if ((attribute == null || attribute.inputType == android.text.InputType.TYPE_NULL) && isInputViewShown) {
            requestHideSelf(0)
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) {
            resetTransientInputState()
        }
        updateFieldRestrictions(info)
        val hasEditableImeField = info != null &&
            info.inputType != android.text.InputType.TYPE_NULL &&
            !KeyboardPrivacyHelper.isIncognitoOrPassword(info)
        voiceTargetBridge.registerImeBridge(imeVoiceBridge, hasEditableImeField)
        isFloatingModeFlow.value = keyboardUtil.isFloatingModeEnabled()
        heightScaleFlow.value = keyboardUtil.getHeightScale()
        bottomChinOffsetFlow.value = keyboardUtil.getBottomChinOffset()
        enterKeyType = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION or EditorInfo.IME_FLAG_NO_ENTER_ACTION) ?: 0
        keyboard?.mEnterKeyType = enterKeyType
        val enterResourceId = when (enterKeyType) {
            EditorInfo.IME_ACTION_SEARCH -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_search
            EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_GO -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_arrow_right
            EditorInfo.IME_ACTION_PREVIOUS -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_arrow_left
            EditorInfo.IME_ACTION_SEND -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_send
            EditorInfo.IME_ACTION_DONE -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_done
            else -> com.frogobox.libkeyboard.R.drawable.ic_keyboard_enter
        }
        keyboard?.mKeys?.firstOrNull { it.code == ItemMainKeyboard.KEYCODE_ENTER }?.let { enterKey ->
            enterKey.icon = androidx.core.content.res.ResourcesCompat.getDrawable(resources, enterResourceId, theme)
            invalidateAllKeys()
        }
        if (isDeviceUnlocked() && keyboardUtil.isClipboardEnabled()) {
            checkAndCaptureClipboard()
            if (recentClipFlow.value == null) {
                serviceScope.launch {
                    kotlinx.coroutines.delay(160L)
                    checkAndCaptureClipboard()
                }
            }
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        resetTransientInputState()
        inlineSuggestionViewsFlow.value = emptyList()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        resetTransientInputState()
        isIncognitoModeFlow.value = false
        inlineSuggestionViewsFlow.value = emptyList()
        stopVoiceTyping()
        voiceTargetBridge.registerImeBridge(null, false)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        return runCatching {
            val density = resources.displayMetrics.density
            val minWidth = (48 * density).toInt()
            val maxWidth = (280 * density).toInt()
            val minHeight = (32 * density).toInt()
            val maxHeight = (44 * density).toInt()
            val spec = InlinePresentationSpec.Builder(
                Size(minWidth, minHeight),
                Size(maxWidth, maxHeight)
            ).setStyle(Bundle.EMPTY).build()
            InlineSuggestionsRequest.Builder(listOf(spec))
                .setMaxSuggestionCount(5)
                .build()
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            inlineSuggestionViewsFlow.value = emptyList()
            return true
        }
        val density = resources.displayMetrics.density
        val size = Size((140 * density).toInt(), (40 * density).toInt())
        val executor = ContextCompat.getMainExecutor(this)
        val collected = mutableListOf<View>()
        val total = suggestions.size
        var completed = 0
        suggestions.forEach { inlineSuggestion ->
            runCatching {
                inlineSuggestion.inflate(this, size, executor) { inflatedView ->
                    if (inflatedView != null) {
                        collected.add(inflatedView)
                    }
                    completed++
                    if (completed >= total) {
                        inlineSuggestionViewsFlow.value = collected.toList()
                    }
                }
            }.onFailure {
                completed++
                if (completed >= total) {
                    inlineSuggestionViewsFlow.value = collected.toList()
                }
            }
        }
        return true
    }

    private fun resetTransientInputState() {
        suggestionJob?.cancel()
        suggestionResultFlow.value = SuggestionResult.EMPTY
        isSuggestionVisibleFlow.value = false
        textExpansionMatchFlow.value = null
        mathCalculationResultFlow.value = null
        lastAutoCorrection = null
        lastGestureWord = null
        isSelectionModeFlow.value = false
        selectionAnchor = -1
        undoStack.clear()
        redoStack.clear()
        hangulComposer.reset()
        romajiKanaEngine.reset()
        pinyinEngine.reset()
    }

    private fun updateFieldRestrictions(info: EditorInfo?) {
        val isIncognito = KeyboardPrivacyHelper.isIncognitoOrPassword(info)
        val disablePredictions = KeyboardPrivacyHelper.shouldDisablePredictions(info)
        val disableAi = KeyboardPrivacyHelper.shouldDisableAiAssistant(info)

        isIncognitoModeFlow.value = isIncognito
        isPredictionSuppressedFlow.value = disablePredictions
        isAiDisabledForFieldFlow.value = disableAi

        val disabled = mutableSetOf<String>()
        if (disablePredictions) {
            disabled.add(KeyboardFeatureType.SUGGESTION.id)
            suggestionJob?.cancel()
            suggestionResultFlow.value = SuggestionResult.EMPTY
            isSuggestionVisibleFlow.value = false
            textExpansionMatchFlow.value = null
            mathCalculationResultFlow.value = null
        }
        if (disableAi) {
            disabled.add(KeyboardFeatureType.AI_ASSISTANT.id)
            if (activePanelStateFlow.value == KeyboardPanelState.AI_ASSISTANT) {
                showMainKeyboard()
            }
        }
        disabledFeatureIdsFlow.value = disabled

        if (isIncognito) {
            recentClipFlow.value = null
        }

        acceptsGifFlow.value = com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.isMimeTypeSupported(info, "image/gif")
        acceptsStickerFlow.value = com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.isMimeTypeSupported(info, "image/webp") ||
            com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.isMimeTypeSupported(info, "image/png")
    }

    override fun onDestroy() {
        voiceTypingHelper?.destroy()
        voiceTypingHelper = null
        voiceTargetBridge.registerImeBridge(null, false)
        super.onDestroy()
        autoTextJob?.cancel()
        suggestionJob?.cancel()
        clipboardJob?.cancel()
        stopAiStreaming()
        try {
            clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
        } catch (_: Exception) {}
        decorLayoutListener?.let { listener ->
            window?.window?.decorView?.viewTreeObserver?.let { vto ->
                if (vto.isAlive) {
                    vto.removeOnGlobalLayoutListener(listener)
                }
            }
        }
        decorLayoutListener = null
        serviceJob.cancelChildren()
        imeLifecycleOwner.onDestroy()
        mainKeyboardInstance = null
        emojiCache.clear()
        MechanicalSoundManager.getInstance(this).release()
    }

    override fun onCreateInputView(): View {
        window?.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        setupBinding()
        initCurrentInputConnection()
        initView()

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setViewTreeLifecycleOwner(imeLifecycleOwner)
            setViewTreeViewModelStoreOwner(imeLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(imeLifecycleOwner)
            setContent {
                FrogoKeyboardTheme {
                    val activePanel by activePanelStateFlow.collectAsState()
                    val themeType by themeTypeFlow.collectAsState()
                    val themeBg by themeBackgroundResFlow.collectAsState()
                    val features by featuresFlow.collectAsState()
                    val isSuggestionVisible by isSuggestionVisibleFlow.collectAsState()
                    val suggestionResult by suggestionResultFlow.collectAsState()
                    val currentKeyboard by currentKeyboardFlow.collectAsState()

                    val autoTextList by autoTextListFlow.collectAsState()

                    val emojis by emojisFlow.collectAsState()
                    val selectedEmojiCategory by selectedEmojiCategoryFlow.collectAsState()
                    val isEmojiLoading by isEmojiLoadingFlow.collectAsState()

                    val clipboardItems by clipboardItemsFlow.collectAsState()
                    val recentClip by recentClipFlow.collectAsState()
                    val isSelectionMode by isSelectionModeFlow.collectAsState()
                    val alwaysShowFeature by alwaysShowFeatureFlow.collectAsState()
                    val isIncognitoMode by isIncognitoModeFlow.collectAsState()
                    val isNumberRowEnabled by isNumberRowEnabledFlow.collectAsState()
                    val currentOneHandedMode by oneHandedModeFlow.collectAsState()
                    val isDynamicTheming by isDynamicThemeEnabledFlow.collectAsState()

                    val aiInitialText by aiAssistantInitialTextFlow.collectAsState()
                    val aiSourceLabel by aiAssistantSourceLabelFlow.collectAsState()
                    val aiSelectedMode by aiSelectedModeFlow.collectAsState()
                    val aiConnectionState by aiConnectionStateFlow.collectAsState()
                    val aiStreamedOutput by aiStreamedOutputFlow.collectAsState()
                    val isAiStreaming by isAiStreamingFlow.collectAsState()
                    val aiErrorMessage by aiErrorMessageFlow.collectAsState()
                    val isVoiceActive by isVoiceTypingActiveFlow.collectAsState()
                    val isVoiceListening by isVoiceListeningFlow.collectAsState()
                    val voiceAmplitude by voiceAmplitudeFlow.collectAsState()
                    val voiceStatusText by voiceStatusTextFlow.collectAsState()
                    val voiceErrorMessage by voiceErrorMessageFlow.collectAsState()

                    val isSplitMode by isSplitModeEnabledFlow.collectAsState()
                    val activeLanguage by activeLanguageFlow.collectAsState()
                    val textExpansionMatch by textExpansionMatchFlow.collectAsState()
                    val mathResult by mathCalculationResultFlow.collectAsState()
                    val isFloating by isFloatingModeFlow.collectAsState()
                    val chinOffset by bottomChinOffsetFlow.collectAsState()
                    val hasError by hasImeErrorFlow.collectAsState()
                    val errorMsg by imeErrorMessageFlow.collectAsState()
                    val isGestureTypingEnabled by isGestureTypingEnabledFlow.collectAsState()
                    val isSwipeShortcutsEnabled by isSwipeShortcutsEnabledFlow.collectAsState()
                    val isPredictionSuppressed by isPredictionSuppressedFlow.collectAsState()
                    val disabledFeatureIds by disabledFeatureIdsFlow.collectAsState()
                    val inlineSuggestionViews by inlineSuggestionViewsFlow.collectAsState()
                    val acceptsGif by acceptsGifFlow.collectAsState()
                    val acceptsSticker by acceptsStickerFlow.collectAsState()
                    val imeNavBarHeightPx by imeNavBarHeightPxFlow.collectAsState()

                    KeyboardImeRootScreen(
                        activePanelState = activePanel,
                        themeType = themeType,
                        themeBackgroundRes = themeBg,
                        features = features,
                        onFeatureClick = { feature -> handleFeatureClick(feature) },
                        isSuggestionVisible = isSuggestionVisible,
                        suggestionResult = suggestionResult,
                        onCandidateSelected = { word, _ -> handleCandidateSelected(word) },
                        isGestureTypingEnabled = isGestureTypingEnabled,
                        isSwipeShortcutsEnabled = isSwipeShortcutsEnabled,
                        onSwitchSuggestionMenu = {
                            isSuggestionVisibleFlow.value = false
                        },
                        onCloseSuggestion = {
                            suggestionResultFlow.value = SuggestionResult.EMPTY
                            isSuggestionVisibleFlow.value = false
                            recentClipFlow.value = null
                        },
                        currentKeyboard = currentKeyboard,
                        onKeyboardActionListener = this@KeyboardIME,
                        onMainKeyboardInit = { view ->
                            mainKeyboardInstance = view
                            view.isGestureTypingEnabled = keyboardUtil.isGestureTypingEnabled()
                            view.isSwipeShortcutsEnabled = keyboardUtil.isGestureSwipeShortcutsEnabled()
                            currentKeyboard?.let { view.setKeyboard(it) }
                        },
                        autoTextList = autoTextList,
                        onManageAutoText = {
                            val intent = Intent(this@KeyboardIME, AutoTextActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                            startActivity(intent)
                        },
                        emojis = emojis,
                        selectedEmojiCategory = selectedEmojiCategory,
                        emojiCategories = getEmojiCategory(),
                        isEmojiLoading = isEmojiLoading,
                        onSelectEmojiCategory = { cat ->
                            selectedEmojiCategoryFlow.value = cat
                            loadEmojis(cat.path)
                        },
                        onEmojiClicked = { emoji ->
                            getActiveInputConnection()?.commitText(emoji, 1)
                            recordRecentEmoji(emoji)
                            this@KeyboardIME.onActionUp()
                        },
                        onCommitText = { text ->
                            getActiveInputConnection()?.commitText(text, 1)
                        },
                        onBackToMain = {
                            showMainKeyboard()
                        },
                        onRegisterKeyConsumer = { consumer ->
                            keyConsumer = consumer
                        },
                        clipboardItems = clipboardItems,
                        onTogglePinClipboardItem = { id ->
                            serviceScope.launch { clipboardRepository.togglePin(id) }
                        },
                        onDeleteClipboardItem = { id ->
                            serviceScope.launch { clipboardRepository.deleteClip(id) }
                        },
                        onClearClipboardHistory = {
                            serviceScope.launch { clipboardRepository.clearHistory(keepPinned = true) }
                        },
                        recentClip = recentClip,
                        onQuickPaste = { text ->
                            getActiveInputConnection()?.commitText(text, 1)
                            recentClipFlow.value = null
                        },
                        isSelectionMode = isSelectionMode,
                        onTextEditAction = { action ->
                            handleTextEditAction(action)
                        },
                        alwaysShowFeatureId = alwaysShowFeature,
                        onToggleAlwaysShowFeature = { featureId ->
                            handleToggleAlwaysShow(featureId)
                        },
                        onDeleteEmoji = {
                            onKey(ItemMainKeyboard.KEYCODE_DELETE)
                        },
                        isIncognitoMode = isIncognitoMode,
                        isNumberRowEnabled = isNumberRowEnabled,
                        onToggleNumberRow = {
                            val newState = !isNumberRowEnabledFlow.value
                            isNumberRowEnabledFlow.value = newState
                            keyboardUtil.setNumberRowEnabled(newState)
                        },
                        oneHandedMode = currentOneHandedMode,
                        onChangeOneHandedMode = { newMode ->
                            oneHandedModeFlow.value = newMode
                            keyboardUtil.setOneHandedMode(newMode)
                        },
                        isDynamicThemeEnabled = isDynamicTheming,
                        onNumberRowClick = { code ->
                            onKey(code)
                        },
                        aiAssistantInitialText = aiInitialText,
                        aiAssistantSourceLabel = aiSourceLabel,
                        aiInitialMode = aiSelectedMode,
                        onAiModeSelected = { mode ->
                            aiSelectedModeFlow.value = mode
                            keyboardUtil.setLastAiMode(mode.id)
                        },
                        aiConnectionState = aiConnectionState,
                        aiStreamedOutput = aiStreamedOutput,
                        isAiStreaming = isAiStreaming,
                        aiErrorMessage = aiErrorMessage,
                        onTriggerAiTransform = { text, mode, forceRefresh ->
                            triggerUoaiTransform(text, mode, forceRefresh)
                        },
                        onStopAiStreaming = { stopAiStreaming() },
                        onConnectAiProvider = {
                            startActivity(Intent(this@KeyboardIME, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra(MainActivity.EXTRA_OPEN_AI_REGISTRATION, true)
                            })
                        },
                        onOpenAiProvider = {
                            val intent = uoaiProviderClient.openProviderIntent()
                                ?: uoaiProviderClient.openProviderPlayStoreIntent()
                            startActivity(intent)
                        },
                        onInstallAiProvider = {
                            try {
                                startActivity(uoaiProviderClient.openProviderPlayStoreIntent())
                            } catch (_: Exception) {}
                        },
                        onRefreshAiProvider = { refreshUoaiConnection() },
                        onAiApplyText = { transformed, isReplyMode ->
                            applyAiOutputToInput(transformed, isReplyMode)
                        },
                        onAiCopyText = { transformed ->
                            val clip = ClipData.newPlainText("UOAI Assistant", transformed)
                            clipboardManager?.setPrimaryClip(clip)
                            android.widget.Toast.makeText(
                                this@KeyboardIME,
                                "Copied to clipboard",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        isVoiceTypingActive = isVoiceActive,
                        isVoiceListening = isVoiceListening,
                        voiceAmplitude = voiceAmplitude,
                        voiceStatusText = voiceStatusText,
                        voiceErrorMessage = voiceErrorMessage,
                        onStopVoiceTyping = {
                            finishVoiceTyping()
                        },
                        onCloseVoiceTyping = {
                            stopVoiceTyping()
                        },
                        textExpansionMatch = textExpansionMatch,
                        onExpansionSelected = { match ->
                            handleTextExpansionSelected(match)
                        },
                        isSplitModeEnabled = isSplitMode,
                        onToggleSplitMode = {
                            val next = !isSplitModeEnabledFlow.value
                            isSplitModeEnabledFlow.value = next
                            keyboardUtil.setSplitModeEnabled(next)
                        },
                        activeLanguage = activeLanguage,
                        onToggleLanguage = {
                            val nextLang = if (activeLanguageFlow.value == "ID") "EN" else "ID"
                            activeLanguageFlow.value = nextLang
                            keyboardUtil.setActiveLanguage(nextLang)
                        },
                        mathCalculationResult = mathResult,
                        onMathResultSelected = { match ->
                            handleMathResultSelected(match)
                        },
                        isFloatingMode = isFloating,
                        onDockFloatingKeyboard = {
                            keyboardUtil.setFloatingModeEnabled(false)
                            isFloatingModeFlow.value = false
                        },
                        bottomChinOffsetDp = com.frogobox.appkeyboard.util.KeyboardHeightHelper.ChinOffset.fromString(chinOffset).offsetDp,
                        hasImeError = hasError,
                        imeErrorMessage = errorMsg,
                        onResetImeError = {
                            hasImeErrorFlow.value = false
                            imeErrorMessageFlow.value = null
                            activePanelStateFlow.value = KeyboardPanelState.MAIN
                        },
                        disabledFeatureIds = disabledFeatureIds,
                        isPredictionSuppressed = isPredictionSuppressed,
                        inlineSuggestionViews = inlineSuggestionViews,
                        acceptsGif = acceptsGif,
                        acceptsSticker = acceptsSticker,
                        onRichMediaClicked = { asset ->
                            commitBundledRichMedia(asset)
                        },
                        imeNavBarHeightPx = imeNavBarHeightPx
                    )
                }
            }
        }

        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(imeLifecycleOwner)
            decor.setViewTreeViewModelStoreOwner(imeLifecycleOwner)
            decor.setViewTreeSavedStateRegistryOwner(imeLifecycleOwner)
            decorLayoutListener?.let { prev ->
                if (decor.viewTreeObserver.isAlive) {
                    decor.viewTreeObserver.removeOnGlobalLayoutListener(prev)
                }
            }
            val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val navH = findImeNavigationBarFrameHeight(decor)
                if (imeNavBarHeightPxFlow.value != navH) {
                    imeNavBarHeightPxFlow.value = navH
                }
            }
            decorLayoutListener = listener
            decor.viewTreeObserver.addOnGlobalLayoutListener(listener)
            decor.post {
                val navH = findImeNavigationBarFrameHeight(decor)
                if (imeNavBarHeightPxFlow.value != navH) {
                    imeNavBarHeightPxFlow.value = navH
                }
            }
        }

        return composeView
    }

    private fun findImeNavigationBarFrameHeight(root: View): Int {
        if (root.javaClass.simpleName == "NavigationBarFrame" && root.visibility == View.VISIBLE) {
            return root.height
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                val h = findImeNavigationBarFrameHeight(root.getChildAt(i))
                if (h > 0) return h
            }
        }
        return 0
    }

    override fun initialSetupKeyboard() {
        applySoundAndHapticSettings()
        currentKeyboardFlow.value = keyboard
        val gestureTyping = keyboardUtil.isGestureTypingEnabled()
        val swipeShortcuts = keyboardUtil.isGestureSwipeShortcutsEnabled()
        isGestureTypingEnabledFlow.value = gestureTyping
        isSwipeShortcutsEnabledFlow.value = swipeShortcuts
        mainKeyboardInstance?.let { view ->
            view.isGestureTypingEnabled = gestureTyping
            view.isSwipeShortcutsEnabled = swipeShortcuts
            keyboard?.let { view.setKeyboard(it) }
        }
    }

    override fun invalidateAllKeys() {
        mainKeyboardInstance?.invalidateAllKeys()
    }

    override fun showMainKeyboard() {
        keyConsumer = null
        activePanelStateFlow.value = KeyboardPanelState.MAIN
        isSuggestionVisibleFlow.value = false
        suggestionResultFlow.value = SuggestionResult.EMPTY
    }

    override fun hideMainKeyboard() {
        // Managed declaratively via activePanelStateFlow transitions
    }

    override fun showOnlyKeyboard() {
        activePanelStateFlow.value = KeyboardPanelState.MAIN
    }

    override fun hideOnlyKeyboard() {
        // Declarative state management
    }

    override fun runEmojiBoard() {
        activePanelStateFlow.value = KeyboardPanelState.EMOJI
        openEmojiPalette()
    }

    override fun setupTheme() {
        val background = pref.getPrefInt(
            KeyboardUtil.KEYBOARD_COLOR,
            R.color.color_bg_keyboard_default
        )

        val typeString = pref.getPrefString(
            KeyboardUtil.KEYBOARD_COLOR_TYPE,
            ThemeType.COLOR.name
        )

        val backgroundType = runCatching {
            ThemeType.valueOf(typeString)
        }.getOrDefault(ThemeType.COLOR)

        themeTypeFlow.value = backgroundType
        themeBackgroundResFlow.value = background

        val isDark = if (backgroundType == ThemeType.IMAGE) {
            true
        } else {
            try {
                val colorInt = ContextCompat.getColor(this, background)
                ColorUtils.calculateLuminance(colorInt) < 0.45
            } catch (_: Exception) {
                false
            }
        }
        val textColor = if (isDark) android.graphics.Color.WHITE else "#0F172A".toColorInt()
        mainKeyboardInstance?.setKeyboardTheme(
            textColor = textColor,
            actionTextColor = textColor,
            isDark = isDark
        )
    }

    override fun setupFeatureKeyboard() {
        featuresFlow.value = keyboardUtil.menuKeyboard()
    }

    override fun invalidateKeyboard() {
        setupTheme()
        setupFeatureKeyboard()
        loadAutoText()
        if (!keyboardUtil.isClipboardEnabled()) {
            recentClipFlow.value = null
            clipboardItemsFlow.value = emptyList()
            try {
                clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
            } catch (_: Exception) {}
        }
        alwaysShowFeatureFlow.value = keyboardUtil.getAlwaysShowFeature()
    }

    override fun initView() {
        suggestionEngine.loadDictionaryFromAsset(this)
        com.frogobox.libkeyboard.util.GestureTypingHelper.addVocabulary(suggestionEngine.getAllWords())
        setupTheme()
        setupFeatureKeyboard()
        if (isDeviceUnlocked()) {
            loadAutoText()
        }
        openEmojiPalette()
    }

    private fun isDeviceUnlocked(): Boolean {
        return DirectBootSafePreferenceDelegates.isUserUnlocked(this)
    }

    private fun activeCjkLayout(): Int? {
        if (keyboardMode != KEYBOARD_LETTERS) return null
        val forceAscii = ((currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_FORCE_ASCII) != 0
        if (forceAscii) return null
        val xml = getKeyboardLayoutXML()
        return when (xml) {
            com.frogobox.libkeyboard.R.xml.keys_letters_korean,
            com.frogobox.libkeyboard.R.xml.keys_letters_japanese,
            com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> xml
            else -> null
        }
    }

    private fun updateCjkSuggestionStrip(candidates: List<String>) {
        if (isPredictionSuppressedFlow.value || candidates.isEmpty()) {
            suggestionResultFlow.value = SuggestionResult.EMPTY
            isSuggestionVisibleFlow.value = false
            return
        }
        suggestionResultFlow.value = SuggestionResult(
            userWord = candidates.getOrNull(0) ?: "",
            predictedWord = candidates.getOrNull(1) ?: candidates.getOrNull(0) ?: "",
            autoCorrectWord = candidates.getOrNull(2) ?: ""
        )
        isSuggestionVisibleFlow.value = true
    }

    // Auto-Correction State & Single-Tap Undo (Gboard Parity)
    private data class AutoCorrectionRecord(
        val original: String,
        val replacement: String,
        val timestamp: Long
    )
    private var lastAutoCorrection: AutoCorrectionRecord? = null

    override fun onText(text: String) {
        val ic = getActiveInputConnection()
        hangulComposer.commit(ic)
        if (romajiKanaEngine.isComposing()) {
            romajiKanaEngine.commit(ic)
            updateCjkSuggestionStrip(emptyList())
        }
        if (pinyinEngine.isComposing()) {
            pinyinEngine.commitTopCandidate(ic)
            updateCjkSuggestionStrip(emptyList())
        }
        super.onText(text)
    }

    override fun onKey(code: Int) {
        val kb = keyboard
        val isShifted = kb != null && kb.mShiftState > ItemMainKeyboard.SHIFT_OFF
        if (keyConsumer?.invoke(code, isShifted) == true) {
            if (kb?.mShiftState == ItemMainKeyboard.SHIFT_ON_ONE_CHAR) {
                kb.mShiftState = ItemMainKeyboard.SHIFT_OFF
                invalidateAllKeys()
            }
            return
        }

        val ic = getActiveInputConnection() ?: return

        val cjkLayout = activeCjkLayout()
        if (cjkLayout != null) {
            when (code) {
                ItemMainKeyboard.KEYCODE_DELETE -> {
                    val handled = when (cjkLayout) {
                        com.frogobox.libkeyboard.R.xml.keys_letters_korean -> hangulComposer.handleBackspace(ic)
                        com.frogobox.libkeyboard.R.xml.keys_letters_japanese -> {
                            val res = romajiKanaEngine.handleBackspace(ic)
                            if (res) updateCjkSuggestionStrip(romajiKanaEngine.getCandidates())
                            res
                        }
                        com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> {
                            val res = pinyinEngine.handleBackspace(ic)
                            if (res) updateCjkSuggestionStrip(pinyinEngine.getCandidates())
                            res
                        }
                        else -> false
                    }
                    if (handled) {
                        lastAutoCorrection = null
                        lastGestureWord = null
                        return
                    }
                }
                ItemMainKeyboard.KEYCODE_SPACE -> {
                    when (cjkLayout) {
                        com.frogobox.libkeyboard.R.xml.keys_letters_korean -> {
                            if (hangulComposer.isComposing()) {
                                hangulComposer.commit(ic)
                            }
                            ic.commitText(" ", 1)
                            updateShiftKeyState()
                            return
                        }
                        com.frogobox.libkeyboard.R.xml.keys_letters_japanese -> {
                            if (romajiKanaEngine.isComposing()) {
                                val top = romajiKanaEngine.getCandidates().firstOrNull()
                                if (top != null) {
                                    romajiKanaEngine.commitCandidate(top, ic)
                                } else {
                                    romajiKanaEngine.commit(ic)
                                }
                                updateCjkSuggestionStrip(emptyList())
                                return
                            }
                            ic.commitText(" ", 1)
                            return
                        }
                        com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> {
                            if (pinyinEngine.isComposing()) {
                                pinyinEngine.commitTopCandidate(ic)
                                updateCjkSuggestionStrip(emptyList())
                                return
                            }
                            ic.commitText(" ", 1)
                            return
                        }
                    }
                }
                ItemMainKeyboard.KEYCODE_ENTER -> {
                    when (cjkLayout) {
                        com.frogobox.libkeyboard.R.xml.keys_letters_korean -> hangulComposer.commit(ic)
                        com.frogobox.libkeyboard.R.xml.keys_letters_japanese -> {
                            if (romajiKanaEngine.isComposing()) {
                                romajiKanaEngine.commit(ic)
                                updateCjkSuggestionStrip(emptyList())
                                return
                            }
                        }
                        com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> {
                            if (pinyinEngine.isComposing()) {
                                pinyinEngine.commitTopCandidate(ic)
                                updateCjkSuggestionStrip(emptyList())
                                return
                            }
                        }
                    }
                }
                else -> {
                    if (code > 0) {
                        val ch = code.toChar()
                        val handled = when (cjkLayout) {
                            com.frogobox.libkeyboard.R.xml.keys_letters_korean -> hangulComposer.processChar(ch, isShifted, ic)
                            com.frogobox.libkeyboard.R.xml.keys_letters_japanese -> {
                                val consumed = romajiKanaEngine.processChar(ch, ic)
                                updateCjkSuggestionStrip(if (consumed) romajiKanaEngine.getCandidates() else emptyList())
                                consumed
                            }
                            com.frogobox.libkeyboard.R.xml.keys_letters_chinese -> {
                                val consumed = pinyinEngine.processChar(ch, ic)
                                updateCjkSuggestionStrip(if (consumed) pinyinEngine.getCandidates() else emptyList())
                                consumed
                            }
                            else -> false
                        }
                        if (handled) {
                            if (kb?.mShiftState == ItemMainKeyboard.SHIFT_ON_ONE_CHAR) {
                                kb.mShiftState = ItemMainKeyboard.SHIFT_OFF
                                invalidateAllKeys()
                            }
                            return
                        }
                    } else if (code != ItemMainKeyboard.KEYCODE_SHIFT) {
                        hangulComposer.commit(ic)
                        if (romajiKanaEngine.isComposing()) {
                            romajiKanaEngine.commit(ic)
                            updateCjkSuggestionStrip(emptyList())
                        }
                        if (pinyinEngine.isComposing()) {
                            pinyinEngine.commitTopCandidate(ic)
                            updateCjkSuggestionStrip(emptyList())
                        }
                    }
                }
            }
        }

        val editorInfo = currentInputEditorInfo
        val inputType = editorInfo?.inputType ?: 0
        val inputClass = inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
        val isEmailOrUri = inputClass == android.text.InputType.TYPE_CLASS_TEXT && (
            variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_URI
        )
        val isPredictionSuppressed = isIncognitoModeFlow.value ||
            isPredictionSuppressedFlow.value ||
            KeyboardPrivacyHelper.shouldDisablePredictions(editorInfo)

        // 0. Single-Tap Backspace Undo for Gesture Glide Typing (Gboard Parity)
        if (code == ItemMainKeyboard.KEYCODE_DELETE) {
            val gestureWord = lastGestureWord
            if (gestureWord != null) {
                val expectedWithSpace = "$gestureWord "
                val textBefore = ic.getTextBeforeCursor(expectedWithSpace.length, 0)?.toString() ?: ""
                if (textBefore == expectedWithSpace) {
                    ic.deleteSurroundingText(expectedWithSpace.length, 0)
                    lastGestureWord = null
                    suggestionResultFlow.value = SuggestionResult.EMPTY
                    isSuggestionVisibleFlow.value = false
                    return
                } else if (textBefore.endsWith(gestureWord)) {
                    ic.deleteSurroundingText(gestureWord.length, 0)
                    lastGestureWord = null
                    suggestionResultFlow.value = SuggestionResult.EMPTY
                    isSuggestionVisibleFlow.value = false
                    return
                }
                lastGestureWord = null
            }
        }

        // 1. Single-Tap Backspace Undo for Auto-Correction (Gboard Parity)
        if (code == ItemMainKeyboard.KEYCODE_DELETE) {
            val record = lastAutoCorrection
            if (record != null) {
                val expectedSuffix = "${record.replacement} "
                val textBefore = ic.getTextBeforeCursor(expectedSuffix.length, 0)?.toString()
                if (textBefore == expectedSuffix) {
                    ic.deleteSurroundingText(expectedSuffix.length, 0)
                    ic.commitText(record.original, 1)
                    lastAutoCorrection = null
                    if (keyboardUtil.isSuggestionEnabled() && !isPredictionSuppressed) {
                        val forceAllCaps = ((inputType and android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) ||
                            (kb?.mShiftState == ItemMainKeyboard.SHIFT_ON_PERMANENT)
                        suggestionJob?.cancel()
                        suggestionJob = serviceScope.launch(Dispatchers.Default) {
                            val suggestions = suggestionEngine.getSuggestions(record.original, forceAllCaps = forceAllCaps)
                            withContext(Dispatchers.Main) {
                                suggestionResultFlow.value = suggestions
                                isSuggestionVisibleFlow.value = true
                            }
                        }
                    }
                    return
                }
            }
            lastAutoCorrection = null
        }

        // 2. Spacebar Auto-Correction & Smart Punctuation (Double-Space Period)
        if (code == ItemMainKeyboard.KEYCODE_SPACE) {
            val isSensitiveOrNumeric = isPredictionSuppressed || isEmailOrUri

            // Smart Punctuation: Double-Space Period
            if (keyboardUtil.isSmartPunctuationEnabled() && !isSensitiveOrNumeric) {
                val textBefore = ic.getTextBeforeCursor(3, 0)
                val doubleSpaceResult = com.frogobox.appkeyboard.util.SmartPunctuationHelper.checkDoubleSpacePeriod(
                    lastSpaceTime = lastSpacePressTS,
                    currentTime = System.currentTimeMillis(),
                    textBeforeCursor = textBefore
                )
                if (doubleSpaceResult.isHandled) {
                    ic.deleteSurroundingText(doubleSpaceResult.textToDeleteLength, 0)
                    ic.commitText(doubleSpaceResult.replacementText, 1)
                    lastSpacePressTS = 0L
                    if (doubleSpaceResult.shouldAutoShift && kb != null && kb.mShiftState == ItemMainKeyboard.SHIFT_OFF) {
                        kb.mShiftState = ItemMainKeyboard.SHIFT_ON_ONE_CHAR
                        invalidateAllKeys()
                    }
                    updateShiftKeyState()
                    return
                }
            }

            val wordBefore = getWordBeforeCursor(ic)
            if (keyboardUtil.isUserDictionaryLearningEnabled() && !isSensitiveOrNumeric && wordBefore.isNotEmpty()) {
                com.frogobox.appkeyboard.util.UserDictionaryHelper.learnWord(
                    this@KeyboardIME,
                    wordBefore,
                    isIncognito = isIncognitoModeFlow.value,
                    isPassword = isSensitiveOrNumeric
                )
            }

            if (keyboardUtil.isSuggestionEnabled() && !isSensitiveOrNumeric && wordBefore.length >= 2) {
                val replacement = suggestionEngine.getAutoCorrectReplacement(wordBefore)
                if (replacement != null && !replacement.equals(wordBefore, ignoreCase = true)) {
                    ic.deleteSurroundingText(wordBefore.length, 0)
                    ic.commitText("$replacement ", 1)
                    lastAutoCorrection = AutoCorrectionRecord(wordBefore, replacement, System.currentTimeMillis())
                    suggestionResultFlow.value = SuggestionResult.EMPTY
                    textExpansionMatchFlow.value = null
                    isSuggestionVisibleFlow.value = false
                    updateShiftKeyState()
                    return
                }
            }
            lastAutoCorrection = null
        } else if (code != ItemMainKeyboard.KEYCODE_DELETE) {
            lastAutoCorrection = null
            lastGestureWord = null
        }

        val currentBeforeCursor = ic.getTextBeforeCursor(80, 0)?.toString().orEmpty()
        if (currentBeforeCursor.isNotEmpty() && code != ItemMainKeyboard.KEYCODE_SHIFT) {
            undoStack.add(currentBeforeCursor)
            if (undoStack.size > 25) undoStack.removeAt(0)
            redoStack.clear()
        }

        onKeyExt(code, ic)

        // Auto-Capitalization after sentence boundary
        if (keyboardUtil.isSmartPunctuationEnabled() &&
            KeyboardPrivacyHelper.isAutoCapitalizationAllowed(currentInputEditorInfo) &&
            kb != null && kb.mShiftState == ItemMainKeyboard.SHIFT_OFF) {
            val textBefore = ic.getTextBeforeCursor(20, 0)
            if (com.frogobox.appkeyboard.util.SmartPunctuationHelper.shouldAutoCapitalize(textBefore)) {
                kb.mShiftState = ItemMainKeyboard.SHIFT_ON_ONE_CHAR
                invalidateAllKeys()
            }
        }

        if (keyboardUtil.isSuggestionEnabled() && !isPredictionSuppressed) {
            // Check Smart Math Calculator
            if (keyboardUtil.isSmartCalculatorEnabled()) {
                val textBeforeCursor = ic.getTextBeforeCursor(40, 0)?.toString()
                val mathResult = com.frogobox.appkeyboard.util.SmartCalculatorHelper.evaluateMath(textBeforeCursor)
                mathCalculationResultFlow.value = mathResult
            } else {
                mathCalculationResultFlow.value = null
            }

            val word = getWordBeforeCursor(ic)
            if (word.isNotEmpty()) {
                val expansion = com.frogobox.appkeyboard.util.InlineTextExpanderHelper.findExpansion(word, autoTextListFlow.value)
                textExpansionMatchFlow.value = expansion

                val forceAllCaps = ((inputType and android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) ||
                    (kb?.mShiftState == ItemMainKeyboard.SHIFT_ON_PERMANENT)

                suggestionJob?.cancel()
                suggestionJob = serviceScope.launch(Dispatchers.Default) {
                    val baseSuggestions = suggestionEngine.getSuggestions(word, forceAllCaps = forceAllCaps)
                    val rawUserSuggestions = if (keyboardUtil.isUserDictionaryLearningEnabled()) {
                        com.frogobox.appkeyboard.util.UserDictionaryHelper.getSuggestions(this@KeyboardIME, word, limit = 2)
                    } else emptyList()
                    val userSuggestions = if (forceAllCaps) {
                        rawUserSuggestions.map { it.uppercase() }
                    } else {
                        rawUserSuggestions
                    }

                    val mergedPredicted = if (userSuggestions.isNotEmpty()) {
                        userSuggestions.first()
                    } else {
                        baseSuggestions.predictedWord
                    }

                    val finalResult = baseSuggestions.copy(predictedWord = mergedPredicted)
                    withContext(Dispatchers.Main) {
                        suggestionResultFlow.value = finalResult
                        isSuggestionVisibleFlow.value = true
                    }
                }
            } else {
                textExpansionMatchFlow.value = null
                suggestionJob?.cancel()
                val isLatinLanguage = activeLanguageFlow.value in setOf("EN", "ID", "ES", "FR", "DE", "IT", "PT", "NL")
                val beforeForNextWord = if (code == ItemMainKeyboard.KEYCODE_SPACE && isLatinLanguage) {
                    ic.getTextBeforeCursor(120, 0)?.toString().orEmpty()
                } else ""
                if (beforeForNextWord.isNotBlank()) {
                    val forceAllCaps = ((inputType and android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) ||
                        (kb?.mShiftState == ItemMainKeyboard.SHIFT_ON_PERMANENT)
                    suggestionJob = serviceScope.launch(Dispatchers.Default) {
                        val nextWords = suggestionEngine.predictNextWords(beforeForNextWord, forceAllCaps = forceAllCaps)
                        withContext(Dispatchers.Main) {
                            if (nextWords.isNotEmpty()) {
                                suggestionResultFlow.value = SuggestionResult(
                                    userWord = nextWords.getOrNull(1) ?: "",
                                    predictedWord = nextWords.getOrNull(0) ?: "",
                                    autoCorrectWord = nextWords.getOrNull(2) ?: ""
                                )
                                isSuggestionVisibleFlow.value = true
                            } else {
                                suggestionResultFlow.value = SuggestionResult.EMPTY
                                isSuggestionVisibleFlow.value = false
                            }
                        }
                    }
                } else {
                    suggestionResultFlow.value = SuggestionResult.EMPTY
                    if (code == ItemMainKeyboard.KEYCODE_SPACE ||
                        code == ItemMainKeyboard.KEYCODE_ENTER ||
                        code == ItemMainKeyboard.KEYCODE_DELETE) {
                        isSuggestionVisibleFlow.value = false
                    }
                }
            }
        } else {
            suggestionJob?.cancel()
            suggestionResultFlow.value = SuggestionResult.EMPTY
            isSuggestionVisibleFlow.value = false
            textExpansionMatchFlow.value = null
            mathCalculationResultFlow.value = null
        }
    }

    override fun deleteWordsBeforeCursor(count: Int) {
        val ic = getActiveInputConnection() ?: return
        if (count <= 0) return
        val textBefore = ic.getTextBeforeCursor(120, 0)?.toString() ?: return
        if (textBefore.isEmpty()) return

        var remainingWords = count
        var deleteLen = 0
        var inWord = false

        for (i in textBefore.length - 1 downTo 0) {
            val ch = textBefore[i]
            if (ch.isWhitespace() || !ch.isLetterOrDigit()) {
                if (inWord) {
                    remainingWords--
                    if (remainingWords <= 0) {
                        deleteLen++
                        break
                    }
                    inWord = false
                }
            } else {
                inWord = true
            }
            deleteLen++
        }

        if (deleteLen > 0) {
            ic.deleteSurroundingText(deleteLen, 0)
        }
    }

    override fun onGestureMatch(word: String, suggestions: List<String>) {
        val ic = getActiveInputConnection() ?: return
        val kb = keyboard
        val formattedWord = when (kb?.mShiftState) {
            ItemMainKeyboard.SHIFT_ON_PERMANENT -> word.uppercase()
            ItemMainKeyboard.SHIFT_ON_ONE_CHAR -> {
                keyboard?.setShifted(ItemMainKeyboard.SHIFT_OFF)
                invalidateAllKeys()
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
            else -> word
        }

        ic.commitText("$formattedWord ", 1)
        lastGestureWord = formattedWord

        // Populate alternative candidate suggestions into the suggestion strip
        val isSuppressed = isIncognitoModeFlow.value ||
            isPredictionSuppressedFlow.value ||
            KeyboardPrivacyHelper.shouldDisablePredictions(currentInputEditorInfo)
        if (keyboardUtil.isSuggestionEnabled() && !isSuppressed && suggestions.isNotEmpty()) {
            val primary = suggestions.firstOrNull() ?: word
            val secondary = suggestions.getOrNull(1) ?: ""
            val tertiary = suggestions.getOrNull(2) ?: ""
            suggestionResultFlow.value = SuggestionResult(
                userWord = primary,
                predictedWord = secondary,
                autoCorrectWord = tertiary
            )
            isSuggestionVisibleFlow.value = true
        }

        // Learn the committed word if user dictionary learning is enabled
        if (keyboardUtil.isUserDictionaryLearningEnabled() && !isSuppressed) {
            com.frogobox.appkeyboard.util.UserDictionaryHelper.learnWord(
                this@KeyboardIME,
                word,
                isIncognito = false,
                isPassword = false
            )
            com.frogobox.libkeyboard.util.GestureTypingHelper.registerWord(word)
        }
    }

    override fun onSwipeDown() {
        requestHideSelf(0)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (com.frogobox.appkeyboard.util.HardwareKeyboardHelper.handleHardwareKeyEvent(event, getActiveInputConnection())) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleTextExpansionSelected(match: com.frogobox.appkeyboard.util.InlineTextExpanderHelper.TextExpansionMatch) {
        val ic = getActiveInputConnection() ?: return
        ic.deleteSurroundingText(match.trigger.length, 0)
        ic.commitText("${match.expandedText} ", 1)
        textExpansionMatchFlow.value = null
        suggestionResultFlow.value = SuggestionResult.EMPTY
        isSuggestionVisibleFlow.value = false
        updateShiftKeyState()
    }

    private fun handleMathResultSelected(result: com.frogobox.appkeyboard.util.SmartCalculatorHelper.MathResult) {
        val ic = getActiveInputConnection() ?: return
        ic.deleteSurroundingText(result.expression.length, 0)
        ic.commitText("${result.evaluatedValue} ", 1)
        mathCalculationResultFlow.value = null
        suggestionResultFlow.value = SuggestionResult.EMPTY
        isSuggestionVisibleFlow.value = false
        updateShiftKeyState()
    }

    override fun getKeyboardLayoutXML(): Int {
        return keyboardUtil.getKeyboardLayoutXml()
    }

    override fun EditText.showKeyboardExt() {
        setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                showOnlyKeyboard()
            }
        }
        setOnClickListener {
            showOnlyKeyboard()
        }
    }

    private fun getActiveInputConnection(): InputConnection? {
        return currentInputConnection
    }

    private fun getWordBeforeCursor(ic: InputConnection): String {
        val text = ic.getTextBeforeCursor(40, 0)?.toString() ?: ""
        return text.takeLastWhile { it.isLetterOrDigit() || it == '\'' }
    }

    private fun handleCandidateSelected(selectedWord: String) {
        val ic = getActiveInputConnection() ?: return
        if (romajiKanaEngine.isComposing()) {
            romajiKanaEngine.commitCandidate(selectedWord, ic)
            updateCjkSuggestionStrip(emptyList())
            return
        }
        if (pinyinEngine.isComposing()) {
            pinyinEngine.commitCandidate(selectedWord, ic)
            updateCjkSuggestionStrip(emptyList())
            return
        }
        val gestureWord = lastGestureWord
        if (gestureWord != null) {
            val expectedWithSpace = "$gestureWord "
            val textBefore = ic.getTextBeforeCursor(expectedWithSpace.length, 0)?.toString() ?: ""
            if (textBefore == expectedWithSpace) {
                ic.deleteSurroundingText(expectedWithSpace.length, 0)
            } else if (textBefore.endsWith(gestureWord)) {
                ic.deleteSurroundingText(gestureWord.length, 0)
            } else {
                val currentWord = getWordBeforeCursor(ic)
                if (currentWord.isNotEmpty()) {
                    ic.deleteSurroundingText(currentWord.length, 0)
                }
            }
            lastGestureWord = null
        } else {
            val currentWord = getWordBeforeCursor(ic)
            if (currentWord.isNotEmpty()) {
                ic.deleteSurroundingText(currentWord.length, 0)
            }
        }
        ic.commitText("$selectedWord ", 1)
        suggestionResultFlow.value = SuggestionResult.EMPTY
        isSuggestionVisibleFlow.value = false
    }

    private fun handleFeatureClick(feature: KeyboardFeatureModel) {
        val featureType = KeyboardFeatureType.from(feature.id)
        when (featureType) {
            KeyboardFeatureType.AUTO_TEXT -> {
                if (isDeviceUnlocked()) {
                    loadAutoText()
                }
                activePanelStateFlow.value = KeyboardPanelState.AUTO_TEXT
            }

            KeyboardFeatureType.TEMPLATE_TEXT_GAME,
            KeyboardFeatureType.TEMPLATE_TEXT_APP,
            KeyboardFeatureType.TEMPLATE_TEXT_SALE,
            KeyboardFeatureType.TEMPLATE_TEXT_LOVE,
            KeyboardFeatureType.TEMPLATE_TEXT_GREETING,
                -> {
                KeyboardPanelState.fromFeature(featureType)?.let { panel ->
                    activePanelStateFlow.value = panel
                }
            }

            KeyboardFeatureType.FORM -> {
                activePanelStateFlow.value = KeyboardPanelState.FORM
            }

            KeyboardFeatureType.CLIPBOARD -> {
                if (isDeviceUnlocked()) {
                    loadClipboardItems()
                    checkAndCaptureClipboard()
                }
                activePanelStateFlow.value = KeyboardPanelState.CLIPBOARD
            }

            KeyboardFeatureType.TEXT_EDIT -> {
                activePanelStateFlow.value = KeyboardPanelState.TEXT_EDIT
            }

            KeyboardFeatureType.AI_ASSISTANT -> {
                if (isAiDisabledForFieldFlow.value) {
                    android.widget.Toast.makeText(
                        this,
                        "AI Assistant is disabled for this field",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                val ic = getActiveInputConnection()
                val selectedText = ic?.getSelectedText(0)?.toString().orEmpty()
                val maxChars = com.frogobox.appkeyboard.ai.UoaiPromptEngine.MAX_INPUT_CHARS
                val beforeCursorRaw = ic?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()
                val afterCursorRaw = ic?.getTextAfterCursor(maxChars / 2, 0)?.toString().orEmpty()
                val combinedDraft = (beforeCursorRaw + afterCursorRaw).take(maxChars)
                val clipFromSystem = if (!isIncognitoModeFlow.value) {
                    runCatching {
                        clipboardManager?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    }.getOrDefault("")
                } else ""
                val clipText = recentClipFlow.value?.takeIf { it.isNotBlank() } ?: clipFromSystem
                val (initialText, source, label) = when {
                    selectedText.isNotBlank() -> Triple(selectedText, AiInputSource.SelectedText, "Selected")
                    combinedDraft.isNotBlank() -> Triple(
                        combinedDraft.trim(),
                        AiInputSource.AroundCursor(beforeCursorRaw.length, afterCursorRaw.length),
                        "Draft"
                    )
                    clipText.isNotBlank() -> Triple(clipText.trim(), AiInputSource.Clipboard, "Clipboard")
                    else -> Triple("", AiInputSource.None, "Draft")
                }
                aiInputSource = source
                aiAssistantSourceLabelFlow.value = label
                aiAssistantInitialTextFlow.value = initialText
                aiSelectedModeFlow.value = com.frogobox.appkeyboard.ai.UoaiPromptEngine.AiAssistantMode.fromId(
                    keyboardUtil.getLastAiMode()
                )
                aiStreamedOutputFlow.value = ""
                aiErrorMessageFlow.value = null
                activePanelStateFlow.value = KeyboardPanelState.AI_ASSISTANT
                refreshUoaiConnection()
            }

            KeyboardFeatureType.VOICE_TYPING -> {
                if (isVoiceListeningFlow.value) {
                    finishVoiceTyping()
                } else if (isVoiceTypingActiveFlow.value) {
                    stopVoiceTyping()
                } else {
                    startVoiceTyping()
                }
            }

            KeyboardFeatureType.SUGGESTION -> {
                if (isPredictionSuppressedFlow.value) {
                    isSuggestionVisibleFlow.value = false
                    android.widget.Toast.makeText(
                        this,
                        "Word suggestions are disabled for this field",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                isSuggestionVisibleFlow.value = !isSuggestionVisibleFlow.value
            }

            KeyboardFeatureType.NUMBER_ROW -> {
                val newState = !isNumberRowEnabledFlow.value
                isNumberRowEnabledFlow.value = newState
                keyboardUtil.setNumberRowEnabled(newState)
            }

            KeyboardFeatureType.ONE_HANDED -> {
                val nextMode = when (oneHandedModeFlow.value) {
                    "OFF" -> "RIGHT"
                    "RIGHT" -> "LEFT"
                    else -> "OFF"
                }
                oneHandedModeFlow.value = nextMode
                keyboardUtil.setOneHandedMode(nextMode)
            }

            KeyboardFeatureType.CHANGE_KEYBOARD -> {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
            }

            KeyboardFeatureType.GESTURE_SWIPE -> {
                val current = isGestureTypingEnabledFlow.value
                val next = !current
                keyboardUtil.setGestureTypingEnabled(next)
                keyboardUtil.setGestureSwipeShortcutsEnabled(next)
                isGestureTypingEnabledFlow.value = next
                isSwipeShortcutsEnabledFlow.value = next
                mainKeyboardInstance?.isGestureTypingEnabled = next
                mainKeyboardInstance?.isSwipeShortcutsEnabled = next
                android.widget.Toast.makeText(
                    this,
                    if (next) "Gesture Swipe: On" else "Gesture Swipe: Off",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }

            KeyboardFeatureType.THEME -> {
                startActivity(Intent(this, com.frogobox.appkeyboard.ui.theme.ThemeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }

            KeyboardFeatureType.SETTING -> {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    override fun onSpaceLongPress() {
        startActivity(Intent(this, com.frogobox.appkeyboard.ui.language.KeyboardLanguageActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun initVoiceTypingHelper() {
        if (voiceTypingHelper == null) {
            voiceTypingHelper = VoiceTypingHelper(this).apply {
                onTextReceived = { text, isFinal ->
                    voiceStatusTextFlow.value = text
                    if (isFinal) {
                        getActiveInputConnection()?.commitText("$text ", 1)
                        isVoiceListeningFlow.value = false
                        isVoiceTypingActiveFlow.value = false
                    }
                }
                onRmsChanged = { amplitude ->
                    voiceAmplitudeFlow.value = amplitude
                }
                onStateChanged = { state ->
                    isVoiceListeningFlow.value = (
                        state == VoiceTypingHelper.State.LISTENING ||
                        state == VoiceTypingHelper.State.INITIALIZING
                    )
                    when (state) {
                        VoiceTypingHelper.State.INITIALIZING -> {
                            voiceErrorMessageFlow.value = null
                            isVoiceTypingActiveFlow.value = true
                            voiceStatusTextFlow.value = "Preparing voice input..."
                        }
                        VoiceTypingHelper.State.LISTENING -> {
                            voiceErrorMessageFlow.value = null
                            isVoiceTypingActiveFlow.value = true
                            if (voiceStatusTextFlow.value.isBlank() ||
                                voiceStatusTextFlow.value == "Preparing voice input...") {
                                voiceStatusTextFlow.value = "Listening..."
                            }
                        }
                        VoiceTypingHelper.State.PROCESSING -> {
                            isVoiceTypingActiveFlow.value = true
                            if (voiceStatusTextFlow.value.isBlank() ||
                                voiceStatusTextFlow.value == "Listening..." ||
                                voiceStatusTextFlow.value == "Preparing voice input...") {
                                voiceStatusTextFlow.value = "Processing speech..."
                            }
                        }
                        VoiceTypingHelper.State.ERROR -> {
                            isVoiceTypingActiveFlow.value = true
                        }
                        VoiceTypingHelper.State.IDLE -> {
                            if (voiceErrorMessageFlow.value == null) {
                                isVoiceTypingActiveFlow.value = false
                            }
                        }
                    }
                }
                onErrorOccurred = { errorMsg ->
                    voiceErrorMessageFlow.value = errorMsg
                    isVoiceListeningFlow.value = false
                    isVoiceTypingActiveFlow.value = true
                }
            }
        }
    }

    private fun startVoiceTyping() {
        if (isIncognitoModeFlow.value) {
            voiceErrorMessageFlow.value = "Voice typing is disabled in incognito mode."
            isVoiceTypingActiveFlow.value = true
            isVoiceListeningFlow.value = false
            return
        }
        if (!voiceAsrCoordinator.hasRecordPermission()) {
            voiceErrorMessageFlow.value = "Microphone permission required. Opening app to grant access."
            isVoiceTypingActiveFlow.value = true
            isVoiceListeningFlow.value = false
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_REQUEST_MIC_PERMISSION, true)
            })
            return
        }

        val targetLanguage = keyboardUtil.getDefaultWrittenLanguage()
        val langTag = if (targetLanguage != com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO) {
            " • ${targetLanguage.shortLabel}"
        } else {
            ""
        }

        hasActiveVoiceComposing = false
        val initBefore = getActiveInputConnection()?.getTextBeforeCursor(4, 0)?.toString()
        voiceLeadingSpacePrefix = if (!initBefore.isNullOrEmpty() && !initBefore.last().isWhitespace() && initBefore.last() !in setOf('(', '[', '{', '"', '\'')) {
            " "
        } else {
            ""
        }

        voiceErrorMessageFlow.value = null
        voiceStatusTextFlow.value = "Preparing voice$langTag..."
        isVoiceTypingActiveFlow.value = true
        isVoiceListeningFlow.value = true

        imeVoiceFinalizeJob?.cancel()
        imeVoiceFinalizeJob = null
        imeVoiceObserverJob?.cancel()
        imeVoiceObserverJob = serviceScope.launch {
            voiceAsrCoordinator.stateFlow.collect { state ->
                when (state) {
                    is com.frogobox.appkeyboard.voice.VoiceAsrCoordinator.CaptureState.Preparing -> {
                        voiceErrorMessageFlow.value = null
                        isVoiceTypingActiveFlow.value = true
                        isVoiceListeningFlow.value = true
                        voiceStatusTextFlow.value = "${state.engineLabel}$langTag"
                    }
                    is com.frogobox.appkeyboard.voice.VoiceAsrCoordinator.CaptureState.Listening -> {
                        voiceErrorMessageFlow.value = null
                        isVoiceTypingActiveFlow.value = true
                        isVoiceListeningFlow.value = true
                        voiceAmplitudeFlow.value = state.amplitude
                        voiceStatusTextFlow.value = if (state.partialText.isNotBlank()) {
                            state.partialText
                        } else {
                            "Listening (${state.engineLabel}$langTag)..."
                        }
                    }
                    is com.frogobox.appkeyboard.voice.VoiceAsrCoordinator.CaptureState.Transcribing -> {
                        isVoiceTypingActiveFlow.value = true
                        isVoiceListeningFlow.value = false
                        voiceAmplitudeFlow.value = 0f
                        voiceStatusTextFlow.value = "${state.engineLabel}$langTag"
                    }
                    else -> Unit
                }
            }
        }

        voiceAsrCoordinator.startCapture(
            scope = serviceScope,
            forcePlatformFallback = false,
            targetLanguage = targetLanguage,
            onPartialTranscript = { liveText ->
                updateRealtimeVoiceComposing(liveText)
            },
            onResult = { res ->
                finalizeImeVoiceTranscript(res.transcript, targetLanguage)
            },
            onError = { errMsg, _ ->
                clearRealtimeVoiceComposing()
                imeVoiceObserverJob?.cancel()
                imeVoiceObserverJob = null
                voiceErrorMessageFlow.value = errMsg
                isVoiceListeningFlow.value = false
                isVoiceTypingActiveFlow.value = true
                voiceAmplitudeFlow.value = 0f
            }
        )
    }

    private fun updateRealtimeVoiceComposing(liveText: String) {
        val clean = liveText.trim()
        if (clean.isEmpty()) return
        val ic = getActiveInputConnection() ?: return
        ic.setComposingText(voiceLeadingSpacePrefix + clean, 1)
        hasActiveVoiceComposing = true
    }

    private fun clearRealtimeVoiceComposing() {
        if (hasActiveVoiceComposing) {
            getActiveInputConnection()?.let { ic ->
                ic.setComposingText("", 1)
                ic.finishComposingText()
            }
            hasActiveVoiceComposing = false
        }
    }

    private fun finalizeImeVoiceTranscript(
        rawTranscript: String,
        targetLanguage: com.frogobox.appkeyboard.voice.WrittenLanguage
    ) {
        imeVoiceObserverJob?.cancel()
        imeVoiceObserverJob = null
        imeVoiceFinalizeJob?.cancel()

        imeVoiceFinalizeJob = serviceScope.launch {
            try {
                val finalClean = if (targetLanguage != com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO) {
                    voiceStatusTextFlow.value = "Writing in ${targetLanguage.shortLabel}..."
                    voiceToneEnhancer.convertToWrittenLanguage(rawTranscript, targetLanguage)
                } else {
                    com.frogobox.appkeyboard.ai.UoaiProviderClient.sanitizeTranscriptionText(rawTranscript)
                }

                val ic = getActiveInputConnection()
                if (finalClean.isNotBlank() && ic != null) {
                    if (hasActiveVoiceComposing) {
                        // Atomically replaces the live composing preview with clean finalized text
                        ic.commitText(voiceLeadingSpacePrefix + finalClean, 1)
                        hasActiveVoiceComposing = false
                    } else {
                        val before = ic.getTextBeforeCursor(8, 0)?.toString()
                        val after = ic.getTextAfterCursor(8, 0)?.toString()
                        val prepared = com.frogobox.appkeyboard.voice.TextInsertionMerger.prepareForInputConnection(
                            before,
                            after,
                            finalClean
                        )
                        if (prepared.isNotEmpty()) {
                            ic.commitText(prepared, 1)
                        }
                    }
                } else {
                    clearRealtimeVoiceComposing()
                }
            } finally {
                isVoiceListeningFlow.value = false
                isVoiceTypingActiveFlow.value = false
                voiceAmplitudeFlow.value = 0f
                voiceStatusTextFlow.value = ""
            }
        }
    }

    private fun finishVoiceTyping() {
        val current = voiceAsrCoordinator.stateFlow.value
        val targetLanguage = keyboardUtil.getDefaultWrittenLanguage()
        if (current is com.frogobox.appkeyboard.voice.VoiceAsrCoordinator.CaptureState.Listening ||
            current is com.frogobox.appkeyboard.voice.VoiceAsrCoordinator.CaptureState.Preparing
        ) {
            voiceAsrCoordinator.stopAndTranscribe(
                onResult = { res ->
                    finalizeImeVoiceTranscript(res.transcript, targetLanguage)
                },
                onError = { errMsg, _ ->
                    clearRealtimeVoiceComposing()
                    imeVoiceObserverJob?.cancel()
                    imeVoiceObserverJob = null
                    voiceErrorMessageFlow.value = errMsg
                    isVoiceListeningFlow.value = false
                    isVoiceTypingActiveFlow.value = true
                    voiceAmplitudeFlow.value = 0f
                }
            )
        } else {
            stopVoiceTyping()
        }
    }

    private fun stopVoiceTyping() {
        val ownsCapture = isVoiceTypingActiveFlow.value || imeVoiceObserverJob != null || imeVoiceFinalizeJob != null
        imeVoiceObserverJob?.cancel()
        imeVoiceObserverJob = null
        imeVoiceFinalizeJob?.cancel()
        imeVoiceFinalizeJob = null
        clearRealtimeVoiceComposing()
        if (ownsCapture) {
            voiceAsrCoordinator.cancelCapture()
        }
        voiceTypingHelper?.stopListening()
        isVoiceListeningFlow.value = false
        isVoiceTypingActiveFlow.value = false
        voiceAmplitudeFlow.value = 0f
        voiceErrorMessageFlow.value = null
        voiceStatusTextFlow.value = ""
    }

    private fun applyAiOutputToInput(transformed: String, isReplyMode: Boolean) {
        val clean = com.frogobox.appkeyboard.ai.UoaiPromptEngine.sanitizeOutput(transformed)
        if (clean.isBlank()) {
            showMainKeyboard()
            return
        }
        val ic = getActiveInputConnection()
        if (ic != null) {
            ic.beginBatchEdit()
            try {
                if (isReplyMode) {
                    // Smart Reply always inserts without erasing unrelated text
                    ic.commitText(clean, 1)
                } else {
                    when (val src = aiInputSource) {
                        AiInputSource.SelectedText -> ic.commitText(clean, 1)
                        is AiInputSource.AroundCursor -> {
                            if (src.beforeLength > 0 || src.afterLength > 0) {
                                ic.deleteSurroundingText(src.beforeLength, src.afterLength)
                            }
                            ic.commitText(clean, 1)
                        }
                        AiInputSource.Clipboard, AiInputSource.None -> ic.commitText(clean, 1)
                    }
                }
            } finally {
                ic.endBatchEdit()
            }
        }
        showMainKeyboard()
    }

    private fun refreshUoaiConnection() {
        serviceScope.launch {
            aiConnectionStateFlow.value = uoaiProviderClient.checkConnection()
        }
    }

    private fun stopAiStreaming() {
        aiStreamJob?.cancel()
        aiStreamJob = null
        isAiStreamingFlow.value = false
    }

    private fun triggerUoaiTransform(
        sourceText: String,
        mode: com.frogobox.appkeyboard.ai.UoaiPromptEngine.AiAssistantMode,
        forceRefresh: Boolean
    ) {
        if (sourceText.isBlank() || isIncognitoModeFlow.value) return
        stopAiStreaming()

        val targetLang = keyboardUtil.getDefaultWrittenLanguage()
        val effectiveTargetLang = if (mode == com.frogobox.appkeyboard.ai.UoaiPromptEngine.AiAssistantMode.TRANSLATE) {
            com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO
        } else {
            targetLang
        }

        val cacheKey = "${mode.id}|${effectiveTargetLang.id}|${sourceText.hashCode()}|${sourceText.length}"
        if (!forceRefresh) {
            val cached = aiResponseCache[cacheKey]
            if (!cached.isNullOrBlank()) {
                aiErrorMessageFlow.value = null
                aiStreamedOutputFlow.value = cached
                isAiStreamingFlow.value = false
                return
            }
        }

        aiStreamedOutputFlow.value = ""
        aiErrorMessageFlow.value = null
        isAiStreamingFlow.value = true

        val connected = aiConnectionStateFlow.value as? UoaiConnectionState.Connected
        val prompt = com.frogobox.appkeyboard.ai.UoaiPromptEngine.buildPrompt(
            rawInput = sourceText,
            mode = mode,
            providerDefaultMaxTokens = connected?.defaultMaxTokens ?: 512,
            contextWindowTokens = connected?.contextWindowTokens ?: 8192,
            targetLanguage = effectiveTargetLang
        )
        val canStream = connected?.supportsStreaming != false

        aiStreamJob = serviceScope.launch {
            // Brief debounce prevents flooding the provider queue when tapping chips rapidly
            if (!forceRefresh) {
                kotlinx.coroutines.delay(180L)
            }
            try {
                if (canStream) {
                    try {
                        uoaiProviderClient.streamChatCompletion(
                            systemPrompt = prompt.systemPrompt,
                            userPrompt = prompt.userPrompt,
                            temperature = prompt.temperature,
                            maxTokens = prompt.maxTokens
                        ).collect { chunk ->
                            aiStreamedOutputFlow.value += chunk
                        }
                    } catch (e: UoaiApiException) {
                        if (e.httpCode == 403 && e.errorCode == "permission_denied") {
                            // Streaming disabled for client — seamlessly fall back to non-streaming chat
                            val full = uoaiProviderClient.completeChat(
                                systemPrompt = prompt.systemPrompt,
                                userPrompt = prompt.userPrompt,
                                temperature = prompt.temperature,
                                maxTokens = prompt.maxTokens
                            )
                            aiStreamedOutputFlow.value = full
                        } else {
                            throw e
                        }
                    }
                } else {
                    val full = uoaiProviderClient.completeChat(
                        systemPrompt = prompt.systemPrompt,
                        userPrompt = prompt.userPrompt,
                        temperature = prompt.temperature,
                        maxTokens = prompt.maxTokens
                    )
                    aiStreamedOutputFlow.value = full
                }

                val finalClean = com.frogobox.appkeyboard.voice.WrittenLanguageEngine.postProcessForLanguage(
                    com.frogobox.appkeyboard.ai.UoaiPromptEngine.sanitizeOutput(aiStreamedOutputFlow.value),
                    effectiveTargetLang
                )
                aiStreamedOutputFlow.value = finalClean
                if (finalClean.isNotBlank()) {
                    if (aiResponseCache.size >= 16) {
                        aiResponseCache.entries.firstOrNull()?.let { aiResponseCache.remove(it.key) }
                    }
                    aiResponseCache[cacheKey] = finalClean
                }
                isAiStreamingFlow.value = false
            } catch (_: kotlinx.coroutines.CancellationException) {
                isAiStreamingFlow.value = false
            } catch (e: UoaiApiException) {
                isAiStreamingFlow.value = false
                aiErrorMessageFlow.value = e.message
                if (e.httpCode == 401 || e.httpCode == 503) {
                    refreshUoaiConnection()
                }
            } catch (e: Exception) {
                isAiStreamingFlow.value = false
                aiErrorMessageFlow.value = e.message ?: "Unable to reach UOAI Provider."
                refreshUoaiConnection()
            }
        }
    }

    private fun loadAutoText() {
        if (!isDeviceUnlocked()) {
            autoTextListFlow.value = emptyList()
            return
        }
        autoTextJob?.cancel()
        autoTextJob = serviceScope.launch {
            autoTextRepository.getAutoText().collect { items ->
                autoTextListFlow.value = items
            }
        }
    }

    companion object {
        const val PREF_RECENT_EMOJIS = "PREF_RECENT_EMOJIS"
    }

    private fun getRecentEmojis(): List<String> {
        val raw = pref.getPrefString(PREF_RECENT_EMOJIS, "")
        if (raw.isBlank()) return emptyList()
        return raw.split(",").filter { it.isNotBlank() }
    }

    private fun recordRecentEmoji(emoji: String) {
        val current = getRecentEmojis().toMutableList()
        current.remove(emoji)
        current.add(0, emoji)
        val limited = current.take(30)
        pref.savePrefString(PREF_RECENT_EMOJIS, limited.joinToString(","))
        if (selectedEmojiCategoryFlow.value == EmojiCategoryType.RECENT) {
            emojisFlow.value = limited
        }
    }

    private fun checkAndCaptureClipboard() {
        if (!isDeviceUnlocked() || !keyboardUtil.isClipboardEnabled() || isIncognitoModeFlow.value) {
            recentClipFlow.value = null
            return
        }
        val cm = clipboardManager ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        val isSensitive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        } else {
            false
        }
        if (isSensitive) {
            recentClipFlow.value = null
            return
        }
        if (clip.itemCount > 0) {
            val text = clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                recentClipFlow.value = text
                serviceScope.launch {
                    clipboardRepository.addClip(text)
                }
            }
        }
    }

    private fun handleToggleAlwaysShow(featureId: String) {
        val current = keyboardUtil.getAlwaysShowFeature()
        val next = if (current == featureId) null else featureId
        keyboardUtil.setAlwaysShowFeature(next)
        alwaysShowFeatureFlow.value = next
    }

    private fun loadClipboardItems() {
        if (!isDeviceUnlocked()) {
            clipboardItemsFlow.value = emptyList()
            return
        }
        clipboardJob?.cancel()
        clipboardJob = serviceScope.launch {
            clipboardRepository.getClipboardItems().collect { items ->
                val now = System.currentTimeMillis()
                val cleanItems = com.frogobox.appkeyboard.util.ClipboardSecurityGuard.filterExpiredClips(items, now)
                clipboardItemsFlow.value = cleanItems
            }
        }
    }

    private fun handleTextEditAction(action: TextEditAction) {
        val ic = getActiveInputConnection() ?: return
        when (action) {
            TextEditAction.MOVE_LEFT -> {
                if (isSelectionModeFlow.value) {
                    val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                    val end = extracted?.selectionEnd ?: 0
                    if (selectionAnchor == -1) selectionAnchor = extracted?.selectionStart ?: end
                    val newEnd = (end - 1).coerceAtLeast(0)
                    ic.setSelection(selectionAnchor, newEnd)
                } else {
                    moveCursor(false)
                }
            }

            TextEditAction.MOVE_RIGHT -> {
                if (isSelectionModeFlow.value) {
                    val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                    val end = extracted?.selectionEnd ?: 0
                    val totalLen = extracted?.text?.length ?: (end + 1)
                    if (selectionAnchor == -1) selectionAnchor = extracted?.selectionStart ?: end
                    val newEnd = (end + 1).coerceAtMost(totalLen)
                    ic.setSelection(selectionAnchor, newEnd)
                } else {
                    moveCursor(true)
                }
            }

            TextEditAction.MOVE_UP -> {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
            }

            TextEditAction.MOVE_DOWN -> {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            }

            TextEditAction.MOVE_HOME -> {
                val textBefore = ic.getTextBeforeCursor(1000, 0)?.toString() ?: ""
                val lastNewline = textBefore.lastIndexOf('\n')
                val distToStart = if (lastNewline == -1) textBefore.length else textBefore.length - (lastNewline + 1)
                val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                val currentPos = extracted?.selectionStart ?: 0
                val newPos = (currentPos - distToStart).coerceAtLeast(0)
                if (isSelectionModeFlow.value) {
                    if (selectionAnchor == -1) selectionAnchor = currentPos
                    ic.setSelection(selectionAnchor, newPos)
                } else {
                    ic.setSelection(newPos, newPos)
                }
            }

            TextEditAction.MOVE_END -> {
                val textAfter = ic.getTextAfterCursor(1000, 0)?.toString() ?: ""
                val nextNewline = textAfter.indexOf('\n')
                val distToEnd = if (nextNewline == -1) textAfter.length else nextNewline
                val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                val currentPos = extracted?.selectionEnd ?: 0
                val newPos = currentPos + distToEnd
                if (isSelectionModeFlow.value) {
                    if (selectionAnchor == -1) selectionAnchor = extracted?.selectionStart ?: currentPos
                    ic.setSelection(selectionAnchor, newPos)
                } else {
                    ic.setSelection(newPos, newPos)
                }
            }

            TextEditAction.TOGGLE_SELECT -> {
                val newMode = !isSelectionModeFlow.value
                isSelectionModeFlow.value = newMode
                if (newMode) {
                    val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                    selectionAnchor = extracted?.selectionStart ?: 0
                } else {
                    selectionAnchor = -1
                }
            }

            TextEditAction.SELECT_ALL -> {
                val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                val totalLength = extracted?.text?.length ?: 0
                if (totalLength > 0) {
                    ic.setSelection(0, totalLength)
                    isSelectionModeFlow.value = true
                    selectionAnchor = 0
                } else {
                    ic.performContextMenuAction(android.R.id.selectAll)
                }
            }

            TextEditAction.CUT -> {
                val selectedText = ic.getSelectedText(0)?.toString() ?: ""
                if (selectedText.isNotEmpty()) {
                    try {
                        clipboardManager?.setPrimaryClip(ClipData.newPlainText("Cut", selectedText))
                    } catch (_: Exception) {}
                    ic.commitText("", 1)
                    if (!isIncognitoModeFlow.value) {
                        serviceScope.launch { clipboardRepository.addClip(selectedText) }
                    }
                    isSelectionModeFlow.value = false
                    selectionAnchor = -1
                }
            }

            TextEditAction.COPY -> {
                val selectedText = ic.getSelectedText(0)?.toString() ?: ""
                if (selectedText.isNotEmpty()) {
                    try {
                        clipboardManager?.setPrimaryClip(ClipData.newPlainText("Copy", selectedText))
                    } catch (_: Exception) {}
                    if (!isIncognitoModeFlow.value) {
                        serviceScope.launch { clipboardRepository.addClip(selectedText) }
                    }
                }
            }

            TextEditAction.PASTE -> {
                try {
                    val clipData = clipboardManager?.primaryClip
                    if (clipData != null && clipData.itemCount > 0) {
                        val clip = clipData.getItemAt(0)?.text?.toString() ?: ""
                        if (clip.isNotEmpty()) {
                            ic.commitText(clip, 1)
                        }
                    }
                } catch (_: Exception) {}
            }

            TextEditAction.DELETE -> {
                val selected = ic.getSelectedText(0)
                if (!selected.isNullOrEmpty()) {
                    ic.commitText("", 1)
                    isSelectionModeFlow.value = false
                    selectionAnchor = -1
                } else {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
                }
            }

            TextEditAction.ENTER -> {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }

            TextEditAction.UNDO -> {
                try {
                    ic.performContextMenuAction(android.R.id.undo)
                } catch (_: Exception) {}
                if (undoStack.isNotEmpty()) {
                    val prev = undoStack.removeAt(undoStack.size - 1)
                    val curr = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
                    redoStack.add(curr)
                    ic.deleteSurroundingText(curr.length, 0)
                    ic.commitText(prev, 1)
                }
            }

            TextEditAction.REDO -> {
                try {
                    ic.performContextMenuAction(android.R.id.redo)
                } catch (_: Exception) {}
                if (redoStack.isNotEmpty()) {
                    val next = redoStack.removeAt(redoStack.size - 1)
                    val curr = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
                    undoStack.add(curr)
                    ic.deleteSurroundingText(curr.length, 0)
                    ic.commitText(next, 1)
                }
            }
        }
    }

    private fun openEmojiPalette() {
        val recents = getRecentEmojis()
        if (recents.isNotEmpty()) {
            selectedEmojiCategoryFlow.value = EmojiCategoryType.RECENT
            loadEmojis(EmojiCategoryType.RECENT.path)
        } else {
            selectedEmojiCategoryFlow.value = EmojiCategoryType.GENERAL
            loadEmojis(EmojiCategoryType.GENERAL.path)
        }
    }

    private fun loadEmojis(path: String) {
        if (path == EmojiCategoryType.RECENT.path) {
            emojisFlow.value = getRecentEmojis()
            isEmojiLoadingFlow.value = false
            return
        }
        val cached = emojiCache[path]
        if (cached != null) {
            emojisFlow.value = cached
            return
        }

        isEmojiLoadingFlow.value = true
        serviceScope.launch(Dispatchers.IO) {
            val fullEmojiList = parseRawEmojiSpecsFile(this@KeyboardIME, path)

            val isEmojiCompatReady = EmojiCompat.isConfigured() &&
                    EmojiCompat.get().loadState == EmojiCompat.LOAD_STATE_SUCCEEDED

            val emojis = fullEmojiList.filter { emoji ->
                systemFontPaint.hasGlyph(emoji) || (isEmojiCompatReady &&
                        EmojiCompat.get().getEmojiMatch(
                            emoji,
                            emojiCompatMetadataVersion
                        ) == EmojiCompat.EMOJI_SUPPORTED)
            }

            emojiCache[path] = emojis

            withContext(Dispatchers.Main) {
                emojisFlow.value = emojis
                isEmojiLoadingFlow.value = false
            }
        }
    }

    private fun applySoundAndHapticSettings() {
        val soundEnabled = pref.getPrefBoolean(MechanicalSoundManager.PREF_KEYBOARD_SOUND_ENABLED, true)
        val soundType = pref.getPrefString(
            MechanicalSoundManager.PREF_KEYBOARD_SOUND_TYPE,
            MechanicalSoundType.CHERRY_MX_BLUE.id
        )
        val soundVolumeInt = pref.getPrefInt(MechanicalSoundManager.PREF_KEYBOARD_SOUND_VOLUME, 80)
        val vibrateEnabled = pref.getPrefBoolean(MechanicalSoundManager.PREF_KEYBOARD_VIBRATE_ENABLED, true)
        val hapticIntensity = keyboardUtil.getHapticIntensity()

        ItemMainKeyboard.SOUND_ON_KEYPRESS = soundEnabled
        ItemMainKeyboard.MECHANICAL_SOUND_TYPE = soundType
        ItemMainKeyboard.SOUND_VOLUME = (soundVolumeInt / 100f).coerceIn(0.05f, 1.0f)
        ItemMainKeyboard.VIBRATE_ON_KEYPRESS = vibrateEnabled && hapticIntensity != "OFF"
    }

    /**
     * Commits rich media content (GIF, Sticker, Animated WebP) using Android InputConnectionCompat.
     */
    fun commitRichMedia(uri: android.net.Uri, mimeType: String, description: String = "Rich Content"): Boolean {
        return com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.commitRichContent(
            context = this,
            inputConnection = currentInputConnection,
            editorInfo = currentInputEditorInfo,
            contentUri = uri,
            mimeType = mimeType,
            label = description
        )
    }

    private fun commitBundledRichMedia(asset: RichMediaAsset) {
        val info = currentInputEditorInfo
        val mediaDir = File(cacheDir, "rich_media").apply { mkdirs() }
        val wantsWebpOnly = asset.kind == RichMediaKind.STICKER &&
            !com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.isMimeTypeSupported(info, asset.mimeType) &&
            com.frogobox.appkeyboard.util.KeyboardRichMediaHelper.isMimeTypeSupported(info, "image/webp")

        val (targetFile, effectiveMimeType) = if (wantsWebpOnly) {
            val webpFile = File(mediaDir, "${asset.id}.webp")
            if (!webpFile.exists() || webpFile.length() == 0L) {
                runCatching {
                    assets.open(asset.assetPath).use { input ->
                        val bitmap = BitmapFactory.decodeStream(input)
                        if (bitmap != null) {
                            FileOutputStream(webpFile).use { out ->
                                @Suppress("DEPRECATION")
                                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    Bitmap.CompressFormat.WEBP_LOSSLESS
                                } else {
                                    Bitmap.CompressFormat.WEBP
                                }
                                bitmap.compress(format, 95, out)
                            }
                            bitmap.recycle()
                        }
                    }
                }
            }
            webpFile to "image/webp"
        } else {
            val outFile = File(mediaDir, asset.fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                runCatching {
                    assets.open(asset.assetPath).use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
            outFile to asset.mimeType
        }

        if (!targetFile.exists() || targetFile.length() == 0L) {
            android.widget.Toast.makeText(
                this,
                "Unable to load media asset",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", targetFile)
        val committed = commitRichMedia(uri, effectiveMimeType, asset.label)
        if (!committed) {
            android.widget.Toast.makeText(
                this,
                "This field does not support rich media insertion",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

}