@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.content.Context
import androidx.media3.ui.SubtitleView

/** Caption size for this TV, chosen in the player's Subtitles panel and kept for every film. */
internal enum class SubtitleSize(val label: String, val scale: Float) {
    Small("Small", .75f), Medium("Medium", .9f), Large("Large", 1.15f);

    /** Share of the picture's height, as Media3's SubtitleView takes it. */
    val fraction get() = SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale
    val next get() = entries[(ordinal + 1) % entries.size]

    companion object {
        private const val KEY = "subtitle_size"
        fun read(context: Context): SubtitleSize =
            context.getSharedPreferences("viewing", 0).getString(KEY, null)?.let { saved -> entries.find { it.name == saved } } ?: Medium
        fun save(context: Context, size: SubtitleSize) =
            context.getSharedPreferences("viewing", 0).edit().putString(KEY, size.name).apply()
    }
}
