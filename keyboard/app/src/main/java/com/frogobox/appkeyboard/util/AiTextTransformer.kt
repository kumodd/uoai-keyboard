package com.frogobox.appkeyboard.util

import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import java.util.Locale

/**
 * On-device AI Writing and Tone Transformer for smart text polishing and stylistic adjustments.
 * Supports multilingual (English & Indonesian) normalization, local mode transformations,
 * and spoken-script preparation when operating in offline local mode.
 */
object AiTextTransformer {

    enum class AiToneStyle(val title: String, val chipLabel: String, val iconEmoji: String) {
        POLISH("Polish & Spelling", "Polish", "✨"),
        FORMAL("Formal & Professional", "Formal", "👔"),
        POLITE("Friendly & Polite", "Polite", "🤝"),
        CASUAL("Casual & Relaxed", "Casual", "😊"),
        SLANG("Slang & Trendy", "Slang", "😎"),
        SUMMARIZE("Summarize", "Summary", "📝")
    }

    private val COMMON_ENGLISH_SHORTHAND_MAP = linkedMapOf(
        "\\bteh\\b" to "the",
        "\\bwht\\b" to "what",
        "\\badn\\b" to "and",
        "\\bthx\\b" to "thanks",
        "\\bty\\b" to "thank you",
        "\\bpls\\b" to "please",
        "\\bplz\\b" to "please",
        "\\bbtw\\b" to "by the way",
        "\\bfyi\\b" to "for your information",
        "\\btmrw\\b" to "tomorrow",
        "\\btommorow\\b" to "tomorrow",
        "\\bmsg\\b" to "message",
        "\\bu\\b" to "you",
        "\\br\\b" to "are",
        "\\bur\\b" to "your",
        "\\bim\\b" to "I'm",
        "\\bive\\b" to "I've",
        "\\byoure\\b" to "you're",
        "\\btheyre\\b" to "they're",
        "\\bdont\\b" to "don't",
        "\\bcant\\b" to "can't",
        "\\bwont\\b" to "won't",
        "\\bdidnt\\b" to "didn't",
        "\\bdoesnt\\b" to "doesn't",
        "\\bisnt\\b" to "isn't",
        "\\brecieve\\b" to "receive",
        "\\brecive\\b" to "receive",
        "\\bbecuase\\b" to "because",
        "\\bdefinately\\b" to "definitely",
        "\\bseperate\\b" to "separate",
        "\\buntill\\b" to "until",
        "\\boccured\\b" to "occurred",
        "\\b(b/c|bcuz)\\b" to "because",
        "\\bw/\\s+" to "with "
    )

    private val INDONESIAN_SHORTHAND_MAP = linkedMapOf(
        "\\bsy\\b" to "saya",
        "\\baq\\b" to "aku",
        "\\byg\\b" to "yang",
        "\\byng\\b" to "yang",
        "\\bdgn\\b" to "dengan",
        "\\bbgt\\b" to "banget",
        "\\bbngt\\b" to "banget",
        "\\bgk\\b" to "tidak",
        "\\bgak\\b" to "tidak",
        "\\bngga\\b" to "tidak",
        "\\bnggak\\b" to "tidak",
        "\\budh\\b" to "sudah",
        "\\bsdh\\b" to "sudah",
        "\\bblm\\b" to "belum",
        "\\bklo\\b" to "kalau",
        "\\bkalo\\b" to "kalau",
        "\\bgpp\\b" to "tidak apa-apa",
        "\\btks\\b" to "terima kasih",
        "\\bmksih\\b" to "terima kasih",
        "\\bmksh\\b" to "terima kasih",
        "\\bmakasih\\b" to "terima kasih",
        "\\btlg\\b" to "tolong",
        "\\bmhn\\b" to "mohon",
        "\\bgmn\\b" to "bagaimana"
    )

    private val INDONESIAN_AMBIGUOUS_GA = Regex("\\bga\\b", RegexOption.IGNORE_CASE)

