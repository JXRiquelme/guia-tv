package cl.jxr.aeriolite

import android.app.Activity
import android.content.SharedPreferences
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Google account + Supabase: keeps "Seguir viendo" (the playback history), "Ver más tarde" and the
 * option chosen for each channel the same on every device.
 *
 * Cloud document = one row per account in public.user_data:
 *   history: [Watch json, positions in ms], later: [{series,id,title,…}], channel_options: {name: index}
 *
 * Local-first: everything keeps working offline. Each local change is pushed a moment later; when
 * the app opens or comes back, the cloud copy wins if another device saved after us.
 */
const val ADMIN_EMAIL = "jordanriquelmeusa@gmail.com"

/** Gmail ignores dots and letter case: jordan.riquelmeusa@ and jordanriquelmeusa@ are the same mailbox. */
fun normEmail(e: String?): String {
    val m = (e ?: "").trim().lowercase()
    val at = m.lastIndexOf('@')
    if (at < 0) return m
    val dom = m.substring(at + 1)
    return if (dom == "gmail.com" || dom == "googlemail.com") m.substring(0, at).substringBefore('+').replace(".", "") + "@gmail.com" else m
}

class Cloud(private val prefs: SharedPreferences, private val onRemoteApplied: () -> Unit) {

    val configured get() = BuildConfig.SUPABASE_URL.isNotEmpty() && BuildConfig.SUPABASE_KEY.isNotEmpty()
    val email: String? get() = prefs.getString("cloud_email", null)
    val signedIn get() = prefs.getString("cloud_refresh", null) != null

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var applying = false
    private var dirty = prefs.getBoolean("cloud_dirty", false)

