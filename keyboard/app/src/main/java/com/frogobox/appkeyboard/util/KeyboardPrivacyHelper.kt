package com.frogobox.appkeyboard.util

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.view.inputmethod.EditorInfoCompat

/**
 * Utility helper for detecting password fields, incognito mode, no-suggestions, and input restrictions.
 * Ensures zero credential leakage, suppresses predictive word generation, and isolates clipboard history.
 */
object KeyboardPrivacyHelper {

    /**
     * Checks if the given [EditorInfo] represents a password or PIN field.
     */
    fun isPasswordField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        val isTextPassword = inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )

        val isNumberPassword = inputClass == InputType.TYPE_CLASS_NUMBER && (
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )

        return isTextPassword || isNumberPassword
    }

    /**
     * Checks if the target field requested no personalized learning (e.g. Incognito browser tab).
     */
    fun isNoPersonalizedLearning(info: EditorInfo?): Boolean {
        if (info == null) return false
        return (info.imeOptions and EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
    }

    /**
     * Combines password field checks and no-personalized-learning checks to determine
     * whether the keyboard should operate in Incognito / Privacy Guard mode.
     */
    fun isIncognitoOrPassword(info: EditorInfo?): Boolean {
        return isPasswordField(info) || isNoPersonalizedLearning(info)
    }

    /**
     * Checks if the target text field explicitly disabled predictions/suggestions via TYPE_TEXT_FLAG_NO_SUGGESTIONS.
     */
    fun isNoSuggestions(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_TEXT &&
            (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
    }

    /**
     * Checks if the target field is numeric, phone, or date/time.
     */
    fun isNumericOrSpecialClass(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE ||
            inputClass == InputType.TYPE_CLASS_DATETIME
    }

    /**
     * Returns true when predictive suggestions, dictionary lookup, learning, and spacebar autocorrection
     * must be disabled for the active field.
     */
    fun shouldDisablePredictions(info: EditorInfo?): Boolean {
        return isIncognitoOrPassword(info) || isNoSuggestions(info) || isNumericOrSpecialClass(info)
    }

    /**
     * Returns true when AI Assistant rewriting should be disabled (passwords, numeric fields, or no-suggestions/code fields).
     */
    fun shouldDisableAiAssistant(info: EditorInfo?): Boolean {
        return isIncognitoOrPassword(info) || isNoSuggestions(info) || isNumericOrSpecialClass(info)
    }

    /**
     * Returns true when sentence auto-capitalization is appropriate for the active field.
     */
    fun isAutoCapitalizationAllowed(info: EditorInfo?): Boolean {
        if (info == null) return true
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return false
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass != InputType.TYPE_CLASS_TEXT) return false
        if (isPasswordField(info) || isNoSuggestions(info)) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_FILTER
        ) {
            return false
        }
        return (inputType and (
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            )) != 0
    }
}
