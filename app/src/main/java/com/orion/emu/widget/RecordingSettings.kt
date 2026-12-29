package com.orion.emu.widget

import android.content.SharedPreferences

/**
 * How in-game recordings are made; chosen in Orion settings, read each time a recording starts.
 * Resolution 0 means match the game's own render resolution.
 */
data class RecordingSettings(
    val shortSide: Int = SIDES[USUAL_SIDE],
    val fps: Int = FPS[USUAL_FPS],
    val bitrate: Int = RATES[USUAL_RATE],
    val hevc: Boolean = false,
    val sound: Boolean = true,
    val hud: Boolean = false,
    val badge: Boolean = true,
) {
    val gameResolution: Boolean get() = shortSide <= 0

    companion object {
        /** The video's shorter side in pixels, or 0 to match the game's render resolution. */
        val SIDES = intArrayOf(540, 720, 1080, 0)
        val FPS = intArrayOf(24, 30, 60, 120)
        val RATES = intArrayOf(6_000_000, 12_000_000, 20_000_000, 35_000_000, 50_000_000)
        const val USUAL_SIDE = 2
        const val USUAL_FPS = 1
        const val USUAL_RATE = 1

        const val SIDE = "rec_side"
        const val FRAME_RATE = "rec_fps"
        const val QUALITY = "rec_quality"
        const val CODEC = "rec_codec"
        const val SOUND = "rec_sound"
        const val HUD = "rec_hud"
        const val BADGE = "rec_badge"

        @JvmStatic
        fun load(preferences: SharedPreferences) = RecordingSettings(
            shortSide = SIDES.getOrElse(preferences.getInt(SIDE, USUAL_SIDE)) { SIDES[USUAL_SIDE] },
            fps = FPS.getOrElse(preferences.getInt(FRAME_RATE, USUAL_FPS)) { FPS[USUAL_FPS] },
            bitrate = RATES.getOrElse(preferences.getInt(QUALITY, USUAL_RATE)) { RATES[USUAL_RATE] },
            hevc = preferences.getInt(CODEC, 0) == 1,
            sound = preferences.getBoolean(SOUND, true),
            hud = preferences.getBoolean(HUD, false),
            badge = preferences.getBoolean(BADGE, true),
        )
    }
}
