package com.frogobox.appkeyboard.ui.overlay

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.frogobox.appkeyboard.services.FloatingTtsOverlayService
import com.frogobox.appkeyboard.ui.main.MainActivity

/**
 * Handles system-wide Android text selection menu ("Speak with UOAI") via
 * [Intent.ACTION_PROCESS_TEXT], forwarding selected text to [FloatingTtsOverlayService]
 * for AI enhancement and natural speech playback.
 */
class ProcessTextTtsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            ?: intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()

        if (selectedText.isBlank()) {
            finish()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Enable floating overlay permission in UOAI to speak selected text.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(MainActivity.EXTRA_REQUEST_OVERLAY_PERMISSION, true)
                    putExtra(Intent.EXTRA_TEXT, selectedText.trim())
                }
            )
            finish()
            return
        }

        FloatingTtsOverlayService.startAndSpeak(
            context = this,
            text = selectedText.trim(),
            autoSpeak = true
        )
        finish()
    }
}

