package cl.jxr.aeriolite

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

/**
 * Casting a live channel to a Chromecast / Google TV with only the phone app.
 *
 * Chromecast can't open the provider's continuous .ts streams, nor some of their audio (LATM, MP2).
 * So the phone turns the channel into HLS while casting: the picture is copied as it is and only the
 * sound is converted to AAC (light work). The TV reads it from the phone over the Wi-Fi:
 *
 *   provider ──https──> phone /in ──> FFmpeg (video copy, audio→AAC) ──> /hls/live.m3u8 ──> TV
 *
 * It runs as a foreground service, so it keeps going with the phone locked.
 */
object CastProxy {
    private const val TAG_DIR = "cast-hls"
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var server: ServerSocket? = null
    @Volatile private var source: String? = null
    @Volatile private var session: FFmpegSession? = null
    @Volatile private var running = false
    private var dir: File? = null
    private var generation = 0
    var lastError: String? = null
        private set
    @Volatile private var playlistHits = 0
    @Volatile private var pieceHits = 0
    @Volatile private var tvAddress: String? = null
    @Volatile private var readySince = 0L
    @Volatile private var address: String? = null

    /** One line for the phone screen: is the channel converting, and is the TV fetching it? */
    fun status(): String? {
        val a = address ?: return if (running) "Preparando el canal…" else null
        val made = dir?.list()?.count { it.endsWith(".m4s") || it.endsWith(".ts") } ?: 0
        val waited = (System.currentTimeMillis() - readySince) / 1000
        return when {
            playlistHits == 0 && waited > 12 ->
                "La TV no se ha conectado al teléfono ($a). Revisa que ambos estén en la misma red Wi-Fi (no la de invitados)."
            playlistHits == 0 -> "Esperando a la TV…"
            pieceHits == 0 && waited > 15 -> "La TV pidió la lista ($playlistHits veces) pero no los videos. Partes listas: $made."
            session == null && lastError != null -> "Reconectando el canal…"
            else -> null
        }
    }

    /** After the channel restarts on the phone (provider cut, stall), the TV must load this new address. */
    var onNewAddress: ((String) -> Unit)? = null
    @Volatile private var lastPieceAt = 0L
    @Volatile private var ip: String? = null
    @Volatile private var port = 0

