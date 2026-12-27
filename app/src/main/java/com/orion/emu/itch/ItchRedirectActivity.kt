package com.orion.emu.itch

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.orion.emu.ui.LibraryActivity

/** Receives `orion://itch-callback` from the browser, hands it on and returns to the library. */
class ItchRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { ItchLogin.finish(this, it) }
        startActivity(
            Intent(this, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
