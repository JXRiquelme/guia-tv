package cl.jxr.aeriolite

import android.content.SharedPreferences
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * "Mis canales": the channel list lives in the app (and in the Google account), not in an M3U file.
 * Each channel keeps the server's channel numbers of its options and where its guide comes from.
 * A new account starts with the default list (favoritos.json in the repository: no credentials,
 * each app builds the addresses with its own account). Same format as the Mac app.
 */
data class FavOption(val label: String, val stream: String)
data class FavEpg(val src: String, val id: String, val offset: Int = 0)
data class Favorite(val key: String, val name: String, val logo: String, val options: List<FavOption>, val epg: List<FavEpg>)

data class FavDoc(
    val channels: List<Favorite>,
    val sources: Map<String, String> = emptyMap(),
    val sourceNames: Map<String, String> = emptyMap(),
    val updated: Double = 0.0,
) {
    fun toJson(): JSONObject {
        val chs = JSONArray()
        channels.forEach { f ->
            val opts = JSONArray()
            f.options.forEach { opts.put(JSONObject().put("label", it.label).put("stream", it.stream)) }
            val epg = JSONArray()
            f.epg.forEach { epg.put(JSONObject().put("src", it.src).put("id", it.id).put("offset", it.offset)) }
            chs.put(JSONObject().put("key", f.key).put("name", f.name).put("logo", f.logo).put("options", opts).put("epg", epg))
        }
        return JSONObject().put("channels", chs).put("sources", JSONObject(sources)).put("sourceNames", JSONObject(sourceNames))
            .put("updated", updated)
    }

    companion object {
        fun fromJson(o: JSONObject, template: Boolean = false): FavDoc? {
            val arr = o.optJSONArray("channels") ?: return null
            val used = HashSet<String>()
            val out = ArrayList<Favorite>()
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                var key = (if (template) c.optString("tvgId") else c.optString("key")).trim()
                if (key.isEmpty() || !used.add(key)) { key = "c${i + 1}"; used.add(key) }
                val opts = ArrayList<FavOption>()
                c.optJSONArray("options")?.let { a ->
                    for (j in 0 until a.length()) {
                        val p = a.optJSONObject(j) ?: continue
                        val s = p.opt("stream")?.toString().orEmpty()
                        if (s.isNotEmpty()) opts.add(FavOption(p.optString("label"), s))
                    }
                }
                if (opts.isEmpty()) continue
                val epg = ArrayList<FavEpg>()
                c.optJSONArray("epg")?.let { a ->
                    for (j in 0 until a.length()) {
                        val e = a.optJSONObject(j) ?: continue
                        epg.add(FavEpg(e.optString("src"), e.optString("id"), e.optInt("offset")))
                    }
                }
                out.add(Favorite(key, c.optString("name", "Canal ${i + 1}"), c.optString("logo"), opts, epg))
            }
            if (out.isEmpty()) return null
            fun map(k: String): Map<String, String> {
                val m = HashMap<String, String>()
                o.optJSONObject(k)?.let { j -> j.keys().forEach { m[it] = j.optString(it) } }
                return m
            }
            return FavDoc(out, map("sources"), map("sourceNames"), o.optDouble("updated", 0.0))
        }
    }
}

object Favorites {
    const val TEMPLATE_URL = "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/favoritos.json"

    data class Source(val key: String, val name: String, val url: String)

    /** Guide sources that come with the app ("srv" = the server's own guide). */
    val builtin = listOf(
        Source("srv", "Tu servidor", ""),
        Source("cl", "Chile (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_CL1.xml.gz"),
        Source("ar", "Argentina (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_AR1.xml.gz"),
        Source("es", "España (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_ES1.xml.gz"),
        Source("dtv", "DirecTV Sports (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_DIRECTVSPORTS1.xml.gz"),
    )

    fun load(prefs: SharedPreferences): FavDoc? =
        prefs.getString("favorites", null)?.let { runCatching { FavDoc.fromJson(JSONObject(it)) }.getOrNull() }

    /** Saves; [touch] marks it as changed here (newer than other devices' copy). */
    fun save(prefs: SharedPreferences, doc: FavDoc, touch: Boolean = true): FavDoc {
        val d = if (touch) doc.copy(updated = System.currentTimeMillis().toDouble()) else doc
        prefs.edit().putString("favorites", d.toJson().toString()).apply()
        return d
    }

    fun fetchTemplate(): FavDoc? = runCatching {
        val c = Net.open(TEMPLATE_URL, 20000)
        try { FavDoc.fromJson(JSONObject(Net.stream(c).bufferedReader().readText()), template = true) } finally { c.disconnect() }
    }.getOrNull()

    fun sources(doc: FavDoc?, acc: XtreamAccount?): List<Source> {
        val out = builtin.map { if (it.key == "srv") it.copy(url = acc?.xmltvUrl().orEmpty()) else it }.toMutableList()
        doc?.sources?.toSortedMap()?.forEach { (k, u) -> out.add(Source(k, doc.sourceNames[k] ?: u, u)) }
        return out.filter { it.url.isNotEmpty() }
    }