    /** Starts (or switches to) [url]. [ready] gets the address for the TV once the first pieces exist, or null. */
    fun start(context: Context, url: String, title: String, alts: List<String> = emptyList(),
              onOption: ((String) -> Unit)? = null, ready: (String?) -> Unit) {
        val app = context.applicationContext
        val gen = ++generation
        val switching = running || synchronized(upstreams) { upstreams.isNotEmpty() }
        stopWork()
        source = url
        running = true
        lastError = null
        playlistHits = 0; pieceHits = 0; tvAddress = null; address = null
        // each channel gets its own folder: the TV keeps playing the previous one until the new one is ready
        val base = File(app.cacheDir, TAG_DIR)
        if (server == null) base.deleteRecursively()
        val d = File(base, gen.toString()).apply { deleteRecursively(); mkdirs() }
        dir = d
        try {
            ProxyService.start(app, title)
        } catch (_: Throwable) { }
        Thread {
            try {
                val s = synchronized(this) { server ?: ServerSocket(0).also { server = it; serve(it) } }
                val ip = lanAddress(app)
                if (ip == null) { fail(gen, ready, "El teléfono no está conectado a Wi-Fi."); return@Thread }
                this.ip = ip
                this.port = s.localPort
                // switching channels: give the provider a moment to free the previous stream
                if (switching) Thread.sleep(800)
                if (gen != generation) return@Thread
                runFfmpeg(gen, s.localPort, d)
                lastPieceAt = System.currentTimeMillis()
                startWatchdog(gen, app)
                // wait for the playlist with at least two pieces (about 8 s)
                val playlist = File(d, "live.m3u8")
                val until = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < until && gen == generation) {
                    if (playlist.exists() && playlist.readText().split("#EXTINF").size >= 3) {
                        // Chromecast only decodes H.264 / H.265: an MPEG-2 signal would be sound only
                        if (!playableVideo(File(d, "init.mp4"))) {
                            if (alts.isNotEmpty()) {
                                val next = alts.first()
                                main.post {
                                    if (gen != generation) return@post
                                    onOption?.invoke(next)
                                    start(app, next, title, alts.drop(1), onOption, ready)
                                }
                            } else fail(gen, ready, "Esta señal usa un formato de video (MPEG-2) que la TV no puede reproducir. Prueba otra opción del canal.")
                            return@Thread
                        }
                        val a = "http://$ip:${s.localPort}/hls/$gen/live.m3u8"
                        // earlier channels are no longer needed
                        base.listFiles()?.forEach { if (it.name != gen.toString()) it.deleteRecursively() }
                        lastPieceAt = System.currentTimeMillis()
                        address = "$ip:${s.localPort}"
                        readySince = System.currentTimeMillis()
                        main.post { if (gen == generation) ready(a) }
                        return@Thread
                    }
                    Thread.sleep(300)
                }
                fail(gen, ready, lastError ?: "El canal no respondió a tiempo.")
            } catch (e: Throwable) {
                fail(gen, ready, e.message ?: "No se pudo preparar la transmisión.")
            }
        }.start()
    }

    /** The conversion's header says which video it carries: H.264 (avc1) or H.265 (hvc1/hev1). */
    private fun playableVideo(init: File): Boolean {
        if (!init.exists()) return true
        val b = try { init.readBytes() } catch (_: Exception) { return true }
        val text = String(b, Charsets.ISO_8859_1)
        return listOf("avc1", "avc3", "hvc1", "hev1").any { text.contains(it) }
    }

    private fun fail(gen: Int, ready: (String?) -> Unit, message: String) {
        lastError = message
        main.post { if (gen == generation) { ready(null) } }
    }

    /** Ends everything (casting stopped). */
    fun stop(context: Context) {
        generation++
        stopWork()
        address = null
        try { server?.close() } catch (_: Exception) {}
        server = null
        ProxyService.stop(context.applicationContext)
    }

    /** Open connections to the provider (each one counts against the account's stream limit). */
    private val upstreams = java.util.Collections.synchronizedSet(HashSet<HttpURLConnection>())

    private fun stopWork() {
        running = false
        // hang up on the provider right away: it allows only a few streams per account
        val open = synchronized(upstreams) { upstreams.toList().also { upstreams.clear() } }
        if (open.isNotEmpty()) Thread { open.forEach { try { it.disconnect() } catch (_: Throwable) {} } }.start()
        session?.let { try { FFmpegKit.cancel(it.sessionId) } catch (_: Throwable) {} }
        session = null
    }

    // ------------------------------------------------------------------ FFmpeg

    private fun runFfmpeg(gen: Int, port: Int, d: File) {
        if (!running || gen != generation) return
        // ever-growing piece numbers: after a reconnection the TV keeps going instead of starting over
        val first = (System.currentTimeMillis() / 4000).toString()
        val args = arrayOf(
            "-hide_banner", "-loglevel", "error",
            "-fflags", "+genpts+discardcorrupt",
            "-analyzeduration", "3000000", "-probesize", "3000000",
            "-i", "http://127.0.0.1:$port/in",
            "-map", "0:v:0", "-map", "0:a:0?",
            "-c:v", "copy",
            "-c:a", "aac", "-b:a", "160k", "-ac", "2",
            "-f", "hls",
            "-hls_time", "4",
            "-hls_segment_type", "fmp4",
            "-hls_fmp4_init_filename", "init.mp4",
            "-hls_list_size", "8",
            "-hls_flags", "delete_segments+omit_endlist+discont_start+independent_segments",
            "-start_number", first,
            "-hls_segment_filename", File(d, "seg%d.m4s").absolutePath,
            File(d, "live.m3u8").absolutePath,
        )
        session = FFmpegKit.executeWithArgumentsAsync(args) { s ->
            if (gen != generation || !running) return@executeWithArgumentsAsync
            if (synchronized(cancelled) { cancelled.remove(s.sessionId) }) return@executeWithArgumentsAsync
            val log = s.allLogsAsString.orEmpty().trim().lines().lastOrNull { it.isNotBlank() }
            lastError = when {
                log?.contains("aac", true) == true && log.contains("encoder", true) -> "Este teléfono no puede convertir el audio."
                log != null -> "El canal se cortó: $log"
                else -> "El canal se cortó."
            }
            session = null
            // the provider dropped the stream: start again a moment later in a fresh folder, and
            // hand the TV the new address (continuing the old playlist left the TV frozen)
            main.postDelayed({ if (gen == generation && running) Thread { restart(gen) }.start() }, 1500)
        }
    }

    @Volatile private var run = 0
    @Volatile private var restarting = false
    private val cancelled = HashSet<Long>()

    /** Fresh conversion of the same channel (new folder); the TV is told to load it when ready. */
    private fun restart(gen: Int) {
        if (gen != generation || !running) return
        synchronized(cancelled) { if (restarting) return; restarting = true }
        try { restartNow(gen) } finally { restarting = false }
    }

    private fun restartNow(gen: Int) {
        val base = dir?.parentFile ?: return
        session?.let { s ->
            synchronized(cancelled) { cancelled.add(s.sessionId) }
            try { FFmpegKit.cancel(s.sessionId) } catch (_: Throwable) {}
        }
        session = null
        synchronized(upstreams) { upstreams.toList().also { upstreams.clear() } }.forEach { try { it.disconnect() } catch (_: Throwable) {} }
        Thread.sleep(600)
        if (gen != generation || !running) return
        val name = "$gen-${++run}"
        val d = File(base, name).apply { deleteRecursively(); mkdirs() }
        dir = d
        lastPieceAt = System.currentTimeMillis()
        runFfmpeg(gen, port, d)
        val playlist = File(d, "live.m3u8")
        val until = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < until && gen == generation && running) {
            if (playlist.exists() && playlist.readText().split("#EXTINF").size >= 3) {
                base.listFiles()?.forEach { if (it.name != name) it.deleteRecursively() }
                lastPieceAt = System.currentTimeMillis()
                val a = "http://$ip:$port/hls/$name/live.m3u8"
                main.post { if (gen == generation) onNewAddress?.invoke(a) }
                return
            }
            Thread.sleep(300)
        }
    }

    /** Last resort: no new piece for 30 s (reconnecting didn't help) → start the conversion again. */
    private fun startWatchdog(gen: Int, app: Context) {
        Thread {
            while (gen == generation && running) {
                Thread.sleep(5000)
                val newest = dir?.listFiles()?.filter { it.name.endsWith(".m4s") }?.maxOfOrNull { it.lastModified() } ?: 0L
                if (newest > lastPieceAt) lastPieceAt = newest
                if (gen == generation && running && address != null && System.currentTimeMillis() - lastPieceAt > 30_000) {
                    lastPieceAt = System.currentTimeMillis()
                    restart(gen)
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ tiny web server

    private fun serve(s: ServerSocket) {
        Thread {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: Exception) { break }
                Thread { handle(c) }.start()
            }
        }.start()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun handle(sock: Socket) {
        try {
            sock.use { c ->
                c.soTimeout = 30_000
                val input = BufferedInputStream(c.getInputStream())
                val request = readLine(input) ?: return
                while (true) { val l = readLine(input) ?: break; if (l.isEmpty()) break }
                val parts = request.split(' ')
                val method = parts.getOrNull(0).orEmpty()
                val path = parts.getOrNull(1).orEmpty().substringBefore('?')
                val out = c.getOutputStream()
                when {
                    method == "OPTIONS" -> head(out, 204, "text/plain", 0)
                    path == "/in" && c.inetAddress.isLoopbackAddress -> relay(out, generation)
                    path.startsWith("/hls/") -> file(out, path.removePrefix("/hls/"), method == "HEAD")
                    else -> head(out, 404, "text/plain", 0)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun head(out: OutputStream, code: Int, type: String, length: Long, extra: String = "") {
        val status = when (code) { 200 -> "OK"; 204 -> "No Content"; 404 -> "Not Found"; else -> "Error" }
        val len = if (length >= 0) "Content-Length: $length\r\n" else ""
        out.write(("HTTP/1.1 $code $status\r\nContent-Type: $type\r\n$len" +
            "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
            "Cache-Control: no-cache\r\n$extra" + "Connection: close\r\n\r\n").toByteArray())
    }

    private fun file(out: OutputStream, name: String, headOnly: Boolean) {
        val d = dir?.parentFile
        val folder = name.substringBefore('/')
        val file = name.substringAfter('/', "")
        if (d == null || file.isEmpty() || file.contains("/") || file.contains("..") || folder.contains("..")) { head(out, 404, "text/plain", 0); return }
        val f = File(File(d, folder), file)
        if (!f.exists()) { head(out, 404, "text/plain", 0); return }
        val bytes = f.readBytes()
        val type = when {
            file.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            file.endsWith(".ts") -> "video/mp2t"
            else -> "video/mp4"
        }
        if (file.endsWith(".m3u8")) playlistHits++ else pieceHits++
        head(out, 200, type, bytes.size.toLong())
        if (!headOnly) out.write(bytes)
        out.flush()
    }

    /** FFmpeg reads the channel here; the phone fetches it from the provider (https, redirects, user agent). */
    /** Opens the provider's stream (following its redirects); null if it doesn't answer. */
    private fun openUpstream(gen: Int): HttpURLConnection? {
        var address = source ?: return null
        for (hop in 0 until 6) {
            if (gen != generation || !running) return null
            val c = URL(address).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            // the provider sometimes keeps the line open without sending: notice it within 8 s
            c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", Net.USER_AGENT)
            c.setRequestProperty("Connection", "close")
            val code = try { c.responseCode } catch (e: Exception) { c.disconnect(); return null }
            if (code in 200..299) return c
            val loc = if (code in 300..399) c.getHeaderField("Location") else null
            c.disconnect()
            if (loc == null) return null
            address = URL(URL(address), loc).toString()
        }
        return null
    }

    /**
     * Feeds FFmpeg with the provider's stream. When the provider cuts or stalls, it reconnects and
     * keeps feeding the same FFmpeg (it smooths over the jump), so the TV never sees the cut —
     * the same way the phone's own player rides over these hiccups.
     */
    private fun relay(out: OutputStream, gen: Int) {
        var headerSent = false
        var failures = 0
        val buf = ByteArray(64 * 1024)
        while (running && gen == generation && failures < 12) {
            val c = openUpstream(gen)
            if (c == null) {
                failures++
                if (!headerSent && failures >= 3) { head(out, 502, "text/plain", 0); return }
                Thread.sleep(700)
                continue
            }
            if (gen != generation) { c.disconnect(); return }
            upstreams.add(c)
            try {
                if (!headerSent) { head(out, 200, "video/mp2t", -1); headerSent = true }
                val input = c.inputStream
                while (running && gen == generation) {
                    val n = try { input.read(buf) } catch (e: java.io.IOException) { -1 }   // provider cut/stalled
                    if (n < 0) break
                    try { out.write(buf, 0, n) } catch (e: java.io.IOException) { return }   // FFmpeg is gone
                    failures = 0
                }
            } finally {
                upstreams.remove(c)
                c.disconnect()
            }
            if (!running || gen != generation) return
            failures++
            Thread.sleep(300)
        }
    }

    /** The phone's address on the Wi-Fi (what the TV connects to). */
    private fun lanAddress(context: Context): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val nets = cm.allNetworks
        for (n in nets) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val lp = cm.getLinkProperties(n) ?: continue
            lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.let { return it.hostAddress }
        }
        return null
    }
}

/** Keeps the conversion alive with the screen off (notification "Transmitiendo…"). */
class ProxyService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    companion object {
        private const val CHANNEL = "cast"
        fun start(context: Context, title: String) {
            val i = Intent(context, ProxyService::class.java).putExtra("title", title)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, ProxyService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            CastProxy.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra("title").orEmpty()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Transmisión a la TV", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ProxyService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val n = b.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Transmitiendo a la TV")
            .setContentText(title.ifEmpty { "TVOD" })
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Detener", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(7, n)
        if (wake == null) {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tvod:cast").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
        if (wifi == null) {
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tvod:cast").apply { setReferenceCounted(false); acquire() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { wake?.release() } catch (_: Exception) {}
        try { wifi?.release() } catch (_: Exception) {}
        wake = null
        wifi = null
        super.onDestroy()
    }
}
