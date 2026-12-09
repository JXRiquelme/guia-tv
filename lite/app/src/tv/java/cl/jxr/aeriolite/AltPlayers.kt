package cl.jxr.aeriolite

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout

/** Android TV: VLC as the second player (its own decoders, deinterlacing and timing). */
object AltPlayers {
    fun create(context: Context): AltPlayer = VlcPlayer(context.applicationContext)
}

/**
 * VLC draws on its own picture area, created fresh for every channel and kept above the usual
 * player's one (a "media overlay"), so the usual player's area never has to be hidden and brought
 * back (that left channels black with sound, going into VLC and coming back from it). The picture
 * is sized here from the video's real proportions (it sometimes came out small, in a corner).
 */
private class VlcPlayer(private val context: Context) : AltPlayer {
    override val available = true
    override var onPicture: (() -> Unit)? = null
    override var onFailed: (() -> Unit)? = null

    private val lib by lazy {
        LibVLC(context, arrayListOf("--network-caching=1000", "--live-caching=1000", "--http-reconnect", "--no-stats"))
    }
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var container: FrameLayout? = null
    private var view: SurfaceView? = null
    private var video = IntArray(4)  // visible width, visible height, sar num, sar den
    private val relayout = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (r - l != or - ol || b - t != ob - ot) main.post { resize() }
    }

    override fun attach(container: FrameLayout) {
        this.container = container
        container.addOnLayoutChangeListener(relayout)
    }

    private fun size(): Pair<Int, Int> {
        val c = container ?: return 1920 to 1080
        val dm = context.resources.displayMetrics
        return (if (c.width > 0) c.width else dm.widthPixels) to (if (c.height > 0) c.height else dm.heightPixels)
    }

    /** Fits the picture in the screen with its proportions, centered. */
    private fun resize() {
        val p = player ?: return
        val sv = view ?: return
        val (cw, ch) = size()
        try { p.vlcVout.setWindowSize(cw, ch) } catch (_: Exception) { }
        val (vw, vh, sn, sd) = video.toList()
        if (vw <= 0 || vh <= 0) {
            sv.layoutParams = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
            return
        }
        var ar = vw.toDouble() / vh
        if (sn > 0 && sd > 0) ar = ar * sn / sd
        val w: Int
        val h: Int
        if (cw.toDouble() / ch > ar) { h = ch; w = (ch * ar).toInt() } else { w = cw; h = (cw / ar).toInt() }
        sv.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }

    private fun ensure(): MediaPlayer {
        player?.let { return it }
        val c = container
        val p = MediaPlayer(lib)
        if (c != null) {
            view?.let { c.removeView(it) }
            val sv = SurfaceView(context).apply { setZOrderMediaOverlay(true) }
            c.addView(sv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            view = sv
            video = IntArray(4)
            val vout = p.vlcVout
            vout.setVideoView(sv)
            val (cw, ch) = size()
            vout.setWindowSize(cw, ch)
            vout.attachViews(IVLCVout.OnNewVideoLayoutListener { _, _, _, visibleWidth, visibleHeight, sarNum, sarDen ->
                video = intArrayOf(visibleWidth, visibleHeight, sarNum, sarDen)
                main.post { resize() }
            })
        }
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
        val p = player
        player = null
        if (p != null) {
            // no more events from it (its "ended" made the app open the channel again: two connections)
            try { p.setEventListener(null) } catch (_: Exception) { }
            try { p.stop() } catch (_: Exception) { }
            try { p.vlcVout.detachViews() } catch (_: Exception) { }
            try { p.release() } catch (_: Exception) { }
        }
        // its picture area goes too: the next channel gets a fresh one, and nothing stays on top
        view?.let { v -> container?.removeView(v) }
        view = null
    }

    override fun stats(): String {
        val p = player ?: return ""
        val t = p.currentVideoTrack
        val size = if (t != null && t.width > 0) "${t.width}×${t.height}" else ""
        return "Reproductor VLC" + (if (size.isNotEmpty()) "  ·  $size" else "") + (if (p.isPlaying) "  ·  reproduciendo" else "")
    }
}
