package com.frogobox.appkeyboard.ai

import com.frogobox.appkeyboard.util.AiTextTransformer

/**
 * Prompt engineering, context budgeting, and output sanitization for UOAI Keyboard's
 * on-device Gemma 3 / Gemma 4 writing & productivity assistant.
 */
object UoaiPromptEngine {

    /** Conservative char cap (~6,000 chars ~ 1,500 tokens) to stay fast on mobile and well under 2 MiB. */
    const val MAX_INPUT_CHARS = 6_000

    enum class AiAssistantMode(
        val id: String,
        val title: String,
        val chipLabel: String,
        val emoji: String,
        val temperature: Float,
        val defaultMaxTokens: Int,
        val isReplyMode: Boolean = false,
        val fallbackTone: AiTextTransformer.AiToneStyle = AiTextTransformer.AiToneStyle.POLISH
    ) {
        GRAMMAR_FIX(
            id = "grammar_fix",
            title = "Grammar & Spelling Fix",
            chipLabel = "Grammar",
            emoji = "✅",
            temperature = 0.15f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.POLISH
        ),
        POLISH(
            id = "polish",
            title = "Polish & Clarity",
            chipLabel = "Polish",
            emoji = "✨",
            temperature = 0.25f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.POLISH
        ),
        HUMANIZE(
            id = "humanize",
            title = "Humanize & Natural",
            chipLabel = "Humanize",
            emoji = "🧑",
            temperature = 0.55f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.CASUAL
        ),
        ENHANCE_PROMPT(
            id = "enhance_prompt",
            title = "Enhance AI Prompt",
            chipLabel = "Enhance Prompt",
            emoji = "🪄",
            temperature = 0.4f,
            defaultMaxTokens = 512,
            fallbackTone = AiTextTransformer.AiToneStyle.FORMAL
        ),
        EMAIL(
            id = "email",
            title = "Professional Email",
            chipLabel = "Email",
            emoji = "📧",
            temperature = 0.35f,
            defaultMaxTokens = 448,
            fallbackTone = AiTextTransformer.AiToneStyle.FORMAL
        ),
        FORMAL(
            id = "formal",
            title = "Formal & Professional",
            chipLabel = "Formal",
            emoji = "👔",
            temperature = 0.3f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.FORMAL
        ),
        POLITE(
            id = "polite",
            title = "Friendly & Polite",
            chipLabel = "Polite",
            emoji = "🤝",
            temperature = 0.35f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.POLITE
        ),
        CASUAL(
            id = "casual",
            title = "Casual & Relaxed",
            chipLabel = "Casual",
            emoji = "😊",
            temperature = 0.45f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.CASUAL
        ),
        DIRECT(
            id = "direct",
            title = "Direct & Confident",
            chipLabel = "Direct",
            emoji = "🎯",
            temperature = 0.3f,
            defaultMaxTokens = 320,
            fallbackTone = AiTextTransformer.AiToneStyle.FORMAL
        ),
        CONCISE(
            id = "concise",
            title = "Shorter & Concise",
            chipLabel = "Shorter",
            emoji = "⚡",
            temperature = 0.25f,
            defaultMaxTokens = 256,
            fallbackTone = AiTextTransformer.AiToneStyle.SUMMARIZE
        ),
        BULLETS(
            id = "bullets",
            title = "Bullet Points",
            chipLabel = "Bullets",
            emoji = "•",
            temperature = 0.25f,
            defaultMaxTokens = 384,
            fallbackTone = AiTextTransformer.AiToneStyle.SUMMARIZE
        ),
        SUMMARIZE(
            id = "summarize",
            title = "Summarize",
            chipLabel = "Summary",
            emoji = "📝",
            temperature = 0.3f,
            defaultMaxTokens = 320,
            fallbackTone = AiTextTransformer.AiToneStyle.SUMMARIZE
        ),
        SMART_REPLY(
            id = "smart_reply",
            title = "Smart Reply",
            chipLabel = "Reply",
            emoji = "💬",
            temperature = 0.65f,
            defaultMaxTokens = 256,
            isReplyMode = true,
            fallbackTone = AiTextTransformer.AiToneStyle.POLITE
        );

        companion object {
            fun fromId(id: String?): AiAssistantMode {
                return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: GRAMMAR_FIX
            }
        }
    }

    data class PromptSpec(
        val systemPrompt: String,
        val userPrompt: String,
        val temperature: Float,
        val maxTokens: Int
    )

