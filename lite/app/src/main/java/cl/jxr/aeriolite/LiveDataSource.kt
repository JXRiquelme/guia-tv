package cl.jxr.aeriolite

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Live channels: the provider sometimes closes the connection after a few minutes. The player took
 * that as "the channel ended", played out what it had saved and then stopped, and the app had to
 * start the channel again (the picture got stuck for a moment). Here the same address is asked for
 * again right away and the bytes keep flowing to the player as one continuous stream, while it still
 * has seconds of video saved, so nothing shows on screen.
 *
 * Only for live addresses with no known length; movies and series go straight through.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class LiveDataSource(private val upstream: DataSource, private val isLive: (Uri) -> Boolean) : DataSource {
    private var spec: DataSpec? = null
    private var live = false
    private var opened = false

    /** Times the connection was opened again during this channel (for the diagnostics). */
    companion object { @Volatile var reconnects = 0 }

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        val len = upstream.open(dataSpec)
        opened = true
        live = isLive(dataSpec.uri) && dataSpec.position == 0L && (len == C.LENGTH_UNSET.toLong() || len <= 0L)
        return len
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!live) return upstream.read(buffer, offset, length)
        var tries = 0
        while (true) {
            val r = try {
                upstream.read(buffer, offset, length)
            } catch (e: IOException) {
                if (Thread.currentThread().isInterrupted) throw e
                C.RESULT_END_OF_INPUT
            }
            if (r != C.RESULT_END_OF_INPUT) return r
            // the server closed the stream: ask again (a few quick tries, then let the player decide)
            if (++tries > 4) return C.RESULT_END_OF_INPUT
            try { upstream.close() } catch (_: IOException) { }
            opened = false
            try {
                Thread.sleep(if (tries == 1) 150L else 700L * tries)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return C.RESULT_END_OF_INPUT
            }
            try {
                val s = spec ?: return C.RESULT_END_OF_INPUT
                upstream.open(s.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
                opened = true
                reconnects++
            } catch (e: IOException) {
                // keep trying in the loop
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        if (opened) upstream.close()
        opened = false
    }
}
