package com.frogobox.appkeyboard.util

import com.frogobox.libkeyboard.ui.main.ItemMainKeyboard

/**
 * Accessibility and TalkBack helper providing phonetic spelling,
 * descriptive semantic labels, and spoken announcements for screen reader users.
 */
object KeyboardAccessibilityHelper {

    private val PHONETIC_MAP = mapOf(
        'A' to "Letter A, Alpha",
        'B' to "Letter B, Bravo",
        'C' to "Letter C, Charlie",
        'D' to "Letter D, Delta",
        'E' to "Letter E, Echo",
        'F' to "Letter F, Foxtrot",
        'G' to "Letter G, Golf",
        'H' to "Letter H, Hotel",
        'I' to "Letter I, India",
        'J' to "Letter J, Juliet",
        'K' to "Letter K, Kilo",
        'L' to "Letter L, Lima",
        'M' to "Letter M, Mike",
        'N' to "Letter N, November",
        'O' to "Letter O, Oscar",
        'P' to "Letter P, Papa",
        'Q' to "Letter Q, Quebec",
        'R' to "Letter R, Romeo",
        'S' to "Letter S, Sierra",
        'T' to "Letter T, Tango",
        'U' to "Letter U, Uniform",
        'V' to "Letter V, Victor",
        'W' to "Letter W, Whiskey",
        'X' to "Letter X, X-ray",
        'Y' to "Letter Y, Yankee",
        'Z' to "Letter Z, Zulu"
    )

    /**
     * Resolves a spoken accessibility description for a given character code.
     */
    fun getKeyDescription(code: Int, isShifted: Boolean = false): String {
        return when (code) {
            ItemMainKeyboard.KEYCODE_DELETE -> "Delete previous character"
            ItemMainKeyboard.KEYCODE_SHIFT -> if (isShifted) "Shift key on" else "Shift key off"
            ItemMainKeyboard.KEYCODE_SPACE -> "Space"
            ItemMainKeyboard.KEYCODE_ENTER -> "Send or New Line"
            ItemMainKeyboard.KEYCODE_MODE_CHANGE -> "Switch symbols or numbers"
            ItemMainKeyboard.KEYCODE_EMOJI -> "Open emoji and stickers panel"
            ItemMainKeyboard.KEYCODE_TAB -> "Tab key"
            ItemMainKeyboard.KEYCODE_ARROW_LEFT -> "Cursor left"
            ItemMainKeyboard.KEYCODE_ARROW_RIGHT -> "Cursor right"
            ItemMainKeyboard.KEYCODE_ARROW_UP -> "Cursor up"
            ItemMainKeyboard.KEYCODE_ARROW_DOWN -> "Cursor down"
            else -> {
                if (code <= 0) return ""
                val ch = code.toChar()
                val upper = ch.uppercaseChar()
                PHONETIC_MAP[upper] ?: "Character $ch"
            }
        }
    }

    /**
     * Generates accessible announcements for layout and mode changes.
     */
    fun getModeAnnouncement(mode: String): String {
        return when (mode.uppercase()) {
            "SPLIT" -> "Split keyboard mode enabled for two-thumb typing"
            "LEFT" -> "Left one-handed mode enabled"
            "RIGHT" -> "Right one-handed mode enabled"
            "OFF" -> "Full-width keyboard mode enabled"
            "INCOGNITO" -> "Incognito privacy mode enabled. History and suggestions are disabled"
            else -> "$mode mode"
        }
    }
}