    fun sourceName(key: String, doc: FavDoc?) = builtin.firstOrNull { it.key == key }?.name ?: doc?.sourceNames?.get(key) ?: key

    fun channels(doc: FavDoc, acc: XtreamAccount): List<Channel> = doc.channels.mapIndexed { i, f ->
        Channel(
            number = i + 1, name = f.name, tvgId = f.key, logo = f.logo, url = acc.liveUrl(f.options[0].stream, "ts"),
            alts = f.options.drop(1).mapIndexed { j, o -> Alt("Opción ${j + 2}", acc.liveUrl(o.stream, "ts")) },
        )
    }

    private val dropWords = setOf("hd", "fhd", "sd", "uhd", "4k", "hevc", "h265", "op", "opcion", "latam", "la", "usa", "us", "backup", "alt")

    /** "ESP | Teledeporte HD" and "Teledeporte FHD" → "teledeporte": to find the other signals of a channel. */
    fun baseName(s: String): String {
        var t = Search.normalize(s)
        t.indexOf('|').takeIf { it >= 0 }?.let { t = t.substring(it + 1) }
        t = t.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("[^a-z0-9+&]+"), " ")
        return t.split(' ').filter { it.isNotBlank() && it !in dropWords }.joinToString(" ")
    }
}

/**
 * The guide built by the app: downloads only the sources the channels use (every 6 h), keeps only
 * those channels (reading the files as they go), and picks for each channel the first of its
 * sources that has programs. A compact copy goes to the Google account for the Roku.
 */
class GuideEngine(private val dir: File) {
    @Volatile var lastRefresh = 0L
    private val indexCache = HashMap<String, List<Pair<String, String>>>()

    private fun file(key: String) = File(dir, "epg-$key.xml")

    /** A source failed last time: try again (every 10 minutes) instead of waiting hours. */
    @Volatile private var retryAt = 0L
    /** TV boxes: reading the files is heavy, so failed sources are retried less often. */
    var retryEveryMs = 10 * 60_000L
    val needsRetry get() = retryAt in 1..System.currentTimeMillis()

