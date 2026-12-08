package cl.jxr.aeriolite

import android.content.Context
import android.widget.FrameLayout

/** Phones: no second player (the usual one works well there). */
object AltPlayers {
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): AltPlayer = object : AltPlayer {
        override val available = false
        override var onPicture: (() -> Unit)? = null
        override var onFailed: (() -> Unit)? = null
        override fun attach(container: FrameLayout) {}
        override fun play(url: String, userAgent: String, deinterlace: Int) {}
        override fun stop() {}
        override fun release() {}
        override fun stats() = ""
    }
}
