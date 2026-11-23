package com.frogobox.appkeyboard

import com.frogobox.appkeyboard.ai.UoaiPromptEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests verifying every UOAI Keyboard AI Assistant mode, prompt budget,
 * and output sanitization edge case.
 */
class UoaiAiAssistantTest {

    @Test
    fun allAssistantModesProduceDistinctPromptsAndValidBudgets() {
        val sample = "hey can u send me the report asap thx"
        val prompts = UoaiPromptEngine.AiAssistantMode.entries.map { mode ->
            val spec = UoaiPromptEngine.buildPrompt(
                rawInput = sample,
                mode = mode,
                providerDefaultMaxTokens = 2048,
                contextWindowTokens = 32768
            )
            assertTrue("System prompt should be non-empty for ${mode.id}", spec.systemPrompt.isNotBlank())
            assertEquals(sample, spec.userPrompt)
            assertTrue("Temperature in [0..2] for ${mode.id}", spec.temperature in 0f..2f)
            assertTrue("maxTokens in [1..32768] for ${mode.id}", spec.maxTokens in 1..32768)
            spec.systemPrompt
        }
        assertEquals(13, prompts.size)
        assertEquals("Each mode must have a unique system prompt", 13, prompts.toSet().size)
        assertEquals(
            UoaiPromptEngine.AiAssistantMode.ENHANCE_PROMPT,
            UoaiPromptEngine.AiAssistantMode.fromId("enhance_prompt")
        )
        assertEquals(
            UoaiPromptEngine.AiAssistantMode.HUMANIZE,
            UoaiPromptEngine.AiAssistantMode.fromId("humanize")
        )
        assertEquals(
            UoaiPromptEngine.AiAssistantMode.EMAIL,
            UoaiPromptEngine.AiAssistantMode.fromId("email")
        )
        assertEquals(
            UoaiPromptEngine.AiAssistantMode.GRAMMAR_FIX,
            UoaiPromptEngine.AiAssistantMode.fromId("unknown_fallback")
        )
    }

    @Test
    fun smartReplyModeIsFlaggedAsReplyModeOnly() {
        val replyModes = UoaiPromptEngine.AiAssistantMode.entries.filter { it.isReplyMode }
        assertEquals(listOf(UoaiPromptEngine.AiAssistantMode.SMART_REPLY), replyModes)
    }

    @Test
    fun longInputIsTruncatedSafelyAndRespectsSmallContextWindow() {
        val huge = "a".repeat(20_000)
        val spec = UoaiPromptEngine.buildPrompt(
            rawInput = huge,
            mode = UoaiPromptEngine.AiAssistantMode.SUMMARIZE,
            providerDefaultMaxTokens = 2048,
            contextWindowTokens = 2048
        )
        assertEquals(UoaiPromptEngine.MAX_INPUT_CHARS, spec.userPrompt.length)
        assertTrue("maxTokens must stay >= 64 even under tight context", spec.maxTokens >= 64)
        assertTrue("maxTokens must not exceed mode default", spec.maxTokens <= UoaiPromptEngine.AiAssistantMode.SUMMARIZE.defaultMaxTokens)
    }

    @Test
    fun sanitizeOutputStripsWrappingQuotes() {
        assertEquals(
            "Could you please send the report when you have a moment?",
            UoaiPromptEngine.sanitizeOutput("\"Could you please send the report when you have a moment?\"")
        )
    }

    @Test
    fun sanitizeOutputPreservesInternalQuotes() {
        val input = "She said \"hello\" and left."
        assertEquals(input, UoaiPromptEngine.sanitizeOutput(input))
    }

    @Test
    fun sanitizeOutputStripsMarkdownCodeFences() {
        val raw = "```text\nPlease find the updated schedule attached.\n```"
        assertEquals(
            "Please find the updated schedule attached.",
            UoaiPromptEngine.sanitizeOutput(raw)
        )
    }

    @Test
    fun sanitizeOutputStripsCommonModelPreambles() {
        val raw = "Here is the rewritten text:\nI'll send the report right away."
        assertEquals(
            "I'll send the report right away.",
            UoaiPromptEngine.sanitizeOutput(raw)
        )
    }

    @Test
    fun sanitizeOutputPreservesBulletSummaries() {
        val raw = "• Budget approved\n• Launch set for Friday"
        assertEquals(raw, UoaiPromptEngine.sanitizeOutput(raw))
        assertFalse(UoaiPromptEngine.sanitizeOutput("   ").isNotEmpty())
    }
}
