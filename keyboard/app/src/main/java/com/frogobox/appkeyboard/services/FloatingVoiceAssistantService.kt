package com.frogobox.appkeyboard.services

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.frogobox.appkeyboard.R
import com.frogobox.appkeyboard.ai.UoaiPromptEngine.VoiceWritingTone
import com.frogobox.appkeyboard.ui.main.MainActivity
import com.frogobox.appkeyboard.voice.VoiceAsrCoordinator
import com.frogobox.appkeyboard.voice.VoiceTargetBridge
import com.frogobox.appkeyboard.voice.VoiceToneEnhancer
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

/**
 * Lightweight, context-aware Floating AI Voice-to-Text Assistant.
 *
 * Single Responsibility:
 * 1. Click floating button -> start voice recording.
 * 2. Capture user's speech -> transcribe via Gemma 4 Audio / dedicated ASR / Device ASR fallback.
 * 3. Enhance transcript using selected writing tone (Friendly, Professional, Casual, Formal,
 *    Concise, Persuasive, Creative, or Custom instructions) while preserving meaning.
 * 4. Insert enhanced text directly into the target editable field at the cursor position
 *    (preserving existing text) so the user can immediately review & send.
 *
 * Visibility:
 * - Always visible whenever at least one eligible editable text field is detected on screen
 *   (regardless of focus state), and automatically hidden when none exist.
 * - Never steals focus from the target input field.
 */
@AndroidEntryPoint
class FloatingVoiceAssistantService : Service() {

    @Inject lateinit var voiceAsrCoordinator: VoiceAsrCoordinator
    @Inject lateinit var voiceToneEnhancer: VoiceToneEnhancer
    @Inject lateinit var voiceTargetBridge: VoiceTargetBridge
    @Inject lateinit var keyboardUtil: KeyboardUtil

