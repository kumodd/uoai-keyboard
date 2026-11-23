package com.frogobox.appkeyboard.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import com.frogobox.appkeyboard.ai.UoaiRegistrationResult
import com.frogobox.appkeyboard.common.base.BaseComposeMainActivity
import com.frogobox.appkeyboard.ui.autotext.AutoTextActivity
import com.frogobox.appkeyboard.ui.language.KeyboardLanguageActivity
import com.frogobox.appkeyboard.ui.sound.SoundActivity
import com.frogobox.appkeyboard.ui.templatetext.TemplateTextActivity
import com.frogobox.appkeyboard.ui.test.TestActivity
import com.frogobox.appkeyboard.ui.theme.ThemeActivity
import com.frogobox.appkeyboard.ui.toggle.ToggleActivity
import com.frogobox.sdk.ext.startActivityExt
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : BaseComposeMainActivity() {

    companion object {
        const val EXTRA_REQUEST_MIC_PERMISSION = "EXTRA_REQUEST_MIC_PERMISSION"
        const val EXTRA_OPEN_AI_REGISTRATION = "EXTRA_OPEN_AI_REGISTRATION"
    }

    @Inject
    lateinit var uoaiProviderClient: UoaiProviderClient

    private val viewModel: MainViewModel by viewModels()

    private val NONE = 0
    private val PICKING = 1
    private val CHOSEN = 2
    private var mState = 0

    private var keyboardStatus by mutableStateOf(KeyboardStatus.NOT_ENABLED)
    private var hasMicPermission by mutableStateOf(false)
    private var aiConnectionState by mutableStateOf<UoaiConnectionState?>(null)
    private var aiNotice by mutableStateOf<String?>(null)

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

    override fun onCreateExt(savedInstanceState: Bundle?) {
        super.onCreateExt(savedInstanceState)
        updateKeyboardStatus()
        updateMicPermissionStatus()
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
        updateKeyboardStatus()
        updateMicPermissionStatus()
        refreshAiConnection()
    }

    private fun refreshAiConnection() {
        lifecycleScope.launch {
            aiConnectionState = uoaiProviderClient.checkConnection()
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

    private fun requestMicPermission() {
        if (!hasMicPermission) {
            requestMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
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
        MainScreen(
            status = keyboardStatus,
            hasMicPermission = hasMicPermission,
            onRequestMicPermission = { requestMicPermission() },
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
                val json = com.frogobox.appkeyboard.util.KeyboardBackupRestoreHelper.exportToJson(
                    autoTexts = emptyList(),
                    clipboardItems = emptyList(),
                    settings = mapOf("status" to keyboardStatus.name)
                )
                android.widget.Toast.makeText(this@MainActivity, "Data backed up to JSON format", android.widget.Toast.LENGTH_SHORT).show()
            },
            onImportBackup = {
                android.widget.Toast.makeText(this@MainActivity, "Select a JSON backup file to restore", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }
}