    /** Small record of what happened with each source (no addresses or passwords). */
    private val log = ArrayList<String>()
    private fun log(line: String) = synchronized(log) {
        log.add(java.text.SimpleDateFormat("dd-MM HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + line)
        while (log.size > 200) log.removeAt(0)
        try { File(dir, "guia-registro.txt").writeText(log.joinToString("\n")) } catch (_: Exception) { }
    }
    fun logText(): String = synchronized(log) { log.takeLast(30).joinToString("\n") }

    private fun ensure(src: Favorites.Source, maxAgeMs: Long): File? {
        val dest = file(src.key)
        if (dest.exists() && System.currentTimeMillis() - dest.lastModified() < maxAgeMs) return dest
        if (src.url.isEmpty()) { log("${src.key}: sin dirección"); return dest.takeIf { it.exists() } }
        val tmp = File(dir, "epg-${src.key}.download")
        try {
            var attempt = 0
            while (true) {
                attempt++
                val started = System.currentTimeMillis()
                try {
                    Net.download(src.url, tmp)
                    log("${src.key}: descargado (${tmp.length() / 1024} KB, ${(System.currentTimeMillis() - started) / 1000} s)")
                    break
                } catch (e: Exception) {
                    log("${src.key}: intento $attempt falló (${e.javaClass.simpleName})")
                    if (attempt >= 3) throw e
                    Thread.sleep(attempt * 5000L)
                }
            }
            val gz = tmp.inputStream().use { val b = ByteArray(2); it.read(b) == 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte() }
            val out = File(dir, "epg-${src.key}.new")
            if (gz) GZIPInputStream(tmp.inputStream().buffered(64 * 1024)).use { i -> out.outputStream().use { i.copyTo(it, 64 * 1024) } }
            else tmp.copyTo(out, overwrite = true)
            out.renameTo(dest).let { if (!it) { out.copyTo(dest, true); out.delete() } }
            synchronized(indexCache) { indexCache.remove(src.key) }
        } catch (e: Throwable) {
            // keep the last copy if there is one
            log("${src.key}: no se pudo actualizar (${e.javaClass.simpleName})")
        } finally {
            tmp.delete()
        }
        return dest.takeIf { it.exists() }
    }

    /** Builds the guide for these channels (run off the main thread). Returns channel key -> programs. */
    fun build(doc: FavDoc, acc: XtreamAccount?, force: Boolean,
              partial: ((Map<String, List<Program>>) -> Unit)? = null): Map<String, List<Program>> {
        val srcs = Favorites.sources(doc, acc).associateBy { it.key }
        val wanted = HashMap<String, HashSet<String>>()
        doc.channels.forEach { f -> f.epg.forEach { wanted.getOrPut(it.src) { HashSet() }.add(it.id) } }
        val found = HashMap<String, Map<String, List<Program>>>()
        val now = System.currentTimeMillis()
        fun assemble(): Map<String, List<Program>> {
            val map = HashMap<String, List<Program>>()
            for (f in doc.channels) {
                for (e in f.epg) {
                    val items = found[e.src]?.get(e.id) ?: continue
                    if (items.none { it.stop > now && it.start < now + 12 * 3600_000L }) continue
                    val shift = e.offset * 60_000L
                    map[f.key] = if (shift == 0L) items else items.map { it.copy(start = it.start + shift, stop = it.stop + shift) }
                    break
                }
            }
            return map
        }
        var failed = false
        // small sources first; the server's (largest) last, so the rest shows up meanwhile
        for (src in wanted.keys.sortedBy { if (it == "srv") 1 else 0 }) {
            val ids = wanted[src] ?: continue
            val s = srcs[src] ?: continue
            val f = ensure(s, if (force) 10 * 60_000L else 6 * 3600_000L)
            if (f == null || System.currentTimeMillis() - f.lastModified() > 12 * 3600_000L) failed = true
            if (f == null) continue
            found[src] = try { Guide.parse(f, ids, now) } catch (e: Throwable) { log("$src: no se pudo leer (${e.javaClass.simpleName})"); emptyMap() }
            log("$src: ${found[src]?.size ?: 0} de ${ids.size} canales con programación")
            partial?.invoke(assemble())
        }
        val map = assemble()
        log("guía lista: ${map.size} de ${doc.channels.size} canales")
        lastRefresh = System.currentTimeMillis()
        retryAt = if (failed) System.currentTimeMillis() + retryEveryMs else 0L
        return map
    }

    /** Compact copy for other devices: {made, channels: {key: [[start s, stop s, title], …]}}. */
    fun summary(map: Map<String, List<Program>>): JSONObject {
        val from = System.currentTimeMillis() - 2 * 3600_000L
        val to = System.currentTimeMillis() + 36 * 3600_000L
        val chs = JSONObject()
        map.forEach { (k, list) ->
            val a = JSONArray()
            list.filter { it.stop > from && it.start < to }.forEach { a.put(JSONArray().put(it.start / 1000).put(it.stop / 1000).put(it.title)) }
            chs.put(k, a)
        }
        return JSONObject().put("made", System.currentTimeMillis() / 1000).put("channels", chs)
    }

    /** Channels of a source (id, name), reading only the start of the file. */
    private fun index(s: Favorites.Source): List<Pair<String, String>> {
        synchronized(indexCache) { indexCache[s.key]?.let { return it } }
        val f = ensure(s, 24 * 3600_000L) ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        try {
            f.inputStream().buffered(64 * 1024).use { input ->
                val p = Xml.newPullParser()
                p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                p.setInput(input, "UTF-8")
                var id: String? = null
                var name = ""
                var ev = p.eventType
                loop@ while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) when (p.name) {
                        "programme" -> break@loop
                        "channel" -> { id = p.getAttributeValue(null, "id"); name = "" }
                        "display-name" -> if (name.isEmpty()) name = p.nextText().trim()
                    } else if (ev == XmlPullParser.END_TAG && p.name == "channel") {
                        id?.let { out.add(it to name.ifEmpty { it }) }
                        id = null
                    }
                    ev = p.next()
                }
            }
        } catch (e: Exception) {
        }
        synchronized(indexCache) { indexCache[s.key] = out }
        return out
    }

    data class Hit(val src: String, val id: String, val name: String)

    /** Looks for a channel name in every source; best matches first (run off the main thread). */
    fun search(query: String, doc: FavDoc?, acc: XtreamAccount?, progress: (String) -> Unit): List<Hit> {
        val q = Favorites.baseName(query)
        val words = q.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val hits = ArrayList<Pair<Hit, Int>>()
        for (s in Favorites.sources(doc, acc)) {
            progress("Revisando ${s.name}…")
            for ((id, name) in index(s)) {
                val n = Favorites.baseName(name + " " + id.replace('.', ' '))
                if (!words.all { n.contains(it) }) continue
                val exact = Favorites.baseName(name) == q
                hits.add(Hit(s.key, id, name) to ((if (exact) 0 else 10) + n.length / 8))
            }
        }
        return hits.sortedBy { it.second }.take(80).map { it.first }
    }

    /** A channel added from "Más canales": the clearest match in the built-in sources, or null. */
    fun autoMatch(name: String, doc: FavDoc?, acc: XtreamAccount?): FavEpg? {
        val q = Favorites.baseName(name)
        if (q.isEmpty()) return null
        for (s in Favorites.sources(doc, acc)) {
            if (s.key == "srv") continue
            index(s).firstOrNull { Favorites.baseName(it.second) == q }?.let { return FavEpg(s.key, it.first, 0) }
        }
        return null
    }
}
