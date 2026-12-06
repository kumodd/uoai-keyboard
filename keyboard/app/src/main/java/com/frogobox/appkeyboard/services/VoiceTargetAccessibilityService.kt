package com.frogobox.appkeyboard.services

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.frogobox.appkeyboard.voice.TextInsertionMerger
import com.frogobox.appkeyboard.voice.VoiceTargetBridge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Context-aware AccessibilityService powering always-visible floating voice button detection
 * and reliable cursor-preserving text insertion across native Android apps and web browsers
 * (`<textarea>`, `<input type="text">`, `<input type="search">`, `contenteditable`, `EditText`).
 *
 * Key guarantees:
 * - Detects eligible visible editable fields even when NOT focused.
 * - Dynamically tracks fields added/removed by UI/DOM updates.
 * - Retains the most recently focused eligible field and never switches targets to the overlay button.
 * - Falls back to the most suitable visible editable field if none has been focused yet or the target disappeared.
 */
@AndroidEntryPoint
class VoiceTargetAccessibilityService : AccessibilityService(), VoiceTargetBridge.AccessibilityTargetInserter {

    @Inject lateinit var voiceTargetBridge: VoiceTargetBridge
    @Inject lateinit var keyboardUtil: KeyboardUtil

    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanRunnable: Runnable? = null

    private var mostRecentlyFocusedNode: AccessibilityNodeInfo? = null
    private var mostRecentlyFocusedPackage: String? = null

    private data class InsertionSnapshot(
        val targetNode: AccessibilityNodeInfo,
        val previousText: String,
        val previousSelectionStart: Int,
        val previousSelectionEnd: Int,
        val wasShowingHint: Boolean
    )

