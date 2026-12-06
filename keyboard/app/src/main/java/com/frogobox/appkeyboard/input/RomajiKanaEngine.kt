package com.frogobox.appkeyboard.input

import android.view.inputmethod.InputConnection

/**
 * Offline Japanese Romaji -> Hiragana composer with Katakana and common Kanji candidate conversion.
 */
class RomajiKanaEngine {

    private val romajiToHiragana = mapOf(
        "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
        "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
        "sa" to "さ", "shi" to "し", "si" to "し", "su" to "す", "se" to "せ", "so" to "そ",
        "ta" to "た", "chi" to "ち", "ti" to "ち", "tsu" to "つ", "tu" to "つ", "te" to "て", "to" to "と",
        "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
        "ha" to "は", "hi" to "ひ", "fu" to "ふ", "hu" to "ふ", "he" to "へ", "ho" to "ほ",
        "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
        "ya" to "や", "yu" to "ゆ", "yo" to "よ",
        "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
        "wa" to "わ", "wo" to "を", "nn" to "ん", "n'" to "ん",
        "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
        "za" to "ざ", "ji" to "じ", "zi" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
        "da" to "だ", "di" to "ぢ", "du" to "づ", "de" to "で", "do" to "ど",
        "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
        "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
        "kya" to "きゃ", "kyu" to "きゅ", "kyo" to "きょ",
        "sha" to "しゃ", "shu" to "しゅ", "sho" to "しょ",
        "cha" to "ちゃ", "chu" to "ちゅ", "cho" to "ちょ",
        "nya" to "にゃ", "nyu" to "にゅ", "nyo" to "にょ",
        "hya" to "ひゃ", "hyu" to "ひゅ", "hyo" to "ひょ",
        "mya" to "みゃ", "myu" to "みゅ", "myo" to "みょ",
        "rya" to "りゃ", "ryu" to "りゅ", "ryo" to "りょ",
        "gya" to "ぎゃ", "gyu" to "ぎゅ", "gyo" to "ぎょ",
        "ja" to "じゃ", "ju" to "じゅ", "jo" to "じょ",
        "bya" to "びゃ", "byu" to "びゅ", "byo" to "びょ",
        "pya" to "ぴゃ", "pyu" to "ぴゅ", "pyo" to "ぴょ",
        "la" to "ぁ", "li" to "ぃ", "lu" to "ぅ", "le" to "ぇ", "lo" to "ぉ",
        "ltu" to "っ", "xtu" to "っ", "-" to "ー"
    )

    private val kanjiDictionary = mapOf(
        "こんにちは" to listOf("今日は", "こんにちは"),
        "こんばんは" to listOf("今晩は", "こんばんは"),
        "おはよう" to listOf("お早う", "おはよう"),
        "ありがとう" to listOf("有り難う", "ありがとう"),
        "にほん" to listOf("日本"),
        "にほんご" to listOf("日本語"),
        "とうきょう" to listOf("東京"),
        "わたし" to listOf("私"),
        "きょう" to listOf("今日"),
        "あした" to listOf("明日"),
        "きのう" to listOf("昨日"),
        "です" to listOf("です"),
        "ます" to listOf("ます"),
        "てすと" to listOf("テスト"),
        "きーぼーど" to listOf("キーボード"),
        "あんどろいど" to listOf("アンドロイド"),
        "にゅうりょく" to listOf("入力"),
        "へんかん" to listOf("変換"),
        "かくにん" to listOf("確認"),
        "せってい" to listOf("設定"),
        "ほぞん" to listOf("保存"),
        "さくじょ" to listOf("削除"),
        "けんさく" to listOf("検索"),
        "そうしん" to listOf("送信"),
        "でんわ" to listOf("電話"),
        "めーる" to listOf("メール"),
        "じかん" to listOf("時間"),
        "ひと" to listOf("人"),
        "ことば" to listOf("言葉"),
        "もじ" to listOf("文字"),
        "えいご" to listOf("英語")
    )

