package com.frogobox.appkeyboard.ui.onboarding

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frogobox.appkeyboard.ai.UoaiConnectionState
import com.frogobox.appkeyboard.services.KeyboardUtil
import com.frogobox.appkeyboard.ui.main.KeyboardStatus
import com.frogobox.appkeyboard.ui.theme.compose.FrogoStatusSuccess
import com.frogobox.appkeyboard.ui.theme.compose.FrogoStatusWarning

@Composable
fun OnboardingScreen(
    initialMode: KeyboardUtil.AppUsageMode,
    keyboardStatus: KeyboardStatus,
    hasMicPermission: Boolean,
    hasOverlayPermission: Boolean,
    hasAccessibilityPermission: Boolean = false,
    hasNotificationPermission: Boolean,
    aiConnectionState: UoaiConnectionState?,
    onGoToKeyboardSettings: () -> Unit,
    onSelectKeyboardPicker: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestAccessibilityPermission: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit,
    onApproveAiProvider: () -> Unit,
    onOpenAiProvider: () -> Unit,
    onInstallAiProvider: () -> Unit,
    onFinishSetup: (KeyboardUtil.AppUsageMode) -> Unit,
    modifier: Modifier = Modifier
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var selectedModeId by rememberSaveable { mutableStateOf(initialMode.id) }
    val selectedMode = KeyboardUtil.AppUsageMode.fromId(selectedModeId)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            if (step == 0) {
                ChooseModeStep(
                    selectedMode = selectedMode,
                    onSelectMode = { selectedModeId = it.id },
                    onContinue = { step = 1 },
                    modifier = Modifier.weight(1f)
                )
            } else {
                PermissionsAndSettingsStep(
                    selectedMode = selectedMode,
                    keyboardStatus = keyboardStatus,
                    hasMicPermission = hasMicPermission,
                    hasOverlayPermission = hasOverlayPermission,
                    hasAccessibilityPermission = hasAccessibilityPermission,
                    hasNotificationPermission = hasNotificationPermission,
                    aiConnectionState = aiConnectionState,
                    onBack = { step = 0 },
                    onGoToKeyboardSettings = onGoToKeyboardSettings,
                    onSelectKeyboardPicker = onSelectKeyboardPicker,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onRequestAccessibilityPermission = onRequestAccessibilityPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onApproveAiProvider = onApproveAiProvider,
                    onOpenAiProvider = onOpenAiProvider,
                    onInstallAiProvider = onInstallAiProvider,
                    onFinish = { onFinishSetup(selectedMode) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChooseModeStep(
    selectedMode: KeyboardUtil.AppUsageMode,
    onSelectMode: (KeyboardUtil.AppUsageMode) -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "100% ON-DEVICE • PRIVATE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "How do you want to use UOAI?",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp
                ),
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Pick your experience below. Both features work independently, and you can switch modes anytime in Settings.",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(14.dp))

            OnboardingModeCard(
                mode = KeyboardUtil.AppUsageMode.AI_KEYBOARD,
                emoji = "⌨️",
                title = "AI Keyboard",
                description = "Enable AI-powered keyboard tools: grammar fix, email drafting, tone rewrites, expansion, summaries & smart suggestions.",
                highlights = listOf("AI Assistant", "Smart Predictions", "Multilingual"),
                isSelected = selectedMode == KeyboardUtil.AppUsageMode.AI_KEYBOARD,
                badge = null,
                onClick = { onSelectMode(KeyboardUtil.AppUsageMode.AI_KEYBOARD) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OnboardingModeCard(
                mode = KeyboardUtil.AppUsageMode.VOICE_TYPING,
                emoji = "🎙️",
                title = "Voice Typing",
                description = "Always-visible floating voice-to-text assistant with Gemma 4 ASR, AI tone enhancement & direct field insertion.",
                highlights = listOf("Floating Voice Button", "Gemma 4 ASR", "8 Writing Tones"),
                isSelected = selectedMode == KeyboardUtil.AppUsageMode.VOICE_TYPING,
                badge = null,
                onClick = { onSelectMode(KeyboardUtil.AppUsageMode.VOICE_TYPING) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OnboardingModeCard(
                mode = KeyboardUtil.AppUsageMode.BOTH,
                emoji = "✨",
                title = "Both",
                description = "Full AI Keyboard plus the context-aware Floating AI Voice-to-Text assistant operating independently.",
                highlights = listOf("AI Keyboard", "Floating AI Voice", "Auto Field Insert"),
                isSelected = selectedMode == KeyboardUtil.AppUsageMode.BOTH,
                badge = "RECOMMENDED",
                onClick = { onSelectMode(KeyboardUtil.AppUsageMode.BOTH) }
            )

            Spacer(modifier = Modifier.height(16.dp))
        }

        Button(
            onClick = onContinue,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Text(
                text = "Continue with ${selectedMode.title}",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingModeCard(
    mode: KeyboardUtil.AppUsageMode,
    emoji: String,
    title: String,
    description: String,
    highlights: List<String>,
    isSelected: Boolean,
    badge: String?,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = emoji, fontSize = 20.sp)
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (badge != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = badge,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else Color.Transparent
                        )
                        .then(
                            if (!isSelected) {
                                Modifier.background(
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                    CircleShape
                                )
                            } else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected ${mode.title}",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                highlights.forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                    ) {
                        Text(
                            text = tag,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsAndSettingsStep(
    selectedMode: KeyboardUtil.AppUsageMode,
    keyboardStatus: KeyboardStatus,
    hasMicPermission: Boolean,
    hasOverlayPermission: Boolean,
    hasAccessibilityPermission: Boolean,
    hasNotificationPermission: Boolean,
    aiConnectionState: UoaiConnectionState?,
    onBack: () -> Unit,
    onGoToKeyboardSettings: () -> Unit,
    onSelectKeyboardPicker: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestAccessibilityPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onApproveAiProvider: () -> Unit,
    onOpenAiProvider: () -> Unit,
    onInstallAiProvider: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val includeVoiceAndOverlay = selectedMode == KeyboardUtil.AppUsageMode.VOICE_TYPING ||
        selectedMode == KeyboardUtil.AppUsageMode.BOTH

    val isKeyboardEnabled = keyboardStatus != KeyboardStatus.NOT_ENABLED
    val isKeyboardActive = keyboardStatus == KeyboardStatus.ACTIVE

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Change Mode",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Set Up ${selectedMode.title}",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Grant permissions and enable settings needed for your choice.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SetupChecklistCard(
                stepLabel = "1",
                title = "Enable UOAI Keyboard",
                subtitle = if (selectedMode == KeyboardUtil.AppUsageMode.VOICE_TYPING) {
                    "Required for voice typing inside any text field."
                } else {
                    "Turn on UOAI Keyboard in Android Input Settings."
                },
                isDone = isKeyboardEnabled,
                actionLabel = if (isKeyboardEnabled) "Done ✓" else "Enable",
                onAction = onGoToKeyboardSettings
            )

            SetupChecklistCard(
                stepLabel = "2",
                title = "Select as Active Keyboard",
                subtitle = "Switch your default input method to UOAI Keyboard.",
                isDone = isKeyboardActive,
                actionLabel = if (isKeyboardActive) "Active ✓" else "Select",
                onAction = onSelectKeyboardPicker
            )

            val (aiDone, aiActionLabel, aiActionCallback, aiDesc) = when (aiConnectionState) {
                is UoaiConnectionState.Connected -> Quad(
                    true,
                    "Ready ✓",
                    onOpenAiProvider,
                    "On-device LLM connected: ${aiConnectionState.modelName}"
                )
                is UoaiConnectionState.NeedsRegistration -> Quad(
                    false,
                    "Approve",
                    onApproveAiProvider,
                    "Approve local access to com.uoai.provider for private Gemma AI."
                )
                is UoaiConnectionState.ProviderNotRunning,
                is UoaiConnectionState.ModelNotReady -> Quad(
                    false,
                    "Start AI",
                    onOpenAiProvider,
                    "Open UOAI Provider and start your offline Gemma model."
                )
                UoaiConnectionState.ProviderNotInstalled -> Quad(
                    false,
                    "Install",
                    onInstallAiProvider,
                    "Optional: install UOAI Provider for on-device Gemma AI (local rules work offline too)."
                )
                else -> Quad(
                    false,
                    "Open AI",
                    onOpenAiProvider,
                    "Checking local UOAI Provider status..."
                )
            }

            SetupChecklistCard(
                stepLabel = "3",
                title = "On-Device AI Provider",
                subtitle = aiDesc,
                isDone = aiDone,
                actionLabel = aiActionLabel,
                onAction = aiActionCallback
            )

            if (includeVoiceAndOverlay) {
                SetupChecklistCard(
                    stepLabel = "4",
                    title = "Microphone Permission",
                    subtitle = "Needed to transcribe speech during Voice Typing.",
                    isDone = hasMicPermission,
                    actionLabel = if (hasMicPermission) "Allowed ✓" else "Allow",
                    onAction = onRequestMicPermission
                )

                SetupChecklistCard(
                    stepLabel = "5",
                    title = "Floating Voice Overlay",
                    subtitle = "Shows the floating AI voice button over apps whenever an editable field is detected.",
                    isDone = hasOverlayPermission,
                    actionLabel = if (hasOverlayPermission) "Allowed ✓" else "Allow",
                    onAction = onRequestOverlayPermission
                )

                SetupChecklistCard(
                    stepLabel = "6",
                    title = "Editable Field Auto-Detection",
                    subtitle = "Detects text fields across apps & browsers (even unfocused) and inserts enhanced speech at cursor.",
                    isDone = hasAccessibilityPermission,
                    actionLabel = if (hasAccessibilityPermission) "Active ✓" else "Enable",
                    onAction = onRequestAccessibilityPermission
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    SetupChecklistCard(
                        stepLabel = "7",
                        title = "Overlay Notification",
                        subtitle = "Keeps the floating voice assistant reliable in Android.",
                        isDone = hasNotificationPermission,
                        actionLabel = if (hasNotificationPermission) "Allowed ✓" else "Allow",
                        onAction = onRequestNotificationPermission
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = onFinish,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Text(
                text = "Finish Setup & Start Using UOAI",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            )
        }
    }
}

@Composable
private fun SetupChecklistCard(
    stepLabel: String,
    title: String,
    subtitle: String,
    isDone: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isDone) FrogoStatusSuccess.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (isDone) FrogoStatusSuccess else MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                if (isDone) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text(
                        text = stepLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 16.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (isDone) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = FrogoStatusSuccess.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = actionLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = FrogoStatusSuccess,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, FrogoStatusWarning),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        text = actionLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
