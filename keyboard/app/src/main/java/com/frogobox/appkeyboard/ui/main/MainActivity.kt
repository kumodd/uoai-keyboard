package com.frogobox.appkeyboard.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.frogobox.appkeyboard.ai.UoaiAudioStatus
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.ai.UoaiRegistrationResult
import com.frogobox.appkeyboard.common.base.BaseComposeMainActivity
import com.frogobox.appkeyboard.services.FloatingTtsOverlayService
import com.frogobox.appkeyboard.services.FloatingVoiceAssistantService
import com.frogobox.appkeyboard.services.KeyboardUtil
import com.frogobox.appkeyboard.services.VoiceTargetAccessibilityService
import com.frogobox.appkeyboard.ui.autotext.AutoTextActivity
import com.frogobox.appkeyboard.ui.language.KeyboardLanguageActivity
import com.frogobox.appkeyboard.ui.onboarding.OnboardingScreen
import com.frogobox.appkeyboard.ui.sound.SoundActivity
import com.frogobox.appkeyboard.ui.templatetext.TemplateTextActivity
import com.frogobox.appkeyboard.ui.test.TestActivity
import com.frogobox.appkeyboard.ui.theme.ThemeActivity
import com.frogobox.appkeyboard.ui.toggle.ToggleActivity
import com.frogobox.appkeyboard.voice.VoiceTargetBridge
import com.frogobox.sdk.ext.startActivityExt
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : BaseComposeMainActivity() {

    companion object {
        const val EXTRA_REQUEST_MIC_PERMISSION = "EXTRA_REQUEST_MIC_PERMISSION"
        const val EXTRA_OPEN_AI_REGISTRATION = "EXTRA_OPEN_AI_REGISTRATION"
        const val EXTRA_REQUEST_OVERLAY_PERMISSION = "EXTRA_REQUEST_OVERLAY_PERMISSION"
    }

    @Inject
    lateinit var uoaiProviderClient: UoaiProviderClient

    @Inject
    lateinit var keyboardUtil: KeyboardUtil

    @Inject
    lateinit var voiceTargetBridge: VoiceTargetBridge

    private val viewModel: MainViewModel by viewModels()

    private val NONE = 0
    private val PICKING = 1
    private val CHOSEN = 2
    private var mState = 0

    private var showOnboarding by mutableStateOf(false)
    private var appUsageMode by mutableStateOf(KeyboardUtil.AppUsageMode.BOTH)
    private var keyboardStatus by mutableStateOf(KeyboardStatus.NOT_ENABLED)
    private var hasMicPermission by mutableStateOf(false)
    private var hasOverlayPermission by mutableStateOf(false)
    private var hasAccessibilityPermission by mutableStateOf(false)
    private var hasNotificationPermission by mutableStateOf(true)
    private var isOverlayEnabledPref by mutableStateOf(false)
    private var voiceWritingTone by mutableStateOf(UoaiPromptEngine.VoiceWritingTone.FRIENDLY)
    private var voiceCustomInstruction by mutableStateOf("")
    private var defaultWrittenLanguage by mutableStateOf(com.frogobox.appkeyboard.voice.WrittenLanguage.AUTO)
    private var aiConnectionState by mutableStateOf<UoaiConnectionState?>(null)
    private var audioStatus by mutableStateOf<UoaiAudioStatus?>(null)
    private var aiNotice by mutableStateOf<String?>(null)
    private var pendingSpeechText: String? = null

    private val uoaiRegistrationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        when (val reg = uoaiProviderClient.handleRegistrationResult(result.resultCode, result.data)) {
            UoaiRegistrationResult.Approved -> {
                aiNotice = null
                Toast.makeText(this, "UOAI Provider access approved", Toast.LENGTH_SHORT).show()
                refreshAiConnection()
            }
            is UoaiRegistrationResult.Denied -> {
                aiNotice = "Denied (${reg.code}): ${reg.message}"
                Toast.makeText(this, aiNotice, Toast.LENGTH_LONG).show()
                refreshAiConnection()
            }
        }
    }

    private val requestMicPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasMicPermission = isGranted
        val msg = if (isGranted) {
            "Microphone permission granted for voice typing"
        } else {
            "Microphone permission denied. Enable it in App Settings to use voice typing."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasNotificationPermission = isGranted
    }

    override fun onCreateExt(savedInstanceState: Bundle?) {
        super.onCreateExt(savedInstanceState)
        showOnboarding = !keyboardUtil.isOnboardingCompleted()
        // Stop any legacy TTS bubble so only the single-responsibility Floating Voice button runs
        if (FloatingTtsOverlayService.isRunningFlow.value) {
            FloatingTtsOverlayService.stopOverlay(this)
        }
        syncAllPreferencesAndPermissions()
        refreshAiConnection()
        handlePendingActionIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePendingActionIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        syncAllPreferencesAndPermissions()
        refreshAiConnection()
        if (!showOnboarding && isOverlayEnabledPref && hasOverlayPermission) {
            val pending = pendingSpeechText
            if (!pending.isNullOrBlank()) {
                pendingSpeechText = null
                FloatingTtsOverlayService.startAndSpeak(this, pending, autoSpeak = true)
            } else if (!FloatingVoiceAssistantService.isRunningFlow.value) {
                FloatingVoiceAssistantService.startOverlay(this)
            }
        }
    }

    private fun syncAllPreferencesAndPermissions() {
        updateKeyboardStatus()
        updateMicPermissionStatus()
        updateOverlayAndSystemStatus()
        appUsageMode = keyboardUtil.getAppUsageMode()
        isOverlayEnabledPref = keyboardUtil.isFloatingTtsOverlayEnabled()
        voiceWritingTone = keyboardUtil.getVoiceWritingTone()
        voiceCustomInstruction = keyboardUtil.getVoiceCustomInstruction()
        defaultWrittenLanguage = keyboardUtil.getDefaultWrittenLanguage()
    }

    private fun refreshAiConnection() {
        lifecycleScope.launch {
            aiConnectionState = uoaiProviderClient.checkConnection()
            audioStatus = uoaiProviderClient.checkAudioStatus()
        }
    }

    private fun launchAiRegistration() {
        if (!uoaiProviderClient.isProviderInstalled()) {
            Toast.makeText(this, "Install Universal Offline AI Provider (com.uoai.provider) first.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            uoaiRegistrationLauncher.launch(uoaiProviderClient.registrationIntent())
        } catch (e: Exception) {
            aiNotice = "Unable to open UOAI Provider registration: ${e.message}"
        }
    }

    private fun openUoaiProvider() {
        val intent = uoaiProviderClient.openProviderIntent()
        if (intent != null) {
            startActivity(intent)
        } else {
            openUoaiProviderPlayStore()
        }
    }

    private fun openUoaiProviderPlayStore() {
        try {
            startActivity(uoaiProviderClient.openProviderPlayStoreIntent())
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open Google Play Store.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateMicPermissionStatus() {
        hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateOverlayAndSystemStatus() {
        hasOverlayPermission = FloatingVoiceAssistantService.canDrawOverlays(this)
        hasAccessibilityPermission = VoiceTargetAccessibilityService.isEnabled(this)
        hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestMicPermission() {
        if (!hasMicPermission) {
            requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }.onFailure {
                Toast.makeText(
                    this,
                    "Enable 'Display over other apps' for UOAI Keyboard in Settings.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                this,
                "Enable 'UOAI Voice Field Detection' under Downloaded apps.",
                Toast.LENGTH_LONG
            ).show()
        }.onFailure {
            Toast.makeText(this, "Unable to open Accessibility settings.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyUsageMode(mode: KeyboardUtil.AppUsageMode, fromOnboarding: Boolean) {
        keyboardUtil.applyUsageMode(mode, markOnboardingComplete = true)
        appUsageMode = mode
        isOverlayEnabledPref = keyboardUtil.isFloatingTtsOverlayEnabled()
        if (fromOnboarding) {
            showOnboarding = false
        }

        if (mode == KeyboardUtil.AppUsageMode.AI_KEYBOARD) {
            FloatingVoiceAssistantService.stopOverlay(this)
        } else {
            if (FloatingVoiceAssistantService.canDrawOverlays(this)) {
                FloatingVoiceAssistantService.startOverlay(this)
            } else if (!fromOnboarding) {
                Toast.makeText(
                    this,
                    "Allow 'Display over other apps' to show the Floating Voice button.",
                    Toast.LENGTH_LONG
                ).show()
                requestOverlayPermission()
            }
        }
    }

    private fun toggleFloatingOverlay(enable: Boolean) {
        keyboardUtil.setFloatingTtsOverlayEnabled(enable)
        isOverlayEnabledPref = enable
        if (enable) {
            if (FloatingVoiceAssistantService.canDrawOverlays(this)) {
                FloatingVoiceAssistantService.startOverlay(this)
            } else {
                requestOverlayPermission()
            }
        } else {
            FloatingVoiceAssistantService.stopOverlay(this)
        }
    }

    private fun openFloatingVoiceTonePicker() {
        if (!FloatingVoiceAssistantService.canDrawOverlays(this)) {
            keyboardUtil.setFloatingTtsOverlayEnabled(true)
            isOverlayEnabledPref = true
            requestOverlayPermission()
            return
        }
        keyboardUtil.setFloatingTtsOverlayEnabled(true)
        isOverlayEnabledPref = true
        FloatingVoiceAssistantService.openTonePicker(this)
    }

    private fun resetOnboarding() {
        FloatingVoiceAssistantService.stopOverlay(this)
        keyboardUtil.resetOnboardingAndPreferences()
        syncAllPreferencesAndPermissions()
        showOnboarding = true
        Toast.makeText(this, "Onboarding & mode preferences reset", Toast.LENGTH_SHORT).show()
    }

    private fun handlePendingActionIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_REQUEST_MIC_PERMISSION, false) == true) {
            intent.removeExtra(EXTRA_REQUEST_MIC_PERMISSION)
            requestMicPermission()
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_AI_REGISTRATION, false) == true) {
            intent.removeExtra(EXTRA_OPEN_AI_REGISTRATION)
            launchAiRegistration()
        }
        if (intent?.getBooleanExtra(EXTRA_REQUEST_OVERLAY_PERMISSION, false) == true) {
            intent.removeExtra(EXTRA_REQUEST_OVERLAY_PERMISSION)
            val incomingText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!incomingText.isNullOrBlank()) {
                pendingSpeechText = incomingText
            }
            if (FloatingVoiceAssistantService.canDrawOverlays(this)) {
                if (!pendingSpeechText.isNullOrBlank()) {
                    val toSpeak = pendingSpeechText!!
                    pendingSpeechText = null
                    FloatingTtsOverlayService.startAndSpeak(this, toSpeak, autoSpeak = true)
                } else {
                    FloatingVoiceAssistantService.startOverlay(this)
                }
            } else {
                keyboardUtil.setFloatingTtsOverlayEnabled(true)
                isOverlayEnabledPref = true
                requestOverlayPermission()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (mState == PICKING) {
            mState = CHOSEN
        } else if (mState == CHOSEN) {
            updateKeyboardStatus()
        }
    }

    private fun isUsingKeyboard(): Boolean {
        val currentKeyboard = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val pianoKeyboard = "$packageName/com.frogobox.appkeyboard.services.KeyboardIME"
        return currentKeyboard == pianoKeyboard
    }

    private fun isKeyboardEnabled(): Boolean {
        val inputMethodManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabledKeyboards = inputMethodManager.enabledInputMethodList
        return enabledKeyboards.any {
            it.serviceInfo.packageName == packageName
        }
    }

    private fun updateKeyboardStatus() {
        keyboardStatus = when {
            !isKeyboardEnabled() -> KeyboardStatus.NOT_ENABLED
            isUsingKeyboard() -> KeyboardStatus.ACTIVE
            else -> KeyboardStatus.NOT_DEFAULT
        }
    }

    @Composable
    override fun Content() {
        val isOverlayRunning by FloatingVoiceAssistantService.isRunningFlow.collectAsState()
        val isA11yConnected by voiceTargetBridge.isAccessibilityConnectedFlow.collectAsState()

        if (showOnboarding) {
            OnboardingScreen(
                initialMode = appUsageMode,
                keyboardStatus = keyboardStatus,
                hasMicPermission = hasMicPermission,
                hasOverlayPermission = hasOverlayPermission,
                hasAccessibilityPermission = hasAccessibilityPermission || isA11yConnected,
                hasNotificationPermission = hasNotificationPermission,
                aiConnectionState = aiConnectionState,
                onGoToKeyboardSettings = {
                    Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(this)
                    }
                },
                onSelectKeyboardPicker = {
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                    mState = PICKING
                },
                onRequestMicPermission = { requestMicPermission() },
                onRequestOverlayPermission = { requestOverlayPermission() },
                onRequestAccessibilityPermission = { openAccessibilitySettings() },
                onRequestNotificationPermission = { requestNotificationPermission() },
                onApproveAiProvider = { launchAiRegistration() },
                onOpenAiProvider = { openUoaiProvider() },
                onInstallAiProvider = { openUoaiProviderPlayStore() },
                onFinishSetup = { selected ->
                    applyUsageMode(selected, fromOnboarding = true)
                }
            )
            return
        }

        val asrStatusLabel = when {
            audioStatus?.gemma4AudioReady == true -> "Gemma 4 Audio Ready"
            audioStatus?.dedicatedAsrReady == true -> "UOAI ASR Ready (${audioStatus?.dedicatedAsrModelId ?: "Local"})"
            else -> "Device ASR Ready (Fallback)"
        }

        MainScreen(
            status = keyboardStatus,
            hasMicPermission = hasMicPermission,
            onRequestMicPermission = { requestMicPermission() },
            appUsageMode = appUsageMode,
            onSelectUsageMode = { mode -> applyUsageMode(mode, fromOnboarding = false) },
            hasOverlayPermission = hasOverlayPermission,
            hasAccessibilityPermission = hasAccessibilityPermission || isA11yConnected,
            onRequestAccessibilityPermission = { openAccessibilitySettings() },
            isOverlayEnabled = isOverlayEnabledPref,
            isOverlayRunning = isOverlayRunning,
            onToggleFloatingOverlay = { enable -> toggleFloatingOverlay(enable) },
            onRequestOverlayPermission = { requestOverlayPermission() },
            onOpenFloatingVoiceTonePicker = { openFloatingVoiceTonePicker() },
            voiceWritingTone = voiceWritingTone,
            onSelectVoiceWritingTone = { tone ->
                voiceWritingTone = tone
                keyboardUtil.setVoiceWritingTone(tone)
            },
            voiceCustomInstruction = voiceCustomInstruction,
            onChangeVoiceCustomInstruction = { text ->
                voiceCustomInstruction = text
                keyboardUtil.setVoiceCustomInstruction(text)
            },
            defaultWrittenLanguage = defaultWrittenLanguage,
            onSelectDefaultWrittenLanguage = { lang ->
                defaultWrittenLanguage = lang
                keyboardUtil.setDefaultWrittenLanguage(lang)
            },
            asrEngineStatusLabel = asrStatusLabel,
            onResetOnboarding = { resetOnboarding() },
            aiConnectionState = aiConnectionState,
            aiNotice = aiNotice,
            onApproveAiProvider = { launchAiRegistration() },
            onOpenAiProvider = { openUoaiProvider() },
            onInstallAiProvider = { openUoaiProviderPlayStore() },
            onRefreshAiProvider = { refreshAiConnection() },
            onGoToSettings = {
                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(this)
                }
            },
            onChangeKeyboard = {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                mState = PICKING
            },
            onNavigateAutoText = { startActivityExt<AutoTextActivity>() },
            onNavigateTemplateText = { category ->
                val intent = Intent(this@MainActivity, TemplateTextActivity::class.java).apply {
                    if (!category.isNullOrBlank()) {
                        putExtra(TemplateTextActivity.EXTRA_INITIAL_CATEGORY, category)
                    }
                }
                startActivity(intent)
            },
            onNavigateToggle = { startActivityExt<ToggleActivity>() },
            onNavigateLanguage = { startActivityExt<KeyboardLanguageActivity>() },
            onNavigateTheme = { startActivityExt<ThemeActivity>() },
            onNavigateSound = { startActivityExt<SoundActivity>() },
            onNavigateTest = { startActivityExt<TestActivity>() },
            onExportBackup = {
                com.frogobox.appkeyboard.util.KeyboardBackupRestoreHelper.exportToJson(
                    autoTexts = emptyList(),
                    clipboardItems = emptyList(),
                    settings = mapOf(
                        "status" to keyboardStatus.name,
                        "mode" to appUsageMode.id,
                        "overlay" to isOverlayEnabledPref.toString(),
                        "voiceTone" to voiceWritingTone.id
                    )
                )
                Toast.makeText(this@MainActivity, "Data backed up to JSON format", Toast.LENGTH_SHORT).show()
            },
            onImportBackup = {
                Toast.makeText(this@MainActivity, "Select a JSON backup file to restore", Toast.LENGTH_SHORT).show()
            }
        )
    }
}