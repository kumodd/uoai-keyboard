package com.frogobox.appkeyboard.voice

import java.util.Locale

/**
 * Default written output language options configurable in UOAI Settings.
 * Applies consistently across Floating Voice Assistant, Keyboard Voice Typing,
 * and Keyboard AI Assistant rewrites.
 */
enum class WrittenLanguage(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val emoji: String,
    val examplePreview: String,
    val promptInstruction: String,
    val asrLanguageHint: String?
) {
    AUTO(
        id = "auto",
        displayName = "Auto (Match Spoken / Input)",
        shortLabel = "Auto",
        emoji = "🌐",
        examplePreview = "Writes in the same language & script you speak or type.",
        promptInstruction = "",
        asrLanguageHint = null
    ),
    HINGLISH(
        id = "hinglish",
        displayName = "Hinglish (Hindi in English letters)",
        shortLabel = "Hinglish",
        emoji = "🇮🇳",
        examplePreview = "Kal shaam ko 5 baje milte hain, main report bhej dunga.",
        promptInstruction = "Write strictly in natural conversational Hinglish (Hindi phonics written ONLY using English/Latin alphabet A-Z, e.g. 'Main kal office jaunga', 'Kal shaam ko milte hain'). NEVER output Devanagari or non-Latin Hindi characters. Keep natural English words as-is and write Hindi words in natural everyday Romanized Hindi spelling.",
        asrLanguageHint = null
    ),
    ENGLISH(
        id = "english",
        displayName = "English",
        shortLabel = "English",
        emoji = "🇺🇸",
        examplePreview = "Let's meet tomorrow at 5 PM, I will send the report.",
        promptInstruction = "Write strictly in clear, natural English using standard Latin alphabet.",
        asrLanguageHint = "en"
    ),
    HINDI(
        id = "hindi",
        displayName = "Hindi (हिन्दी)",
        shortLabel = "Hindi",
        emoji = "🇮🇳",
        examplePreview = "कल शाम को 5 बजे मिलते हैं, मैं रिपोर्ट भेज दूँगा।",
        promptInstruction = "Write strictly in natural Hindi using Devanagari script (हिन्दी).",
        asrLanguageHint = "hi"
    ),
    MARATHI(
        id = "marathi",
        displayName = "Marathi (मराठी)",
        shortLabel = "Marathi",
        emoji = "🇮🇳",
        examplePreview = "उद्या संध्याकाळी ५ वाजता भेटूया.",
        promptInstruction = "Write strictly in natural Marathi using Devanagari script (मराठी).",
        asrLanguageHint = "mr"
    ),
    TAMIL(
        id = "tamil",
        displayName = "Tamil (தமிழ்)",
        shortLabel = "Tamil",
        emoji = "🇮🇳",
        examplePreview = "நாளை மாலை 5 மணிக்கு சந்திப்போம்.",
        promptInstruction = "Write strictly in natural Tamil using Tamil script (தமிழ்).",
        asrLanguageHint = "ta"
    ),
    TELUGU(
        id = "telugu",
        displayName = "Telugu (తెలుగు)",
        shortLabel = "Telugu",
        emoji = "🇮🇳",
        examplePreview = "రేపు సాయంత్రం 5 గంటలకు కలుద్దాం.",
        promptInstruction = "Write strictly in natural Telugu using Telugu script (తెలుగు).",
        asrLanguageHint = "te"
    ),
    BENGALI(
        id = "bengali",
        displayName = "Bengali (বাংলা)",
        shortLabel = "Bengali",
        emoji = "🇮🇳",
        examplePreview = "কাল বিকেল ৫টায় দেখা হবে।",
        promptInstruction = "Write strictly in natural Bengali using Bengali script (বাংলা).",
        asrLanguageHint = "bn"
    ),
    GUJARATI(
        id = "gujarati",
        displayName = "Gujarati (ગુજરાતી)",
        shortLabel = "Gujarati",
        emoji = "🇮🇳",
        examplePreview = "કાલે સાંજે 5 વાગ્યે મળીએ.",
        promptInstruction = "Write strictly in natural Gujarati using Gujarati script (ગુજરાતી).",
        asrLanguageHint = "gu"
    ),
    PUNJABI(
        id = "punjabi",
        displayName = "Punjabi (ਪੰਜਾਬੀ)",
        shortLabel = "Punjabi",
        emoji = "🇮🇳",
        examplePreview = "ਕੱਲ੍ਹ ਸ਼ਾਮ 5 ਵਜੇ ਮਿਲਦੇ ਹਾਂ।",
        promptInstruction = "Write strictly in natural Punjabi using Gurmukhi script (ਪੰਜਾਬੀ).",
        asrLanguageHint = "pa"
    ),
    URDU(
        id = "urdu",
        displayName = "Urdu (اردو)",
        shortLabel = "Urdu",
        emoji = "🇵🇰",
        examplePreview = "کل شام 5 بجے ملتے ہیں۔",
        promptInstruction = "Write strictly in natural Urdu using Urdu script (اردو).",
        asrLanguageHint = "ur"
    ),
    INDONESIAN(
        id = "indonesian",
        displayName = "Indonesian (Bahasa)",
        shortLabel = "Indonesian",
        emoji = "🇮🇩",
        examplePreview = "Kita ketemu besok sore jam 5 ya.",
        promptInstruction = "Write strictly in natural Bahasa Indonesia.",
        asrLanguageHint = "id"
    ),
    SPANISH(
        id = "spanish",
        displayName = "Spanish (Español)",
        shortLabel = "Spanish",
        emoji = "🇪🇸",
        examplePreview = "Nos vemos mañana a las 5 de la tarde.",
        promptInstruction = "Write strictly in natural Spanish (Español).",
        asrLanguageHint = "es"
    ),
    FRENCH(
        id = "french",
        displayName = "French (Français)",
        shortLabel = "French",
        emoji = "🇫🇷",
        examplePreview = "On se retrouve demain à 17 heures.",
        promptInstruction = "Write strictly in natural French (Français).",
        asrLanguageHint = "fr"
    ),
    GERMAN(
        id = "german",
        displayName = "German (Deutsch)",
        shortLabel = "German",
        emoji = "🇩🇪",
        examplePreview = "Wir treffen uns morgen um 17 Uhr.",
        promptInstruction = "Write strictly in natural German (Deutsch).",
        asrLanguageHint = "de"
    ),
    ARABIC(
        id = "arabic",
        displayName = "Arabic (العربية)",
        shortLabel = "Arabic",
        emoji = "🇸🇦",
        examplePreview = "نلتقي غداً الساعة الخامسة مساءً.",
        promptInstruction = "Write strictly in natural Arabic (العربية).",
        asrLanguageHint = "ar"
    );

    companion object {
        fun fromId(id: String?): WrittenLanguage {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Pure-Kotlin phonetic transliterator and post-processor for [WrittenLanguage].
 * Guarantees deterministic Hinglish (Hindi phonics in English/Latin alphabets) both
 * during realtime streaming ASR captions and as a safety net after LLM generation.
 */
object WrittenLanguageEngine {

    private const val VIRAMA = '\u094D'
    private const val NUKTA = '\u093C'
    private const val ANUSVARA = '\u0902'
    private const val CHANDRABINDU = '\u0901'
    private const val VISARGA = '\u0903'

    private val LABIAL_CONSONANTS = setOf('प', 'फ', 'ब', 'भ', 'म')

    /** High-frequency everyday Hindi words mapped to natural Indian chat Hinglish spellings. */
    private val COMMON_HINGLISH_WORDS = mapOf(
        "मैं" to "main",
        "में" to "mein",
        "है" to "hai",
        "हैं" to "hain",
        "हूँ" to "hoon",
        "हूं" to "hoon",
        "हो" to "ho",
        "था" to "tha",
        "थी" to "thi",
        "थे" to "the",
        "नहीं" to "nahi",
        "नही" to "nahi",
        "ना" to "na",
        "हाँ" to "haan",
        "हां" to "haan",
        "क्या" to "kya",
        "क्यों" to "kyun",
        "क्योंकि" to "kyunki",
        "कैसे" to "kaise",
        "कैसा" to "kaisa",
        "कैसी" to "kaisi",
        "कब" to "kab",
        "कहाँ" to "kahan",
        "कहां" to "kahan",
        "कौन" to "kaun",
        "कि" to "ki",
        "की" to "ki",
        "का" to "ka",
        "के" to "ke",
        "को" to "ko",
        "से" to "se",
        "पर" to "par",
        "पे" to "pe",
        "ने" to "ne",
        "तो" to "toh",
        "भी" to "bhi",
        "ही" to "hi",
        "और" to "aur",
        "या" to "ya",
        "लेकिन" to "lekin",
        "मगर" to "magar",
        "अगर" to "agar",
        "फिर" to "phir",
        "अब" to "ab",
        "अभी" to "abhi",
        "जब" to "jab",
        "तब" to "tab",
        "यह" to "yeh",
        "ये" to "ye",
        "वह" to "woh",
        "वो" to "woh",
        "इस" to "is",
        "उस" to "us",
        "इन" to "in",
        "उन" to "un",
        "हम" to "hum",
        "हमारा" to "hamara",
        "हमारी" to "hamari",
        "हमारे" to "hamare",
        "तुम" to "tum",
        "तुम्हें" to "tumhe",
        "तुम्हारा" to "tumhara",
        "तुम्हारी" to "tumhari",
        "आप" to "aap",
        "आपको" to "aapko",
        "आपका" to "aapka",
        "आपकी" to "aapki",
        "आपके" to "aapke",
        "मुझे" to "mujhe",
        "मुझको" to "mujhko",
        "मेरा" to "mera",
        "मेरी" to "meri",
        "मेरे" to "mere",
        "तेरा" to "tera",
        "तेरी" to "teri",
        "तेरे" to "tere",
        "उसका" to "uska",
        "उसकी" to "uski",
        "उसके" to "uske",
        "उनका" to "unka",
        "उनकी" to "unki",
        "उनके" to "unke",
        "सब" to "sab",
        "सभी" to "sabhi",
        "कुछ" to "kuch",
        "कोई" to "koi",
        "अच्छा" to "achha",
        "अच्छी" to "achhi",
        "अच्छे" to "achhe",
        "ठीक" to "theek",
        "बहुत" to "bahut",
        "ज़्यादा" to "zyada",
        "ज्यादा" to "zyada",
        "कम" to "kam",
        "कल" to "kal",
        "आज" to "aaj",
        "परसों" to "parson",
        "सुबह" to "subah",
        "शाम" to "shaam",
        "रात" to "raat",
        "दिन" to "din",
        "समय" to "samay",
        "वक्त" to "waqt",
        "वक़्त" to "waqt",
        "भाई" to "bhai",
        "दोस्त" to "dost",
        "यार" to "yaar",
        "घर" to "ghar",
        "काम" to "kaam",
        "बात" to "baat",
        "मदद" to "madad",
        "ज़रूर" to "zaroor",
        "जरूर" to "zaroor",
        "ज़रूरी" to "zaroori",
        "जरूरी" to "zaroori",
        "प्लीज" to "please",
        "प्लीज़" to "please",
        "थैंक" to "thank",
        "थैंक्स" to "thanks",
        "सॉरी" to "sorry",
        "हेलो" to "hello",
        "नमस्ते" to "namaste",
        "शुक्रिया" to "shukriya",
        "धन्यवाद" to "dhanyawad",
        "मिलते" to "milte",
        "मिलेंगे" to "milenge",
        "करना" to "karna",
        "करता" to "karta",
        "करती" to "karti",
        "करते" to "karte",
        "कर" to "kar",
        "किया" to "kiya",
        "रहा" to "raha",
        "रही" to "rahi",
        "रहे" to "rahe",
        "सकता" to "sakta",
        "सकती" to "sakti",
        "सकते" to "sakte",
        "चाहिए" to "chahiye",
        "चाहिये" to "chahiye",
        "लगता" to "lagta",
        "लगती" to "lagti",
        "लगते" to "lagte",
        "बोलो" to "bolo",
        "बताओ" to "batao",
        "भेज" to "bhej",
        "भेजो" to "bhejo",
        "दूँगा" to "dunga",
        "दूंगा" to "dunga",
        "दूँगी" to "dungi",
        "दूंगी" to "dungi",
        "जाऊँगा" to "jaunga",
        "जाऊंगा" to "jaunga",
        "आऊँगा" to "aaunga",
        "आऊंगा" to "aaunga",
        "होगा" to "hoga",
        "होगी" to "hogi",
        "होंगे" to "honge",
        "बजे" to "baje",
        "पता" to "pata",
        "समझ" to "samajh",
        "आया" to "aaya",
        "गया" to "gaya",
        "गई" to "gayi",
        "गये" to "gaye",
        "गए" to "gaye",
        "देना" to "dena",
        "लेना" to "lena",
        "खाना" to "khana",
        "पानी" to "paani",
        "पैसा" to "paisa",
        "पैसे" to "paise"
    )

    private val INDEPENDENT_VOWELS = mapOf(
        'अ' to "a",
        'आ' to "aa",
        'इ' to "i",
        'ई' to "ee",
        'उ' to "u",
        'ऊ' to "oo",
        'ऋ' to "ri",
        'ए' to "e",
        'ऐ' to "ai",
        'ओ' to "o",
        'औ' to "au",
        'ऑ' to "o",
        'ऍ' to "e"
    )

    private val VOWEL_MATRAS = mapOf(
        'ा' to "a",
        'ि' to "i",
        'ी' to "i",
        'ु' to "u",
        'ू' to "oo",
        'ृ' to "ri",
        'े' to "e",
        'ै' to "ai",
        'ो' to "o",
        'ौ' to "au",
        'ॉ' to "o",
        'ॅ' to "e"
    )

    private val CONSONANTS = mapOf(
        'क' to "k",
        'ख' to "kh",
        'ग' to "g",
        'घ' to "gh",
        'ङ' to "ng",
        'च' to "ch",
        'छ' to "chh",
        'ज' to "j",
        'झ' to "jh",
        'ञ' to "ny",
        'ट' to "t",
        'ठ' to "th",
        'ड' to "d",
        'ढ' to "dh",
        'ण' to "n",
        'त' to "t",
        'थ' to "th",
        'द' to "d",
        'ध' to "dh",
        'न' to "n",
        'प' to "p",
        'फ' to "ph",
        'ब' to "b",
        'भ' to "bh",
        'म' to "m",
        'य' to "y",
        'र' to "r",
        'ल' to "l",
        'ळ' to "l",
        'व' to "v",
        'श' to "sh",
        'ष' to "sh",
        'स' to "s",
        'ह' to "h"
    )

    private val NUKTA_CONSONANTS = mapOf(
        'क' to "q",
        'ख' to "kh",
        'ग' to "gh",
        'ज' to "z",
        'ड' to "d",
        'ढ' to "dh",
        'फ' to "f",
        'य' to "y"
    )

    private val PRECOMPOSED_NUKTA: Map<Char, String> = mapOf(
        '\u0958' to "q",  // क़
        '\u0959' to "kh", // ख़
        '\u095A' to "gh", // ग़
        '\u095B' to "z",  // ज़
        '\u095C' to "d",  // ड़
        '\u095D' to "dh", // ढ़
        '\u095E' to "f",  // फ़
        '\u095F' to "y"   // य़
    )

    private val DEVANAGARI_DIGITS = mapOf(
        '०' to '0',
        '१' to '1',
        '२' to '2',
        '३' to '3',
        '४' to '4',
        '५' to '5',
        '६' to '6',
        '७' to '7',
        '८' to '8',
        '९' to '9'
    )

    // Match Devanagari letters/marks/digits while excluding danda (U+0964) and double danda (U+0965)
    // so punctuation stays separated from dictionary word lookups.
    private val DEVANAGARI_WORD_REGEX = Regex("[\\u0900-\\u0963\\u0966-\\u097F]+")

    fun containsDevanagari(text: String): Boolean {
        return text.any { it in '\u0900'..'\u097F' }
    }

    /**
     * Post-processes realtime or final text according to [writtenLanguage].
     * For [WrittenLanguage.HINGLISH], guarantees any Devanagari text is rendered cleanly
     * into natural Hinglish phonics using English/Latin letters only.
     */
    fun postProcessForLanguage(text: String, writtenLanguage: WrittenLanguage): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        return when (writtenLanguage) {
            WrittenLanguage.HINGLISH -> {
                if (containsDevanagari(trimmed)) {
                    devanagariToHinglish(trimmed)
                } else {
                    trimmed
                }
            }
            else -> trimmed
        }
    }

    /**
     * Converts Devanagari Hindi text (or mixed Devanagari + English text) into natural
     * everyday Hinglish (Hindi phonics written strictly in English/Latin alphabets).
     */
    fun devanagariToHinglish(input: String): String {
        if (input.isBlank()) return ""
        val converted = DEVANAGARI_WORD_REGEX.replace(input) { match ->
            transliterateDevanagariToken(match.value)
        }
        val cleaned = converted
            .replace("।", ".")
            .replace("॥", ".")
            .replace(Regex("\\s+([,.!?;:])"), "$1")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        return capitalizeSentenceStarts(cleaned)
    }

    private fun transliterateDevanagariToken(token: String): String {
        // Pure punctuation / digits fast path
        if (token.all { it == '।' || it == '॥' || it in DEVANAGARI_DIGITS }) {
            return buildString {
                for (ch in token) {
                    when {
                        ch == '।' || ch == '॥' -> append('.')
                        ch in DEVANAGARI_DIGITS -> append(DEVANAGARI_DIGITS[ch])
                    }
                }
            }
        }

        COMMON_HINGLISH_WORDS[token]?.let { return it }

        val sb = StringBuilder(token.length * 2)
        val n = token.length
        var i = 0
        while (i < n) {
            val ch = token[i]

            when {
                ch == '।' || ch == '॥' -> {
                    sb.append('.')
                    i++
                }
                ch in DEVANAGARI_DIGITS -> {
                    sb.append(DEVANAGARI_DIGITS[ch])
                    i++
                }
                ch in INDEPENDENT_VOWELS -> {
                    sb.append(INDEPENDENT_VOWELS[ch])
                    i++
                }
                ch in CONSONANTS || ch in PRECOMPOSED_NUKTA -> {
                    val hasNuktaNext = (i + 1 < n && token[i + 1] == NUKTA)
                    val baseSound = when {
                        ch in PRECOMPOSED_NUKTA -> PRECOMPOSED_NUKTA[ch]!!
                        hasNuktaNext && ch in NUKTA_CONSONANTS -> NUKTA_CONSONANTS[ch]!!
                        else -> CONSONANTS[ch]!!
                    }
                    sb.append(baseSound)
                    i += if (hasNuktaNext) 2 else 1

                    if (i < n && token[i] == VIRAMA) {
                        // Conjunct / half consonant: suppress inherent 'a'
                        i++
                    } else if (i < n && token[i] in VOWEL_MATRAS) {
                        val matra = token[i]
                        // Use 'ee' for medial long-i when word has >2 chars for natural phonics
                        val vowelStr = if (matra == 'ी' && i < n - 1) "ee" else VOWEL_MATRAS[matra]!!
                        sb.append(vowelStr)
                        i++
                    } else {
                        // Inherent schwa 'a': apply Hindi schwa-deletion at word ends & before trailing punctuation
                        val atWordEnd = i >= n || token[i] == '।' || token[i] == '॥'
                        val onlySingleConsonant = sb.length == baseSound.length && atWordEnd
                        val nextIsAnusvaraAtEnd = (i == n - 1 && (token[i] == ANUSVARA || token[i] == CHANDRABINDU))
                        val followedBySingleFinalConsonantWithMatra = false
                        if (!atWordEnd || onlySingleConsonant || nextIsAnusvaraAtEnd || followedBySingleFinalConsonantWithMatra) {
                            // Suppress schwa inside medial 3+ syllable stems like "करता" -> "karta"
                            val nextCons = if (i < n) token[i] else null
                            val nextNext = if (i + 1 < n) token[i + 1] else null
                            val isMedialSchwaSyncope =
                                sb.length >= 2 &&
                                nextCons in CONSONANTS &&
                                nextNext in VOWEL_MATRAS &&
                                i + 2 >= n &&
                                !baseSound.endsWith("y") &&
                                !baseSound.endsWith("h")
                            if (!isMedialSchwaSyncope) {
                                sb.append('a')
                            }
                        }
                    }
                }
                ch == ANUSVARA || ch == CHANDRABINDU -> {
                    val nextCh = if (i + 1 < n) token[i + 1] else null
                    sb.append(if (nextCh in LABIAL_CONSONANTS) 'm' else 'n')
                    i++
                }
                ch == VISARGA -> {
                    sb.append('h')
                    i++
                }
                ch in VOWEL_MATRAS -> {
                    sb.append(VOWEL_MATRAS[ch])
                    i++
                }
                else -> {
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun capitalizeSentenceStarts(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var capNext = true
        for (ch in text) {
            if (capNext && ch.isLetter()) {
                sb.append(ch.titlecaseChar())
                capNext = false
            } else {
                sb.append(ch)
                if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') {
                    capNext = true
                }
            }
        }
        return sb.toString()
    }

    /**
     * Merges a newly transcribed realtime chunk onto accumulated text while preventing
     * accidental duplicate overlap words at chunk boundaries.
     */
    fun appendRealtimeSegment(existing: String, nextChunk: String): String {
        val prev = existing.trim()
        val next = nextChunk.trim()
        if (next.isEmpty()) return prev
        if (prev.isEmpty()) return next

        val prevWords = prev.split(Regex("\\s+"))
        val nextWords = next.split(Regex("\\s+"))
        val maxOverlap = minOf(3, prevWords.size, nextWords.size)
        var overlap = 0
        for (k in maxOverlap downTo 1) {
            val prevTail = prevWords.takeLast(k).map { it.lowercase(Locale.ROOT).trimEnd('.', ',', '!', '?') }
            val nextHead = nextWords.take(k).map { it.lowercase(Locale.ROOT).trimEnd('.', ',', '!', '?') }
            if (prevTail == nextHead) {
                overlap = k
                break
            }
        }
        val remaining = nextWords.drop(overlap).joinToString(" ").trim()
        return if (remaining.isEmpty()) prev else "$prev $remaining"
    }
}
