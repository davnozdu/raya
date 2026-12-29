package com.davnozdu.openvision

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log

/** A headset asks the phone for its voice assistant («Hey Headphones, assistant», or a held button): it is Raya. The same when she is
 * chosen as the assistant of the phone. Nothing is shown. */
class HeadsetAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("HeadsetAssist", "asked for: ${intent?.action}")
        if (intent?.getBooleanExtra(KEYBOARD, false) != true || Assistant.state.value.stage != Stage.OFF || Callee.onThePhone(this)) Callee.OCHKI.call(this)
        else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // The keyboard is on the screen and so is this, for a moment: the microphone is given at once, there is no need for the way through the module.
        else try { AssistantService.visit(this) } catch (e: RuntimeException) { Log.i("HeadsetAssist", "not at once", e); Callee.OCHKI.call(this) }
        finish()
    }

    private companion object {
        /** The button of the keyboard «Dictator». */
        const val KEYBOARD = "com.davnozdu.openvision.KEYBOARD"
    }
}
