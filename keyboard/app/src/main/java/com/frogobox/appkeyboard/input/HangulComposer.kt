package com.frogobox.appkeyboard.input

import android.view.inputmethod.InputConnection

/**
 * Stateful 2-Beolsik Korean Hangul syllable composer.
 * Composes Choseong + Jungseong + Jongseong Jamo into Unicode Hangul syllables (U+AC00..U+D7A3)
 * and supports syllable-by-syllable Backspace decomposition.
 */
class HangulComposer {

    private val choseongList = charArrayOf(
        'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ',
        'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    )

    private val jungseongList = charArrayOf(
        'ㅏ', 'ㅐ', 'ㅑ', 'ㅒ', 'ㅓ', 'ㅔ', 'ㅕ', 'ㅖ', 'ㅗ', 'ㅘ',
        'ㅙ', 'ㅚ', 'ㅛ', 'ㅜ', 'ㅝ', 'ㅞ', 'ㅟ', 'ㅠ', 'ㅡ', 'ㅢ', 'ㅣ'
    )

    private val jongseongList = charArrayOf(
        '\u0000', 'ㄱ', 'ㄲ', 'ㄳ', 'ㄴ', 'ㄵ', 'ㄶ', 'ㄷ', 'ㄹ', 'ㄺ',
        'ㄻ', 'ㄼ', 'ㄽ', 'ㄾ', 'ㄿ', 'ㅀ', 'ㅁ', 'ㅂ', 'ㅄ', 'ㅅ',
        'ㅆ', 'ㅇ', 'ㅈ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'
    )

    private val compoundVowels = mapOf(
        ('ㅗ' to 'ㅏ') to 'ㅘ',
        ('ㅗ' to 'ㅐ') to 'ㅙ',
        ('ㅗ' to 'ㅣ') to 'ㅚ',
        ('ㅜ' to 'ㅓ') to 'ㅝ',
        ('ㅜ' to 'ㅔ') to 'ㅞ',
        ('ㅜ' to 'ㅣ') to 'ㅟ',
        ('ㅡ' to 'ㅣ') to 'ㅢ'
    )

    private val splitCompoundVowel = compoundVowels.entries.associate { (k, v) -> v to k }

    private val compoundFinals = mapOf(
        ('ㄱ' to 'ㅅ') to 'ㄳ',
        ('ㄴ' to 'ㅈ') to 'ㄵ',
        ('ㄴ' to 'ㅎ') to 'ㄶ',
        ('ㄹ' to 'ㄱ') to 'ㄺ',
        ('ㄹ' to 'ㅁ') to 'ㄻ',
        ('ㄹ' to 'ㅂ') to 'ㄼ',
        ('ㄹ' to 'ㅅ') to 'ㄽ',
        ('ㄹ' to 'ㅌ') to 'ㄾ',
        ('ㄹ' to 'ㅍ') to 'ㄿ',
        ('ㄹ' to 'ㅎ') to 'ㅀ',
        ('ㅂ' to 'ㅅ') to 'ㅄ'
    )

    private val splitCompoundFinal = compoundFinals.entries.associate { (k, v) -> v to k }

    private var cho: Int = -1
    private var jung: Int = -1
    private var jong: Int = 0

    fun isComposing(): Boolean = cho != -1 || jung != -1

    fun mapShiftedJamo(ch: Char, isShifted: Boolean): Char {
        if (!isShifted) return ch
        return when (ch) {
            'ㅂ' -> 'ㅃ'
            'ㅈ' -> 'ㅉ'
            'ㄷ' -> 'ㄸ'
            'ㄱ' -> 'ㄲ'
            'ㅅ' -> 'ㅆ'
            'ㅐ' -> 'ㅒ'
            'ㅔ' -> 'ㅖ'
            else -> ch
        }
    }

    fun isJamo(ch: Char): Boolean {
        return choseongList.contains(ch) || jungseongList.contains(ch)
    }

    private fun currentChar(): Char? {
        if (cho != -1 && jung != -1) {
            return (0xAC00 + (cho * 21 + jung) * 28 + jong).toChar()
        }
        if (cho != -1) return choseongList[cho]
        if (jung != -1) return jungseongList[jung]
        return null
    }

    private fun clearState() {
        cho = -1
        jung = -1
        jong = 0
    }

    fun commit(ic: InputConnection?) {
        if (!isComposing()) return
        ic?.finishComposingText()
        clearState()
    }

    fun reset() {
        clearState()
    }

    fun processChar(rawChar: Char, isShifted: Boolean, ic: InputConnection?): Boolean {
        val ch = mapShiftedJamo(rawChar, isShifted)
        if (!isJamo(ch)) {
            commit(ic)
            return false
        }

        val choIdx = choseongList.indexOf(ch)
        val jungIdx = jungseongList.indexOf(ch)

        if (choIdx != -1) {
            // Consonant
            if (cho == -1 && jung == -1) {
                cho = choIdx
                ic?.setComposingText(currentChar().toString(), 1)
            } else if (cho != -1 && jung == -1) {
                // Previous was standalone consonant -> commit it and start new consonant
                ic?.finishComposingText()
                cho = choIdx
                ic?.setComposingText(currentChar().toString(), 1)
            } else if (cho != -1 && jung != -1 && jong == 0) {
                val asJong = jongseongList.indexOf(ch)
                if (asJong > 0) {
                    jong = asJong
                    ic?.setComposingText(currentChar().toString(), 1)
                } else {
                    // Consonant cannot be Jongseong (e.g., ㄸ, ㅃ, ㅉ) -> commit and start new
                    ic?.finishComposingText()
                    clearState()
                    cho = choIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                }
            } else if (cho != -1 && jung != -1 && jong > 0) {
                val prevJongChar = jongseongList[jong]
                val combined = compoundFinals[prevJongChar to ch]
                val combinedIdx = if (combined != null) jongseongList.indexOf(combined) else -1
                if (combinedIdx > 0) {
                    jong = combinedIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                } else {
                    ic?.finishComposingText()
                    clearState()
                    cho = choIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                }
            } else {
                // Standalone vowel followed by consonant
                ic?.finishComposingText()
                clearState()
                cho = choIdx
                ic?.setComposingText(currentChar().toString(), 1)
            }
            return true
        }

        if (jungIdx != -1) {
            // Vowel
            if (cho == -1 && jung == -1) {
                jung = jungIdx
                ic?.setComposingText(currentChar().toString(), 1)
            } else if (cho != -1 && jung == -1) {
                jung = jungIdx
                ic?.setComposingText(currentChar().toString(), 1)
            } else if (cho != -1 && jung != -1 && jong == 0) {
                val prevJungChar = jungseongList[jung]
                val combined = compoundVowels[prevJungChar to ch]
                val combinedIdx = if (combined != null) jungseongList.indexOf(combined) else -1
                if (combinedIdx != -1) {
                    jung = combinedIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                } else {
                    ic?.finishComposingText()
                    clearState()
                    jung = jungIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                }
            } else if (cho != -1 && jung != -1 && jong > 0) {
                // Split final consonant into next syllable's initial consonant
                val prevJongChar = jongseongList[jong]
                val splitPair = splitCompoundFinal[prevJongChar]
                val nextChoChar: Char
                if (splitPair != null) {
                    jong = jongseongList.indexOf(splitPair.first)
                    nextChoChar = splitPair.second
                } else {
                    jong = 0
                    nextChoChar = prevJongChar
                }
                val committedSyllable = currentChar().toString()
                ic?.commitText(committedSyllable, 1)
                cho = choseongList.indexOf(nextChoChar)
                jung = jungIdx
                jong = 0
                ic?.setComposingText(currentChar().toString(), 1)
            } else {
                // Existing standalone vowel + another vowel
                val prevJungChar = jungseongList[jung]
                val combined = compoundVowels[prevJungChar to ch]
                val combinedIdx = if (combined != null) jungseongList.indexOf(combined) else -1
                if (combinedIdx != -1) {
                    jung = combinedIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                } else {
                    ic?.finishComposingText()
                    clearState()
                    jung = jungIdx
                    ic?.setComposingText(currentChar().toString(), 1)
                }
            }
            return true
        }

        return false
    }

    /**
     * Handles Backspace while composing a Hangul syllable; returns true if handled inside composing buffer.
     */
    fun handleBackspace(ic: InputConnection?): Boolean {
        if (!isComposing()) return false
        if (jong > 0) {
            val prevJongChar = jongseongList[jong]
            val split = splitCompoundFinal[prevJongChar]
            jong = if (split != null) jongseongList.indexOf(split.first) else 0
            ic?.setComposingText(currentChar().toString(), 1)
            return true
        }
        if (jung != -1) {
            val prevJungChar = jungseongList[jung]
            val split = splitCompoundVowel[prevJungChar]
            if (split != null) {
                jung = jungseongList.indexOf(split.first)
                ic?.setComposingText(currentChar().toString(), 1)
            } else {
                jung = -1
                val rem = currentChar()
                if (rem != null) {
                    ic?.setComposingText(rem.toString(), 1)
                } else {
                    clearState()
                    ic?.setComposingText("", 1)
                }
            }
            return true
        }
        if (cho != -1) {
            clearState()
            ic?.setComposingText("", 1)
            return true
        }
        return false
    }
}