    private val INDONESIAN_MARKERS = setOf(
        "yang", "dengan", "tidak", "nggak", "gak", "gk", "udah", "sudah", "belum", "blm",
        "saya", "aku", "kamu", "anda", "kalau", "kalo", "klo", "gimana", "bagaimana",
        "terima", "kasih", "makasih", "mohon", "bisa", "tolong", "tlg", "mhn", "besok",
        "pagi", "siang", "malam", "yg", "dgn", "sy", "sdh", "udh", "bgt", "apa",
        "kirim", "sekarang", "laporan", "laporannya", "menurut", "proyek", "keren",
        "sangat", "ini", "itu", "bantu", "minta", "hari", "halo", "kabar", "gua", "gue", "gw"
    )

    private val FORMAL_ID_DICTIONARY = linkedMapOf(
        "\\b(gua|gue|gw|aku)\\b" to "saya",
        "\\b(lu|lo|elu|kamu|km)\\b" to "Anda",
        "\\b(nggak|gak|gk|ga)\\b" to "tidak",
        "\\b(udah|udh)\\b" to "sudah",
        "\\b(banget|bgt)\\b" to "sangat",
        "\\b(kalo|klo)\\b" to "apabila",
        "\\bgimana\\b" to "bagaimana",
        "\\b(kenapa|kenape)\\b" to "mengapa",
        "\\bcuma\\b" to "hanya",
        "\\bbikin\\b" to "membuat",
        "\\bngasih\\b" to "memberikan",
        "\\b(?<!terima\\s)kasih\\b" to "memberikan",
        "\\bngomong\\b" to "berbicara",
        "\\b(pengen|pingin)\\b" to "ingin",
        "\\bmakasih\\b" to "terima kasih"
    )

    private val FORMAL_EN_DICTIONARY = linkedMapOf(
        "\\bwanna\\b" to "would like to",
        "\\bgonna\\b" to "going to",
        "\\bgotta\\b" to "have to",
        "\\bkinda\\b" to "somewhat",
        "\\bsorta\\b" to "somewhat",
        "\\basap\\b" to "at your earliest convenience",
        "\\bhey\\b" to "Hello",
        "\\bhi there\\b" to "Hello",
        "\\bcan't\\b" to "cannot",
        "\\bwon't\\b" to "will not",
        "\\bdon't\\b" to "do not",
        "\\bdidn't\\b" to "did not",
        "\\bdoesn't\\b" to "does not",
        "\\bisn't\\b" to "is not",
        "\\bI'm\\b" to "I am",
        "\\bI've\\b" to "I have",
        "\\bthanks\\b" to "thank you"
    )

    private val CASUAL_ID_DICTIONARY = linkedMapOf(
        "\\bsaya\\b" to "aku",
        "\\b(anda|Anda)\\b" to "kamu",
        "\\btidak\\b" to "nggak",
        "\\bsudah\\b" to "udah",
        "\\bsangat\\b" to "banget",
        "\\b(apabila|jika)\\b" to "kalau",
        "\\bbagaimana\\b" to "gimana",
        "\\bmengapa\\b" to "kenapa",
        "\\bhanya\\b" to "cuma",
        "\\bmembuat\\b" to "bikin",
        "\\bmemberikan\\b" to "ngasih"
    )

    private val CASUAL_EN_DICTIONARY = linkedMapOf(
        "\\bHello\\b" to "Hey",
        "\\bI am\\b" to "I'm",
        "\\bI have\\b" to "I've",
        "\\bcannot\\b" to "can't",
        "\\bdo not\\b" to "don't",
        "\\bwill not\\b" to "won't",
        "\\bdid not\\b" to "didn't",
        "\\bat your earliest convenience\\b" to "soon"
    )

    private val SLANG_ID_DICTIONARY = linkedMapOf(
        "\\b(menurut saya|menurutku)\\b" to "honestly",
        "\\b(sangat|banget)\\b" to "parah abis",
        "\\b(bagus|keren)\\b" to "gokil parah",
        "\\b(tidak tahu|gatau)\\b" to "skip dulu",
        "\\b(benar|betul)\\b" to "valid no debat",
        "\\bsantai\\b" to "chill aja",
        "\\bsebenarnya\\b" to "literally"
    )

    private val SLANG_EN_DICTIONARY = linkedMapOf(
        "\\bvery good\\b" to "fire",
        "\\breally good\\b" to "next-level",
        "\\bin my opinion\\b" to "honestly",
        "\\bunderstand\\b" to "vibe with",
        "\\bno problem\\b" to "all good"
    )