    private var lastSnapshot: InsertionSnapshot? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "VoiceTargetAccessibilityService connected")
        voiceTargetBridge.registerAccessibilityInserter(this)
        scheduleFieldScan(immediate = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventType = event.eventType
        when (eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                trackFocusedEditableFromEvent(event)
                scheduleFieldScan(immediate = false)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                scheduleFieldScan(immediate = true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                scheduleFieldScan(immediate = false)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        scanRunnable?.let { mainHandler.removeCallbacks(it) }
        scanRunnable = null
        clearTrackedTarget()
        clearSnapshot()
        voiceTargetBridge.registerAccessibilityInserter(null)
    }

    override fun requestFieldRescan() {
        scheduleFieldScan(immediate = true)
    }

    private fun trackFocusedEditableFromEvent(event: AccessibilityEvent) {
        val source = event.source ?: return
        try {
            // Never allow overlay or IME windows to replace the user's tracked target field
            val winType = source.window?.type
            if (winType != null && winType != AccessibilityWindowInfo.TYPE_APPLICATION) {
                return
            }
            val meta = extractMeta(source)
            if (TextInsertionMerger.isEligibleEditableNode(meta)) {
                val copy = AccessibilityNodeInfo.obtain(source)
                replaceTrackedTarget(copy, source.packageName?.toString())
            }
        } catch (_: Exception) {
        } finally {
            safeRecycle(source)
        }
    }

    private fun scheduleFieldScan(immediate: Boolean) {
        scanRunnable?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable { performFieldScan() }
        scanRunnable = task
        mainHandler.postDelayed(task, if (immediate) 40L else 110L)
    }

    private fun performFieldScan() {
        val appRoots = collectActiveApplicationRoots()
        if (appRoots.isEmpty()) {
            voiceTargetBridge.updateAccessibilityFieldState(
                eligibleCount = 0,
                hasFocusedTarget = false,
                isTextFieldActive = false,
                appPackage = null
            )
            return
        }

        val activePkg = appRoots.firstOrNull()?.packageName?.toString()
        val eligibleCount = countEligibleFields(appRoots)
        val imeWindowVisible = isImeWindowCurrentlyVisible()

        // Check live input focus inside the active application window
        var liveFocusedEditable = false
        for (root in appRoots) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                val eligible = TextInsertionMerger.isEligibleEditableNode(extractMeta(focused))
                if (eligible) {
                    liveFocusedEditable = true
                    replaceTrackedTarget(AccessibilityNodeInfo.obtain(focused), focused.packageName?.toString())
                }
                safeRecycle(focused)
                if (liveFocusedEditable) break
            }
        }

        // Validate tracked focus target still belongs to active app and exists on screen
        var hasValidFocusedTarget = liveFocusedEditable
        val tracked = mostRecentlyFocusedNode
        if (!hasValidFocusedTarget && tracked != null) {
            val samePkg = mostRecentlyFocusedPackage == null || activePkg == null || mostRecentlyFocusedPackage == activePkg
            if (samePkg && isNodeStillEligible(tracked)) {
                hasValidFocusedTarget = true
            } else if (!samePkg) {
                clearTrackedTarget()
            }
        }

        // A text field is considered active/open ONLY when:
        // 1. An IME / soft keyboard window is open on screen alongside an eligible/focused field, OR
        // 2. A hardware keyboard is connected and an editable field currently holds input focus.
        val hasHardwareKeyboard = resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS &&
            resources.configuration.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO
        val isTextFieldActive = (imeWindowVisible && (eligibleCount > 0 || hasValidFocusedTarget)) ||
            (hasHardwareKeyboard && liveFocusedEditable)

        appRoots.forEach { safeRecycle(it) }

        voiceTargetBridge.updateAccessibilityFieldState(
            eligibleCount = eligibleCount,
            hasFocusedTarget = hasValidFocusedTarget,
            isTextFieldActive = isTextFieldActive,
            appPackage = activePkg
        )

        // Ensure floating voice overlay service starts only when an active text field opens
        if (isTextFieldActive &&
            keyboardUtil.isFloatingTtsOverlayEnabled() &&
            FloatingVoiceAssistantService.canDrawOverlays(this) &&
            !FloatingVoiceAssistantService.isRunningFlow.value
        ) {
            FloatingVoiceAssistantService.startOverlay(this)
        }
    }

    private fun isImeWindowCurrentlyVisible(): Boolean {
        return runCatching {
            windows.orEmpty().any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrDefault(false)
    }

    override fun insertIntoTargetField(text: String): VoiceTargetBridge.InsertionResult {
        val target = resolveBestTargetNode() ?: return VoiceTargetBridge.InsertionResult.NoTargetAvailable
        return try {
            insertIntoNode(target, text, recordSnapshot = true)
        } finally {
            safeRecycle(target)
        }
    }

    override fun replaceLastInserted(newText: String): VoiceTargetBridge.InsertionResult {
        val snap = lastSnapshot ?: return insertIntoTargetField(newText)
        val node = snap.targetNode
        if (!isNodeStillEligible(node)) {
            return insertIntoTargetField(newText)
        }

        val merged = TextInsertionMerger.mergeAtCursor(
            existingText = snap.previousText,
            isShowingHint = snap.wasShowingHint,
            textToInsert = newText,
            selectionStart = snap.previousSelectionStart,
            selectionEnd = snap.previousSelectionEnd
        )

        val setOk = applyTextAndSelection(node, merged.mergedText, merged.newSelectionStart, merged.newSelectionEnd)
        return if (setOk) {
            VoiceTargetBridge.InsertionResult.Inserted(merged.insertedSegment, "Accessibility (Re-tone)")
        } else {
            VoiceTargetBridge.InsertionResult.Failed("Unable to update target field with new tone.")
        }
    }

    override fun undoLastInserted(): Boolean {
        val snap = lastSnapshot ?: return false
        val node = snap.targetNode
        if (!isNodeStillEligible(node)) {
            clearSnapshot()
            return false
        }
        val restored = applyTextAndSelection(
            node,
            if (snap.wasShowingHint) "" else snap.previousText,
            snap.previousSelectionStart,
            snap.previousSelectionEnd
        )
        if (restored) {
            clearSnapshot()
        }
        return restored
    }

    private fun insertIntoNode(
        target: AccessibilityNodeInfo,
        textToInsert: String,
        recordSnapshot: Boolean
    ): VoiceTargetBridge.InsertionResult {
        target.refresh()
        val isHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && target.isShowingHintText
        val existing = target.text?.toString().orEmpty()
        val selStart = target.textSelectionStart
        val selEnd = target.textSelectionEnd

        if (recordSnapshot) {
            replaceSnapshot(
                InsertionSnapshot(
                    targetNode = AccessibilityNodeInfo.obtain(target),
                    previousText = existing,
                    previousSelectionStart = selStart,
                    previousSelectionEnd = selEnd,
                    wasShowingHint = isHint
                )
            )
        }

        if (!target.isFocused) {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            target.refresh()
        }

        val merged = TextInsertionMerger.mergeAtCursor(
            existingText = existing,
            isShowingHint = isHint,
            textToInsert = textToInsert,
            selectionStart = selStart,
            selectionEnd = selEnd
        )

        // Primary path: ACTION_SET_TEXT + ACTION_SET_SELECTION (preserves existing text & cursor cleanly)
        if (applyTextAndSelection(target, merged.mergedText, merged.newSelectionStart, merged.newSelectionEnd)) {
            return VoiceTargetBridge.InsertionResult.Inserted(merged.insertedSegment, "Accessibility")
        }

        // Secondary path for WebView / Chrome contenteditable elements that ignore ACTION_SET_TEXT
        val pasted = pasteSegmentFallback(target, merged.insertedSegment)
        if (pasted) {
            return VoiceTargetBridge.InsertionResult.Inserted(merged.insertedSegment, "Accessibility Paste")
        }

        return VoiceTargetBridge.InsertionResult.Failed("Target field rejected text insertion.")
    }

    private fun applyTextAndSelection(
        node: AccessibilityNodeInfo,
        fullText: String,
        selStart: Int,
        selEnd: Int
    ): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, fullText)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok && selStart >= 0 && selEnd >= selStart) {
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, selStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, selEnd)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        }
        return ok
    }

    private fun pasteSegmentFallback(node: AccessibilityNodeInfo, segment: String): Boolean {
        return try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val previousClip = cm.primaryClip
            cm.setPrimaryClip(ClipData.newPlainText("UOAI Voice", segment))
            val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (previousClip != null) {
                mainHandler.postDelayed({
                    runCatching { cm.setPrimaryClip(previousClip) }
                }, 400L)
            }
            pasted
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveBestTargetNode(): AccessibilityNodeInfo? {
        val roots = collectActiveApplicationRoots()
        val activePkg = roots.firstOrNull()?.packageName?.toString()

        // 1. Validate most recently focused eligible field first
        val tracked = mostRecentlyFocusedNode
        if (tracked != null) {
            val samePkg = mostRecentlyFocusedPackage == null || activePkg == null || mostRecentlyFocusedPackage == activePkg
            if (samePkg && isNodeStillEligible(tracked)) {
                roots.forEach { safeRecycle(it) }
                return AccessibilityNodeInfo.obtain(tracked)
            }
        }

        // 2. Check live input-focused node in active application window
        for (root in roots) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                if (TextInsertionMerger.isEligibleEditableNode(extractMeta(focused))) {
                    replaceTrackedTarget(AccessibilityNodeInfo.obtain(focused), focused.packageName?.toString())
                    roots.forEach { safeRecycle(it) }
                    return focused
                } else {
                    safeRecycle(focused)
                }
            }
        }

        // 3. Fallback: pick best visible eligible editable field even if none has ever been focused
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, TextInsertionMerger.EditableNodeMeta>>()
        for (root in roots) {
            collectEligibleNodes(root, candidates, depth = 0)
        }
        roots.forEach { safeRecycle(it) }

        val bestIdx = TextInsertionMerger.selectBestFallbackIndex(candidates.map { it.second })
        var winner: AccessibilityNodeInfo? = null
        candidates.forEachIndexed { idx, (node, _) ->
            if (idx == bestIdx) {
                winner = node
            } else {
                safeRecycle(node)
            }
        }
        winner?.let {
            replaceTrackedTarget(AccessibilityNodeInfo.obtain(it), it.packageName?.toString())
        }
        return winner
    }

    private fun collectActiveApplicationRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            val interactive = windows.orEmpty()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { if (it.isActive) 1 else 0 }
            for (win in interactive) {
                val root = win.root
                if (root != null) {
                    result.add(root)
                }
            }
        }
        if (result.isEmpty()) {
            rootInActiveWindow?.let { root ->
                val winType = root.window?.type
                if (winType == null || winType == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    result.add(root)
                } else {
                    safeRecycle(root)
                }
            }
        }
        return result
    }

    private fun countEligibleFields(roots: List<AccessibilityNodeInfo>): Int {
        var count = 0
        val visited = intArrayOf(0)
        for (root in roots) {
            count += countEligibleRecursive(root, depth = 0, visited = visited)
            if (visited[0] >= MAX_TRAVERSED_NODES) break
        }
        return count
    }

    private fun countEligibleRecursive(
        node: AccessibilityNodeInfo,
        depth: Int,
        visited: IntArray
    ): Int {
        if (depth > MAX_TREE_DEPTH || visited[0] >= MAX_TRAVERSED_NODES) return 0
        visited[0]++

        var count = 0
        if (TextInsertionMerger.isEligibleEditableNode(extractMeta(node))) {
            count++
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (visited[0] >= MAX_TRAVERSED_NODES) break
            val child = node.getChild(i) ?: continue
            try {
                count += countEligibleRecursive(child, depth + 1, visited)
            } finally {
                safeRecycle(child)
            }
        }
        return count
    }

    private fun collectEligibleNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<Pair<AccessibilityNodeInfo, TextInsertionMerger.EditableNodeMeta>>,
        depth: Int
    ) {
        if (depth > MAX_TREE_DEPTH || out.size >= 30) return
        val meta = extractMeta(node)
        if (TextInsertionMerger.isEligibleEditableNode(meta)) {
            out.add(AccessibilityNodeInfo.obtain(node) to meta)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= 30) break
            val child = node.getChild(i) ?: continue
            try {
                collectEligibleNodes(child, out, depth + 1)
            } finally {
                safeRecycle(child)
            }
        }
    }

    private fun isNodeStillEligible(node: AccessibilityNodeInfo): Boolean {
        return try {
            if (!node.refresh()) return false
            TextInsertionMerger.isEligibleEditableNode(extractMeta(node))
        } catch (_: Exception) {
            false
        }
    }

    private fun extractMeta(node: AccessibilityNodeInfo): TextInsertionMerger.EditableNodeMeta {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val actions = node.actionList.orEmpty()
        val supportsSetText = actions.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        val supportsPaste = actions.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
        val roleDesc = node.extras?.getCharSequence("AccessibilityNodeInfo.roleDescription")?.toString().orEmpty()

        return TextInsertionMerger.EditableNodeMeta(
            className = node.className?.toString().orEmpty(),
            roleDescription = roleDesc,
            isEditable = node.isEditable,
            isEnabled = node.isEnabled,
            isVisibleToUser = node.isVisibleToUser,
            isPassword = node.isPassword,
            supportsSetText = supportsSetText,
            supportsPaste = supportsPaste,
            widthPx = rect.width().coerceAtLeast(0),
            heightPx = rect.height().coerceAtLeast(0),
            isFocused = node.isFocused,
            isMultiLine = node.isMultiLine
        )
    }

    private fun replaceTrackedTarget(node: AccessibilityNodeInfo, pkg: String?) {
        val old = mostRecentlyFocusedNode
        mostRecentlyFocusedNode = node
        mostRecentlyFocusedPackage = pkg
        if (old != null && old !== node) {
            safeRecycle(old)
        }
    }

    private fun clearTrackedTarget() {
        mostRecentlyFocusedNode?.let { safeRecycle(it) }
        mostRecentlyFocusedNode = null
        mostRecentlyFocusedPackage = null
    }

    private fun replaceSnapshot(snapshot: InsertionSnapshot) {
        lastSnapshot?.targetNode?.let { safeRecycle(it) }
        lastSnapshot = snapshot
    }

    private fun clearSnapshot() {
        lastSnapshot?.targetNode?.let { safeRecycle(it) }
        lastSnapshot = null
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { node.recycle() }
        }
    }

    companion object {
        private const val TAG = "VoiceTargetA11y"
        private const val MAX_TREE_DEPTH = 36
        private const val MAX_TRAVERSED_NODES = 420

        fun isEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, VoiceTargetAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentStr = splitter.next()
                val parsed = ComponentName.unflattenFromString(componentStr)
                if (parsed != null && parsed == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}
