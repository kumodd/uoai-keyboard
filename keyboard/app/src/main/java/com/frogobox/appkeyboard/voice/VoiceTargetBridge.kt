package com.frogobox.appkeyboard.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates live editable field visibility and cursor-preserving text insertion between
 * [com.frogobox.appkeyboard.services.VoiceTargetAccessibilityService],
 * [com.frogobox.appkeyboard.services.KeyboardIME], and
 * [com.frogobox.appkeyboard.services.FloatingVoiceAssistantService].
 */
@Singleton
class VoiceTargetBridge @Inject constructor() {

    sealed interface InsertionResult {
        data class Inserted(val insertedText: String, val method: String) : InsertionResult
        data object NoTargetAvailable : InsertionResult
        data class Failed(val reason: String) : InsertionResult
    }

    interface ImeInsertBridge {
        fun hasLiveEditableConnection(): Boolean
        fun insertAtCursor(text: String): InsertionResult
        fun replaceLastInserted(previousInserted: String, newText: String): InsertionResult
        fun undoLastInserted(previousInserted: String): Boolean
    }

    interface AccessibilityTargetInserter {
        fun insertIntoTargetField(text: String): InsertionResult
        fun replaceLastInserted(newText: String): InsertionResult
        fun undoLastInserted(): Boolean
        fun requestFieldRescan()
    }

    private val _isAccessibilityConnectedFlow = MutableStateFlow(false)
    val isAccessibilityConnectedFlow: StateFlow<Boolean> = _isAccessibilityConnectedFlow.asStateFlow()

    private val _hasEligibleFieldFlow = MutableStateFlow(false)
    val hasEligibleFieldFlow: StateFlow<Boolean> = _hasEligibleFieldFlow.asStateFlow()

    private val _eligibleFieldCountFlow = MutableStateFlow(0)
    val eligibleFieldCountFlow: StateFlow<Int> = _eligibleFieldCountFlow.asStateFlow()

    private val _activeAppPackageFlow = MutableStateFlow<String?>(null)
    val activeAppPackageFlow: StateFlow<String?> = _activeAppPackageFlow.asStateFlow()

    private val _targetSummaryFlow = MutableStateFlow("Waiting for editable field")
    val targetSummaryFlow: StateFlow<String> = _targetSummaryFlow.asStateFlow()

    @Volatile
    private var imeBridge: ImeInsertBridge? = null

    @Volatile
    private var accessibilityInserter: AccessibilityTargetInserter? = null

    @Volatile
    private var accessibilityHasActiveField = false

    @Volatile
    private var imeHasEditableField = false

    @Volatile
    private var lastInsertionViaIme = false

    @Volatile
    private var lastImeInsertedSegment = ""

    fun registerImeBridge(bridge: ImeInsertBridge?, hasEditableConnection: Boolean) {
        imeBridge = bridge
        imeHasEditableField = bridge != null && hasEditableConnection
        recomputeHasEligibleField()
    }

    fun registerAccessibilityInserter(inserter: AccessibilityTargetInserter?) {
        accessibilityInserter = inserter
        _isAccessibilityConnectedFlow.value = inserter != null
        if (inserter == null) {
            accessibilityHasActiveField = false
            _eligibleFieldCountFlow.value = 0
        }
        recomputeHasEligibleField()
    }

    fun updateAccessibilityFieldState(
        eligibleCount: Int,
        hasFocusedTarget: Boolean,
        isTextFieldActive: Boolean = hasFocusedTarget && eligibleCount > 0,
        appPackage: String?
    ) {
        accessibilityHasActiveField = isTextFieldActive
        _eligibleFieldCountFlow.value = eligibleCount
        _activeAppPackageFlow.value = appPackage
        _targetSummaryFlow.value = when {
            isTextFieldActive -> "Active text field ready"
            eligibleCount > 0 -> "Tap a text field to activate voice"
            else -> "No active text field"
        }
        recomputeHasEligibleField()
    }

    private fun recomputeHasEligibleField() {
        _hasEligibleFieldFlow.value = accessibilityHasActiveField || imeHasEditableField
    }

    fun requestRescan() {
        accessibilityInserter?.requestFieldRescan()
    }

    fun insertEnhancedText(text: String): InsertionResult {
        val clean = text.trim()
        if (clean.isEmpty()) return InsertionResult.Failed("Nothing to insert.")

        // 1. Prefer active KeyboardIME InputConnection when live on the focused field for exact cursor fidelity
        val ime = imeBridge
        if (ime != null && ime.hasLiveEditableConnection()) {
            val res = ime.insertAtCursor(clean)
            if (res is InsertionResult.Inserted) {
                lastInsertionViaIme = true
                lastImeInsertedSegment = res.insertedText
                return res
            }
        }

        // 2. Accessibility target inserter (works even when field is unfocused or another keyboard is active)
        val a11y = accessibilityInserter
        if (a11y != null) {
            val res = a11y.insertIntoTargetField(clean)
            if (res is InsertionResult.Inserted) {
                lastInsertionViaIme = false
                lastImeInsertedSegment = ""
            }
            return res
        }

        return InsertionResult.NoTargetAvailable
    }

    fun replaceLastInsertion(newText: String): InsertionResult {
        val clean = newText.trim()
        if (clean.isEmpty()) return InsertionResult.Failed("Empty replacement.")

        if (lastInsertionViaIme && lastImeInsertedSegment.isNotEmpty()) {
            val ime = imeBridge
            if (ime != null && ime.hasLiveEditableConnection()) {
                val res = ime.replaceLastInserted(lastImeInsertedSegment, clean)
                if (res is InsertionResult.Inserted) {
                    lastImeInsertedSegment = res.insertedText
                    return res
                }
            }
        }

        val a11y = accessibilityInserter
        if (a11y != null) {
            return a11y.replaceLastInserted(clean)
        }
        return InsertionResult.NoTargetAvailable
    }

    fun undoLastInsertion(): Boolean {
        if (lastInsertionViaIme && lastImeInsertedSegment.isNotEmpty()) {
            val ime = imeBridge
            if (ime != null && ime.hasLiveEditableConnection()) {
                val undone = ime.undoLastInserted(lastImeInsertedSegment)
                if (undone) {
                    lastImeInsertedSegment = ""
                    return true
                }
            }
        }
        return accessibilityInserter?.undoLastInserted() ?: false
    }
}
