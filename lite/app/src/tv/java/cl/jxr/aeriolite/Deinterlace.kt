package cl.jxr.aeriolite

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer

/** Android TV: the TV deinterlaces by itself; its player stays exactly as it is. */
object Deinterlace {
    @Volatile var live = true
    @Suppress("UNUSED_PARAMETER")
    fun attach(player: ExoPlayer, context: Context, mode: Int) {}
}
