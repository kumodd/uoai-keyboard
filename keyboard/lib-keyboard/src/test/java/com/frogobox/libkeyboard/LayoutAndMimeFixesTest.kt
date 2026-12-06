package com.frogobox.libkeyboard

import android.content.Context
import android.content.res.Configuration
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.frogobox.libkeyboard.ui.emoji.BundledRichMediaCatalog
import com.frogobox.libkeyboard.ui.emoji.RichMediaKind
import com.frogobox.libkeyboard.ui.main.ItemMainKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LayoutAndMimeFixesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun keysNumber_containsNumericKeysAndNoPhoneSymbols() {
        val kb = ItemMainKeyboard(context, R.xml.keys_number, EditorInfo.IME_ACTION_DONE)
        val codes = kb.mKeys.map { it.code }.toSet()

        ('0'..'9').forEach { digit ->
            assertTrue("Expected digit $digit in keys_number", digit.code in codes)
        }
        assertTrue('-'.code in codes)
        assertTrue('+'.code in codes)
        assertTrue('.'.code in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_SPACE in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_DELETE in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_ENTER in codes)

        assertFalse('*'.code in codes)
        assertFalse('#'.code in codes)
    }

    @Test
    fun keysNumber_adaptsAuxKeysToSignedAndDecimalFlags() {
        // Unsigned integer: -, +, and . are disabled
        val plain = ItemMainKeyboard(context, R.xml.keys_number, EditorInfo.IME_ACTION_DONE).apply {
            configureForInputType(InputType.TYPE_CLASS_NUMBER)
        }
        assertFalse(plain.mKeys.first { it.code == '-'.code }.enabled)
        assertFalse(plain.mKeys.first { it.code == '+'.code }.enabled)
        assertFalse(plain.mKeys.first { it.code == '.'.code }.enabled)

        // Signed integer: - and + enabled, . disabled
        val signed = ItemMainKeyboard(context, R.xml.keys_number, EditorInfo.IME_ACTION_DONE).apply {
            configureForInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED)
        }
        assertTrue(signed.mKeys.first { it.code == '-'.code }.enabled)
        assertTrue(signed.mKeys.first { it.code == '+'.code }.enabled)
        assertFalse(signed.mKeys.first { it.code == '.'.code }.enabled)

        // Signed decimal: -, +, and . all enabled
        val signedDecimal = ItemMainKeyboard(context, R.xml.keys_number, EditorInfo.IME_ACTION_DONE).apply {
            configureForInputType(
                InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_SIGNED or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
            )
        }
        assertTrue(signedDecimal.mKeys.first { it.code == '-'.code }.enabled)
        assertTrue(signedDecimal.mKeys.first { it.code == '+'.code }.enabled)
        assertTrue(signedDecimal.mKeys.first { it.code == '.'.code }.enabled)
    }

    @Test
    fun keysPhone_containsDialpadKeysAndTelephonySymbols() {
        val kb = ItemMainKeyboard(context, R.xml.keys_phone, EditorInfo.IME_ACTION_DONE)
        val codes = kb.mKeys.map { it.code }.toSet()

        ('0'..'9').forEach { digit ->
            assertTrue("Expected digit $digit in keys_phone", digit.code in codes)
        }
        assertTrue('*'.code in codes)
        assertTrue('#'.code in codes)
        assertTrue('+'.code in codes)
        assertTrue('-'.code in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_SPACE in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_DELETE in codes)
        assertTrue(ItemMainKeyboard.KEYCODE_ENTER in codes)
    }

    @Test
    fun qwerty_adaptsEmailAndUriShortcutsAndTldPopups() {
        val emailKb = ItemMainKeyboard(context, R.xml.keys_letters_qwerty, EditorInfo.IME_ACTION_NEXT).apply {
            configureForInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        }
        val atKey = emailKb.mKeys.firstOrNull { it.code == '@'.code }
        assertNotNull("Expected @ primary key in email layout", atKey)
        assertEquals("@", atKey?.label.toString())
        assertNull(emailKb.mKeys.firstOrNull { it.code == ItemMainKeyboard.KEYCODE_EMOJI })
        val emailDot = emailKb.mKeys.first { it.code == '.'.code }
        assertEquals(listOf(".com", ".org", ".net", ".edu", ".io"), emailDot.popupTokens)

        val uriKb = ItemMainKeyboard(context, R.xml.keys_letters_qwerty, EditorInfo.IME_ACTION_GO).apply {
            configureForInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        }
        val slashKey = uriKb.mKeys.firstOrNull { it.code == '/'.code }
        assertNotNull("Expected / primary key in URI layout", slashKey)
        assertEquals("/", slashKey?.label.toString())
        val uriDot = uriKb.mKeys.first { it.code == '.'.code }
        assertEquals(listOf(".com", ".org", ".net", ".dev", ".io"), uriDot.popupTokens)
    }

    @Test
    fun enterKey_usesLeftArrowForImeActionPrevious() {
        val prevKb = ItemMainKeyboard(context, R.xml.keys_letters_qwerty, EditorInfo.IME_ACTION_PREVIOUS)
        val prevEnter = prevKb.mKeys.first { it.code == ItemMainKeyboard.KEYCODE_ENTER }
        assertNotNull(prevEnter.icon)
        assertEquals(R.drawable.ic_keyboard_arrow_left, Shadows.shadowOf(prevEnter.icon!!).createdFromResId)
    }

    @Test
    fun popupTokensConstructor_preservesMultiCharTokensWithoutTruncatingCode() {
        val hindiKb = ItemMainKeyboard(context, R.xml.keys_letters_hindi, EditorInfo.IME_ACTION_DONE)
        assertTrue(hindiKb.mKeys.any { it.label.toString() == "क" })

        val tokenPopup = ItemMainKeyboard(
            context = context,
            layoutTemplateResId = R.xml.keys_popup_template,
            tokens = listOf("क्ष", ".com", ".org"),
            keyWidth = 80
        )
        assertEquals(3, tokenPopup.mKeys.size)
        assertTrue(tokenPopup.mKeys.all { it.code == 0 })
        assertEquals(listOf("क्ष", ".com", ".org"), tokenPopup.mKeys.map { it.label.toString() })
    }

    @Test
    fun landscapeKeyboardHeight_isCappedToCompactViewportBudget() {
        val landConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        val landCtx = context.createConfigurationContext(landConfig).apply {
            resources.displayMetrics.widthPixels = 2280
            resources.displayMetrics.heightPixels = 1080
        }
        val kb = ItemMainKeyboard(landCtx, R.xml.keys_letters_qwerty, EditorInfo.IME_ACTION_DONE)
        assertTrue(
            "Expected landscape key grid height (${kb.mHeight}) <= 380px",
            kb.mHeight <= 380
        )
    }

    @Test
    fun bundledRichMediaCatalog_hasValidGifsAndStickers() {
        assertEquals(6, BundledRichMediaCatalog.gifs.size)
        assertEquals(6, BundledRichMediaCatalog.stickers.size)
        assertTrue(BundledRichMediaCatalog.gifs.all { it.kind == RichMediaKind.GIF && it.mimeType == "image/gif" })
        assertTrue(BundledRichMediaCatalog.stickers.all { it.kind == RichMediaKind.STICKER && it.mimeType == "image/png" })
    }
}