    private val watcher = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (applying || key == null || !signedIn) return@OnSharedPreferenceChangeListener
        if (key == "history" || key == "later" || key.startsWith("alt_") || key == "favorites" ||
            key == "xt_server" || key == "xt_user" || key == "xt_pass") markDirty()
    }

    init { prefs.registerOnSharedPreferenceChangeListener(watcher) }

    // ------------------------------------------------------------ sign in / out

    /** Google's own account chooser of this device (phone or TV). */
    fun signIn(activity: Activity, done: (String?) -> Unit) {
        if (!configured || BuildConfig.GOOGLE_WEB_CLIENT_ID.isEmpty()) { done("La sincronización no está configurada."); return }
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        CredentialManager.create(activity).getCredentialAsync(activity, request, CancellationSignal(), { main.post(it) },
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val c = result.credential
                    if (c !is CustomCredential || c.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        done("Google no entregó una cuenta."); return
                    }
                    val idToken = GoogleIdTokenCredential.createFrom(c.data).idToken
                    io.execute {
                        val error = try {
                            val r = post("/auth/v1/token?grant_type=id_token",
                                JSONObject().put("provider", "google").put("id_token", idToken), null)
                            saveSession(JSONObject(r))
                            firstSync()
                            null
                        } catch (e: Exception) { "No se pudo iniciar sesión: ${e.message}" }
                        main.post { done(error) }
                    }
                }

                override fun onError(e: GetCredentialException) {
                    done(if (e is GetCredentialCancellationException) null
                        else "Google no permitió iniciar sesión en este equipo (${e.type.substringAfterLast('.')}).")
                }
            })
    }

    fun signOut() {
        prefs.edit().remove("cloud_access").remove("cloud_refresh").remove("cloud_expires")
            .remove("cloud_email").remove("cloud_user").remove("cloud_stamp").remove("cloud_dirty").apply()
        dirty = false
    }

    // ------------------------------------------------------------ sync

    /** App opened or came back: take what other devices saved, or push what is pending here. */
    fun refresh() {
        if (!signedIn || !configured) return
        io.execute { record { pullOrPush() } }
    }

    fun syncNow(done: (String?) -> Unit) {
        io.execute {
            val error = record { pullOrPush() }
            main.post { done(error) }
        }
    }

    /** Pending change: send it now (app going to the background). */
    fun flush() {
        if (!dirty || !signedIn || !configured) return
        main.removeCallbacks(pushTask)
        io.execute { record { push() } }
    }

    /** "Última sincronización …" for the account screen. */
    val status: String get() {
        val at = prefs.getLong("cloud_last_ok", 0)
        val err = prefs.getString("cloud_last_error", null)
        val ago = if (at == 0L) "nunca" else {
            val s = (System.currentTimeMillis() - at) / 1000
            when { s < 60 -> "hace $s s"; s < 3600 -> "hace ${s / 60} min"; else -> "hace ${s / 3600} h" }
        }
        return "Última sincronización: $ago" + (err?.let { "\nÚltimo error: $it" } ?: "")
    }

    private fun record(block: () -> Unit): String? = try {
        block()
        prefs.edit().putLong("cloud_last_ok", System.currentTimeMillis()).remove("cloud_last_error").apply()
        null
    } catch (e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        prefs.edit().putString("cloud_last_error", msg).apply()
        msg
    }

    private val pushTask = Runnable { io.execute { record { push() } } }

    /** "Mis canales" or the server login changed here. */
    fun markChanged() { if (signedIn && configured) markDirty() }

    /** The table may not have the newer columns yet ("Mis canales", server login, guide):
     *  then everything else keeps syncing as before. */
    @Volatile private var extrasOk: Boolean? = null

    /** Compact guide for the other devices (Roku); sent on its own, it doesn't count as a change. */
    fun setGuide(g: JSONObject) {
        if (!signedIn || !configured) return
        io.execute {
            try {
                if (extrasOk == null) fetch()
                if (extrasOk != true) return@execute
                val user = prefs.getString("cloud_user", null) ?: return@execute
                post("/rest/v1/user_data?on_conflict=user_id", JSONArray().put(JSONObject().put("user_id", user).put("guide", g)),
                    "resolution=merge-duplicates,return=minimal")
            } catch (e: Exception) {
            }
        }
    }

    /**
     * The guide another device (phone, Mac) already built and uploaded: {made, channels: {key: [[start s, stop s, title]…]}}.
     * Run off the main thread. Null when there is none (or no account / older table).
     */
    fun fetchGuide(): JSONObject? {
        if (!signedIn || !configured) return null
        return try {
            if (extrasOk == null) fetch()
            if (extrasOk != true) return null
            JSONArray(get("/rest/v1/user_data?select=guide")).optJSONObject(0)?.optJSONObject("guide")
        } catch (e: Exception) { null }
    }

    /** Confirms the code shown by a Roku: it gets read access to this account's channels, login and guide. */
    fun linkRoku(code: String, done: (String) -> Unit) {
        if (!signedIn || !configured) { done("Primero inicia sesión con Google."); return }
        io.execute {
            val msg = try {
                // make sure the cloud has this device's channels and login before the Roku reads them
                record { pullOrPush() }
                val r = post("/rest/v1/rpc/roku_confirm", JSONObject().put("p_code", code), null).trim()
                if (r == "true") "Roku vinculado. En unos segundos aparecen tus canales en el Roku."
                else "El código no es válido o ya venció. Pide uno nuevo en el Roku."
            } catch (e: Exception) {
                val t = e.message.orEmpty()
                if (t.contains("roku_confirm") || t.contains("404") || t.contains("PGRST"))
                    "Falta preparar la nube para el Roku (las líneas para Supabase)."
                else "No se pudo vincular: $t"
            }
            done(msg)
        }
    }

    /** "Borrar mis datos de la nube": the account's row, its Roku links and the account itself; then signs out here. */
    fun deleteMyData(done: (String?) -> Unit) {
        if (!signedIn || !configured) { done("Primero inicia sesión con Google."); return }
        io.execute {
            val err = try {
                val r = post("/rest/v1/rpc/delete_my_data", JSONObject(), null).trim()
                if (r == "true") null else "La nube no confirmó el borrado."
            } catch (e: Exception) {
                val t = e.message.orEmpty()
                if (t.contains("delete_my_data") || t.contains("404") || t.contains("PGRST")) "Falta preparar la nube (las líneas de CUENTAS.sql)." else t
            }
            if (err == null) signOut()
            done(err)
        }
    }

    private fun markDirty() {
        dirty = true
        prefs.edit().putBoolean("cloud_dirty", true).apply()
        main.removeCallbacks(pushTask)
        main.postDelayed(pushTask, 2000)
    }

    // ------------------------------------------------------------ watching for other devices

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 20_000)
        }
    }

    /** While the app is on screen: look for changes from other devices every 20 s (a tiny request). */
    fun startWatching() { main.removeCallbacks(poll); if (signedIn && configured) main.post(poll) }
    fun stopWatching() = main.removeCallbacks(poll)

    private fun pullOrPush() {
        applyPreload()
        // cheap check first: only the date of the last save
        if (!dirty) {
            val head = JSONArray(get("/rest/v1/user_data?select=updated_at"))
            val remoteStamp = head.optJSONObject(0)?.optString("updated_at")
            if (remoteStamp != null && remoteStamp == prefs.getString("cloud_stamp", "")) return
        }
        val remote = fetch()
        val stamp = prefs.getString("cloud_stamp", "") ?: ""
        when {
            remote == null -> push()
            remote.optString("updated_at") != stamp && !dirty -> apply(remote)
            remote.optString("updated_at") != stamp && dirty -> { apply(merge(remote)); push() }
            dirty -> push()
        }
    }

    /** First sign-in on this device: keep what both sides have. */
    private fun firstSync() {
        val remote = fetch()
        if (remote != null) apply(merge(remote))
        applyPreload()
        push()
    }

    // ------------------------------------------------------------ accounts prepared by the administrator

    /** The administrator's Google account: manages which accounts come with a server login ready. */
    val isAdmin get() = signedIn && normEmail(email) == ADMIN_EMAIL

    /**
     * No server login on this device yet: the one the administrator prepared for this Google
     * account (table "accounts"), if there is one, so the person isn't asked for it.
     */
    private fun applyPreload() {
        if (!prefs.getString("xt_server", "").isNullOrEmpty()) return
        try {
            val a = JSONArray(get("/rest/v1/accounts?select=xtream&limit=1&email=eq." + java.net.URLEncoder.encode(normEmail(email), "UTF-8")))
            val x = a.optJSONObject(0)?.optJSONObject("xtream") ?: return
            if (!x.optString("base").startsWith("http")) return
            prefs.edit().putString("xt_server", x.optString("base").trimEnd('/'))
                .putString("xt_user", x.optString("user")).putString("xt_pass", x.optString("pass")).apply()
            dirty = true
        } catch (_: Exception) { }
    }

    data class AdminAccount(val email: String, val base: String, val user: String, val pass: String, val note: String)

    /** Administrator: the accounts with a prepared login. */
    fun listAccounts(done: (List<AdminAccount>?, String?) -> Unit) = io.execute {
        try {
            val a = JSONArray(get("/rest/v1/accounts?select=email,xtream,note&order=email"))
            val out = (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val x = o.optJSONObject("xtream") ?: JSONObject()
                AdminAccount(o.optString("email"), x.optString("base"), x.optString("user"), x.optString("pass"), o.optString("note"))
            }
            done(out, null)
        } catch (e: Exception) {
            done(null, if (e.message.orEmpty().contains("accounts")) "Falta crear la tabla de cuentas en Supabase." else "No se pudo leer: ${e.message}")
        }
    }

    fun saveAccount(a: AdminAccount, done: (String?) -> Unit) = io.execute {
        try {
            val body = JSONObject().put("email", normEmail(a.email)).put("note", a.note)
                .put("xtream", JSONObject().put("base", a.base.trim().trimEnd('/')).put("user", a.user.trim()).put("pass", a.pass.trim()))
            post("/rest/v1/accounts", body, "resolution=merge-duplicates,return=minimal")
            done(null)
        } catch (e: Exception) { done("No se pudo guardar: ${e.message}") }
    }

    fun deleteAccount(email: String, done: (String?) -> Unit) = io.execute {
        try {
            val c = open("/rest/v1/accounts?email=eq." + java.net.URLEncoder.encode(email, "UTF-8"), "DELETE", auth = true)
            val code = c.responseCode
            c.disconnect()
            done(if (code in 200..299) null else "No se pudo borrar ($code)")
        } catch (e: Exception) { done("No se pudo borrar: ${e.message}") }
    }

    private fun fetch(): JSONObject? {
        if (extrasOk != false) {
            try {
                val a = JSONArray(get("/rest/v1/user_data?select=history,later,channel_options,favorites,xtream,updated_at"))
                extrasOk = true
                return if (a.length() > 0) a.getJSONObject(0) else null
            } catch (e: Exception) {
                extrasOk = false
            }
        }
        val a = JSONArray(get("/rest/v1/user_data?select=history,later,channel_options,updated_at"))
        return if (a.length() > 0) a.getJSONObject(0) else null
    }

    private fun push() {
        val user = prefs.getString("cloud_user", null) ?: return
        if (extrasOk == null) try { fetch() } catch (e: Exception) { }
        val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
        val body = JSONArray().put(local().put("user_id", user).put("updated_at", now))
        val saved = JSONArray(post("/rest/v1/user_data?on_conflict=user_id", body, "resolution=merge-duplicates,return=representation"))
        val stamp = saved.optJSONObject(0)?.optString("updated_at") ?: now
        dirty = false
        prefs.edit().putString("cloud_stamp", stamp).putBoolean("cloud_dirty", false).apply()
    }

    private fun local(): JSONObject {
        val options = JSONObject()
        prefs.all.forEach { (k, v) -> if (k.startsWith("alt_") && v is Int) options.put(k.removePrefix("alt_"), v) }
        val o = JSONObject()
            .put("history", JSONArray(prefs.getString("history", "[]")))
            .put("later", JSONArray(prefs.getString("later", "[]")))
            .put("channel_options", options)
        if (extrasOk == true) {
            prefs.getString("favorites", null)?.let { runCatching { o.put("favorites", JSONObject(it)) } }
            val base = prefs.getString("xt_server", "").orEmpty()
            if (base.isNotEmpty()) o.put("xtream", JSONObject().put("base", base)
                .put("user", prefs.getString("xt_user", "")).put("pass", prefs.getString("xt_pass", "")))
        }
        return o
    }

    /** Union of both sides: newest position per title, every "ver más tarde", cloud options first. */
    private fun merge(remote: JSONObject): JSONObject {
        val mine = local()
        val byKey = LinkedHashMap<String, JSONObject>()
        fun addAll(a: JSONArray?) {
            if (a == null) return
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val k = (if (o.optBoolean("episode")) "e:" else "m:") + o.optString("id")
                val old = byKey[k]
                if (old == null || o.optLong("updated") > old.optLong("updated")) byKey[k] = o
            }
        }
        addAll(remote.optJSONArray("history")); addAll(mine.optJSONArray("history"))
        val history = JSONArray()
        byKey.values.sortedByDescending { it.optLong("updated") }.take(60).forEach { history.put(it) }

        val later = JSONArray()
        val seen = HashSet<String>()
        listOf(remote.optJSONArray("later"), mine.optJSONArray("later")).forEach { a ->
            if (a != null) for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (seen.add(o.optBoolean("series").toString() + o.optString("id"))) later.put(o)
            }
        }
        val options = mine.optJSONObject("channel_options") ?: JSONObject()
        remote.optJSONObject("channel_options")?.let { r -> r.keys().forEach { options.put(it, r.get(it)) } }
        val out = JSONObject().put("history", history).put("later", later).put("channel_options", options)
            .put("updated_at", remote.optString("updated_at"))
        // "Mis canales": the newer copy wins; the server login: this device's if it has one
        val rf = remote.optJSONObject("favorites")
        val mf = mine.optJSONObject("favorites")
        val f = if (mf != null && (rf == null || mf.optDouble("updated", 0.0) >= rf.optDouble("updated", 0.0))) mf else rf
        f?.let { out.put("favorites", it) }
        (mine.optJSONObject("xtream") ?: remote.optJSONObject("xtream"))?.let { out.put("xtream", it) }
        return out
    }

    private fun apply(doc: JSONObject) {
        main.post {
            applying = true
            val e = prefs.edit()
            e.putString("history", (doc.optJSONArray("history") ?: JSONArray()).toString())
            e.putString("later", (doc.optJSONArray("later") ?: JSONArray()).toString())
            prefs.all.keys.filter { it.startsWith("alt_") }.forEach { e.remove(it) }
            doc.optJSONObject("channel_options")?.let { o -> o.keys().forEach { e.putInt("alt_$it", o.optInt(it)) } }
            if (doc.optString("updated_at").isNotEmpty()) e.putString("cloud_stamp", doc.optString("updated_at"))
            doc.optJSONObject("favorites")?.let { f ->
                val mineUpdated = prefs.getString("favorites", null)?.let { runCatching { JSONObject(it).optDouble("updated", 0.0) }.getOrNull() } ?: -1.0
                if (f.optJSONArray("channels")?.length() ?: 0 > 0 && f.optDouble("updated", 0.0) >= mineUpdated) e.putString("favorites", f.toString())
            }
            doc.optJSONObject("xtream")?.let { x ->
                if (prefs.getString("xt_server", "").isNullOrEmpty() && x.optString("base").startsWith("http"))
                    e.putString("xt_server", x.optString("base")).putString("xt_user", x.optString("user")).putString("xt_pass", x.optString("pass"))
            }
            e.apply()
            applying = false
            onRemoteApplied()
        }
    }

    // ------------------------------------------------------------ Supabase REST

    private fun saveSession(r: JSONObject) {
        val user = r.optJSONObject("user")
        prefs.edit()
            .putString("cloud_access", r.getString("access_token"))
            .putString("cloud_refresh", r.getString("refresh_token"))
            .putLong("cloud_expires", System.currentTimeMillis() + r.optLong("expires_in", 3600) * 1000)
            .apply {
                if (user != null) {
                    putString("cloud_user", user.optString("id"))
                    putString("cloud_email", user.optString("email"))
                }
            }
            // written right away: the server already replaced the old key, and if the app closed
            // before saving the new one, the session was lost ("Invalid Refresh Token")
            .commit()
    }

    /** A valid access token, refreshed when it is about to expire. */
    private fun token(): String {
        val refresh = prefs.getString("cloud_refresh", null) ?: throw IllegalStateException("Sin sesión")
        if (System.currentTimeMillis() < prefs.getLong("cloud_expires", 0) - 60_000) {
            prefs.getString("cloud_access", null)?.let { return it }
        }
        val r = try {
            post("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refresh), null, auth = false)
        } catch (e: Exception) {
            val m = e.message.orEmpty()
            if (m.contains("Refresh Token", true) || m.contains("refresh_token_not_found") || m.contains("session_not_found")) {
                // the session no longer exists on the server: sign out here (lists stay on this device)
                signOut()
                throw IllegalStateException("Tu sesión de Google venció. Vuelve a iniciarla en Configuración → Cuenta de Google.")
            }
            throw e
        }
        saveSession(JSONObject(r))
        return prefs.getString("cloud_access", null)!!
    }

    private fun open(path: String, method: String, auth: Boolean): HttpURLConnection =
        (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
            // the publishable key goes only as apikey; Authorization carries the user's session
            if (auth) setRequestProperty("Authorization", "Bearer " + token())
            setRequestProperty("Content-Type", "application/json")
        }

    private fun read(c: HttpURLConnection): String {
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(text).let { it.optString("msg").ifEmpty { it.optString("message").ifEmpty { it.optString("error_description") } } } }.getOrNull()
            throw RuntimeException(msg?.ifEmpty { null } ?: "HTTP $code")
        }
        return text
    }

    private fun get(path: String) = read(open(path, "GET", auth = true))

    private fun post(path: String, body: Any, prefer: String?, auth: Boolean = path.startsWith("/rest")): String {
        val c = open(path, "POST", auth)
        if (prefer != null) c.setRequestProperty("Prefer", prefer)
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        return read(c).ifBlank { "[]" }
    }
}
