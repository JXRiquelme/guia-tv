package cl.jxr.aeriolite

import android.widget.FrameLayout

/**
 * A second player for live channels (VLC, only in the TV app): for TVs whose chip can't show some
 * signals smoothly with the usual player (interlaced 1080i channels). Chosen per channel or for
 * all of them, like the playback modes.
 */
interface AltPlayer {
    val available: Boolean
    var onPicture: (() -> Unit)?
    var onFailed: (() -> Unit)?
    fun attach(container: FrameLayout)
    /** deinterlace: 0 off, 1 light (blend), 2 best (yadif). */
    fun play(url: String, userAgent: String, deinterlace: Int = 0)
    fun stop()
    fun release()
    /** Short technical line for the diagnostics. */
    fun stats(): String
}
