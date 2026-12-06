package com.frogobox.appkeyboard.services

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.frogobox.appkeyboard.R
import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.speech.AiSpeechEnhancer
import com.frogobox.appkeyboard.speech.TtsPlaybackEngine
import com.frogobox.appkeyboard.ui.main.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

/**
 * Floating display-over-other-apps overlay providing instant access to AI-enhanced Text-to-Speech.
 *
 * Strictly isolated from [KeyboardIME]:
 * - The collapsed floating trigger is a tight 56dp non-focusable side-edge button positioned well
 *   above the soft keyboard area so typing touches never collide with or activate TTS/voice input.
 * - The expanded panel defaults to `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` and only acquires
 *   input focus when the user taps directly into the overlay text field (allowing UOAI Keyboard to
 *   edit text inside the overlay cleanly), immediately releasing focus when tapping outside or
 *   triggering speech playback.
 */
@AndroidEntryPoint
class FloatingTtsOverlayService : Service() {

    @Inject lateinit var aiSpeechEnhancer: AiSpeechEnhancer
    @Inject lateinit var ttsPlaybackEngine: TtsPlaybackEngine
    @Inject lateinit var keyboardUtil: KeyboardUtil

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var enhanceJob: Job? = null
    private var ttsObserverJob: Job? = null

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var isPanelExpanded = false
    private var isPanelFocusableForEdit = false

    // Expanded panel UI widgets
    private var inputEditText: EditText? = null
    private var enhancedPreviewText: TextView? = null
    private var enhancedContainer: LinearLayout? = null
    private var statusBadgeText: TextView? = null
    private var statusDetailText: TextView? = null
    private var enhanceToggleCheckBox: CheckBox? = null
    private var speakButton: Button? = null
    private var stopButton: Button? = null
    private var previewButton: Button? = null
    private var rateButton: Button? = null
    private val styleChipViews = mutableMapOf<UoaiPromptEngine.SpeechEnhancementStyle, TextView>()

    private var selectedStyle = UoaiPromptEngine.SpeechEnhancementStyle.NATURAL
    private var aiEnhanceEnabled = true
    private var speechRate = 1.0f
    private var lastActionTimeMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        selectedStyle = UoaiPromptEngine.SpeechEnhancementStyle.fromId(keyboardUtil.getTtsSpeechStyle())
        aiEnhanceEnabled = keyboardUtil.isTtsAiEnhanceEnabled()
        speechRate = keyboardUtil.getTtsSpeechRate()

