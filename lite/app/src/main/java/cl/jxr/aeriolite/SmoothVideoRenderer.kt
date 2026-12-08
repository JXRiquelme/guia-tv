package cl.jxr.aeriolite

import android.content.Context
import android.os.Handler
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * TV "Fluido" mode, for TVs whose chip gets the pictures of 1080i channels a little late:
 *  - the decoder is told to work at full speed (not at the channel's nominal 30 frames per second),
 *  - a picture that is slightly late is still shown instead of thrown away (only pictures more
 *    than 0.25 s late are skipped), so movement stays continuous.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class SmoothVideoRenderer(
    context: Context,
    factory: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    joiningMs: Long,
    fallback: Boolean,
    handler: Handler?,
    listener: VideoRendererEventListener?,
) : MediaCodecVideoRenderer(context, factory, selector, joiningMs, fallback, handler, listener, 50, 120f) {

    override fun shouldDropOutputBuffer(earlyUs: Long, elapsedRealtimeUs: Long, isLastBuffer: Boolean): Boolean =
        earlyUs < -250_000 && !isLastBuffer

    override fun shouldDropBuffersToKeyframe(earlyUs: Long, elapsedRealtimeUs: Long, isLastBuffer: Boolean): Boolean =
        earlyUs < -1_500_000 && !isLastBuffer

    override fun shouldForceRenderOutputBuffer(earlyUs: Long, elapsedSinceLastRenderUs: Long): Boolean =
        earlyUs < -30_000 && elapsedSinceLastRenderUs > 40_000
}
