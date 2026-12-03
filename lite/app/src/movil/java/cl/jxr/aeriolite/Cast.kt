package cl.jxr.aeriolite

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage

/** Uses Google's default media receiver (Chromecast, Google TV / Android TV with Cast built in). */
class LiteCastOptions : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            // media notification + lock screen player (also the phone's live media pill) while casting
            .setCastMediaOptions(
                com.google.android.gms.cast.framework.media.CastMediaOptions.Builder()
                    .setMediaSessionEnabled(true)
                    .setNotificationOptions(
                        com.google.android.gms.cast.framework.media.NotificationOptions.Builder()
                            .setTargetActivityClassName(MainActivity::class.java.name)
                            .build()
                    )
                    .build()
            )
            .setStopReceiverApplicationWhenEndingSession(true)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Small wrapper around the Cast framework. Created lazily, only on phones/tablets,
 * so Android TV never loads any of it.
 */
class Caster(
    private val context: Context,
    private val onStarted: (deviceName: String) -> Unit,
    private val onEnded: (lastPositionMs: Long) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var castContext: CastContext? = null
    private var pending: CastMedia? = null
    private var callback: MediaRouter.Callback? = null
    private val router: MediaRouter by lazy { MediaRouter.getInstance(context) }

    companion object {
        fun playServicesAvailable(context: Context): Boolean = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        } catch (e: Throwable) {
            false
        }
    }

    private val listener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            onStarted(session.castDevice?.friendlyName ?: "TV")
            pending?.let { load(session, it) }
            pending = null
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            onStarted(session.castDevice?.friendlyName ?: "TV")
            pending?.let { load(session, it) }
            pending = null
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            pending = null
            onError("No se pudo conectar con el equipo.")
        }

        override fun onSessionEnding(session: CastSession) {
            lastPosition = session.remoteMediaClient?.approximateStreamPosition ?: lastPosition
        }

        override fun onSessionEnded(session: CastSession, error: Int) {
            CastProxy.stop(context)
            onEnded(lastPosition)
        }

        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    private var lastPosition = 0L

    @Suppress("DEPRECATION")
    private fun cast(): CastContext? {
        castContext?.let { return it }
        return try {
            CastContext.getSharedInstance(context).also {
                it.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
                castContext = it
            }
        } catch (e: Throwable) {
            lastError = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
            null
        }
    }

    /** Why Google Cast could not start (shown in the cast menu). */
    var lastError: String? = null
        private set
    private var warmCallback: MediaRouter.Callback? = null

    /** While the app is open, keep Google Cast looking for TVs so the menu already knows them. */
    fun warm() {
        if (warmCallback != null) return
        val selector = cast()?.mergedSelector ?: return
        val cb = object : MediaRouter.Callback() {}
        warmCallback = cb
        try { router.addCallback(selector, cb, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY) } catch (e: Throwable) { warmCallback = null }
    }

    fun cool() {
        warmCallback?.let { try { router.removeCallback(it) } catch (_: Throwable) {} }
        warmCallback = null
    }

    /** Live casting: what the phone is doing for the TV (shown on the phone). */
    val detail: String? get() = CastProxy.status()

    val casting: Boolean get() = cast()?.sessionManager?.currentCastSession?.isConnected == true
    val deviceName: String? get() = cast()?.sessionManager?.currentCastSession?.castDevice?.friendlyName

    /** Starts looking for devices; [onRoutes] is called every time the list changes. */
    fun startScan(onRoutes: (List<CastRoute>) -> Unit): Boolean {
        val selector: MediaRouteSelector = cast()?.mergedSelector ?: return false
        stopScan()
        fun publish() {
            onRoutes(router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }.map { CastRoute(it.name, it) })
        }
        val cb = object : MediaRouter.Callback() {
            override fun onRouteAdded(r: MediaRouter, route: MediaRouter.RouteInfo) = publish()
            override fun onRouteRemoved(r: MediaRouter, route: MediaRouter.RouteInfo) = publish()
            override fun onRouteChanged(r: MediaRouter, route: MediaRouter.RouteInfo) = publish()
        }
        callback = cb
        router.addCallback(selector, cb, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        publish()
        return true
    }

    fun stopScan() {
        callback?.let { router.removeCallback(it) }
        callback = null
    }

    /** Connects to [route]; [media] starts playing there as soon as the session is up. */
    fun castTo(target: CastRoute, media: CastMedia) {
        val route = target.handle as MediaRouter.RouteInfo
        stopScan()
        val session = cast()?.sessionManager?.currentCastSession
        if (session?.isConnected == true) {
            load(session, media)
            return
        }
        pending = media
        router.selectRoute(route)
    }

    /** While a session is open, switch what the TV is showing. */
    fun send(media: CastMedia) {
        cast()?.sessionManager?.currentCastSession?.takeIf { it.isConnected }?.let { load(it, media) }
    }

    fun stop() {
        CastProxy.stop(context)
        cast()?.sessionManager?.endCurrentSession(true)
    }

    private val main = Handler(Looper.getMainLooper())
    private var statusCallback: Pair<RemoteMediaClient, RemoteMediaClient.Callback>? = null
    private var loadToken = 0

    /**
     * The IPTV server allows one connection at a time: the phone has just stopped its own
     * playback, so the TV asks a moment later. Meanwhile the real stream address is resolved
     * (the list's links redirect) and live .ts streams are asked for as HLS (.m3u8), the only
     * live format the Chromecast receiver plays.
     */
    private fun load(session: CastSession, m: CastMedia) {
        val token = ++loadToken
        if (m.live) {
            // switching channels: what the TV is showing now may stop while the next one gets ready;
            // that is not an error that should end the casting
            statusCallback?.let { (c, cb) -> c.unregisterCallback(cb) }
            statusCallback = null
            // live channels go through the phone: video copied, sound converted (CastProxy)
            // the phone restarted the channel (cut or stall): the TV loads the fresh address
            CastProxy.onNewAddress = { address ->
                if (token == loadToken && session.isConnected) sendTo(session, m, address, true)
            }
            CastProxy.start(context, m.url, m.title, m.alts, m.onOption) { address ->
                if (token != loadToken) return@start
                if (address != null) sendTo(session, m, address, true)
                else failed("No se pudo preparar el canal para la TV. ${CastProxy.lastError.orEmpty()}")
            }
            return
        }
        CastProxy.stop(context)
        val started = System.currentTimeMillis()
        Thread {
            var url = resolve(m.url)
            var hls = m.ext.equals("m3u8", true) || url.substringBefore('?').endsWith(".m3u8", true)
            if (m.live && !hls) {
                val path = url.substringBefore('?')
                if (path.endsWith(".ts", true)) {
                    url = path.dropLast(3) + ".m3u8" + url.substring(path.length)
                    hls = true
                }
            }
            val wait = 2000 - (System.currentTimeMillis() - started)
            if (wait > 0) Thread.sleep(wait)
            main.post { if (token == loadToken) sendTo(session, m, url, hls) }
        }.start()
    }

    /** Follows redirects without opening the video itself. */
    private fun resolve(address: String): String {
        var url = address
        repeat(6) {
            val c = try { URL(url).openConnection() as HttpURLConnection } catch (e: Exception) { return url }
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("User-Agent", Net.USER_AGENT)
                val code = c.responseCode
                if (code !in 300..399) return url
                val loc = c.getHeaderField("Location") ?: return url
                url = URL(URL(url), loc).toString()
            } catch (e: Exception) {
                return url
            } finally {
                c.disconnect()
            }
        }
        return url
    }

    private var sendToken = 0

    private fun sendTo(session: CastSession, m: CastMedia, url: String, hls: Boolean) {
        val sent = ++sendToken
        val client = session.remoteMediaClient ?: return failed("El equipo no aceptó el contenido.")
        val type = when {
            hls -> "application/x-mpegurl"
            m.live -> "video/mp2t"
            m.ext.equals("mkv", true) -> "video/x-matroska"
            else -> "video/mp4"
        }
        val meta = MediaMetadata(if (m.live) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, m.title)
            if (m.subtitle.isNotEmpty()) putString(MediaMetadata.KEY_SUBTITLE, m.subtitle)
            if (m.image.startsWith("http")) addImage(WebImage(Uri.parse(m.image)))
        }
        val info = MediaInfo.Builder(url)
            .setStreamType(if (m.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(type)
            .setMetadata(meta)
            .apply {
                // the phone's HLS pieces are MPEG-TS (H.264/H.265 + AAC)
                if (hls) {
                    setHlsSegmentFormat(com.google.android.gms.cast.HlsSegmentFormat.FMP4)
                    setHlsVideoSegmentFormat(com.google.android.gms.cast.HlsVideoSegmentFormat.FMP4)
                }
            }
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(if (m.live) 0 else m.positionMs)
            .build()
        val message = if (m.live) "La TV no pudo abrir este canal. Prueba otra opción del canal."
            else "La TV no pudo reproducir este contenido (formato no compatible con Chromecast)."
        if (m.live && hls) watchLive(client, request, message) else watch(client, message)
        client.load(request).setResultCallback { result ->
            if (!result.status.isSuccess) failed(message)
        }
        // live: if the TV hasn't started after a while, hand it the channel again (it sometimes
        // stays spinning on the very first load)
        if (m.live && hls) {
            val token = loadToken
            for (delay in listOf(14_000L, 30_000L)) {
                main.postDelayed({
                    if (token != loadToken || sent != sendToken || !session.isConnected) return@postDelayed
                    val st = client.mediaStatus
                    if (st?.playerState == MediaStatus.PLAYER_STATE_PLAYING) return@postDelayed
                    client.load(request)
                }, delay)
            }
            // while watching: a TV that stays stuck (buffering or stopped) for ~20 s gets the channel again
            var stuckSince = 0L
            val check = object : Runnable {
                override fun run() {
                    if (token != loadToken || sent != sendToken || !session.isConnected) return
                    val st = client.mediaStatus?.playerState
                    val now = System.currentTimeMillis()
                    if (st == MediaStatus.PLAYER_STATE_PLAYING || st == MediaStatus.PLAYER_STATE_PAUSED) stuckSince = 0L
                    else if (stuckSince == 0L) stuckSince = now
                    else if (now - stuckSince > 20_000) { stuckSince = 0L; client.load(request) }
                    main.postDelayed(this, 5_000)
                }
            }
            main.postDelayed(check, 45_000)
        }
    }

    /** Live through the phone: an error on the TV means "load it again", up to 3 times in a row. */
    private fun watchLive(client: RemoteMediaClient, request: MediaLoadRequestData, message: String) {
        statusCallback?.let { (c, cb) -> c.unregisterCallback(cb) }
        var errors = 0
        val cb = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() {
                val st = client.mediaStatus ?: return
                if (st.playerState == MediaStatus.PLAYER_STATE_PLAYING) errors = 0
                if (st.playerState == MediaStatus.PLAYER_STATE_IDLE && st.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                    if (++errors > 3) failed(message)
                    else main.postDelayed({ client.load(request) }, 1500)
                }
            }
        }
        client.registerCallback(cb)
        statusCallback = client to cb
    }

    /** The receiver can accept the request and fail later: then stop instead of staying on the cast icon. */
    private fun watch(client: RemoteMediaClient, message: String) {
        statusCallback?.let { (c, cb) -> c.unregisterCallback(cb) }
        val cb = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() {
                val st = client.mediaStatus ?: return
                if (st.playerState == MediaStatus.PLAYER_STATE_IDLE && st.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                    failed(message)
                }
            }
        }
        client.registerCallback(cb)
        statusCallback = client to cb
    }

    private fun failed(message: String) {
        statusCallback?.let { (c, cb) -> c.unregisterCallback(cb) }
        statusCallback = null
        onError(message)
        stop()
    }
}