        ensureNotificationChannel()
        val notification = buildForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing; stopping FloatingTtsOverlayService")
            stopSelf()
            return
        }

        _isRunningFlow.value = true
        createFloatingBubble()
        observeTtsState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                ttsPlaybackEngine.stop()
                keyboardUtil.setFloatingTtsOverlayEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_SPEAKING -> {
                ttsPlaybackEngine.stop()
                updatePlaybackButtons()
            }
            ACTION_OPEN_PANEL -> {
                val incoming = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                expandPanel(initialText = incoming.takeIf { it.isNotBlank() }, autoSpeak = false)
            }
            ACTION_SPEAK_TEXT -> {
                val incoming = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                val autoSpeak = intent.getBooleanExtra(EXTRA_AUTO_SPEAK, true)
                expandPanel(initialText = incoming.takeIf { it.isNotBlank() }, autoSpeak = autoSpeak)
            }
            else -> {
                if (bubbleView == null && !isPanelExpanded) {
                    createFloatingBubble()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunningFlow.value = false
        enhanceJob?.cancel()
        ttsObserverJob?.cancel()
        ttsPlaybackEngine.shutdown()
        removeBubbleView()
        removePanelView()
        serviceScope.cancel()
    }

    private fun observeTtsState() {
        ttsObserverJob?.cancel()
        ttsObserverJob = serviceScope.launch {
            ttsPlaybackEngine.stateFlow.collectLatest { state ->
                val detail = ttsPlaybackEngine.statusMessageFlow.value
                val err = ttsPlaybackEngine.errorFlow.value
                statusDetailText?.text = err ?: detail
                updatePlaybackButtons(state)
                updateBubbleAppearance(state)
            }
        }
    }

    private fun isDebouncedAction(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastActionTimeMs < 240L) return true
        lastActionTimeMs = now
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingBubble() {
        if (bubbleView != null) return

        val bubbleSizePx = dp(56)
        val screenWidth = resources.displayMetrics.widthPixels
        val initialY = dp(160)
        val initialX = screenWidth - bubbleSizePx - dp(12)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            bubbleSizePx,
            bubbleSizePx,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val container = FrameLayout(this).apply {
            contentDescription = "UOAI AI Speech Overlay Button"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_INDIGO)
                setStroke(dp(2), COLOR_LIGHT_INDIGO_BORDER)
            }
            elevation = dp(8).toFloat()
        }

        val label = TextView(this).apply {
            text = "🔊"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        container.addView(
            label,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val metrics = resources.displayMetrics
                        val maxX = (metrics.widthPixels - bubbleSizePx).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - bubbleSizePx - dp(48)).coerceAtLeast(dp(48))
                        params.x = (startX + dx).coerceIn(0, maxX)
                        params.y = (startY + dy).coerceIn(dp(48), maxY)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (!isDebouncedAction()) {
                            expandPanel(initialText = null, autoSpeak = false)
                        }
                    } else {
                        val metrics = resources.displayMetrics
                        val maxX = (metrics.widthPixels - bubbleSizePx - dp(12)).coerceAtLeast(0)
                        params.x = if (params.x + bubbleSizePx / 2 >= metrics.widthPixels / 2) maxX else dp(12)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                else -> false
            }
        }

        bubbleParams = params
        bubbleView = container
        try {
            windowManager.addView(container, params)
            updateBubbleAppearance(ttsPlaybackEngine.stateFlow.value)
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding bubble window: ${e.message}", e)
            bubbleView = null
        }
    }

    private fun updateBubbleAppearance(state: TtsPlaybackEngine.TtsState) {
        val bg = bubbleView?.background as? GradientDrawable ?: return
        if (state == TtsPlaybackEngine.TtsState.SPEAKING) {
            bg.setColor(COLOR_EMERALD)
            bg.setStroke(dp(2), Color.WHITE)
        } else {
            bg.setColor(COLOR_INDIGO)
            bg.setStroke(dp(2), COLOR_LIGHT_INDIGO_BORDER)
        }
    }

    private fun removeBubbleView() {
        bubbleView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        bubbleView = null
        bubbleParams = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun expandPanel(initialText: String?, autoSpeak: Boolean) {
        if (!canDrawOverlays(this)) return

        if (panelView == null) {
            buildExpandedPanel()
        }
        selectedStyle = UoaiPromptEngine.SpeechEnhancementStyle.fromId(keyboardUtil.getTtsSpeechStyle())
        aiEnhanceEnabled = keyboardUtil.isTtsAiEnhanceEnabled()
        speechRate = keyboardUtil.getTtsSpeechRate()
        enhanceToggleCheckBox?.isChecked = aiEnhanceEnabled
        rateButton?.text = formatRateLabel(speechRate)

        isPanelExpanded = true
        bubbleView?.visibility = View.GONE
        panelView?.visibility = View.VISIBLE

        if (!initialText.isNullOrBlank()) {
            inputEditText?.setText(initialText)
            inputEditText?.setSelection(initialText.length)
            enhancedPreviewText?.text = ""
            enhancedContainer?.visibility = View.GONE
        }

        updateStyleChipsUi()
        updatePlaybackButtons()
        if (autoSpeak) {
            val targetText = inputEditText?.text?.toString().orEmpty().trim()
            if (targetText.isNotEmpty()) {
                runEnhanceAndOrSpeak(speakAfter = true)
            }
        }
    }

    private fun minimizePanel() {
        setPanelFocusable(false)
        panelView?.visibility = View.GONE
        isPanelExpanded = false
        bubbleView?.visibility = View.VISIBLE
        if (bubbleView == null) {
            createFloatingBubble()
        }
    }

    private fun removePanelView() {
        panelView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        panelView = null
        panelParams = null
        inputEditText = null
        enhancedPreviewText = null
        enhancedContainer = null
        statusBadgeText = null
        statusDetailText = null
        enhanceToggleCheckBox = null
        speakButton = null
        stopButton = null
        previewButton = null
        rateButton = null
        styleChipViews.clear()
        isPanelExpanded = false
        isPanelFocusableForEdit = false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildExpandedPanel() {
        val metrics = resources.displayMetrics
        val panelWidth = (metrics.widthPixels - dp(24)).coerceAtMost(dp(440))
        val maxPanelHeight = ((metrics.heightPixels * 0.50f).toInt()).coerceIn(dp(260), dp(430))

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }

        val rootCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(COLOR_SURFACE)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), COLOR_BORDER)
            }
            elevation = dp(6).toFloat()
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            // Release EditText focus cleanly when user taps outside the overlay panel
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && isPanelFocusableForEdit) {
                    setPanelFocusable(false)
                }
                false
            }
        }

        // 1. Header bar: Title, AI Status badge, Minimize, Close
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val titleView = TextView(this).apply {
            text = "UOAI AI Speech"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(titleView)

        val badgeView = TextView(this).apply {
            text = "Ready"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_INDIGO)
            background = GradientDrawable().apply {
                setColor(COLOR_INDIGO_TINT)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        statusBadgeText = badgeView
        headerRow.addView(badgeView)

        val minimizeBtn = TextView(this).apply {
            text = "—"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(8), dp(4))
            contentDescription = "Minimize speech overlay"
            setOnClickListener {
                if (!isDebouncedAction()) minimizePanel()
            }
        }
        headerRow.addView(minimizeBtn)

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(4), dp(4))
            contentDescription = "Close speech overlay"
            setOnClickListener {
                if (!isDebouncedAction()) {
                    ttsPlaybackEngine.stop()
                    minimizePanel()
                }
            }
        }
        headerRow.addView(closeBtn)
        rootCard.addView(headerRow)

        // Scrollable body capped at maxPanelHeight so keyboard always has space underneath
        val bodyScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        bodyScroll.addView(bodyContainer)

        // Limit scroll height cleanly
        val scrollWrapper = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxSpec = MeasureSpec.makeMeasureSpec(maxPanelHeight - dp(115), MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, maxSpec)
            }
        }.apply {
            addView(bodyScroll)
        }

        // 2. Quick utility row: Load Clipboard, Clear, Speech Rate toggle
        val utilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val pasteBtn = createPillButton("📋 Load Clipboard", COLOR_CHIP_BG, COLOR_TEXT_PRIMARY) {
            if (!isDebouncedAction()) {
                loadFromClipboard()
            }
        }
        utilityRow.addView(pasteBtn)

        val clearBtn = createPillButton("Clear", COLOR_CHIP_BG, COLOR_TEXT_SECONDARY) {
            if (!isDebouncedAction()) {
                ttsPlaybackEngine.stop()
                inputEditText?.setText("")
                enhancedPreviewText?.text = ""
                enhancedContainer?.visibility = View.GONE
                statusBadgeText?.text = "Ready"
                statusDetailText?.text = "Select, paste, or type text to enhance and speak"
            }
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = dp(6)
        }
        utilityRow.addView(clearBtn)

        val rateChip = Button(this).apply {
            text = formatRateLabel(speechRate)
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(COLOR_INDIGO)
            background = GradientDrawable().apply {
                setColor(COLOR_INDIGO_TINT)
                cornerRadius = dp(10).toFloat()
            }
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(6)
            }
            setOnClickListener {
                if (!isDebouncedAction()) {
                    speechRate = when {
                        speechRate < 0.95f -> 1.0f
                        speechRate < 1.1f -> 1.15f
                        else -> 0.85f
                    }
                    keyboardUtil.setTtsSpeechRate(speechRate)
                    text = formatRateLabel(speechRate)
                }
            }
        }
        rateButton = rateChip
        utilityRow.addView(rateChip)
        bodyContainer.addView(utilityRow)

        // 3. Text input field (dynamically becomes focusable ONLY on tap so UOAI Keyboard can type!)
        val editText = EditText(this).apply {
            hint = "Select text anywhere, paste, or tap here to type..."
            setHintTextColor(COLOR_TEXT_HINT)
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply {
                setColor(COLOR_INPUT_BG)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), COLOR_BORDER)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    setPanelFocusable(true)
                    v.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(
                        v,
                        InputMethodManager.SHOW_IMPLICIT
                    )
                }
                false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    updatePlaybackButtons()
                }
            })
        }
        inputEditText = editText
        bodyContainer.addView(editText)

        // 4. AI Enhance checkbox + Style selector row
        val aiToggleCheck = CheckBox(this).apply {
            text = "AI Enhance speech clarity & flow before speaking"
            isChecked = aiEnhanceEnabled
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnCheckedChangeListener { _, checked ->
                aiEnhanceEnabled = checked
                keyboardUtil.setTtsAiEnhanceEnabled(checked)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }
        enhanceToggleCheckBox = aiToggleCheck
        bodyContainer.addView(aiToggleCheck)

        val chipScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        UoaiPromptEngine.SpeechEnhancementStyle.entries.forEach { style ->
            val chip = TextView(this).apply {
                text = "${style.emoji} ${style.chipLabel}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    rightMargin = dp(6)
                }
                setOnClickListener {
                    selectedStyle = style
                    keyboardUtil.setTtsSpeechStyle(style.id)
                    updateStyleChipsUi()
                    val currentInput = inputEditText?.text?.toString().orEmpty()
                    if (currentInput.isNotBlank()) {
                        runEnhanceAndOrSpeak(speakAfter = false)
                    }
                }
            }
            styleChipViews[style] = chip
            chipRow.addView(chip)
        }
        chipScroller.addView(chipRow)
        bodyContainer.addView(chipScroller)

        // 5. AI Enhanced Script Preview Container
        val previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(COLOR_PREVIEW_BG)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), COLOR_LIGHT_INDIGO_BORDER)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        val previewHeader = TextView(this).apply {
            text = "Enhanced Spoken Script"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_INDIGO)
        }
        val previewContent = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(COLOR_TEXT_PRIMARY)
            setPadding(0, dp(3), 0, 0)
        }
        previewBox.addView(previewHeader)
        previewBox.addView(previewContent)
        enhancedContainer = previewBox
        enhancedPreviewText = previewContent
        bodyContainer.addView(previewBox)

        rootCard.addView(scrollWrapper)

        // 6. Status line
        val statusText = TextView(this).apply {
            text = "Select, paste, or type text to enhance and speak"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(COLOR_TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }
        statusDetailText = statusText
        rootCard.addView(statusText)

        // 7. Bottom Primary Action Row (Preview AI | Stop | Enhance & Speak)
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnPreview = Button(this).apply {
            text = "Preview AI"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(COLOR_INDIGO)
            background = GradientDrawable().apply {
                setColor(COLOR_INDIGO_TINT)
                cornerRadius = dp(10).toFloat()
            }
            minHeight = dp(38)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                rightMargin = dp(6)
            }
            setOnClickListener {
                if (!isDebouncedAction()) {
                    setPanelFocusable(false)
                    runEnhanceAndOrSpeak(speakAfter = false, forceRefresh = true)
                }
            }
        }
        previewButton = btnPreview
        actionsRow.addView(btnPreview)

        val btnStop = Button(this).apply {
            text = "Stop"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(COLOR_ERROR)
            background = GradientDrawable().apply {
                setColor(COLOR_ERROR_TINT)
                cornerRadius = dp(10).toFloat()
            }
            minHeight = dp(38)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(38)
            ).apply {
                rightMargin = dp(6)
            }
            setOnClickListener {
                if (!isDebouncedAction()) {
                    enhanceJob?.cancel()
                    ttsPlaybackEngine.stop()
                    updatePlaybackButtons()
                }
            }
        }
        stopButton = btnStop
        actionsRow.addView(btnStop)

        val btnSpeak = Button(this).apply {
            text = "Enhance & Speak"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(COLOR_INDIGO)
                cornerRadius = dp(10).toFloat()
            }
            minHeight = dp(38)
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1.4f)
            setOnClickListener {
                if (!isDebouncedAction()) {
                    setPanelFocusable(false)
                    runEnhanceAndOrSpeak(speakAfter = true)
                }
            }
        }
        speakButton = btnSpeak
        actionsRow.addView(btnSpeak)

        rootCard.addView(actionsRow)

        panelParams = params
        panelView = rootCard
        try {
            windowManager.addView(rootCard, params)
            updateStyleChipsUi()
            updatePlaybackButtons()
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding expanded panel window: ${e.message}", e)
            panelView = null
        }
    }

    private fun setPanelFocusable(focusable: Boolean) {
        val view = panelView ?: return
        val params = panelParams ?: return
        if (isPanelFocusableForEdit == focusable) return
        isPanelFocusableForEdit = focusable

        params.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        if (!focusable) {
            inputEditText?.clearFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun loadFromClipboard() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = runCatching {
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull().orEmpty().trim()

        if (clipText.isEmpty()) {
            statusDetailText?.text = "Clipboard is empty — select or type text first."
            Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            return
        }
        inputEditText?.setText(clipText)
        inputEditText?.setSelection(clipText.length)
        enhancedPreviewText?.text = ""
        enhancedContainer?.visibility = View.GONE
        statusDetailText?.text = "Loaded text from clipboard"
    }

    private fun runEnhanceAndOrSpeak(speakAfter: Boolean, forceRefresh: Boolean = false) {
        val raw = inputEditText?.text?.toString().orEmpty().trim()
        if (raw.isEmpty()) {
            statusDetailText?.text = "Enter, paste, or select text first."
            return
        }

        enhanceJob?.cancel()
        enhanceJob = serviceScope.launch {
            if (aiEnhanceEnabled && selectedStyle != UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL) {
                statusBadgeText?.text = "AI Refining..."
                statusDetailText?.text = "Enhancing clarity and spoken flow..."
            } else {
                statusBadgeText?.text = "Preparing"
                statusDetailText?.text = "Preparing speech..."
            }

            val result = aiSpeechEnhancer.enhanceForSpeech(
                rawText = raw,
                style = selectedStyle,
                aiEnhanceEnabled = aiEnhanceEnabled,
                forceRefresh = forceRefresh
            )

            enhancedPreviewText?.text = result.enhancedText
            enhancedContainer?.visibility = if (result.enhancedText.isNotBlank()) View.VISIBLE else View.GONE
            statusBadgeText?.text = when {
                result.usedOnDeviceLlm -> result.modelName?.take(14) ?: "Gemma AI"
                aiEnhanceEnabled && selectedStyle != UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL -> "Offline AI"
                else -> "Original"
            }
            statusDetailText?.text = result.errorNote ?: if (result.usedOnDeviceLlm) {
                "Enhanced by on-device Gemma (${selectedStyle.chipLabel})"
            } else {
                "Prepared locally (${selectedStyle.chipLabel})"
            }

            if (speakAfter && result.enhancedText.isNotBlank()) {
                ttsPlaybackEngine.speak(result.enhancedText, speechRate)
            }
            updatePlaybackButtons()
        }
    }

    private fun updateStyleChipsUi() {
        styleChipViews.forEach { (style, view) ->
            val selected = style == selectedStyle
            view.background = GradientDrawable().apply {
                setColor(if (selected) COLOR_INDIGO else COLOR_CHIP_BG)
                cornerRadius = dp(14).toFloat()
            }
            view.setTextColor(if (selected) Color.WHITE else COLOR_TEXT_PRIMARY)
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        speakButton?.text = if (aiEnhanceEnabled && selectedStyle != UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL) {
            "Enhance & Speak"
        } else {
            "Speak Now"
        }
    }

    private fun updatePlaybackButtons(ttsState: TtsPlaybackEngine.TtsState = ttsPlaybackEngine.stateFlow.value) {
        val hasText = !inputEditText?.text?.toString().isNullOrBlank()
        val isSpeaking = ttsState == TtsPlaybackEngine.TtsState.SPEAKING
        speakButton?.isEnabled = hasText
        speakButton?.alpha = if (hasText) 1f else 0.55f
        previewButton?.isEnabled = hasText
        previewButton?.alpha = if (hasText) 1f else 0.55f
        stopButton?.isEnabled = isSpeaking
        stopButton?.alpha = if (isSpeaking) 1f else 0.45f
    }

    private fun createPillButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "AI Speech Floating Overlay",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps the floating AI Text-to-Speech overlay button available."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPanelIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, FloatingTtsOverlayService::class.java).apply { action = ACTION_OPEN_PANEL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopOverlayIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, FloatingTtsOverlayService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_menu_ai_assistant)
            .setContentTitle("UOAI AI Speech Overlay Active")
            .setContentText("Tap floating bubble anytime for AI-enhanced Text-to-Speech.")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Open Speech", openPanelIntent)
            .addAction(0, "Turn Off", stopOverlayIntent)
            .build()
    }

    private fun formatRateLabel(rate: Float): String {
        return when {
            rate < 0.95f -> "0.85x"
            rate > 1.05f -> "1.15x"
            else -> "1.0x"
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val TAG = "FloatingTtsOverlay"
        private const val CHANNEL_ID = "uoai_tts_overlay_channel"
        private const val NOTIFICATION_ID = 4409

        const val ACTION_START = "com.frogobox.appkeyboard.action.START_TTS_OVERLAY"
        const val ACTION_OPEN_PANEL = "com.frogobox.appkeyboard.action.OPEN_TTS_PANEL"
        const val ACTION_SPEAK_TEXT = "com.frogobox.appkeyboard.action.SPEAK_TTS_TEXT"
        const val ACTION_STOP_SPEAKING = "com.frogobox.appkeyboard.action.STOP_TTS_SPEAKING"
        const val ACTION_STOP_SERVICE = "com.frogobox.appkeyboard.action.STOP_TTS_OVERLAY"
        const val EXTRA_TEXT = "extra_tts_text"
        const val EXTRA_AUTO_SPEAK = "extra_tts_auto_speak"

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        private val COLOR_INDIGO = Color.parseColor("#4F46E5")
        private val COLOR_LIGHT_INDIGO_BORDER = Color.parseColor("#C7D2FE")
        private val COLOR_INDIGO_TINT = Color.parseColor("#EEF2FF")
        private val COLOR_EMERALD = Color.parseColor("#059669")
        private val COLOR_SURFACE = Color.parseColor("#C4FFFFFF")
        private val COLOR_BORDER = Color.parseColor("#9994A3B8")
        private val COLOR_TEXT_PRIMARY = Color.parseColor("#0F172A")
        private val COLOR_TEXT_SECONDARY = Color.parseColor("#334155")
        private val COLOR_TEXT_HINT = Color.parseColor("#64748B")
        private val COLOR_INPUT_BG = Color.parseColor("#CCF8FAFC")
        private val COLOR_CHIP_BG = Color.parseColor("#B8E2E8F0")
        private val COLOR_PREVIEW_BG = Color.parseColor("#CCF5F3FF")
        private val COLOR_ERROR = Color.parseColor("#DC2626")
        private val COLOR_ERROR_TINT = Color.parseColor("#FEE2E2")

        fun canDrawOverlays(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        }

        fun startOverlay(context: Context) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingTtsOverlayService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openPanel(context: Context, initialText: String? = null) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingTtsOverlayService::class.java).apply {
                action = ACTION_OPEN_PANEL
                if (!initialText.isNullOrBlank()) {
                    putExtra(EXTRA_TEXT, initialText)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startAndSpeak(context: Context, text: String, autoSpeak: Boolean = true) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingTtsOverlayService::class.java).apply {
                action = ACTION_SPEAK_TEXT
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_AUTO_SPEAK, autoSpeak)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopOverlay(context: Context) {
            val intent = Intent(context, FloatingTtsOverlayService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            runCatching { context.startService(intent) }
        }
    }
}