    private enum class OverlayPhase {
        IDLE,
        PREPARING,
        RECORDING,
        TRANSCRIBING,
        ENHANCING,
        INSERTED,
        ERROR
    }

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())

    private var visibilityObserverJob: Job? = null
    private var asrObserverJob: Job? = null
    private var enhanceJob: Job? = null
    private var autoDismissRunnable: Runnable? = null

    private var bubbleView: FrameLayout? = null
    private var bubbleIconText: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var verticalRatio = 0.24f
    private var dockedRight = true

    private var pillRootView: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var isPillFocusable = false

    // Compact status/tone/review pill widgets
    private var statusTitleText: TextView? = null
    private var statusSubText: TextView? = null
    private var amplitudeBar: ProgressBar? = null
    private var toneToggleChip: TextView? = null
    private var primaryActionChip: TextView? = null
    private var secondaryActionChip: TextView? = null
    private var dismissActionChip: TextView? = null
    private var toneStripContainer: LinearLayout? = null
    private var customInstructionRow: LinearLayout? = null
    private var customInstructionEdit: EditText? = null
    private val toneChipViews = mutableMapOf<VoiceWritingTone, TextView>()

    private var phase: OverlayPhase = OverlayPhase.IDLE
    private var showToneStrip = false
    private var selectedTone = VoiceWritingTone.FRIENDLY
    private var selectedWrittenLanguage = com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO
    private var customInstruction = ""
    private var lastRawTranscript = ""
    private var lastEnhancedText = ""
    private var suggestPlatformFallbackOnRetry = false
    private var lastTapMs = 0L
    @Volatile
    private var ownsActiveAsrCapture = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        selectedTone = keyboardUtil.getVoiceWritingTone()
        selectedWrittenLanguage = keyboardUtil.getDefaultWrittenLanguage()
        customInstruction = keyboardUtil.getVoiceCustomInstruction()

        ensureNotificationChannel()
        startForegroundSafe(includeMicrophone = false)

        if (!canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing; stopping FloatingVoiceAssistantService")
            stopSelf()
            return
        }

        _isRunningFlow.value = true
        createFloatingButton()
        createCompactPill()
        observeFieldVisibility()
        observeAsrState()
        voiceTargetBridge.requestRescan()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                cancelActiveVoiceFlow(resetToIdle = true)
                keyboardUtil.setFloatingTtsOverlayEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_RECORD -> {
                handleFloatingButtonPrimaryTap()
            }
            ACTION_OPEN_TONE_PICKER -> {
                refreshSavedTonePrefs()
                showToneStrip = true
                showPill()
                renderUiState()
            }
            else -> {
                refreshSavedTonePrefs()
                if (bubbleView == null) createFloatingButton()
                if (pillRootView == null) createCompactPill()
                voiceTargetBridge.requestRescan()
                updateButtonVisibility(
                    a11yConnected = voiceTargetBridge.isAccessibilityConnectedFlow.value,
                    hasEligibleField = voiceTargetBridge.hasEligibleFieldFlow.value
                )
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        repositionOverlayForDisplay()
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunningFlow.value = false
        cancelAutoDismiss()
        enhanceJob?.cancel()
        visibilityObserverJob?.cancel()
        asrObserverJob?.cancel()
        voiceAsrCoordinator.cancelCapture()
        removeBubbleView()
        removePillView()
        serviceScope.cancel()
    }

    private fun startForegroundSafe(includeMicrophone: Boolean) {
        val notification = buildForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (includeMicrophone && voiceAsrCoordinator.hasRecordPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            runCatching { startForeground(NOTIFICATION_ID, notification, type) }
                .onFailure { startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun refreshSavedTonePrefs() {
        selectedTone = keyboardUtil.getVoiceWritingTone()
        selectedWrittenLanguage = keyboardUtil.getDefaultWrittenLanguage()
        customInstruction = keyboardUtil.getVoiceCustomInstruction()
        customInstructionEdit?.let { edit ->
            if (edit.text?.toString() != customInstruction) {
                edit.setText(customInstruction)
            }
        }
    }

    private fun observeFieldVisibility() {
        visibilityObserverJob?.cancel()
        visibilityObserverJob = serviceScope.launch {
            combine(
                voiceTargetBridge.isAccessibilityConnectedFlow,
                voiceTargetBridge.hasEligibleFieldFlow
            ) { a11yConnected, hasField ->
                a11yConnected to hasField
            }.collectLatest { (a11yConnected, hasField) ->
                updateButtonVisibility(a11yConnected, hasField)
            }
        }
    }

    private fun updateButtonVisibility(a11yConnected: Boolean, hasEligibleField: Boolean) {
        val isBusy = phase != OverlayPhase.IDLE || showToneStrip
        // Show floating voice button ONLY when a text field is actively open/focused (or an in-progress voice action is active)
        val shouldShow = isBusy || hasEligibleField
        bubbleView?.visibility = if (shouldShow) View.VISIBLE else View.GONE
        if (!shouldShow) {
            hidePill()
        }
    }

    private fun observeAsrState() {
        asrObserverJob?.cancel()
        asrObserverJob = serviceScope.launch {
            voiceAsrCoordinator.stateFlow.collectLatest { state ->
                // Ignore ASR capture sessions initiated independently by KeyboardIME toolbar
                if (!ownsActiveAsrCapture) return@collectLatest
                when (state) {
                    VoiceAsrCoordinator.CaptureState.Idle -> Unit
                    is VoiceAsrCoordinator.CaptureState.Preparing -> {
                        phase = OverlayPhase.PREPARING
                        statusTitleText?.text = state.engineLabel
                        statusSubText?.text = "Getting microphone ready..."
                        amplitudeBar?.visibility = View.VISIBLE
                        amplitudeBar?.isIndeterminate = true
                        showPill()
                        renderUiState()
                    }
                    is VoiceAsrCoordinator.CaptureState.Listening -> {
                        phase = OverlayPhase.RECORDING
                        val mins = state.elapsedSec / 60
                        val secs = state.elapsedSec % 60
                        val timeStr = String.format("%d:%02d", mins, secs)
                        val langSuffix = if (selectedWrittenLanguage != com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO) {
                            " • ${selectedWrittenLanguage.shortLabel}"
                        } else {
                            ""
                        }
                        statusTitleText?.text = "${state.engineLabel}$langSuffix • $timeStr"
                        statusSubText?.text = if (state.partialText.isNotBlank()) {
                            state.partialText
                        } else {
                            "Listening live — tap Done when finished"
                        }
                        amplitudeBar?.visibility = View.VISIBLE
                        amplitudeBar?.isIndeterminate = false
                        amplitudeBar?.progress = (state.amplitude * 100f).toInt().coerceIn(6, 100)
                        showPill()
                        renderUiState()
                    }
                    is VoiceAsrCoordinator.CaptureState.Transcribing -> {
                        phase = OverlayPhase.TRANSCRIBING
                        statusTitleText?.text = state.engineLabel
                        statusSubText?.text = "Converting speech to text..."
                        amplitudeBar?.visibility = View.VISIBLE
                        amplitudeBar?.isIndeterminate = true
                        showPill()
                        renderUiState()
                    }
                    is VoiceAsrCoordinator.CaptureState.Completed -> Unit
                    is VoiceAsrCoordinator.CaptureState.Failed -> Unit
                }
            }
        }
    }

    private fun isDebouncedTap(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastTapMs < 240L) return true
        lastTapMs = now
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingButton() {
        if (bubbleView != null) return

        val sizePx = dp(56)
        val metrics = resources.displayMetrics
        val initX = (metrics.widthPixels - sizePx - dp(12)).coerceAtLeast(0)
        val initY = (metrics.heightPixels * verticalRatio).toInt().coerceIn(dp(64), (metrics.heightPixels - sizePx - dp(96)).coerceAtLeast(dp(64)))

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initX
            y = initY
        }

        val container = FrameLayout(this).apply {
            contentDescription = "UOAI Floating Voice Assistant Button"
            visibility = if (voiceTargetBridge.hasEligibleFieldFlow.value) View.VISIBLE else View.GONE
            alpha = 0.86f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_INDIGO)
                setStroke(dp(2), COLOR_INDIGO_BORDER)
            }
            elevation = dp(6).toFloat()
        }

        val icon = TextView(this).apply {
            text = "🎙️"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        container.addView(
            icon,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        var longPressRunnable: Runnable? = null

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    longPressed = false
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    val lp = Runnable {
                        if (!moved && phase == OverlayPhase.IDLE) {
                            longPressed = true
                            refreshSavedTonePrefs()
                            showToneStrip = !showToneStrip
                            if (showToneStrip) showPill() else hidePill()
                            renderUiState()
                        }
                    }
                    longPressRunnable = lp
                    mainHandler.postDelayed(lp, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    }
                    if (moved) {
                        val dm = resources.displayMetrics
                        val maxX = (dm.widthPixels - sizePx).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - sizePx - dp(48)).coerceAtLeast(dp(48))
                        params.x = (startX + dx).coerceIn(0, maxX)
                        params.y = (startY + dy).coerceIn(dp(48), maxY)
                        verticalRatio = params.y.toFloat() / dm.heightPixels.coerceAtLeast(1)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    if (!moved && !longPressed) {
                        if (!isDebouncedTap()) {
                            handleFloatingButtonPrimaryTap()
                        }
                    } else if (moved) {
                        val dm = resources.displayMetrics
                        val maxX = (dm.widthPixels - sizePx - dp(12)).coerceAtLeast(0)
                        dockedRight = (params.x + sizePx / 2) >= (dm.widthPixels / 2)
                        params.x = if (dockedRight) maxX else dp(12)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    true
                }
                else -> false
            }
        }

        bubbleParams = params
        bubbleView = container
        bubbleIconText = icon
        try {
            windowManager.addView(container, params)
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding floating voice button: ${e.message}", e)
            bubbleView = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createCompactPill() {
        if (pillRootView != null) return

        val dm = resources.displayMetrics
        val pillWidth = (dm.widthPixels - dp(24)).coerceAtMost(dp(430))
        val params = WindowManager.LayoutParams(
            pillWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(COLOR_SURFACE)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), COLOR_BORDER)
            }
            elevation = dp(4).toFloat()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && isPillFocusable) {
                    setPillFocusable(false)
                }
                false
            }
        }

        // Row 1: Compact status + tone badge + close button
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleView = TextView(this).apply {
            text = "UOAI Voice"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subView = TextView(this).apply {
            text = "Tap button to speak"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(COLOR_TEXT_SECONDARY)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView)
        textCol.addView(subView)
        statusTitleText = titleView
        statusSubText = subView
        topRow.addView(textCol)

        val toneChip = createMiniChip("${selectedTone.emoji} ${selectedTone.title} ▾", COLOR_INDIGO_TINT, COLOR_INDIGO) {
            if (!isDebouncedTap()) {
                showToneStrip = !showToneStrip
                renderUiState()
            }
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = dp(6)
        }
        toneToggleChip = toneChip
        topRow.addView(toneChip)

        val dismissBtn = TextView(this).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
            setPadding(dp(10), dp(4), dp(4), dp(4))
            contentDescription = "Dismiss voice pill"
            setOnClickListener {
                if (!isDebouncedTap()) {
                    cancelActiveVoiceFlow(resetToIdle = true)
                }
            }
        }
        dismissActionChip = dismissBtn
        topRow.addView(dismissBtn)
        root.addView(topRow)

        // Row 2: Thin live amplitude / progress bar
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 15
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(4)
            ).apply {
                topMargin = dp(6)
            }
        }
        amplitudeBar = progress
        root.addView(progress)

        // Row 3: Quick contextual actions (Done / Stop, Undo, Retry with Device ASR, Speak Again)
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val secondaryBtn = createMiniChip("Undo", COLOR_CHIP_BG, COLOR_TEXT_PRIMARY) {
            if (!isDebouncedTap()) handleSecondaryAction()
        }.apply {
            visibility = View.GONE
            (layoutParams as? LinearLayout.LayoutParams)?.rightMargin = dp(6)
        }
        secondaryActionChip = secondaryBtn
        actionsRow.addView(secondaryBtn)

        val primaryBtn = createMiniChip("Done", COLOR_INDIGO, Color.WHITE) {
            if (!isDebouncedTap()) handlePrimaryAction()
        }.apply {
            visibility = View.GONE
        }
        primaryActionChip = primaryBtn
        actionsRow.addView(primaryBtn)
        root.addView(actionsRow)

        // Row 4: Inline 8-Tone Selector Strip (shown only when toggled)
        val toneBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val toneScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        VoiceWritingTone.entries.forEach { tone ->
            val chip = TextView(this).apply {
                text = "${tone.emoji} ${tone.title}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    rightMargin = dp(6)
                }
                setOnClickListener {
                    onToneSelected(tone)
                }
            }
            toneChipViews[tone] = chip
            chipRow.addView(chip)
        }
        toneScroller.addView(chipRow)
        toneBox.addView(toneScroller)

        // Custom instruction mini-bar (visible ONLY when Custom tone is selected)
        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        val customEdit = EditText(this).apply {
            hint = "Custom tone rule (e.g. 'Reply in polite Hinglish')"
            setText(customInstruction)
            setHintTextColor(COLOR_TEXT_HINT)
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isSingleLine = true
            background = GradientDrawable().apply {
                setColor(COLOR_INPUT_BG)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), COLOR_BORDER)
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    setPillFocusable(true)
                    v.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(v, 0)
                }
                false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    customInstruction = s?.toString().orEmpty().trim()
                    keyboardUtil.setVoiceCustomInstruction(customInstruction)
                }
            })
        }
        val applyCustomBtn = createMiniChip("Apply", COLOR_INDIGO, Color.WHITE) {
            setPillFocusable(false)
            if (phase == OverlayPhase.INSERTED && lastRawTranscript.isNotBlank()) {
                reEnhanceLastTranscriptWithCurrentTone()
            } else {
                showToneStrip = false
                if (phase == OverlayPhase.IDLE) hidePill() else renderUiState()
            }
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = dp(6)
        }
        customRow.addView(customEdit)
        customRow.addView(applyCustomBtn)
        customInstructionEdit = customEdit
        customInstructionRow = customRow
        toneBox.addView(customRow)

        toneStripContainer = toneBox
        root.addView(toneBox)

        pillParams = params
        pillRootView = root
        try {
            windowManager.addView(root, params)
            renderUiState()
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding voice status pill: ${e.message}", e)
            pillRootView = null
        }
    }

    private fun handleFloatingButtonPrimaryTap() {
        refreshSavedTonePrefs()
        cancelAutoDismiss()

        when (phase) {
            OverlayPhase.IDLE,
            OverlayPhase.INSERTED,
            OverlayPhase.ERROR -> {
                startVoiceCapture(forcePlatformFallback = false)
            }
            OverlayPhase.RECORDING -> {
                stopCaptureAndProcess()
            }
            OverlayPhase.PREPARING,
            OverlayPhase.TRANSCRIBING,
            OverlayPhase.ENHANCING -> {
                cancelActiveVoiceFlow(resetToIdle = true)
            }
        }
    }

    private fun handlePrimaryAction() {
        when (phase) {
            OverlayPhase.RECORDING -> stopCaptureAndProcess()
            OverlayPhase.INSERTED -> startVoiceCapture(forcePlatformFallback = false)
            OverlayPhase.ERROR -> startVoiceCapture(forcePlatformFallback = suggestPlatformFallbackOnRetry)
            else -> Unit
        }
    }

    private fun handleSecondaryAction() {
        when (phase) {
            OverlayPhase.INSERTED -> {
                val undone = voiceTargetBridge.undoLastInsertion()
                if (undone) {
                    statusTitleText?.text = "Undone"
                    statusSubText?.text = "Reverted last voice insertion"
                    scheduleAutoDismiss(2_200L)
                } else {
                    Toast.makeText(this, "Could not undo in current editor", Toast.LENGTH_SHORT).show()
                }
            }
            OverlayPhase.RECORDING -> {
                cancelActiveVoiceFlow(resetToIdle = true)
            }
            OverlayPhase.ERROR -> {
                // Copy raw/enhanced fallback if available or open Accessibility setup
                if (lastEnhancedText.isNotBlank()) {
                    copyToClipboard(lastEnhancedText)
                    Toast.makeText(this, "Copied enhanced text to clipboard", Toast.LENGTH_SHORT).show()
                } else {
                    cancelActiveVoiceFlow(resetToIdle = true)
                }
            }
            else -> Unit
        }
    }

    private fun startVoiceCapture(forcePlatformFallback: Boolean) {
        setPillFocusable(false)
        showToneStrip = false
        suggestPlatformFallbackOnRetry = false

        if (!voiceAsrCoordinator.hasRecordPermission()) {
            phase = OverlayPhase.ERROR
            statusTitleText?.text = "Microphone Permission Needed"
            statusSubText?.text = "Allow microphone access in UOAI to use voice typing."
            showPill()
            renderUiState()
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(MainActivity.EXTRA_REQUEST_MIC_PERMISSION, true)
                }
            )
            return
        }

        // Elevate FGS type with microphone while actively capturing audio on Android 14+
        startForegroundSafe(includeMicrophone = true)
        ownsActiveAsrCapture = true
        phase = OverlayPhase.PREPARING
        showPill()
        renderUiState()

        voiceAsrCoordinator.startCapture(
            scope = serviceScope,
            forcePlatformFallback = forcePlatformFallback,
            targetLanguage = selectedWrittenLanguage,
            onResult = { asrResult ->
                ownsActiveAsrCapture = false
                startForegroundSafe(includeMicrophone = false)
                onTranscriptCaptured(asrResult)
            },
            onError = { errMsg, suggestPlatform ->
                ownsActiveAsrCapture = false
                startForegroundSafe(includeMicrophone = false)
                phase = OverlayPhase.ERROR
                suggestPlatformFallbackOnRetry = suggestPlatform
                statusTitleText?.text = "Voice Capture Issue"
                statusSubText?.text = errMsg
                amplitudeBar?.visibility = View.GONE
                showPill()
                renderUiState()
                scheduleAutoDismiss(7_000L)
            }
        )
    }

    private fun stopCaptureAndProcess() {
        voiceAsrCoordinator.stopAndTranscribe(
            onResult = { asrResult ->
                ownsActiveAsrCapture = false
                startForegroundSafe(includeMicrophone = false)
                onTranscriptCaptured(asrResult)
            },
            onError = { errMsg, suggestPlatform ->
                ownsActiveAsrCapture = false
                startForegroundSafe(includeMicrophone = false)
                phase = OverlayPhase.ERROR
                suggestPlatformFallbackOnRetry = suggestPlatform
                statusTitleText?.text = "Transcription Issue"
                statusSubText?.text = errMsg
                amplitudeBar?.visibility = View.GONE
                showPill()
                renderUiState()
                scheduleAutoDismiss(7_000L)
            }
        )
    }

    private fun onTranscriptCaptured(asrResult: VoiceAsrCoordinator.AsrResult) {
        val raw = asrResult.transcript.trim()
        if (raw.isEmpty()) {
            phase = OverlayPhase.ERROR
            statusTitleText?.text = "No Speech Detected"
            statusSubText?.text = "Tap the voice button and try speaking clearly."
            amplitudeBar?.visibility = View.GONE
            renderUiState()
            scheduleAutoDismiss(4_000L)
            return
        }

        lastRawTranscript = raw
        phase = OverlayPhase.ENHANCING
        val langTag = if (selectedWrittenLanguage != com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO) {
            " • ${selectedWrittenLanguage.shortLabel}"
        } else {
            ""
        }
        statusTitleText?.text = "Enhancing (${selectedTone.title}$langTag)..."
        statusSubText?.text = raw.take(120)
        amplitudeBar?.visibility = View.VISIBLE
        amplitudeBar?.isIndeterminate = true
        showPill()
        renderUiState()

        enhanceJob?.cancel()
        enhanceJob = serviceScope.launch {
            try {
                val enhanced = voiceToneEnhancer.enhanceTranscript(
                    transcript = raw,
                    tone = selectedTone,
                    customInstruction = customInstruction,
                    targetLanguage = selectedWrittenLanguage
                )
                val finalText = enhanced.enhancedText.ifBlank { raw }
                lastEnhancedText = finalText

                // Insert directly into the tracked target field (preserving existing text & cursor)
                when (val insertRes = voiceTargetBridge.insertEnhancedText(finalText)) {
                    is VoiceTargetBridge.InsertionResult.Inserted -> {
                        phase = OverlayPhase.INSERTED
                        val aiTag = if (enhanced.usedOnDeviceLlm) "Gemma AI" else "Offline AI"
                        statusTitleText?.text = "Inserted • ${selectedTone.title}$langTag ($aiTag)"
                        statusSubText?.text = finalText
                        amplitudeBar?.visibility = View.GONE
                        renderUiState()
                        scheduleAutoDismiss(6_000L)
                    }
                    VoiceTargetBridge.InsertionResult.NoTargetAvailable -> {
                        copyToClipboard(finalText)
                        phase = OverlayPhase.ERROR
                        statusTitleText?.text = "No Target Field Found (Copied)"
                        statusSubText?.text = finalText
                        amplitudeBar?.visibility = View.GONE
                        renderUiState()
                        scheduleAutoDismiss(6_000L)
                    }
                    is VoiceTargetBridge.InsertionResult.Failed -> {
                        copyToClipboard(finalText)
                        phase = OverlayPhase.ERROR
                        statusTitleText?.text = "Copied Enhanced Message"
                        statusSubText?.text = finalText
                        amplitudeBar?.visibility = View.GONE
                        renderUiState()
                        scheduleAutoDismiss(6_000L)
                    }
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly by user
            } catch (e: Exception) {
                phase = OverlayPhase.ERROR
                statusTitleText?.text = "Enhancement Error"
                statusSubText?.text = e.message ?: "Failed to enhance transcript."
                amplitudeBar?.visibility = View.GONE
                renderUiState()
                scheduleAutoDismiss(5_000L)
            }
        }
    }

    private fun onToneSelected(tone: VoiceWritingTone) {
        selectedTone = tone
        keyboardUtil.setVoiceWritingTone(tone)
        renderUiState()

        if (tone == VoiceWritingTone.CUSTOM) {
            customInstructionRow?.visibility = View.VISIBLE
            return
        }

        // If we just inserted a transcript, seamlessly re-enhance & replace in place!
        if (phase == OverlayPhase.INSERTED && lastRawTranscript.isNotBlank()) {
            showToneStrip = false
            reEnhanceLastTranscriptWithCurrentTone()
        } else if (phase == OverlayPhase.IDLE) {
            showToneStrip = false
            hidePill()
            Toast.makeText(this, "Voice tone: ${tone.title}", Toast.LENGTH_SHORT).show()
        } else {
            showToneStrip = false
            renderUiState()
        }
    }

    private fun reEnhanceLastTranscriptWithCurrentTone() {
        val raw = lastRawTranscript.trim()
        if (raw.isEmpty()) return

        cancelAutoDismiss()
        phase = OverlayPhase.ENHANCING
        statusTitleText?.text = "Re-enhancing (${selectedTone.title})..."
        statusSubText?.text = raw.take(120)
        amplitudeBar?.visibility = View.VISIBLE
        amplitudeBar?.isIndeterminate = true
        renderUiState()

        enhanceJob?.cancel()
        enhanceJob = serviceScope.launch {
            try {
                val enhanced = voiceToneEnhancer.enhanceTranscript(
                    transcript = raw,
                    tone = selectedTone,
                    customInstruction = customInstruction,
                    targetLanguage = selectedWrittenLanguage
                )
                val finalText = enhanced.enhancedText.ifBlank { raw }
                lastEnhancedText = finalText

                when (val res = voiceTargetBridge.replaceLastInsertion(finalText)) {
                    is VoiceTargetBridge.InsertionResult.Inserted -> {
                        phase = OverlayPhase.INSERTED
                        statusTitleText?.text = "Updated • ${selectedTone.title}"
                        statusSubText?.text = finalText
                        amplitudeBar?.visibility = View.GONE
                        renderUiState()
                        scheduleAutoDismiss(6_000L)
                    }
                    else -> {
                        copyToClipboard(finalText)
                        phase = OverlayPhase.INSERTED
                        statusTitleText?.text = "Updated (Copied) • ${selectedTone.title}"
                        statusSubText?.text = finalText
                        amplitudeBar?.visibility = View.GONE
                        renderUiState()
                        scheduleAutoDismiss(8_000L)
                    }
                }
            } catch (_: CancellationException) {
            }
        }
    }

    private fun cancelActiveVoiceFlow(resetToIdle: Boolean) {
        cancelAutoDismiss()
        enhanceJob?.cancel()
        enhanceJob = null
        if (ownsActiveAsrCapture) {
            ownsActiveAsrCapture = false
            voiceAsrCoordinator.cancelCapture()
        }
        startForegroundSafe(includeMicrophone = false)
        setPillFocusable(false)
        if (resetToIdle) {
            phase = OverlayPhase.IDLE
            showToneStrip = false
            hidePill()
            renderUiState()
            updateButtonVisibility(
                a11yConnected = voiceTargetBridge.isAccessibilityConnectedFlow.value,
                hasEligibleField = voiceTargetBridge.hasEligibleFieldFlow.value
            )
        }
    }

    private fun renderUiState() {
        // 1. Floating button visuals
        val bg = bubbleView?.background as? GradientDrawable
        when (phase) {
            OverlayPhase.RECORDING -> {
                bubbleView?.alpha = 0.92f
                bg?.setColor(COLOR_RECORDING)
                bg?.setStroke(dp(2), Color.WHITE)
                bubbleIconText?.text = "⏹"
            }
            OverlayPhase.PREPARING,
            OverlayPhase.TRANSCRIBING,
            OverlayPhase.ENHANCING -> {
                bubbleView?.alpha = 0.86f
                bg?.setColor(COLOR_AMBER)
                bg?.setStroke(dp(2), Color.WHITE)
                bubbleIconText?.text = "✨"
            }
            OverlayPhase.INSERTED -> {
                bubbleView?.alpha = 0.86f
                bg?.setColor(COLOR_EMERALD)
                bg?.setStroke(dp(2), Color.WHITE)
                bubbleIconText?.text = "🎙️"
            }
            else -> {
                bubbleView?.alpha = 0.86f
                bg?.setColor(COLOR_INDIGO)
                bg?.setStroke(dp(2), COLOR_INDIGO_BORDER)
                bubbleIconText?.text = "🎙️"
            }
        }

        // 2. Tone badge & inline tone strip
        toneToggleChip?.text = "${selectedTone.emoji} ${selectedTone.title} ▾"
        toneStripContainer?.visibility = if (showToneStrip) View.VISIBLE else View.GONE
        customInstructionRow?.visibility = if (showToneStrip && selectedTone == VoiceWritingTone.CUSTOM) View.VISIBLE else View.GONE
        toneChipViews.forEach { (tone, view) ->
            val selected = tone == selectedTone
            view.background = GradientDrawable().apply {
                setColor(if (selected) COLOR_INDIGO else COLOR_CHIP_BG)
                cornerRadius = dp(14).toFloat()
            }
            view.setTextColor(if (selected) Color.WHITE else COLOR_TEXT_PRIMARY)
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }

        // 3. Action buttons strictly matched to current phase
        when (phase) {
            OverlayPhase.RECORDING -> {
                secondaryActionChip?.apply {
                    text = "Cancel"
                    visibility = View.VISIBLE
                }
                primaryActionChip?.apply {
                    text = "✓ Done"
                    setChipColors(this, COLOR_RECORDING, Color.WHITE)
                    visibility = View.VISIBLE
                }
            }
            OverlayPhase.INSERTED -> {
                secondaryActionChip?.apply {
                    text = "Undo"
                    visibility = View.VISIBLE
                }
                primaryActionChip?.apply {
                    text = "🎙️ Speak Again"
                    setChipColors(this, COLOR_INDIGO, Color.WHITE)
                    visibility = View.VISIBLE
                }
            }
            OverlayPhase.ERROR -> {
                secondaryActionChip?.apply {
                    text = if (lastEnhancedText.isNotBlank()) "Copy" else "Dismiss"
                    visibility = View.VISIBLE
                }
                primaryActionChip?.apply {
                    text = if (suggestPlatformFallbackOnRetry) "Use Device ASR" else "Try Again"
                    setChipColors(this, COLOR_INDIGO, Color.WHITE)
                    visibility = View.VISIBLE
                }
            }
            OverlayPhase.IDLE -> {
                statusTitleText?.text = "Voice Tone (${selectedTone.title})"
                statusSubText?.text = "Tap the floating mic button anytime to speak & insert"
                amplitudeBar?.visibility = View.GONE
                secondaryActionChip?.visibility = View.GONE
                primaryActionChip?.visibility = View.GONE
            }
            else -> {
                secondaryActionChip?.visibility = View.GONE
                primaryActionChip?.visibility = View.GONE
            }
        }
    }

    private fun showPill() {
        pillRootView?.visibility = View.VISIBLE
    }

    private fun hidePill() {
        setPillFocusable(false)
        pillRootView?.visibility = View.GONE
    }

    private fun setPillFocusable(focusable: Boolean) {
        val view = pillRootView ?: return
        val params = pillParams ?: return
        if (isPillFocusable == focusable) return
        isPillFocusable = focusable
        params.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        if (!focusable) {
            customInstructionEdit?.clearFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun scheduleAutoDismiss(delayMs: Long) {
        cancelAutoDismiss()
        val task = Runnable {
            if (phase == OverlayPhase.INSERTED || phase == OverlayPhase.ERROR) {
                phase = OverlayPhase.IDLE
                showToneStrip = false
                hidePill()
                renderUiState()
                updateButtonVisibility(
                    a11yConnected = voiceTargetBridge.isAccessibilityConnectedFlow.value,
                    hasEligibleField = voiceTargetBridge.hasEligibleFieldFlow.value
                )
            }
        }
        autoDismissRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelAutoDismiss() {
        autoDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        autoDismissRunnable = null
    }

    private fun repositionOverlayForDisplay() {
        val dm = resources.displayMetrics
        val sizePx = dp(56)
        bubbleParams?.let { params ->
            val maxX = (dm.widthPixels - sizePx - dp(12)).coerceAtLeast(0)
            val maxY = (dm.heightPixels - sizePx - dp(48)).coerceAtLeast(dp(48))
            params.x = if (dockedRight) maxX else dp(12)
            params.y = (dm.heightPixels * verticalRatio).toInt().coerceIn(dp(48), maxY)
            bubbleView?.let { v -> runCatching { windowManager.updateViewLayout(v, params) } }
        }
        pillParams?.let { params ->
            params.width = (dm.widthPixels - dp(24)).coerceAtMost(dp(430))
            pillRootView?.let { v -> runCatching { windowManager.updateViewLayout(v, params) } }
        }
    }

    private fun removeBubbleView() {
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        bubbleIconText = null
        bubbleParams = null
    }

    private fun removePillView() {
        pillRootView?.let { runCatching { windowManager.removeView(it) } }
        pillRootView = null
        pillParams = null
        toneChipViews.clear()
        isPillFocusable = false
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching { cm.setPrimaryClip(ClipData.newPlainText("UOAI Voice", text)) }
    }

    private fun createMiniChip(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            setChipColors(this, bgColor, textColor)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun setChipColors(view: TextView, bgColor: Int, textColor: Int) {
        view.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(12).toFloat()
        }
        view.setTextColor(textColor)
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Floating AI Voice Assistant",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps the context-aware floating voice-to-text button active."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            200,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val speakIntent = PendingIntent.getService(
            this,
            201,
            Intent(this, FloatingVoiceAssistantService::class.java).apply { action = ACTION_TOGGLE_RECORD },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopOverlayIntent = PendingIntent.getService(
            this,
            202,
            Intent(this, FloatingVoiceAssistantService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_menu_voice_typing)
            .setContentTitle("UOAI Floating Voice Ready")
            .setContentText("Tap the floating mic button on any text field to speak & enhance.")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Voice Input", speakIntent)
            .addAction(0, "Turn Off", stopOverlayIntent)
            .build()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val TAG = "FloatingVoiceAssistant"
        private const val CHANNEL_ID = "uoai_floating_voice_channel"
        private const val NOTIFICATION_ID = 4412

        const val ACTION_START = "com.frogobox.appkeyboard.action.START_FLOATING_VOICE"
        const val ACTION_TOGGLE_RECORD = "com.frogobox.appkeyboard.action.TOGGLE_FLOATING_VOICE"
        const val ACTION_OPEN_TONE_PICKER = "com.frogobox.appkeyboard.action.OPEN_VOICE_TONE"
        const val ACTION_STOP_SERVICE = "com.frogobox.appkeyboard.action.STOP_FLOATING_VOICE"

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        private val COLOR_INDIGO = Color.parseColor("#4F46E5")
        private val COLOR_INDIGO_BORDER = Color.parseColor("#C7D2FE")
        private val COLOR_INDIGO_TINT = Color.parseColor("#CCE0E7FF")
        private val COLOR_RECORDING = Color.parseColor("#DC2626")
        private val COLOR_AMBER = Color.parseColor("#D97706")
        private val COLOR_EMERALD = Color.parseColor("#059669")
        /** Translucent frosted surface (~72% alpha) so the underlying main app stays visible. */
        private val COLOR_SURFACE = Color.parseColor("#B8FFFFFF")
        private val COLOR_BORDER = Color.parseColor("#9994A3B8")
        private val COLOR_TEXT_PRIMARY = Color.parseColor("#0F172A")
        private val COLOR_TEXT_SECONDARY = Color.parseColor("#334155")
        private val COLOR_TEXT_HINT = Color.parseColor("#64748B")
        private val COLOR_INPUT_BG = Color.parseColor("#CCFFFFFF")
        private val COLOR_CHIP_BG = Color.parseColor("#B8E2E8F0")

        fun canDrawOverlays(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        }

        fun startOverlay(context: Context) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingVoiceAssistantService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openTonePicker(context: Context) {
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, FloatingVoiceAssistantService::class.java).apply {
                action = ACTION_OPEN_TONE_PICKER
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopOverlay(context: Context) {
            val intent = Intent(context, FloatingVoiceAssistantService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            runCatching { context.startService(intent) }
        }
    }
}
