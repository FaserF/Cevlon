// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis.assistant

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Minimal [RecognitionService] declaration required by Android's `AssistantRoleBehavior`
 * so [HermesVoiceInteractionService] qualifies for `android.app.role.ASSISTANT` on Android 10–16.
 * Live speech capture runs in [HermesVoiceSession] via the system [SpeechRecognizer].
 */
class HermesRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_NO_MATCH)
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) = Unit
}
