package com.frogobox.appkeyboard.voice

/**
 * Pure, framework-independent editable field eligibility classifier, fallback target selector,
 * and cursor-preserving text insertion merger used by [com.frogobox.appkeyboard.services.VoiceTargetAccessibilityService]
 * and [com.frogobox.appkeyboard.services.KeyboardIME].
 */
object TextInsertionMerger {

    data class EditableNodeMeta(
        val className: String,
        val roleDescription: String = "",
        val isEditable: Boolean,
        val isEnabled: Boolean,
        val isVisibleToUser: Boolean,
        val isPassword: Boolean,
        val supportsSetText: Boolean,
        val supportsPaste: Boolean = false,
        val widthPx: Int,
        val heightPx: Int,
        val isFocused: Boolean = false,
        val isMultiLine: Boolean = false
    )

    data class MergeResult(
        val mergedText: String,
        val insertedSegment: String,
        val newSelectionStart: Int,
        val newSelectionEnd: Int
    )

    private val NON_TEXT_ROLES = listOf(
        "button",
        "checkbox",
        "check box",
        "radio",
        "switch",
        "toggle",
        "tab",
        "slider",
        "seekbar"
    )

    private val EDITABLE_CLASS_OR_ROLE_HINTS = listOf(
        "edittext",
        "autocompletetextview",
        "multiautocompletetextview",
        "searchview",
        "textarea",
        "textbox",
        "searchbox",
        "edit box",
        "contenteditable"
    )

    /**
     * Determines whether an accessibility node represents an eligible editable text field
     * (native EditText, Compose TextField, WebView/Chrome `<textarea>`, `<input type="text">`,
     * `<input type="search">`, or `contenteditable` element), regardless of focus state.
     */
    fun isEligibleEditableNode(meta: EditableNodeMeta): Boolean {
        if (!meta.isEnabled || !meta.isVisibleToUser || meta.isPassword) return false
        if (meta.widthPx <= 0 || meta.heightPx <= 0) return false

        val clsLower = meta.className.lowercase()
        val roleLower = meta.roleDescription.lowercase()

        if (meta.isEditable) {
            // Guard against non-text widgets that rarely expose editable flags
            if (NON_TEXT_ROLES.any { roleLower.contains(it) } &&
                EDITABLE_CLASS_OR_ROLE_HINTS.none { clsLower.contains(it) || roleLower.contains(it) }
            ) {
                return false
            }
            return true
        }

        if (meta.supportsSetText || meta.supportsPaste) {
            if (NON_TEXT_ROLES.any { roleLower.contains(it) || clsLower.endsWith(".$it") }) {
                return false
            }
            if (EDITABLE_CLASS_OR_ROLE_HINTS.any { clsLower.contains(it) || roleLower.contains(it) }) {
                return true
            }
        }
        return false
    }

    /**
     * Picks the best visible editable field when no field has previously received focus
     * (or the previously focused field is no longer available).
     * Prefers focused -> multiline/composer boxes -> largest visible editable input.
     */
    fun selectBestFallbackIndex(candidates: List<EditableNodeMeta>): Int {
        if (candidates.isEmpty()) return -1
        var bestIdx = -1
        var bestScore = Long.MIN_VALUE

        candidates.forEachIndexed { idx, node ->
            if (!isEligibleEditableNode(node)) return@forEachIndexed
            var score = (node.widthPx.toLong() * node.heightPx.toLong()).coerceAtMost(2_000_000L)
            if (node.isFocused) score += 10_000_000L
            if (node.isMultiLine || node.heightPx >= 110) score += 2_500_000L
            if (node.supportsSetText) score += 500_000L
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }
        return bestIdx
    }

    /**
     * Merges [textToInsert] into [existingText] at `[selectionStart..selectionEnd]` while
     * preserving existing content, avoiding overwriting unrelated text, ignoring placeholder hints,
     * and maintaining clean spacing & cursor placement.
     */
    fun mergeAtCursor(
        existingText: String?,
        isShowingHint: Boolean,
        textToInsert: String,
        selectionStart: Int,
        selectionEnd: Int
    ): MergeResult {
        val cleanInsert = textToInsert.trim()
        val base = if (isShowingHint || existingText == null) "" else existingText

        if (cleanInsert.isEmpty()) {
            val safePos = selectionEnd.takeIf { it in 0..base.length } ?: base.length
            return MergeResult(
                mergedText = base,
                insertedSegment = "",
                newSelectionStart = safePos,
                newSelectionEnd = safePos
            )
        }

        val hasValidSelection = selectionStart in 0..base.length &&
            selectionEnd in 0..base.length &&
            selectionStart <= selectionEnd

        val start = if (hasValidSelection) selectionStart else base.length
        val end = if (hasValidSelection) selectionEnd else base.length

        val prefix = base.substring(0, start)
        val suffix = base.substring(end)

        val needsLeadingSpace = prefix.isNotEmpty() &&
            !prefix.last().isWhitespace() &&
            !prefix.last().let { it == '(' || it == '[' || it == '"' || it == '\'' || it == '\n' } &&
            !cleanInsert.first().let { it == ',' || it == '.' || it == '!' || it == '?' || it == ';' || it == ':' }

        val needsTrailingSpace = suffix.isNotEmpty() &&
            !suffix.first().isWhitespace() &&
            !suffix.first().let { it == ',' || it == '.' || it == '!' || it == '?' || it == ';' || it == ':' || it == ')' || it == ']' }

        val segment = buildString {
            if (needsLeadingSpace) append(' ')
            append(cleanInsert)
            if (needsTrailingSpace) append(' ')
        }

        val merged = prefix + segment + suffix
        val newCursor = prefix.length + segment.length - if (needsTrailingSpace) 1 else 0

        return MergeResult(
            mergedText = merged,
            insertedSegment = segment,
            newSelectionStart = newCursor,
            newSelectionEnd = newCursor
        )
    }

    /**
     * Prepares spacing for direct [android.view.inputmethod.InputConnection.commitText] insertion
     * without erasing surrounding text.
     */
    fun prepareForInputConnection(
        textBeforeCursor: String?,
        textAfterCursor: String?,
        textToInsert: String
    ): String {
        val cleanInsert = textToInsert.trim()
        if (cleanInsert.isEmpty()) return ""

        val before = textBeforeCursor.orEmpty()
        val after = textAfterCursor.orEmpty()

        val needsLeadingSpace = before.isNotEmpty() &&
            !before.last().isWhitespace() &&
            before.last() !in setOf('(', '[', '"', '\'', '\n') &&
            cleanInsert.first() !in setOf(',', '.', '!', '?', ';', ':')

        val needsTrailingSpace = after.isNotEmpty() &&
            !after.first().isWhitespace() &&
            after.first() !in setOf(',', '.', '!', '?', ';', ':', ')', ']')

        return buildString {
            if (needsLeadingSpace) append(' ')
            append(cleanInsert)
            if (needsTrailingSpace) append(' ')
        }
    }
}