    private val FILLER_WORDS = listOf(
        "pada dasarnya",
        "sebenarnya",
        "seperti yang kita ketahui",
        "dalam hal ini",
        "sebagaimana mestinya",
        "basically",
        "actually",
        "honestly",
        "in fact",
        "kind of",
        "sort of",
        "just wanted to say that"
    )

    private val HEDGING_WORDS = listOf(
        "i was wondering if maybe",
        "i was wondering if",
        "if you happen to",
        "i think maybe",
        "maybe",
        "perhaps",
        "kind of",
        "sort of",
        "just"
    )

    private val STIFF_WORDS_MAP = linkedMapOf(
        "\\butilize\\b" to "use",
        "\\bassistance\\b" to "help",
        "\\bcommence\\b" to "start",
        "\\bterminate\\b" to "end",
        "\\binquire\\b" to "ask",
        "\\binform\\b" to "let you know"
    )

    private val PRECOMPILED_EN_SHORTHAND_MAP = COMMON_ENGLISH_SHORTHAND_MAP.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_ID_SHORTHAND_MAP = INDONESIAN_SHORTHAND_MAP.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_FORMAL_ID_MAP = FORMAL_ID_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_FORMAL_EN_MAP = FORMAL_EN_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_CASUAL_ID_MAP = CASUAL_ID_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_CASUAL_EN_MAP = CASUAL_EN_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_SLANG_ID_MAP = SLANG_ID_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_SLANG_EN_MAP = SLANG_EN_DICTIONARY.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_STIFF_MAP = STIFF_WORDS_MAP.map { (pattern, replacement) ->
        Regex(pattern, RegexOption.IGNORE_CASE) to replacement
    }

    private val PRECOMPILED_FILLER_REGEXES = FILLER_WORDS.map { filler ->
        Regex("\\b$filler\\b,?\\s*", RegexOption.IGNORE_CASE)
    }

    private val PRECOMPILED_HEDGING_REGEXES = HEDGING_WORDS.map { hedge ->
        Regex("\\b$hedge\\b,?\\s*", RegexOption.IGNORE_CASE)
    }

