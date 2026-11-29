package cl.jxr.aeriolite

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

private const val SERVICE_TYPE = "_tvod._tcp."

/**
 * TV side: while TVOD is open on the TV it listens on the home network, so the phone app can say
 * "play this channel / this movie here". The TV plays it with its own player (every format the
 * TV app plays), instead of Chromecast's receiver, which can't open most of these streams.
 */
class RemoteReceiver(private val context: Context, private val onCommand: (JSONObject) -> Unit) {
    @Volatile private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private val main = Handler(Looper.getMainLooper())
    private val nsd get() = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    fun start() {
        if (server != null) return
        Thread {
            try {
                val s = ServerSocket(0)
                server = s
                main.post { register(s.localPort) }
                while (!s.isClosed) {
                    val c = try { s.accept() } catch (e: Exception) { break }
                    Thread { handle(c) }.start()
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        registration?.let { try { nsd.unregisterService(it) } catch (_: Exception) {} }
        registration = null
    }

    private fun register(port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "TVOD " + (Build.MODEL ?: "TV")
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
        }
        registration = l
        try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { registration = null }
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
                c.soTimeout = 5000
                val input = BufferedInputStream(c.getInputStream())
                var length = 0
                readLine(input) ?: return
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.lowercase().startsWith("content-length:")) length = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
                val body = ByteArray(length.coerceIn(0, 65536))
                var read = 0
                while (read < body.size) {
                    val n = input.read(body, read, body.size - read)
                    if (n < 0) break
                    read += n
                }
                val cmd = try { JSONObject(String(body, 0, read, Charsets.UTF_8)) } catch (e: Exception) { null }
                if (cmd != null) main.post { onCommand(cmd) }
                val reply = if (cmd != null) "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                    else "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                c.getOutputStream().apply { write(reply.toByteArray()); flush() }
            }
        } catch (_: Exception) {
        }
    }
}

/** Phone side: finds TVs with TVOD open and sends them what to play. */
class RemoteSender(private val context: Context) {
    class Target(val name: String, val host: String, val port: Int)

    private val main = Handler(Looper.getMainLooper())
    private val nsd get() = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var discovery: NsdManager.DiscoveryListener? = null
    private val found = LinkedHashMap<String, Target>()
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var onChange: ((List<Target>) -> Unit)? = null

    fun start(onChange: (List<Target>) -> Unit) {
        stop()
        this.onChange = onChange
        found.clear()
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                if (!s.serviceType.contains("_tvod")) return
                main.post { queue.addLast(s); resolveNext() }
            }
            override fun onServiceLost(s: NsdServiceInfo) {
                main.post { if (found.remove(s.serviceName) != null) publish() }
            }
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
        }
        discovery = l
        try { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { discovery = null }
    }

    /** One at a time: older Android versions refuse a second resolve while one is running. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val s = queue.removeFirstOrNull() ?: return
        resolving = true
        try {
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) {
                    val host = r.host?.hostAddress
                    main.post {
                        if (host != null) {
                            found[r.serviceName] = Target(r.serviceName, host, r.port)
                            publish()
                        }
                        resolving = false
                        resolveNext()
                    }
                }
                override fun onResolveFailed(r: NsdServiceInfo, error: Int) {
                    main.post { resolving = false; resolveNext() }
                }
            })
        } catch (_: Exception) {
            resolving = false
        }
    }

    private fun publish() { onChange?.invoke(found.values.toList()) }

    fun stop() {
        discovery?.let { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        discovery = null
        queue.clear()
        resolving = false
    }

    fun send(t: Target, cmd: JSONObject, done: (Boolean) -> Unit) {
        Thread {
            val ok = try {
                val host = if (t.host.contains(':')) "[${t.host}]" else t.host
                val c = URL("http://$host:${t.port}/play").openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(cmd.toString().toByteArray()) }
                val code = c.responseCode
                c.disconnect()
                code == 200
            } catch (e: Exception) {
                false
            }
            main.post { done(ok) }
        }.start()
    }
}
