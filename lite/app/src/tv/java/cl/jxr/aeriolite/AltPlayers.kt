package cl.jxr.aeriolite

import android.content.Context
import android.net.Uri
import android.widget.FrameLayout
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Android TV: VLC as the second player (its own decoders, deinterlacing and timing). */
object AltPlayers {
    fun create(context: Context): AltPlayer = VlcPlayer(context.applicationContext)
}

private class VlcPlayer(private val context: Context) : AltPlayer {
    override val available = true
    override var onPicture: (() -> Unit)? = null
    override var onFailed: (() -> Unit)? = null

    private val lib by lazy {
        LibVLC(context, arrayListOf("--network-caching=1000", "--live-caching=1000", "--http-reconnect", "--no-stats"))
    }
    private var player: MediaPlayer? = null
    private var layout: VLCVideoLayout? = null

    override fun attach(container: FrameLayout) {
        val l = VLCVideoLayout(context)
        container.addView(l, FrameLayout.LayoutParams(-1, -1))
        layout = l
    }

    private fun ensure(): MediaPlayer {
        player?.let { return it }
        val p = MediaPlayer(lib)
        layout?.let { p.attachViews(it, null, false, false) }
        p.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Vout -> if (e.voutCount > 0) onPicture?.invoke()
                MediaPlayer.Event.EncounteredError, MediaPlayer.Event.EndReached -> onFailed?.invoke()
            }
        }
        player = p
        return p
    }

    override fun play(url: String, userAgent: String, deinterlace: Int) {
        val p = ensure()
        val m = Media(lib, Uri.parse(url))
        if (deinterlace == 0) {
            m.setHWDecoderEnabled(true, false)
        } else {
            // the chip decodes, VLC removes the combs of interlaced channels (frames go through VLC)
            m.setHWDecoderEnabled(true, true)
            m.addOption(":no-mediacodec-dr")
            m.addOption(":no-omxil-dr")
            m.addOption(":deinterlace=-1")
            m.addOption(":deinterlace-mode=" + if (deinterlace == 2) "yadif" else "blend")
        }
        // shorter wait before the picture starts (it took 5–6 s)
        m.addOption(":network-caching=1000")
        m.addOption(":http-user-agent=$userAgent")
        p.media = m
        m.release()
        p.play()
    }

    override fun stop() {
        try { player?.stop() } catch (_: Exception) { }
    }

    override fun release() {
        val p = player ?: return
        player = null
        // no more events from it (its "ended" made the app open the channel again: two connections)
        try { p.setEventListener(null) } catch (_: Exception) { }
        try { p.stop(); p.detachViews(); p.release() } catch (_: Exception) { }
    }

    override fun stats(): String {
        val p = player ?: return ""
        val t = p.currentVideoTrack
        val size = if (t != null && t.width > 0) "${t.width}×${t.height}" else ""
        return "Reproductor VLC" + (if (size.isNotEmpty()) "  ·  $size" else "") + (if (p.isPlaying) "  ·  reproduciendo" else "")
    }
}