    fun buildPrompt(
        rawInput: String,
        mode: AiAssistantMode,
        providerDefaultMaxTokens: Int = 512,
        contextWindowTokens: Int = 8192
    ): PromptSpec {
        val boundedInput = rawInput.trim().take(MAX_INPUT_CHARS)

        val instruction = when (mode) {
            AiAssistantMode.GRAMMAR_FIX ->
                "Correct only grammar, spelling, and punctuation mistakes. Keep the user's exact tone, vocabulary, and meaning unchanged."
            AiAssistantMode.POLISH ->
                "Improve clarity, flow, grammar, and word choice while preserving the original meaning and language."
            AiAssistantMode.HUMANIZE ->
                "Rewrite the text so it sounds genuinely human, warm, conversational, and natural—removing robotic phrasing or stiff AI clichés."
            AiAssistantMode.ENHANCE_PROMPT ->
                "Transform the user's rough idea into a clear, detailed, well-structured prompt for an AI assistant with explicit role, goal, constraints, and desired output format."
            AiAssistantMode.EMAIL ->
                "Turn the user's notes or draft into a clean, ready-to-send professional email with a concise Subject line, greeting, body, and sign-off."
            AiAssistantMode.FORMAL ->
                "Rewrite the text in a clear, formal, professional tone suitable for work or business."
            AiAssistantMode.POLITE ->
                "Rewrite the text in a warm, respectful, and polite tone."
            AiAssistantMode.CASUAL ->
                "Rewrite the text in a relaxed, natural, everyday conversational tone."
            AiAssistantMode.DIRECT ->
                "Rewrite the text to be confident, assertive, and straight to the point—removing filler words and hedging."
            AiAssistantMode.CONCISE ->
                "Rewrite the text to be noticeably shorter, direct, and concise without losing key information."
            AiAssistantMode.BULLETS ->
                "Convert the text into clean, scannable bullet points (using •) highlighting each key idea."
            AiAssistantMode.SUMMARIZE ->
                "Summarize the text into 2-3 brief bullet points or 1-2 short sentences."
            AiAssistantMode.SMART_REPLY ->
                "Write a single concise, natural, helpful reply to the message below."
        }

        val systemPrompt = if (mode.isReplyMode) {
            "You are a fast, private on-device keyboard assistant. $instruction Output ONLY the reply text itself—no quotes, no greeting labels, no explanations."
        } else {
            "You are a fast, private on-device keyboard writing assistant. $instruction Output ONLY the final text—no quotes, no preamble, no explanations."
        }

        val estimatedPromptTokens = (systemPrompt.length + boundedInput.length) / 3 + 64
        val remainingBudget = (contextWindowTokens - estimatedPromptTokens).coerceAtLeast(64)
        val effectiveMaxTokens = minOf(
            mode.defaultMaxTokens,
            providerDefaultMaxTokens.coerceAtLeast(128),
            remainingBudget,
            32_768
        )

        return PromptSpec(
            systemPrompt = systemPrompt,
            userPrompt = boundedInput,
            temperature = mode.temperature,
            maxTokens = effectiveMaxTokens
        )
    }

    /**
     * Cleans common LLM wrapper artifacts (code fences, surrounding quotes, or short preamble lines)
     * before committing text into the user's active input field.
     */
    fun sanitizeOutput(rawOutput: String): String {
        var text = rawOutput.trim()
        if (text.isEmpty()) return ""

        if (text.startsWith("```") && text.endsWith("```") && text.length > 6) {
            text = text.removePrefix("```")
                .substringAfter("\n", text.removePrefix("```"))
                .removeSuffix("```")
                .trim()
        }

        val lines = text.lines()
        if (lines.size >= 2) {
            val firstLower = lines.first().trim().lowercase()
            if (firstLower.endsWith(":") && (
                    firstLower.startsWith("here is") ||
                    firstLower.startsWith("here's") ||
                    firstLower.startsWith("rewritten") ||
                    firstLower.startsWith("polished") ||
                    firstLower.startsWith("enhanced") ||
                    firstLower.startsWith("summary") ||
                    firstLower.startsWith("reply")
                )
            ) {
                text = lines.drop(1).joinToString("\n").trim()
            }
        }

        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"") && text.count { it == '"' } == 2) {
            text = text.substring(1, text.length - 1).trim()
        }

        return text
    }
}