    private val REGEX_MULTIPLE_SPACES = Regex("\\s+")
    private val REGEX_SPACE_BEFORE_PUNCT = Regex("\\s+([,.!?:;])")
    private val REGEX_PUNCT_WITHOUT_SPACE = Regex("([,.!?:;])([^\\s0-9])")
    private val REGEX_SENTENCE_BOUNDARY = Regex("(?<=[.!?])\\s+")
    private val REGEX_MD_LINK = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)")
    private val REGEX_URL = Regex("https?://\\S+")
    private val REGEX_MD_DECOR = Regex("[*_`~]+")
    private val REGEX_ASAP = Regex("\\basap\\b", RegexOption.IGNORE_CASE)
    private val REGEX_EG = Regex("\\be\\.g\\.", RegexOption.IGNORE_CASE)
    private val REGEX_IE = Regex("\\bi\\.e\\.", RegexOption.IGNORE_CASE)
    private val REGEX_ETC = Regex("\\betc\\.", RegexOption.IGNORE_CASE)

    fun looksIndonesian(text: String): Boolean {
        val tokens = text.lowercase(Locale.ROOT)
            .split(Regex("[^a-zA-Z]+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return false
        val idHits = tokens.count { it in INDONESIAN_MARKERS }
        return idHits >= 2 || (tokens.size <= 4 && idHits >= 1)
    }

    /**
     * Transforms input text based on the requested [AiToneStyle].
     */
    fun transform(text: String, tone: AiToneStyle): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""

        return when (tone) {
            AiToneStyle.POLISH -> polishText(trimmed)
            AiToneStyle.FORMAL -> formalizeText(trimmed)
            AiToneStyle.POLITE -> politeText(trimmed)
            AiToneStyle.CASUAL -> casualizeText(trimmed)
            AiToneStyle.SLANG -> slangText(trimmed)
            AiToneStyle.SUMMARIZE -> summarizeText(trimmed)
        }
    }

    /**
     * Offline local transformation mapped directly to [UoaiPromptEngine.AiAssistantMode].
     */
    fun transformForMode(text: String, mode: UoaiPromptEngine.AiAssistantMode): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        return when (mode) {
            UoaiPromptEngine.AiAssistantMode.GRAMMAR_FIX,
            UoaiPromptEngine.AiAssistantMode.POLISH -> polishText(trimmed)
            UoaiPromptEngine.AiAssistantMode.HUMANIZE -> humanizeText(trimmed)
            UoaiPromptEngine.AiAssistantMode.ENHANCE_PROMPT -> expandText(trimmed)
            UoaiPromptEngine.AiAssistantMode.EXPAND -> expandText(trimmed)
            UoaiPromptEngine.AiAssistantMode.EMAIL -> emailText(trimmed)
            UoaiPromptEngine.AiAssistantMode.FORMAL -> formalizeText(trimmed)
            UoaiPromptEngine.AiAssistantMode.POLITE -> politeText(trimmed)
            UoaiPromptEngine.AiAssistantMode.CASUAL -> casualizeText(trimmed)
            UoaiPromptEngine.AiAssistantMode.DIRECT -> directText(trimmed)
            UoaiPromptEngine.AiAssistantMode.CONCISE -> conciseText(trimmed)
            UoaiPromptEngine.AiAssistantMode.BULLETS -> bulletsText(trimmed)
            UoaiPromptEngine.AiAssistantMode.SUMMARIZE -> summarizeText(trimmed)
            UoaiPromptEngine.AiAssistantMode.TRANSLATE -> polishText(trimmed)
            UoaiPromptEngine.AiAssistantMode.SMART_REPLY -> politeText(trimmed)
        }
    }

    /**
     * Prepares raw text into clean, natural, speech-ready prose for TTS playback when offline
     * or as an instant deterministic cleanup layer.
     */
    fun prepareForSpeech(
        rawText: String,
        style: UoaiPromptEngine.SpeechEnhancementStyle
    ): String {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ""
        if (style == UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL) {
            return trimmed.replace(REGEX_MULTIPLE_SPACES, " ")
        }

        // Convert multi-line bullets/headings cleanly before collapsing whitespace
        val cleanedLines = trimmed.lines()
            .map { line ->
                line.trim()
                    .removePrefix("•").trimStart()
                    .removePrefix("- ").removePrefix("* ")
                    .replace(Regex("^#{1,6}\\s*"), "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .joinToString(". ") { line ->
                if (line.endsWith(".") || line.endsWith("!") || line.endsWith("?") || line.endsWith(":")) {
                    line
                } else {
                    line
                }
            }

        var result = cleanedLines
            .replace(REGEX_MD_LINK, "$1")
            .replace(REGEX_URL, "the shared link")
            .replace(REGEX_MD_DECOR, "")
            .replace("&", " and ")
            .replace("%", " percent")
            .replace(REGEX_EG, "for example")
            .replace(REGEX_IE, "that is")
            .replace(REGEX_ETC, "and so on")
            .replace(REGEX_ASAP, "as soon as possible")

        result = normalizeSpacingAndPunctuation(result)
        for ((regex, replacement) in PRECOMPILED_EN_SHORTHAND_MAP) {
            result = result.replace(regex, replacement)
        }
        if (looksIndonesian(trimmed)) {
            for ((regex, replacement) in PRECOMPILED_ID_SHORTHAND_MAP) {
                result = result.replace(regex, replacement)
            }
            result = result.replace(INDONESIAN_AMBIGUOUS_GA, "tidak")
        }

        result = when (style) {
            UoaiPromptEngine.SpeechEnhancementStyle.NATURAL -> {
                capitalizeSentences(result)
            }
            UoaiPromptEngine.SpeechEnhancementStyle.CLEAR -> {
                var clear = result
                for (regex in PRECOMPILED_FILLER_REGEXES) {
                    clear = clear.replace(regex, "")
                }
                capitalizeSentences(normalizeSpacingAndPunctuation(clear))
            }
            UoaiPromptEngine.SpeechEnhancementStyle.CONVERSATIONAL -> {
                casualizeText(result)
            }
            UoaiPromptEngine.SpeechEnhancementStyle.PROFESSIONAL -> {
                formalizeText(result)
            }
            UoaiPromptEngine.SpeechEnhancementStyle.ORIGINAL -> result
        }.trim()

        if (result.isNotEmpty() && result.last() !in setOf('.', '!', '?')) {
            result = "$result."
        }
        return result
    }

    private fun polishText(text: String): String {
        var result = normalizeSpacingAndPunctuation(text)
        for ((regex, replacement) in PRECOMPILED_EN_SHORTHAND_MAP) {
            result = result.replace(regex, replacement)
        }
        val isId = looksIndonesian(text)
        for ((regex, replacement) in PRECOMPILED_ID_SHORTHAND_MAP) {
            result = result.replace(regex, replacement)
        }
        if (isId) {
            result = result.replace(INDONESIAN_AMBIGUOUS_GA, "tidak")
        }
        return capitalizeSentences(result)
    }

    private fun formalizeText(text: String): String {
        var result = polishText(text)
        if (looksIndonesian(text)) {
            for ((regex, replacement) in PRECOMPILED_FORMAL_ID_MAP) {
                result = result.replace(regex, replacement)
            }
        } else {
            for ((regex, replacement) in PRECOMPILED_FORMAL_EN_MAP) {
                result = result.replace(regex, replacement)
            }
        }
        val capitalized = capitalizeSentences(normalizeSpacingAndPunctuation(result))
        return if (capitalized.isNotEmpty() && !capitalized.endsWith(".") && !capitalized.endsWith("!") && !capitalized.endsWith("?")) {
            "$capitalized."
        } else {
            capitalized
        }
    }

    private fun politeText(text: String): String {
        val isId = looksIndonesian(text)
        if (isId) {
            val formalized = formalizeText(text)
            val lower = formalized.lowercase(Locale.ROOT)
            val prefix = when {
                lower.startsWith("tolong") || lower.startsWith("mohon") -> ""
                lower.contains("kirim") || lower.contains("bantu") || lower.contains("minta") -> "Mohon bantuannya, "
                else -> "Dengan hormat, "
            }
            val suffix = when {
                lower.contains("terima kasih") -> ""
                else -> " Terima kasih banyak."
            }
            return "$prefix$formalized$suffix".trim()
        }

        var result = polishText(text)
            .replace(Regex("^(hey|hi|yo)[,\\s]+", RegexOption.IGNORE_CASE), "Hi, ")
            .replace(REGEX_ASAP, "at your earliest convenience")
        result = capitalizeSentences(result)
        val lower = result.lowercase(Locale.ROOT)
        if (!lower.contains("please") && (lower.startsWith("send") || lower.startsWith("share") || lower.startsWith("check") || lower.startsWith("can you") || lower.startsWith("could you"))) {
            result = when {
                lower.startsWith("can you ") -> "Could you please " + result.substring(8)
                lower.startsWith("could you ") -> "Could you please " + result.substring(10)
                else -> "Could you please ${result.replaceFirstChar { it.lowercase(Locale.ROOT) }}"
            }
        }
        if (!lower.contains("thank") && !lower.endsWith("?")) {
            result = result.trimEnd('.') + ". Thank you!"
        } else if (!lower.contains("thank") && lower.endsWith("?")) {
            result = "$result Thank you!"
        }
        return capitalizeSentences(result)
    }

    private fun casualizeText(text: String): String {
        var result = polishText(text)
        if (looksIndonesian(text)) {
            for ((regex, replacement) in PRECOMPILED_CASUAL_ID_MAP) {
                result = result.replace(regex, replacement)
            }
            val capitalized = capitalizeSentences(result)
            return if (!capitalized.endsWith("!") && !capitalized.endsWith("?") && !capitalized.endsWith(".")) {
                "$capitalized ya!"
            } else {
                capitalized
            }
        }
        for ((regex, replacement) in PRECOMPILED_CASUAL_EN_MAP) {
            result = result.replace(regex, replacement)
        }
        return capitalizeSentences(result)
    }

    private fun slangText(text: String): String {
        var result = normalizeSpacingAndPunctuation(text)
        val dict = if (looksIndonesian(text)) PRECOMPILED_SLANG_ID_MAP else PRECOMPILED_SLANG_EN_MAP
        for ((regex, replacement) in dict) {
            result = result.replace(regex, replacement)
        }
        val capitalized = capitalizeSentences(result)
        return if (!capitalized.endsWith("🔥") && !capitalized.endsWith("!")) {
            "$capitalized 🔥"
        } else {
            capitalized
        }
    }

    private fun directText(text: String): String {
        var result = polishText(text)
        for (regex in PRECOMPILED_HEDGING_REGEXES) {
            result = result.replace(regex, "")
        }
        result = capitalizeSentences(normalizeSpacingAndPunctuation(result))
        return if (result.isNotEmpty() && !result.endsWith(".") && !result.endsWith("!") && !result.endsWith("?")) {
            "$result."
        } else {
            result
        }
    }

    private fun conciseText(text: String): String {
        var cleaned = polishText(text)
        for (fillerRegex in PRECOMPILED_FILLER_REGEXES) {
            cleaned = cleaned.replace(fillerRegex, "")
        }
        cleaned = cleaned
            .replace(Regex("\\bin order to\\b", RegexOption.IGNORE_CASE), "to")
            .replace(Regex("\\bdue to the fact that\\b", RegexOption.IGNORE_CASE), "because")
            .replace(Regex("\\bat this point in time\\b", RegexOption.IGNORE_CASE), "now")
        return capitalizeSentences(normalizeSpacingAndPunctuation(cleaned))
    }

    private fun humanizeText(text: String): String {
        var result = polishText(text)
        for ((regex, replacement) in PRECOMPILED_STIFF_MAP) {
            result = result.replace(regex, replacement)
        }
        if (!looksIndonesian(text)) {
            for ((regex, replacement) in PRECOMPILED_CASUAL_EN_MAP) {
                result = result.replace(regex, replacement)
            }
        }
        return capitalizeSentences(normalizeSpacingAndPunctuation(result))
    }

    private fun expandText(text: String): String {
        val base = formalizeText(text)
        return if (looksIndonesian(text)) {
            "$base Mohon informasikan jika ada detail tambahan atau hal lain yang perlu saya siapkan."
        } else {
            "$base Please let me know if you need any additional details or context from my side."
        }
    }

    private fun emailText(text: String): String {
        val body = formalizeText(text)
        val previewWords = body.split(REGEX_MULTIPLE_SPACES).take(5).joinToString(" ")
            .trimEnd('.', '?', '!')
        return if (looksIndonesian(text)) {
            "Subjek: $previewWords\n\nDengan hormat,\n\n$body\n\nTerima kasih atas perhatiannya.\n\nSalam hangat,\n[Nama Anda]"
        } else {
            "Subject: $previewWords\n\nHi team,\n\n$body\n\nBest regards,\n[Your Name]"
        }
    }

    private fun bulletsText(text: String): String {
        val polished = polishText(text)
        val parts = polished.split(Regex("(?<=[.!?])\\s+|;\\s*|\\n+"))
            .map { it.trim().trimEnd(';') }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        return parts.joinToString("\n") { "• " + capitalizeSentences(it) }
    }

    private fun summarizeText(text: String): String {
        var cleaned = polishText(text)
        for (fillerRegex in PRECOMPILED_FILLER_REGEXES) {
            cleaned = cleaned.replace(fillerRegex, "")
        }
        val sentences = cleaned.split(REGEX_SENTENCE_BOUNDARY)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.size <= 1) {
            return "• " + capitalizeSentences(cleaned.trim())
        }

        return sentences.take(3).joinToString("\n") { "• " + capitalizeSentences(it) }
    }

    private fun normalizeSpacingAndPunctuation(text: String): String {
        var result = text.replace(REGEX_MULTIPLE_SPACES, " ")
        result = result.replace(REGEX_SPACE_BEFORE_PUNCT, "$1")
        result = result.replace(REGEX_PUNCT_WITHOUT_SPACE, "$1 $2")
        return result.trim()
    }

    private fun capitalizeSentences(text: String): String {
        if (text.isEmpty()) return text
        val sentences = text.split(REGEX_SENTENCE_BOUNDARY)
        return sentences.joinToString(" ") { sentence ->
            if (sentence.isNotEmpty()) {
                sentence.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            } else {
                sentence
            }
        }
    }
}