    private val composedKana = StringBuilder()
    private val pendingRomaji = StringBuilder()

    fun isComposing(): Boolean = composedKana.isNotEmpty() || pendingRomaji.isNotEmpty()

    fun getComposingText(): String = composedKana.toString() + pendingRomaji.toString()

    fun processChar(ch: Char, ic: InputConnection?): Boolean {
        val lower = ch.lowercaseChar()
        if (lower !in 'a'..'z' && lower != '-') {
            if (isComposing()) {
                flushFinalN()
                commit(ic)
            }
            return false
        }

        // Handle double consonant -> sokuon 'っ' (except 'n')
        if (pendingRomaji.length == 1 && pendingRomaji[0] == lower && lower != 'n' && lower !in "aeiou-") {
            composedKana.append('っ')
            // keep one consonant in pendingRomaji
            updateComposing(ic)
            return true
        }

        // Handle 'n' followed by consonant (not 'y', 'n', or vowel)
        if (pendingRomaji.toString() == "n" && lower !in "aeiouyn") {
            composedKana.append('ん')
            pendingRomaji.clear()
        }

        pendingRomaji.append(lower)
        val buf = pendingRomaji.toString()
        val exact = romajiToHiragana[buf]
        if (exact != null) {
            composedKana.append(exact)
            pendingRomaji.clear()
        } else if (romajiToHiragana.keys.none { it.startsWith(buf) }) {
            // Try matching suffix or drop leading char
            val first = pendingRomaji[0]
            pendingRomaji.deleteCharAt(0)
            if (first == 'n') {
                composedKana.append('ん')
            } else {
                composedKana.append(first)
            }
            val retry = romajiToHiragana[pendingRomaji.toString()]
            if (retry != null) {
                composedKana.append(retry)
                pendingRomaji.clear()
            }
        }

        updateComposing(ic)
        return true
    }

    fun handleBackspace(ic: InputConnection?): Boolean {
        if (!isComposing()) return false
        if (pendingRomaji.isNotEmpty()) {
            pendingRomaji.deleteCharAt(pendingRomaji.length - 1)
        } else if (composedKana.isNotEmpty()) {
            composedKana.deleteCharAt(composedKana.length - 1)
        }
        if (isComposing()) {
            updateComposing(ic)
        } else {
            ic?.setComposingText("", 1)
        }
        return true
    }

    fun getCandidates(): List<String> {
        if (!isComposing()) return emptyList()
        val kanaPreview = buildString {
            append(composedKana)
            if (pendingRomaji.toString() == "n") append('ん') else append(pendingRomaji)
        }
        val results = LinkedHashSet<String>()
        kanjiDictionary[kanaPreview]?.forEach { results.add(it) }
        results.add(kanaPreview)
        val katakana = toKatakana(kanaPreview)
        if (katakana != kanaPreview) {
            results.add(katakana)
        }
        return results.toList()
    }

    fun commitCandidate(candidate: String, ic: InputConnection?) {
        composedKana.clear()
        pendingRomaji.clear()
        ic?.commitText(candidate, 1)
    }

    fun commit(ic: InputConnection?) {
        if (!isComposing()) return
        flushFinalN()
        val text = getComposingText()
        composedKana.clear()
        pendingRomaji.clear()
        ic?.commitText(text, 1)
    }

    fun reset() {
        composedKana.clear()
        pendingRomaji.clear()
    }

    private fun flushFinalN() {
        if (pendingRomaji.toString() == "n") {
            composedKana.append('ん')
            pendingRomaji.clear()
        }
    }

    private fun updateComposing(ic: InputConnection?) {
        ic?.setComposingText(getComposingText(), 1)
    }

    private fun toKatakana(hiragana: String): String {
        val sb = StringBuilder(hiragana.length)
        for (ch in hiragana) {
            if (ch in '\u3041'..'\u3096') {
                sb.append((ch.code + 0x60).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
