package cl.jxr.aeriolite

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.util.Rational
import android.content.Context
import android.content.SharedPreferences
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.LayerDrawable
import android.view.TextureView
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {

    companion object {
        const val GUIDE_URL = "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/guia.xml"
        const val START_CHANNEL = "Canal 13"
        const val DEFAULT_SERVER = "https://reborned.cc:8443"
        const val GUIDE_MAX_AGE = 3 * 3600_000L

        const val TAB_LIVE = 0
        const val TAB_MOVIES = 1
        const val TAB_SERIES = 2
        const val TAB_MORE = 3

        const val MODE_CATEGORY = 0
        const val MODE_CONTINUE = 1
        const val MODE_SEARCH = 2
        const val MODE_LATER = 3
        const val MODE_DOWNLOADS = 4

        /** Phone/tablet app: "liquid glass" look. Android TV app: solid colours (lighter to draw). */
        const val GLASS = !BuildConfig.TV
        const val SIDE_BUTTON = 44
        const val SIDE_TOP = 20
        /** Height of the Canales/Películas/Series bar (same as in the catalogue). */
        const val TABS_H = 58
        val ACCENT = if (GLASS) 0xFFFFD27A.toInt() else 0xFFFFD27A.toInt()
        val MUTED = if (GLASS) 0xFFD0D3DA.toInt() else 0xFFD0D3DA.toInt()
        val HINT = if (GLASS) 0xFFA3A8B3.toInt() else 0xFFA3A8B3.toInt()
        /** Selection / focus. */
        val BLUE = if (GLASS) 0x4DFFFFFF else 0xFF55585F.toInt()
        /** Active chip / tab. */
        val CHIP = if (GLASS) 0x3DFFFFFF else 0xFF2E3036.toInt()
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private lateinit var prefs: SharedPreferences
    private lateinit var logos: Logos
    private lateinit var history: History
    private lateinit var later: Later
    private lateinit var cloud: Cloud
    private lateinit var downloads: Downloads
    private var aspectMode = 0 // 0 normal, 1 16:9, 2 4:3

    private var channels: List<Channel> = emptyList()
    private var guide: Map<String, List<Program>> = emptyMap()
    private var playlistAccount: XtreamAccount? = null
    private var current = 0
    private var player: ExoPlayer? = null
    private var lastBack = 0L
    private var digits = ""
    private var videoW = 0
    private var videoH = 0
    private var videoRatio = 1f

    /** Non-null while a movie or episode is playing. */
    private var vod: Watch? = null

    // Hidden channels (by name) and hidden categories (by id) for movies / series.
    private lateinit var hiddenChannels: MutableSet<String>
    private lateinit var hiddenMovieCats: MutableSet<String>
    private lateinit var hiddenSeriesCats: MutableSet<String>
    private fun hiddenCats(series: Boolean) = if (series) hiddenSeriesCats else hiddenMovieCats

    // Live views
    private lateinit var root: FrameLayout
    /** SurfaceView on TV (cheapest); TextureView on phones so it can be blurred behind the glass. */
    private lateinit var surface: View
    private lateinit var shutter: View
    private lateinit var castLogo: ImageView
    private lateinit var castLabel: TextView
    /** Phone: system media player (notification, lock screen, live pill) for what plays here. */
    private val phoneMedia: PhoneMedia? by lazy {
        if (isTv) null else PhoneMedia(this, { player?.play() }, { player?.pause() })
    }
    private lateinit var status: TextView
    private lateinit var info: LinearLayout
    private lateinit var infoLogo: ImageView
    private lateinit var infoTitle: TextView
    private lateinit var infoNow: TextView
    private lateinit var infoNext: TextView
    private lateinit var infoProgress: ProgressBar
    private lateinit var menuButton: ImageView
    /** Sideways (phones): play/pause and the star, under the menu button on the left. */
    private lateinit var leftButtons: LinearLayout
    private lateinit var sidePlay: ImageView
    private lateinit var sideFav: ImageView
    private lateinit var infoOptions: TextView
    private lateinit var card: LinearLayout
    private lateinit var cardLogo: ImageView
    private lateinit var cardName: TextView
    private lateinit var cardNow: TextView
    private lateinit var numberView: TextView

    // Channel panel
    private lateinit var panel: LinearLayout
    private lateinit var panelTabs: List<TextView>
    private lateinit var panelSearch: EditText
    private lateinit var list: ListView
    private val adapter = ChannelAdapter()
    private var shown: List<Int> = emptyList()
    private var channelQuery = ""

    // Setup screens
    private lateinit var setup: LinearLayout
    private lateinit var setupInput: EditText
    private lateinit var setupMessage: TextView
    private lateinit var account: LinearLayout
    private lateinit var accServer: EditText
    private lateinit var accUser: EditText
    private lateinit var accPass: EditText
    private lateinit var accMessage: TextView

    // Movie bar
    private lateinit var vodBar: LinearLayout
    private lateinit var vodTitle: TextView
    private lateinit var vodSub: TextView
    private lateinit var vodProgress: SeekBar
    private var seekDragging = false
    private lateinit var topButtons: LinearLayout
    private lateinit var infoButton: ImageView
    private lateinit var lockButton: ImageView
    /** Phone held upright: video on top, a row of buttons, then the guide fixed below. */
    private var portrait = false
    private lateinit var portraitBar: LinearLayout
    private lateinit var portraitOption: TextView
    private lateinit var portraitCast: ImageView
    private lateinit var portraitFav: ImageView
    private lateinit var portraitPlay: ImageView
    private lateinit var portraitInfo: ImageView
    private lateinit var portraitPip: ImageView
    private lateinit var epgCloseButton: View
    private val landscapeParams = HashMap<View, FrameLayout.LayoutParams>()
    private lateinit var brightSlider: VerticalSlider
    private lateinit var volSlider: VerticalSlider
    /** Controls locked against accidental touches (phones). */
    private var locked = false
    private lateinit var statsView: TextView
    private lateinit var castButton: ImageView
    private lateinit var pipButton: ImageView
    private val isTv by lazy { BuildConfig.TV || packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
    private var castingTo: String? = null
    private var castRoutes: List<CastRoute> = emptyList()
    /** Phone: finds TVs with TVOD open (to send them what is playing). TV: listens for them. */
    private val remoteSender: RemoteSender? by lazy { if (isTv) null else RemoteSender(this) }
    private var remoteReceiver: RemoteReceiver? = null
    private val caster: Caster? by lazy {
        if (isTv || !Caster.playServicesAvailable(this)) null
        else Caster(this, ::castStarted, ::castEnded) { msg -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }
    private lateinit var vodTime: TextView
    /** Phones: big round ⟲10 / ▶ / ⟳10 over the picture, and the time left on the right. */
    private lateinit var vodCenter: LinearLayout
    private lateinit var centerPlay: ImageView
    private lateinit var vodRemain: TextView
    private lateinit var vodScrim: View
    private lateinit var closeButton: ImageView
    private lateinit var btnPlay: TextView
    private lateinit var vodControls: List<TextView>
    private lateinit var subtitleText: TextView

    // Program guide grid
    private lateinit var epgBox: LinearLayout
    private lateinit var epgView: EpgView
    private lateinit var epgChannel: TextView
    private lateinit var epgTitle: TextView
    private lateinit var epgTime: TextView
    private lateinit var epgDesc: TextView

    // Generic option picker (audio, subtitles, aspect, item menu)
    private lateinit var pickerBox: LinearLayout
    private lateinit var pickerLayer: FrameLayout
    private lateinit var pickerTitle: TextView
    private lateinit var pickerList: ListView
    private var pickerOptions: List<String> = emptyList()
    private var pickerSelected = -1
    private var pickerAction: ((Int) -> Unit)? = null
    private var pickerReturnFocus: View? = null
    private val pickerAdapter = PickerAdapter()

    // Movies / series browser
    private lateinit var browser: LinearLayout
    private lateinit var browserTabs: List<TextView>
    private lateinit var grid: ListView
    private lateinit var continueBox: LinearLayout
    private lateinit var continueRow: LinearLayout
    private lateinit var chipsScroll: HorizontalScrollView
    private lateinit var chipsRow: LinearLayout
    private lateinit var chipsLine: LinearLayout
    private lateinit var browserSearch: EditText
    private lateinit var gridLabel: TextView
    private lateinit var browserMessage: TextView
    private lateinit var seriesView: LinearLayout
    private lateinit var seriesPoster: ImageView
    private lateinit var seriesTitle: TextView
    private lateinit var seriesText: LinearLayout
    private lateinit var seriesHeader: LinearLayout
    private lateinit var seriesBody: LinearLayout
    private lateinit var seriesInfo: TextView
    private lateinit var episodeList: ListView
    private lateinit var seasonScroll: HorizontalScrollView
    private lateinit var seasonRow: LinearLayout
    private var seasonEpisodes: List<Episode> = emptyList()
    private var selectedSeason = -1
    private lateinit var topToggleContinue: TextView
    private lateinit var topToggleLater: TextView
    private var topMode = 0 // 0 seguir viendo, 1 ver más tarde, 2 descargas
    private lateinit var topToggleDownloads: TextView
    private val rowAdapter = GridRowAdapter()
    private val episodeAdapter = EpisodeAdapter()
    /** Episode of the open series to resume (highlighted in the list). */
    private var continueEpisode: String? = null
    private var browserSeries = false
    private var pendingSeries = false
    private val categoryCache = HashMap<Boolean, List<Category>>()
    private val itemCache = HashMap<String, List<VodItem>>()
    private val catalogCache = HashMap<Boolean, List<VodItem>>()
    private val selectedCat = HashMap<Boolean, Category>()
    private var cats: List<Category> = emptyList()
    private var visibleCats: List<Category> = emptyList()
    private var chips: List<TextView> = emptyList()

    /** What the grid shows: VodItem or Watch entries. */
    private var items: List<Any> = emptyList()
    private var gridMode = MODE_CATEGORY
    private var openSeries: VodItem? = null
    private var episodes: List<Episode> = emptyList()
    private var loadToken = 0
    private var tileW = 0
    private var posterH = 0

    // Hide-categories dialog
    private lateinit var filterBox: LinearLayout
    private lateinit var filterTitle: TextView
    private lateinit var filterList: ListView
    private val filterAdapter = FilterAdapter()
    private var filterEntries: List<Pair<String, String>> = emptyList()
    private var filterHidden: MutableSet<String> = HashSet()
    private var filterKey = ""

    private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("lite", Context.MODE_PRIVATE)
        applyBundledAccount()
        logos = Logos(this)
        history = History(prefs)
        later = Later(prefs)
        cloud = Cloud(prefs) {
            // another device saved: show its "Seguir viendo", "Ver más tarde" and channel options here
            history.reload()
            later.reload()
            if (browser.visibility == View.VISIBLE) refreshContinue()
            // "Mis canales" changed on another device (phones)
            if (!onboardingPending) {
                val doc = Favorites.load(prefs)
                if (doc != null && doc != favDoc && xtream() != null) applyFavorites(doc, startPlaying = channels.isEmpty())
            }
        }
        downloads = Downloads(this, prefs)
        hiddenChannels = HashSet(prefs.getStringSet("hide_ch", emptySet()) ?: emptySet())
        hiddenMovieCats = HashSet(prefs.getStringSet("hide_vod", emptySet()) ?: emptySet())
        hiddenSeriesCats = HashSet(prefs.getStringSet("hide_series", emptySet()) ?: emptySet())
        buildUi()
        if (!isTv && prefs.getBoolean("show_stats", false)) toggleStats()
        if (GLASS) {
            // glass surfaces cast shadows (elevation), which also decides what is drawn on top:
            // menus and full-screen views must stay above the guide and the cards
            fun z(v: View, d: Int) { v.translationZ = dp(d).toFloat() }
            z(panel, 14); z(browser, 16); if (::more.isInitialized) z(more, 16); z(seriesView, 18); z(status, 24)
            z(topButtons, 8); z(vodBar, 8); z(vodCenter, 8); z(statsView, 12)
            z(filterBox, 30); z(setup, 34); z(account, 34); z(pickerLayer, 40)
        }
        startPhone()
        main.postDelayed(ticker, 30_000)
    }

    /** Between onStart and onStop: the app is on screen (or in picture-in-picture). */
    private var visibleNow = false

    override fun onStart() {
        super.onStart()
        visibleNow = true
        if (isTv) {
            if (remoteReceiver == null) remoteReceiver = RemoteReceiver(this) { handleRemote(it) }
            remoteReceiver?.start()
        } else caster?.warm()
        if (::cloud.isInitialized) cloud.startWatching()
        // back from another app while casting: the TV keeps going, nothing to restart here
        if (castingTo != null) { showCastCard(); return }
        if (player != null) return
        val w = vod
        when {
            w != null -> playVod(w)
            browser.visibility == View.VISIBLE || setup.visibility == View.VISIBLE || account.visibility == View.VISIBLE -> {}
            channels.isNotEmpty() -> play(current)
        }
    }

    // ---------------------------------------------------------------- picture in picture (phones only)

    /** Only phones/tablets that support it; never on Android TV. */
    private val pipAllowed by lazy {
        !BuildConfig.TV && Build.VERSION.SDK_INT >= 26 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    /** Keeps the system ready to move what's playing to picture in picture the moment you leave. */
    private fun updatePipParams() {
        if (!pipAllowed || Build.VERSION.SDK_INT < 31) return
        val watching = castingTo == null && player?.isPlaying == true && browser.visibility != View.VISIBLE &&
            setup.visibility != View.VISIBLE && account.visibility != View.VISIBLE
        val ratio = if (videoW > 0 && videoH > 0) {
            val r = (videoW * videoRatio / videoH).coerceIn(0.5f, 2.3f)
            Rational((r * 1000).toInt(), 1000)
        } else Rational(16, 9)
        try {
            setPictureInPictureParams(PictureInPictureParams.Builder().setAspectRatio(ratio)
                .setAutoEnterEnabled(watching).setSeamlessResizeEnabled(true).build())
        } catch (e: Exception) {}
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        enterPipNow(onlyIfPlaying = true)
    }

    private fun enterPipNow(onlyIfPlaying: Boolean) {
        if (!pipAllowed || Build.VERSION.SDK_INT < 26 || castingTo != null) return
        val watching = player != null && browser.visibility != View.VISIBLE &&
            setup.visibility != View.VISIBLE && account.visibility != View.VISIBLE
        if (!watching || (onlyIfPlaying && player?.isPlaying != true)) return
        try {
            val ratio = if (videoW > 0 && videoH > 0) {
                val r = (videoW * videoRatio / videoH).coerceIn(0.5f, 2.3f)
                Rational((r * 1000).toInt(), 1000)
            } else Rational(16, 9)
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build())
        } catch (e: Exception) {
            // device refused PiP; nothing else to do
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            hideInfo.run()
            topButtons.visibility = View.GONE
            hideVodBar()
            hideStatus()
            panel.visibility = View.GONE
            epgBox.visibility = View.GONE
            pickerLayer.visibility = View.GONE
            card.visibility = View.GONE
            numberView.visibility = View.GONE
            statsView.visibility = View.GONE
        } else if (!isTv && prefs.getBoolean("show_stats", false)) {
            statsView.visibility = View.VISIBLE
        }
    }

    override fun onStop() {
        super.onStop()
        visibleNow = false
        remoteReceiver?.stop()
        caster?.cool()
        saveVodProgress()
        cloud.flush()
        cloud.stopWatching()
        releasePlayer()
    }

    override fun onDestroy() {
        phoneMedia?.release()
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (info.visibility == View.VISIBLE) updateInfo()
            if (epgBox.visibility == View.VISIBLE) epgView.invalidate()
            if (panel.visibility == View.VISIBLE) adapter.notifyDataSetChanged()
            if (favDoc != null) {
                if (System.currentTimeMillis() - guideEngine.lastRefresh > 3 * 3600_000L || guideEngine.needsRetry) refreshGuide(false)
            } else {
                val g = File(filesDir, "guia.xml")
                if (channels.isNotEmpty() && System.currentTimeMillis() - g.lastModified() > GUIDE_MAX_AGE) refreshGuide(true)
            }
            main.postDelayed(this, 30_000)
        }
    }

    // ---------------------------------------------------------------- live data

    private fun start() {
        hideSetup()
        val cached = File(filesDir, "list.m3u")
        val text = if (cached.exists()) cached.readText() else ""
        val fromCache = if (text.isNotEmpty()) Playlist.parse(text) else emptyList()
        playlistAccount = XtreamAccount.fromPlaylist(text)
        if (fromCache.isNotEmpty()) {
            setChannels(fromCache)
            play(startIndex())
            refreshList(silent = true)
        } else {
            showStatus("Cargando canales…")
            refreshList(silent = false)
        }
    }

    private fun startIndex(): Int {
        // Phones/tablets reopen on the last channel watched (with its chosen option);
        // the Android TV build always starts on Canal 13.
        // TV: the app restarted itself to free a stuck decoder: back on the same channel
        prefs.getString("resume_channel", null)?.let { name ->
            prefs.edit().remove("resume_channel").apply()
            val i = channels.indexOfFirst { it.name == name }
            if (i >= 0) return i
        }
        if (!BuildConfig.TV) {
            val last = prefs.getString("last_channel", null)
            if (last != null) {
                val i = channels.indexOfFirst { it.name == last }
                if (i >= 0) return i
            }
        }
        val exact = channels.indexOfFirst { it.name.equals(START_CHANNEL, true) }
        if (exact >= 0) return exact
        val loose = channels.indexOfFirst { it.name.contains(START_CHANNEL, true) }
        return if (loose >= 0) loose else 0
    }

    private fun setChannels(newList: List<Channel>) {
        channels = newList
        rebuildShown()
        refreshGuide(false)
    }

    /** Channels in the side list: not hidden and matching the search box. */
    private fun rebuildShown() {
        val q = Search.normalize(channelQuery.trim())
        shown = channels.indices.filter { i ->
            channels[i].name !in hiddenChannels && (q.isEmpty() || Search.normalize(channels[i].name).contains(q))
        }
        adapter.notifyDataSetChanged()
    }

    private fun refreshList(silent: Boolean) {
        val url = prefs.getString("list", "").orEmpty()
        io.execute {
            val file = File(filesDir, "list.m3u")
            val text = try {
                Net.download(url, file)
                file.readText()
            } catch (e: Exception) {
                main.post {
                    if (!silent) showSetup("No se pudo descargar la lista (${e.message}). Revisa la dirección o la conexión.")
                }
                return@execute
            }
            val result = Playlist.parse(text)
            main.post {
                playlistAccount = XtreamAccount.fromPlaylist(text)
                if (result.isEmpty()) {
                    if (!silent) showSetup("La dirección no contiene una lista M3U válida.")
                    return@post
                }
                if (result == channels) return@post
                val playing = channels.getOrNull(current)
                setChannels(result)
                val canPlay = vod == null && browser.visibility != View.VISIBLE
                if (playing == null) {
                    hideStatus()
                    if (canPlay) play(startIndex()) else current = startIndex()
                } else {
                    val same = result.indexOfFirst { it.url == playing.url }
                        .takeIf { it >= 0 } ?: result.indexOfFirst { it.name == playing.name }
                    if (same >= 0) current = same
                    else if (canPlay) play(startIndex())
                    else current = startIndex()
                }
            }
        }
    }

    private fun refreshGuide(forceDownload: Boolean) {
        // phones: the app builds the guide itself from the sources each channel uses
        val doc = favDoc
        if (doc != null) {
            if (guideBuilding) { guideAgain = true; return }
            guideBuilding = true
            val acc = xtream()
            fun show(map: Map<String, List<Program>>) = main.post {
                // each source adds its channels as soon as it is ready (older data stays meanwhile)
                if (map.isNotEmpty()) guide = guide + map
                if (::epgView.isInitialized) epgView.invalidate()
                adapter.notifyDataSetChanged()
                if (info.visibility == View.VISIBLE) updateInfo()
            }
            // its own thread: downloading big guides must not delay opening channels (io is shared)
            Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST)
                // TV: reading the big guide files takes the whole processor of a TV box for minutes
                // (the picture stutters meanwhile), so it uses the guide the phone or Mac already built
                val fromCloud = if (isTv && !forceDownload) try { cloudGuide() } catch (_: Throwable) { null } else null
                val map = fromCloud
                    ?: try { guideEngine.build(doc, acc, forceDownload) { show(it) } } catch (e: Throwable) { emptyMap() }
                if (fromCloud != null) guideEngine.lastRefresh = System.currentTimeMillis()
                else try { if (map.isNotEmpty()) cloud.setGuide(guideEngine.summary(map)) } catch (_: Throwable) { }
                main.post {
                    // complete: what the channels say now (offsets, sources) replaces the old guide
                    if (map.isNotEmpty()) guide = map
                    if (::epgView.isInitialized) epgView.invalidate()
                    adapter.notifyDataSetChanged()
                    if (info.visibility == View.VISIBLE) updateInfo()
                    guideBuilding = false
                    if (guideAgain) { guideAgain = false; refreshGuide(false) }
                }
            }.start()
            return
        }
        val wanted = channels.mapNotNull { it.tvgId.ifEmpty { null } }.toSet()
        if (wanted.isEmpty()) return
        io.execute {
            val file = File(filesDir, "guia.xml")
            val stale = !file.exists() || System.currentTimeMillis() - file.lastModified() > GUIDE_MAX_AGE
            if (forceDownload || stale) {
                try {
                    Net.download(GUIDE_URL, file)
                } catch (e: Exception) {
                    // keep using whatever is cached
                }
            }
            if (!file.exists()) return@execute
            val parsed = try {
                Guide.parse(file, wanted, System.currentTimeMillis())
            } catch (e: Exception) {
                return@execute
            }
            main.post {
                guide = parsed
                if (::epgView.isInitialized) epgView.invalidate()
                adapter.notifyDataSetChanged()
                if (info.visibility == View.VISIBLE) updateInfo()
            }
        }
    }

    // ---------------------------------------------------------------- playback

    /** When the current player was made: after a long while the TV box's video decoder can wedge. */
    private var playerBornAt = 0L
    /** Frozen-picture watch: decoded frames and playback position seen on the last health check. */
    private var freezeFrames = -1
    private var freezePos = -1L
    private var freezeSince = 0L
    private var lastFreezeFix = 0L

    /**
     * Throws the player away and makes a new one (fresh video decoder). Cheap insurance on
     * TV boxes whose decoder wedges after long viewing: sound keeps going, the picture freezes
     * on the last frame and the next channel won't open.
     */
    private var playerRebuilds = 0
    private var freezeFixes = 0

    private fun rebuildPlayer() {
        playerRebuilds++
        releasePlayer()
        freezeFrames = -1
        freezeSince = 0L
        ensurePlayer()
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        playerBornAt = SystemClock.elapsedRealtime()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            // Close each stream's socket when switching: IPTV servers often allow a single
            // connection per account and keep a reused/half-open one "busy" for a while.
            .setDefaultRequestProperties(mapOf("Connection" to "close"))
            // when the last bytes arrived: tells "slow but coming" apart from "the server went quiet"
            .setTransferListener(object : androidx.media3.datasource.TransferListener {
                override fun onTransferInitializing(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) {}
                override fun onTransferStart(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) {
                    lastByteAt = SystemClock.elapsedRealtime()
                }
                override fun onBytesTransferred(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    lastByteAt = SystemClock.elapsedRealtime()
                }
                override fun onTransferEnd(source: androidx.media3.datasource.DataSource, dataSpec: androidx.media3.datasource.DataSpec, isNetwork: Boolean) {}
            })
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        )
        // min == max: the player keeps downloading little by little instead of filling up, going
        // quiet and coming back later. That idle connection was being dropped by the server
        // (the "stuck every few minutes, pause and play fixes it" symptom); asking again then
        // collided with the one-connection limit. The TV gets a memory cap.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(60_000, 60_000, 1_500, 12_000)
            .apply { if (isTv) setTargetBufferBytes(80 * 1024 * 1024) }
            .setPrioritizeTimeOverSizeThresholds(!isTv)
            .build()
        // a request that fails is retried quickly (it used to wait longer between tries)
        val retries = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(6) {
            override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val d = super.getRetryDelayMsFor(info)
                return if (d == C.TIME_UNSET) d else minOf(400L * info.errorCount, 2_000L)
            }
        }
        // The device's own audio decoders go first (movies with 5.1 / AC-3 audio stalled at 0:00
        // when FFmpeg was preferred); FFmpeg only takes formats the device can't decode
        // (AC-3, E-AC-3, MP2… on phones without them), so those channels are not silent.
        val smooth = isTv && playerCodecMode == 5
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildVideoRenderers(
                context: android.content.Context, extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                if (smooth) out.add(SmoothVideoRenderer(context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs,
                    enableDecoderFallback, eventHandler, eventListener))
                else super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
            }
            // TV: sound decoded by the app (MP2 channels) gets a larger buffer so short pauses of
            // the processor don't starve it (starved sound made the picture skip frames to keep up)
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean,
                                        enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink? =
                if (!isTv) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                else androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(false)
                    .setAudioTrackBufferSizeProvider(androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(400_000).setMaxPcmBufferDurationUs(1_000_000).build())
                    .build()
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(codecSelector)
        // "Túnel": the TV's chip keeps sound and picture in step itself (helps some TVs with 1080i channels)
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this)
        if (isTv && playerCodecMode == 4) selector.setParameters(selector.buildUponParameters().setTunnelingEnabled(true))
        val p = ExoPlayer.Builder(this, renderers)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(
                // live channels: when the server closes the stream it is asked for again without a stop
                androidx.media3.datasource.DataSource.Factory { LiveDataSource(http.createDataSource()) { vod == null } },
                FastSeekExtractors(extractors)).setLoadErrorHandlingPolicy(retries))
            .setLoadControl(load)
            .build()
        // phones: smooth out the combs of interlaced (1080i) channels; the TV player is untouched
        if (!isTv) Deinterlace.attach(p, this, prefs.getInt("deint", 0))
        val sv = surface
        if (sv is SurfaceView) p.setVideoSurfaceView(sv) else p.setVideoTextureView(sv as TextureView)
        applyLanguages(p)
        p.addAnalyticsListener(diagListener)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> if (card.visibility != View.VISIBLE && recoverAttempts == 0) {
                        val note = resumeNote
                        showStatus(if (vod != null && note != null) "Cargando…\n$note" else "Cargando…")
                    }
                    Player.STATE_READY -> {
                        stallSince = 0L
                        recoverAttempts = 0
                        resumeNote = null
                        hideStatus()
                        fadeCard()
                    }
                    Player.STATE_ENDED -> if (vod != null) vodEnded() else recover()
                    else -> {}
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (vod != null) updateVodBar() else updatePlayButton()
                updatePipParams()
                updatePhoneMedia()
            }

            override fun onRenderedFirstFrame() {
                shutter.visibility = View.GONE
            }

            override fun onCues(cueGroup: CueGroup) {
                val t = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n").trim()
                subtitleText.text = t
                subtitleText.visibility = if (t.isEmpty() || vod == null) View.GONE else View.VISIBLE
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player?.seekToDefaultPosition()
                    player?.prepare()
                } else if (vod != null && player?.currentMediaItem?.mediaId?.endsWith(".m3u8") == true &&
                    vod?.ext?.equals("ts", true) == true && vodPlainTs.add(vod!!.key)) {
                    // the service has no HLS version of this title: play the .ts file instead
                    vod?.let { playVod(it) }
                } else {
                    fadeCard()
                    recover()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoW = videoSize.width
                    videoH = videoSize.height
                    videoRatio = videoSize.pixelWidthHeightRatio
                    fitVideo()
                    updatePipParams()
                }
            }
        })
        player = p
        main.removeCallbacks(health)
        main.postDelayed(health, 1_000)
        return p
    }

    private fun play(index: Int) {
        if (channels.isEmpty()) return
        main.removeCallbacks(pendingZap)
        saveVodProgress()
        if (vod != null) shutter.visibility = View.VISIBLE
        vod = null
        Deinterlace.live = true
        resumeNote = null
        hideVodBar()
        subtitleText.visibility = View.GONE
        if (aspectMode != 0) { aspectMode = 0; fitVideo() }
        current = index.coerceIn(0, channels.size - 1)
        val wasRecovering = recoverAttempts > 0 || showingStatus()
        recoverAttempts = 0
        if (castingTo != null) {
            castMedia()?.let { caster?.send(it) }
            showCastCard()
            showInfo(false)
            return
        }
        val ch = channels[current]
        if (!BuildConfig.TV) prefs.edit().putString("last_channel", ch.name).apply()
        measuredFps = 0f
        lastFrames = -1
        altOverride = null
        recoverAttempts = 0
        stallSince = 0L
        Diag.reset()
        lastByteAt = 0L
        // a player that has been playing for a long time gets replaced when changing channel
        freezeFrames = -1
        freezeSince = 0L
        // phones with the deinterlace filter: a fresh player (and video pipeline) per channel.
        // Reusing it across channels sometimes left the picture frozen with the new sound playing.
        if (!isTv && prefs.getInt("deint", 0) != 2) player?.let { old ->
            // stop it now, let it go a little later: releasing right away froze the screen for a moment
            old.playWhenReady = false
            old.stop()
            old.clearVideoSurface()
            player = null
            main.postDelayed({ try { old.release() } catch (_: Exception) {} }, 2500)
        }
        if (!isTv) shutter.visibility = View.VISIBLE
        // TV: a channel with another playback mode gets a brand-new player, so no decoder of the
        // previous mode stays behind (that could leave every following channel without picture)
        val mode = codecModeOf(ch)
        // or after a long time on one channel (after that, the next channels sometimes wouldn't load
        // until the app was reopened)
        val struggled = isTv && player?.let {
            (it.videoDecoderCounters?.droppedBufferCount ?: 0) > 150 || SystemClock.elapsedRealtime() - playerBornAt > 20 * 60_000L
        } == true
        if (isTv && (mode != playerCodecMode || struggled || wasRecovering)) player?.let { old ->
            player = null
            try { old.stop(); old.clearVideoSurface(); old.release() } catch (_: Exception) { }
        }
        playerCodecMode = mode
        if (isTv && mode == 6 && alt.available) {
            // VLC plays this channel: the usual player stays quiet
            player?.let { if (it.playbackState != Player.STATE_IDLE) it.stop() }
            codecMode = mode
            LiveDataSource.generation++
            playToken++
            startAlt(ch)
            showInfo(false)
            return
        }
        val leavingAlt = altOn
        stopAlt()
        val p = ensurePlayer()
        // TV: stop before the next channel, so its video starts on a fresh decoder. Switching
        // straight from one channel to the next sometimes left the old picture frozen (or black)
        // with the new channel's sound. Same player and same decoders as always.
        if (isTv && p.playbackState != Player.STATE_IDLE) p.stop()
        codecMode = codecModeOf(ch)
        applyLanguages(p)
        LiveDataSource.generation++
        p.setMediaItem(liveItem(ch))
        if (leavingAlt) {
            // coming from a VLC channel: its connection closes first (the server allows only one)
            val next = playToken + 1
            main.postDelayed({ if (playToken == next && player === p) p.prepare() }, 1_200)
        } else p.prepare()
        p.playWhenReady = true
        playToken++
        showInfo(false)
        if (portrait) applyLayoutMode()
    }

    // ---------------------------------------------------------------- VLC (TV, chosen per channel)

    private val alt by lazy { AltPlayers.create(this) }
    private val vlcDeintNames = listOf("Desactivado", "Suave (liviano)", "Mejor (más exigente)")
    private lateinit var altLayer: FrameLayout
    private var altOn = false
    private var altRetries = 0

    private fun startAlt(ch: Channel) {
        val wasAlt = altOn
        alt.release()
        altOn = true
        altRetries = 0
        // VLC's picture area sits above the usual player's one, which stays as it is (hiding it and
        // bringing it back left channels black with sound)
        altLayer.visibility = View.VISIBLE
        val token = playToken
        alt.onPicture = { main.post { if (altOn) { hideStatus(); altRetries = 0 } } }
        // the stream ended or failed: open it again (a few times), like the usual player does
        alt.onFailed = {
            main.post {
                if (!altOn || token != playToken) return@post
                altRetries++
                if (altRetries >= 3) showStatus("Recuperando la señal…")
                main.postDelayed({ if (altOn && token == playToken) alt.play(streamUrl(ch), Net.USER_AGENT, prefs.getInt("vlc_deint", 0)) },
                    if (altRetries > 5) 4_000L else 800L)
            }
        }
        // a fresh VLC player (and picture area) per channel
        // the server allows one connection: give the previous channel's a moment to close
        altLayer.postDelayed({ if (altOn && token == playToken) alt.play(streamUrl(ch), Net.USER_AGENT, prefs.getInt("vlc_deint", 0)) },
            if (wasAlt) 900L else 600L)
    }

    private fun stopAlt() {
        if (!altOn) return
        altOn = false
        alt.release()
        if (::altLayer.isInitialized) altLayer.visibility = View.GONE
    }

    private fun liveItem(ch: Channel): MediaItem {
        val url = ch.options.getOrNull(altOverride ?: -1)?.url ?: streamUrl(ch)
        val item = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8", true)) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        return item.build()
    }

    // ---------------------------------------------------------------- self-healing playback

    /** Option tried automatically when the chosen one stops working (not saved). */
    private var altOverride: Int? = null
    private var recoverAttempts = 0
    private var stallSince = 0L
    @Volatile private var lastByteAt = 0L
    /** Titles whose HLS version failed: played as the original .ts file. */
    private val vodPlainTs = HashSet<String>()
    private var lastBuffered = -1L
    private var lastBufferedTotal = -1L

    /**
     * Checks the stream every second. If it is stuck (buffering, or failed) for a few seconds
     * it is reopened quietly with a fresh connection, keeping the last picture on screen. After
     * a few failed tries it moves to the channel's next option; it never gives up while you
     * stay on the channel, and only says something if it takes long.
     */
    private val health: Runnable = object : Runnable {
        override fun run() {
            val p = player
            // movies/series are left to the player (it retries on its own); restarting them while
            // they were still opening is what made resuming so slow. Only live channels are watched.
            if (p != null && castingTo == null && p.playWhenReady && vod != null) {
                // movie/series: never restart while bytes keep arriving (slow is not stuck);
                // only when nothing has come in for 25 s, reopen at the same second
                val now = SystemClock.elapsedRealtime()
                val silent = lastByteAt > 0 && now - lastByteAt > 25_000
                val failed = p.playbackState == Player.STATE_IDLE && p.playerError != null
                if ((p.playbackState == Player.STATE_BUFFERING && silent) || failed) {
                    if (stallSince == 0L || now - stallSince > 25_000) { lastByteAt = now; recover() }
                } else if (p.playbackState == Player.STATE_READY) { stallSince = 0L; recoverAttempts = 0 }
            } else if (p != null && castingTo == null && p.playWhenReady && vod == null) {
                val failed = p.playbackState == Player.STATE_IDLE && p.playerError != null
                val stuck = p.playbackState == Player.STATE_BUFFERING || failed
                val now = SystemClock.elapsedRealtime()
                // movies/series: while data keeps arriving it is loading, not stuck (opening a film far
                // into it can take a while on a slow TV box: the old 8 s limit kept restarting it forever)
                val buffered = p.bufferedPosition
                val receiving = vod != null && (buffered != lastBuffered || p.totalBufferedDuration != lastBufferedTotal)
                lastBuffered = buffered
                lastBufferedTotal = p.totalBufferedDuration
                if (stuck && !receiving) {
                    if (stallSince == 0L) stallSince = now
                    // first open gets more time; later stalls are fixed faster
                    val limit = when {
                        failed -> 1_500L
                        vod != null && recoverAttempts == 0 -> 25_000L
                        vod != null -> 15_000L
                        recoverAttempts == 0 && p.currentPosition < 1_000 -> 10_000L
                        else -> 6_000L
                    }
                    if (now - stallSince >= limit) recover()
                } else stallSince = 0L
                // TV "Túnel" (opt-in): the chip sometimes stops the picture while the sound goes on;
                // the channel is opened again right there (only in that mode)
                if (isTv && codecMode == 4 && !stuck && pictureFrozen(p)) {
                    freezeFixes++
                    freezeFrames = -1; freezeSince = 0L
                    play(current)
                }
            }
            main.postDelayed(this, 1_000)
        }
    }

    /** True when playback advances (sound) but no new video frame has been shown for 4 s. */
    private fun pictureFrozen(p: ExoPlayer): Boolean {
        val now = SystemClock.elapsedRealtime()
        val f = p.videoFormat
        val counters = p.videoDecoderCounters
        if (!p.isPlaying || f == null || f.width <= 0 || counters == null) {
            freezeFrames = -1
            freezeSince = 0L
            return false
        }
        counters.ensureUpdated()
        // every frame the decoder put out, shown or dropped: a slow box dropping frames is not frozen
        val frames = counters.renderedOutputBufferCount + counters.droppedBufferCount + counters.skippedOutputBufferCount
        val pos = p.currentPosition
        if (freezeFrames >= 0 && frames == freezeFrames && pos > freezePos + 500) {
            if (freezeSince == 0L) freezeSince = now
        } else freezeSince = 0L
        freezeFrames = frames
        freezePos = pos
        return freezeSince != 0L && now - freezeSince >= 6_000
    }

    private fun recover() {
        val p = player ?: return
        if (castingTo != null) return
        recoverAttempts++
        stallSince = SystemClock.elapsedRealtime()
        val token = playToken
        val w = vod
        if (w != null) {
            // movie / episode: reopen at the same second
            val pos = p.currentPosition
            val item = p.currentMediaItem
            if (recoverAttempts >= 2) showStatus("Recuperando la conexión…")
            p.stop()
            main.postDelayed({
                if (player === p && token == playToken && vod === w) {
                    val original = item?.mediaId?.takeIf { it.startsWith("http") && false }
                    if (original != null) {
                        Thread {
                            val direct = resolveRedirect(original)
                            main.post {
                                if (player !== p || token != playToken || vod !== w) return@post
                                p.setMediaItem(item!!.buildUpon().setUri(direct).build(), pos)
                                p.prepare()
                                p.playWhenReady = true
                            }
                        }.start()
                        return@postDelayed
                    }
                    if (item != null) p.setMediaItem(item, pos) else if (pos > 0) p.seekTo(pos)
                    p.prepare()
                    p.playWhenReady = true
                }
            }, 1_500)
            return
        }
        val ch = channels.getOrNull(current) ?: return
        // every 3rd failed try, move to the next option of the channel (if it has any)
        if (recoverAttempts % 3 == 0 && ch.alts.isNotEmpty()) {
            val base = altOverride ?: altIndex(ch)
            altOverride = (base + 1) % ch.options.size
            if (info.visibility == View.VISIBLE) updateInfo()
        }
        // TV: when a channel won't start, the player itself may be what's stuck (the chip's
        // decoder stops answering and then no channel loads). 2nd try: a brand-new player.
        // 5th try: the app restarts itself on this channel, which frees the chip completely
        // (at most once every 10 minutes, so a real outage doesn't make it restart over and over).
        if (isTv && recoverAttempts == 2) {
            player = null
            try { p.stop(); p.clearVideoSurface(); p.release() } catch (_: Exception) { }
            showStatus("Recuperando la señal…")
            main.postDelayed({
                if (token == playToken && vod == null && player == null && !altOn) {
                    val np = ensurePlayer()
                    applyLanguages(np)
                    LiveDataSource.generation++
                    np.setMediaItem(liveItem(ch))
                    np.prepare()
                    np.playWhenReady = true
                    stallSince = SystemClock.elapsedRealtime()
                }
            }, 1_200)
            return
        }
        if (isTv && recoverAttempts == 5 && System.currentTimeMillis() - prefs.getLong("restart_at", 0L) > 10 * 60_000L) {
            restartApp(ch.name)
            return
        }
        when {
            recoverAttempts >= 3 * ch.options.size + 3 ->
                showStatus("Sin señal en ${ch.name}.\nSigue intentando… o prueba otro canal.")
            recoverAttempts >= 3 -> showStatus("Recuperando la señal…")
        }
        p.stop()   // frees the (single) connection; the last picture stays on screen
        main.postDelayed({
            if (player === p && token == playToken && vod == null) {
                LiveDataSource.generation++
                p.setMediaItem(liveItem(ch))
                p.prepare()
                p.playWhenReady = true
            }
        }, if (recoverAttempts > 6) 4_000L else 800L)
    }

    /** Starts the app again from scratch on [channel] (frees a decoder the chip left stuck). */
    private fun restartApp(channel: String) {
        prefs.edit().putString("resume_channel", channel).putLong("restart_at", System.currentTimeMillis()).commit()
        showStatus("Reiniciando el reproductor…")
        try { player?.release() } catch (_: Exception) { }
        player = null
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        // the new copy starts in a fresh process once this one ends
        startActivity(launch)
        main.postDelayed({ Runtime.getRuntime().exit(0) }, 200)
    }

    /** Bumped on every new channel/movie so delayed retries of an older one are ignored. */
    private var playToken = 0

    /**
     * ▲▼ zapping: the banner follows each press at once, but the stream only opens when the
     * presses stop (≈0.6 s). Fast zapping no longer opens a connection per channel.
     */
    private val pendingZap = Runnable { play(current) }

    private fun releasePlayer() {
        stopAlt()
        main.removeCallbacks(health)
        main.removeCallbacks(vodSaver)
        main.removeCallbacks(pendingZap)
        player?.release()
        player = null
        phoneMedia?.hide()
    }

    private fun stopPlayback() {
        stopAlt()
        LiveDataSource.generation++
        main.removeCallbacks(vodSaver)
        main.removeCallbacks(pendingZap)
        player?.playWhenReady = false   // nothing to watch: the health check leaves it alone
        player?.stop()
        hideStatus()
    }

    /** Next visible channel in [step] direction (hidden channels are skipped). */
    private fun neighbor(step: Int): Int {
        val order = channels.indices.filter { channels[it].name !in hiddenChannels }.ifEmpty { channels.indices.toList() }
        val pos = order.indexOf(current)
        if (pos < 0) return order.firstOrNull { it > current } ?: order.first()
        return order[(pos + step + order.size) % order.size]
    }

    private fun zap(step: Int) {
        if (channels.isEmpty()) return
        current = neighbor(step)
        player?.playWhenReady = false
        player?.stop()                      // drop the old stream right away
        shutter.visibility = View.VISIBLE   // no frozen frame of the old channel
        hideStatus()
        showInfo(false)
        main.removeCallbacks(pendingZap)
        main.postDelayed(pendingZap, 600)
    }

    private fun fitVideo() {
        val w = root.width
        val box = videoBox()
        val h = box[1]
        if (w == 0 || h == 0) return
        // no picture size yet: lay it out as 16:9 so it is never left where the last layout put it
        val aspect = when {
            aspectMode == 1 -> 16f / 9f
            aspectMode == 2 -> 4f / 3f
            videoW == 0 || videoH == 0 -> 16f / 9f
            else -> videoW * videoRatio / videoH
        }
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        if (w.toFloat() / h > aspect) {
            lp.height = h
            lp.width = (h * aspect).toInt()
        } else {
            lp.width = w
            lp.height = (w / aspect).toInt()
        }
        lp.gravity = if (portrait) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
        lp.topMargin = if (portrait) box[0] + (h - lp.height) / 2 else 0
        surface.layoutParams = lp
        placeSideButtons()
    }

    /** Side buttons sit in the middle of the black bars beside the picture (or near the edge if there are none). */
    private fun placeSideButtons() {
        if (isTv || !::topButtons.isInitialized) return
        val w = root.width
        val vw = (surface.layoutParams as FrameLayout.LayoutParams).width
        val bar = if (w > 0 && vw in 1 until w) (w - vw) / 2 else 0
        val button = dp(SIDE_BUTTON)
        val margin = if (bar >= button + dp(12)) (bar - button) / 2 else dp(20)
        (menuButton.layoutParams as FrameLayout.LayoutParams).let { if (it.leftMargin != margin) { it.leftMargin = margin; menuButton.layoutParams = it } }
        (leftButtons.layoutParams as FrameLayout.LayoutParams).let { if (it.leftMargin != margin) { it.leftMargin = margin; leftButtons.layoutParams = it } }
        (topButtons.layoutParams as FrameLayout.LayoutParams).let { if (it.rightMargin != margin) { it.rightMargin = margin; topButtons.layoutParams = it } }
        // sliders: from the middle of the screen (or below the buttons) down to near the bottom
        val h = root.height
        if (h == 0) return
        val column = dp(SIDE_TOP) + 4 * button + 4 * dp(10)
        val top = maxOf(h / 2, column + dp(6))
        val height = (h - top - dp(20)).coerceAtLeast(dp(90))
        // movie bar: same height as the sliders, between them, with the same gap on each side
        if (!portrait) {
            val side = margin
            val lp = vodBar.layoutParams as FrameLayout.LayoutParams
            if (lp.bottomMargin != dp(20) || lp.height != -2 || lp.leftMargin != side || lp.gravity != Gravity.BOTTOM) {
                lp.gravity = Gravity.BOTTOM
                lp.width = -1
                lp.height = -2
                lp.topMargin = 0
                lp.bottomMargin = dp(20)
                lp.leftMargin = side
                lp.rightMargin = side
                vodBar.layoutParams = lp
            }
        }
        for ((v, left) in listOf(brightSlider to true, volSlider to false)) {
            val lp = v.layoutParams as FrameLayout.LayoutParams
            if (lp.topMargin != top || lp.height != height || (if (left) lp.leftMargin else lp.rightMargin) != margin) {
                lp.topMargin = top
                lp.height = height
                if (left) lp.leftMargin = margin else lp.rightMargin = margin
                v.layoutParams = lp
            }
        }
    }

    // ---------------------------------------------------------------- lock, brightness, volume (phones)

    private fun toggleLock() {
        locked = !locked
        lockButton.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
        lockButton.setColorFilter(if (locked) ACCENT else Color.WHITE)
        main.removeCallbacks(hideInfo)
        if (::portraitLock.isInitialized) portraitLock.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
        if (portrait) updateStatusBar()
        if (locked) {
            if (portrait && vod == null) hidePortraitChrome()
            info.visibility = View.GONE
            menuButton.visibility = View.GONE
            if (vod != null) { main.removeCallbacks(hideVodBarTask); vodBar.visibility = View.GONE }
            showTopButtons()
            Toast.makeText(this, "Controles bloqueados. Toca el candado para desbloquear.", Toast.LENGTH_SHORT).show()
            main.postDelayed(hideInfo, 2500)
        } else if (vod != null) {
            showTopButtons()
            showVodBar()
        } else if (portrait) {
            topButtons.visibility = View.GONE
            showPortraitChrome()
        } else showInfo(true)
    }

    /** Locked: a touch only brings up the lock button for a moment. */
    private fun showLockOnly() {
        showTopButtons()
        main.removeCallbacks(hideInfo)
        main.postDelayed(hideInfo, 2500)
    }

    /** Keeps the controls on screen while a slider is being dragged. */
    private fun holdControls(touching: Boolean) {
        main.removeCallbacks(hideInfo)
        main.removeCallbacks(hideVodBarTask)
        if (!touching) {
            if (vod != null) main.postDelayed(hideVodBarTask, 4000) else main.postDelayed(hideInfo, 4000)
        }
    }

    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    private fun setBrightness(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    private fun setVolume(v: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * max), 0)
    }

    private fun currentBrightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0f) return b
        return try {
            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) { 0.5f }
    }

    /** Sliders follow the side buttons (shown with them, never while locked). */
    private fun syncSliders() {
        if (!::volSlider.isInitialized) return
        if (!::vodCenter.isInitialized) return
        val center = if (vod != null && !locked && vodBar.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        if (vodCenter.visibility != center) {
            vodCenter.visibility = center
            vodScrim.visibility = center
            if (center == View.VISIBLE) {
                vodCenter.alpha = 0f; vodCenter.animate().alpha(1f).setDuration(180).start()
                vodScrim.alpha = 0f; vodScrim.animate().alpha(1f).setDuration(180).start()
            }
        }
        val show = !isTv && !portrait && !locked && vod == null &&
            topButtons.visibility == View.VISIBLE && menuButton.visibility == View.VISIBLE
        val target = if (show) View.VISIBLE else View.GONE
        if (brightSlider.visibility != target) {
            if (show) {
                brightSlider.value = currentBrightness()
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                volSlider.value = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            }
            brightSlider.visibility = target
            volSlider.visibility = target
        }
    }


    // ---------------------------------------------------------------- upright phone layout

    private val gridColumns get() = if (portrait) 3 else 6

    /** Upright: guide dragged down, only the player (centred) with its card and buttons below. */
    private var guideCollapsed = true          // upright start: player only (like sideways)
    private var chromeShown = true
    private val ease = DecelerateInterpolator(1.6f)
    private var topInset = 0
    private var bottomInset = 0
    private lateinit var portraitTabs: LinearLayout
    private lateinit var portraitTabViews: List<TextView>
    private lateinit var portraitGuide: ImageView
    private lateinit var portraitLock: ImageView

    private fun buildPortraitBar() {
        // Canales / Películas / Series at the very top: the very same bar as the catalogue's
        portraitTabs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(14), dp(24), dp(4))
            setBackgroundColor(Color.BLACK)
            isClickable = true
            visibility = View.GONE
        }
        val (tabBar, tabViews) = topBar(null, null)
        portraitTabViews = tabViews
        markTabs(portraitTabViews, TAB_LIVE)
        portraitTabs.addView(tabBar, LinearLayout.LayoutParams(-1, -2))
        root.addView(portraitTabs, FrameLayout.LayoutParams(-1, dp(TABS_H), Gravity.TOP))

        portraitBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // without the options button (one-option channels) the buttons sit on the right
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            visibility = View.GONE
        }
        fun icon(res: Int, action: () -> Unit) = ImageView(this).apply {
            setImageResource(res)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = surfaceBg(0xE6101114.toInt(), 19, 0, 19)
            isClickable = true
            setOnClickListener { action() }
        }
        // the whole row is used: play/pause and the options button take two places, the others one
        fun add(v: View, weight: Float = 1f, last: Boolean = false) =
            portraitBar.addView(v, LinearLayout.LayoutParams(0, dp(36), weight).apply { if (!last) rightMargin = dp(5) })
        portraitPlay = icon(R.drawable.ic_pause) { toggleLivePause() }
        add(portraitPlay, 2f)
        portraitOption = text(13f, bold = true).apply {
            val arrow = getDrawable(R.drawable.ic_swap)!!.mutate().apply { setBounds(0, 0, dp(16), dp(16)) }
            setCompoundDrawables(arrow, null, null, null)
            compoundDrawablePadding = dp(2)
            gravity = Gravity.CENTER
            setPadding(dp(3), 0, dp(3), 0)
            background = surfaceBg(0xE6101114.toInt(), 18, 0, 18)
            isClickable = true
            setOnClickListener { chooseOption() }
        }
        add(portraitOption, 2f)
        // only while the guide is folded away: brings it back
        portraitGuide = icon(R.drawable.ic_grid) { if (guideCollapsed) expandGuide() else collapseGuide() }
        add(portraitGuide)
        portraitFav = icon(R.drawable.ic_star_border) { toggleFavoriteCurrent() }
        portraitCast = icon(R.drawable.ic_cast) { castMenu() }
        portraitPip = icon(R.drawable.ic_pip) { enterPipNow(onlyIfPlaying = false) }
        add(portraitCast)
        add(portraitPip)
        add(portraitFav)
        portraitInfo = icon(R.drawable.ic_info) { toggleStats() }
        portraitInfo.setColorFilter(if (statsOn) ACCENT else Color.WHITE)
        add(portraitInfo)
        portraitLock = icon(R.drawable.ic_lock_open) {
            // the lock is for the player: fold the guide away first
            if (!guideCollapsed && !locked) { collapseGuide(); main.postDelayed({ toggleLock() }, 320) } else toggleLock()
        }
        add(portraitLock, last = true)
        root.addView(portraitBar, FrameLayout.LayoutParams(-1, dp(52), Gravity.TOP))
    }

    /** Live channel: pause keeps the picture; play goes back to the live moment. */
    private fun toggleLivePause() {
        val p = player ?: return
        if (p.playWhenReady && p.playbackState != Player.STATE_IDLE) {
            p.playWhenReady = false
        } else if (channels.isNotEmpty()) {
            play(current)
        }
        updatePlayButton()
    }

    private fun updatePlayButton() {
        val p = player
        val playing = p != null && p.playWhenReady && p.playbackState != Player.STATE_IDLE
        if (::sidePlay.isInitialized) sidePlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        if (::sidePlay.isInitialized) sidePlay.visibility = if (castingTo == null) View.VISIBLE else View.GONE
        if (!::portraitPlay.isInitialized) return
        portraitPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        portraitPlay.visibility = if (castingTo == null) View.VISIBLE else View.GONE
    }

    private fun updateFavButton() {
        val ch = channels.getOrNull(current)
        val inList = ch != null && !ch.extra
        if (::sideFav.isInitialized) {
            sideFav.setImageResource(if (inList) R.drawable.ic_star else R.drawable.ic_star_border)
            sideFav.setColorFilter(if (inList) ACCENT else Color.WHITE)
            sideFav.visibility = if (favDoc != null && ch != null) View.VISIBLE else View.GONE
        }
        if (!::portraitFav.isInitialized) return
        portraitFav.visibility = if (favDoc != null && ch != null) View.VISIBLE else View.GONE
        portraitFav.setImageResource(if (inList) R.drawable.ic_star else R.drawable.ic_star_border)
        portraitFav.setColorFilter(if (inList) ACCENT else Color.WHITE)
    }

    private fun updatePortraitBar() {
        if (!::portraitBar.isInitialized) return
        val ch = channels.getOrNull(current)
        if (ch == null || ch.alts.isEmpty()) portraitOption.visibility = View.GONE
        else {
            val label = ch.options[altOverride?.takeIf { it < ch.options.size } ?: altIndex(ch)].label
            portraitOption.text = label.replace("Opción", "Op.").substringBefore(" (")
            portraitOption.visibility = View.VISIBLE
        }
        portraitCast.visibility = if (caster != null || remoteSender != null) View.VISIBLE else View.GONE
        portraitPip.visibility = if (pipAllowed && castingTo == null) View.VISIBLE else View.GONE
        updateFavButton()
        updatePlayButton()
        portraitGuide.setColorFilter(if (guideCollapsed) Color.WHITE else ACCENT)
        markTabs(portraitTabViews, TAB_LIVE)
    }

    /** The fixed guide below the player follows the channel being watched. */
    private fun syncPortraitGuide() {
        if (channels.isEmpty()) return
        val rows = channels.filter { it.name !in hiddenChannels }.ifEmpty { channels }
        val currentRow = rows.indexOfFirst { it.number == channels.getOrNull(current)?.number }.coerceAtLeast(0)
        epgView.setData(rows, currentRow)
        if (guide.isEmpty()) refreshGuide(false)
    }

    private fun place(v: View, lp: FrameLayout.LayoutParams) {
        if (!landscapeParams.containsKey(v)) landscapeParams[v] = FrameLayout.LayoutParams(v.layoutParams as FrameLayout.LayoutParams)
        v.layoutParams = lp
    }

    private fun restore(v: View) {
        landscapeParams[v]?.let { v.layoutParams = FrameLayout.LayoutParams(it) }
    }

    /** Series page: side by side when sideways; upright, a header (poster + title) above the episodes. */
    private fun layoutSeries() {
        if (!::seriesView.isInitialized) return
        if (portrait) {
            seriesView.orientation = LinearLayout.VERTICAL
            seriesHeader.orientation = LinearLayout.HORIZONTAL
            seriesHeader.gravity = Gravity.CENTER_VERTICAL
            seriesHeader.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            seriesPoster.layoutParams = LinearLayout.LayoutParams(dp(104), dp(156))
            seriesText.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) }
            seriesBody.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        } else {
            seriesView.orientation = LinearLayout.HORIZONTAL
            seriesHeader.orientation = LinearLayout.VERTICAL
            seriesHeader.gravity = Gravity.NO_GRAVITY
            seriesHeader.layoutParams = LinearLayout.LayoutParams(-2, -1).apply { rightMargin = dp(24) }
            seriesPoster.layoutParams = LinearLayout.LayoutParams(dp(180), dp(270))
            seriesText.layoutParams = LinearLayout.LayoutParams(dp(180), -2).apply { topMargin = dp(10) }
            seriesBody.layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
    }

    /** Where the picture goes: [top, height] of the video area. */
    private fun videoBox(): IntArray {
        val w = root.width
        val h = root.height
        if (!portrait) return intArrayOf(0, h)
        val live = vod == null
        val top = topInset + if (live) dp(TABS_H) else 0
        if (live && !guideCollapsed) return intArrayOf(top, w * 9 / 16)
        return intArrayOf(0, h)
    }

    /** Header of the upright guide dragged down: fold the guide away. */
    // Guide open/close (upright): everything follows the finger, then settles.
    // progress 0 = player only, 1 = player on top + guide.
    private var guideAnim: ValueAnimator? = null
    private var guideDragging = false
    private var guideFrom = 0f          // progress when the drag started

    private fun barTopExpanded() = topInset + dp(TABS_H) + root.width * 9 / 16
    private fun barTopCollapsed(): Int {
        val infoH = if (info.height > 0 && info.visibility == View.VISIBLE) info.height else {
            info.measure(View.MeasureSpec.makeMeasureSpec(root.width - dp(20), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            info.measuredHeight
        }
        return root.height - bottomInset - dp(14) - infoH - dp(52)
    }

    private fun expandedVideoCenter() = topInset + dp(TABS_H) + root.width * 9 / 32
    private fun guideTopExpanded() = topInset + dp(TABS_H) + root.width * 9 / 16 + dp(52)

    /** Shows the guide in place (below the screen) so it can be pulled up. */
    private fun prepareGuideOpening() {
        val h = root.height
        val top = guideTopExpanded()
        place(epgBox, FrameLayout.LayoutParams(-1, h - top - bottomInset - dp(8), Gravity.TOP).apply { setMargins(dp(8), top, dp(8), 0) })
        epgCloseButton.visibility = View.GONE
        epgBox.animate().cancel()
        epgBox.translationX = 0f
        epgBox.alpha = 1f
        epgBox.translationY = (h - top).toFloat()
        epgBox.visibility = View.VISIBLE
        syncPortraitGuide()
        main.removeCallbacks(hideInfo)
        portraitTabs.animate().cancel()
        portraitTabs.alpha = 1f
        portraitTabs.visibility = View.VISIBLE
    }

    /** Draws the in-between state. Layout stays as it was when the gesture started. */
    private fun guideProgress(p: Float) {
        val q = p.coerceIn(0f, 1f)
        val h = root.height
        val travel = (h - guideTopExpanded()).toFloat()
        val shift = (expandedVideoCenter() - h / 2).toFloat()   // negative: the picture goes up
        val barShift = (barTopExpanded() - barTopCollapsed()).toFloat()   // negative: the bar goes up
        if (guideCollapsed) {
            // laid out as "player only": move towards the open state
            surface.translationY = shift * q
            epgBox.translationY = travel * (1 - q)
            portraitBar.alpha = 1f
            portraitBar.translationY = barShift * q
            info.alpha = 1 - q
            info.translationY = travel * q * 0.5f
        } else {
            // laid out as "open": move towards the player-only state
            surface.translationY = -shift * (1 - q)
            epgBox.translationY = travel * (1 - q)
            portraitBar.alpha = 1f
            portraitBar.translationY = -barShift * (1 - q)
        }
        // the grid button and the lock only belong to the player-only state

    }

    /** Ends at [open], re-lays out without a visible jump. */
    private fun settleGuide(open: Boolean, velocity: Float = 0f) {
        val now = currentGuideProgress()
        stopGuideAnim()
        guideAnim = ValueAnimator.ofFloat(now, if (open) 1f else 0f).apply {
            duration = (260 * abs((if (open) 1f else 0f) - now)).toLong().coerceIn(120, 300)
            interpolator = ease
            addUpdateListener { guideProgress(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (guideAnim !== animation) return
                    guideAnim = null
                    commitGuide(open)
                }
            })
            start()
        }
    }

    /** Stops the open/close animation where it is (without running its "finished" step). */
    private fun stopGuideAnim() {
        val a = guideAnim ?: return
        guideAnim = null
        a.cancel()
    }

    /** After the guide settles: the picture sits exactly in its place for the new layout. */
    private val settleVideo = Runnable {
        if (guideAnim != null || guideDragging || epgDragging || dragging) return@Runnable
        fitVideo()
        if (surface.translationY != 0f) surface.animate().translationY(0f).setDuration(160).start()
    }

    private fun currentGuideProgress(): Float {
        val travel = (root.height - guideTopExpanded()).toFloat().coerceAtLeast(1f)
        return if (epgBox.visibility == View.VISIBLE) (1 - epgBox.translationY / travel).coerceIn(0f, 1f) else 0f
    }

    private fun commitGuide(open: Boolean) {
        val changed = guideCollapsed == open
        guideCollapsed = !open
        if (changed) applyLayoutMode()
        // translations back to zero in the same frame as the new layout
        surface.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                surface.viewTreeObserver.removeOnPreDrawListener(this)
                surface.translationY = 0f
                epgBox.translationY = 0f
                portraitBar.translationY = 0f
                info.translationY = 0f
                portraitGuide.alpha = 1f
                portraitLock.alpha = 1f
                return true
            }
        })
        main.removeCallbacks(settleVideo)
        main.postDelayed(settleVideo, 120)
        main.postDelayed(settleVideo, 600)
        if (open) {
            info.visibility = View.GONE
            info.alpha = 1f
            portraitBar.alpha = 1f
        } else {
            epgBox.visibility = View.GONE
            showPortraitChrome()
        }
    }

    private fun collapseGuide() {
        if (guideCollapsed || !portrait) return
        settleGuide(open = false)
    }

    private fun expandGuide() {
        if (!guideCollapsed || !portrait || locked) return
        prepareGuideOpening()
        info.visibility = View.VISIBLE
        settleGuide(open = true)
    }

    /** Re-lays out and lets the picture glide from where it was to its new place. */
    private fun moveVideoSmoothly(change: () -> Unit) {
        val before = surface.y
        change()
        surface.post {
            val delta = before - surface.y
            if (abs(delta) > 1f) {
                surface.translationY = delta
                surface.animate().translationY(0f).setDuration(300).setInterpolator(ease).start()
            }
        }
    }

    /** Upright player only: tabs, buttons and the card fade in, and away after a few seconds. */
    private fun showPortraitChrome() {
        if (!portrait || !guideCollapsed || vod != null) return
        chromeShown = true
        updateStatusBar()
        updateInfo()
        updatePortraitBar()
        for (v in listOf(portraitTabs, portraitBar, info)) {
            if (v.visibility == View.VISIBLE && v.alpha >= 0.99f) continue   // already there: leave it still
            v.animate().cancel()
            if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.visibility = View.VISIBLE }
            v.animate().alpha(1f).setDuration(220).start()
        }
        main.removeCallbacks(hideInfo)
        main.postDelayed(hideInfo, 5000)
    }

    /** Status bar: shown upright with the controls, hidden with them (and always sideways). */
    private fun updateStatusBar() {
        if (!GLASS) return
        val show = portrait && when {
            locked -> false
            browser.visibility == View.VISIBLE || seriesView.visibility == View.VISIBLE || panel.visibility == View.VISIBLE ||
                setup.visibility == View.VISIBLE || account.visibility == View.VISIBLE || pickerLayer.visibility == View.VISIBLE -> true
            vod != null -> vodBar.visibility == View.VISIBLE
            else -> !guideCollapsed || chromeShown
        }
        if (show) window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        else window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    private fun hidePortraitChrome() {
        chromeShown = false
        updateStatusBar()
        for (v in listOf(portraitTabs, portraitBar, info)) {
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(300).withEndAction { if (!chromeShown) v.visibility = View.GONE }.start()
        }
    }

    /** Swipe up on the channel card (upright): open the guide. */
    private var cardDownY = 0f
    private var cardVelocity: VelocityTracker? = null
    private fun cardTouch(e: MotionEvent): Boolean {
        if (!portrait || !guideCollapsed || vod != null) return false
        if (locked) { if (e.actionMasked == MotionEvent.ACTION_UP) showLockOnly(); return true }
        val travel = (root.height - guideTopExpanded()).toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cardDownY = e.rawY
                guideDragging = false
                main.removeCallbacks(hideInfo)
                cardVelocity?.recycle()
                cardVelocity = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                cardVelocity?.addMovement(e)
                val dy = e.rawY - cardDownY
                if (!guideDragging && dy < -slop) { guideDragging = true; stopGuideAnim(); prepareGuideOpening() }
                if (guideDragging) guideProgress(-dy / travel)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cardVelocity?.addMovement(e)
                cardVelocity?.computeCurrentVelocity(1000)
                val vy = cardVelocity?.yVelocity ?: 0f
                cardVelocity?.recycle(); cardVelocity = null
                if (guideDragging) {
                    guideDragging = false
                    val p = -(e.rawY - cardDownY) / travel
                    settleGuide(open = p > 0.35f || vy < -dp(800))
                } else main.postDelayed(hideInfo, 5000)
            }
        }
        return true
    }

    private fun readInsets() {
        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        val underBars = loc[1] == 0
        @Suppress("DEPRECATION")
        val ins = if (Build.VERSION.SDK_INT >= 23) root.rootWindowInsets else null
        @Suppress("DEPRECATION")
        topInset = if (!portrait || !underBars) 0 else (ins?.systemWindowInsetTop?.takeIf { it > 0 } ?: statusBarHeight())
        @Suppress("DEPRECATION")
        bottomInset = if (!portrait) 0 else (ins?.systemWindowInsetBottom ?: 0)
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    /** Switches between the sideways (full screen) and upright (player + guide) layouts. */
    private fun applyLayoutMode() {
        val w = root.width
        val h = root.height
        if (w == 0 || h == 0) return
        val was = portrait
        portrait = !isTv && GLASS && h > w && !(Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode)
        epgView.setCompact(portrait)
        if (!GLASS) { fitVideo(); return }
        updateStatusBar()
        readInsets()
        if (portrait) {
            val box = videoBox()
            val boxTop = box[0]
            val boxH = box[1]
            val live = vod == null
            menuButton.visibility = View.GONE
            topButtons.visibility = View.GONE
            panel.visibility = View.GONE
            place(shutter, FrameLayout.LayoutParams(-1, boxH, Gravity.TOP).apply { topMargin = boxTop })
            place(card, FrameLayout.LayoutParams(-1, boxH, Gravity.TOP).apply { topMargin = boxTop })
            place(status, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = boxTop + boxH / 2 - dp(32); leftMargin = dp(16); rightMargin = dp(16)
            })
            place(subtitleText, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = boxTop + boxH - dp(64); leftMargin = dp(16); rightMargin = dp(16)
            })
            place(statsView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                // movies: below the row of icons; channels: just under the tabs. Never under the camera.
                topMargin = if (live) boxTop + dp(8) else (if (topInset > 0) topInset else statusBarHeight()) + dp(64)
            })
            place(browser, FrameLayout.LayoutParams(-1, -1).apply { topMargin = topInset; bottomMargin = bottomInset })
            place(filterBox, FrameLayout.LayoutParams(minOf(dp(560), w - dp(24)), -1, Gravity.CENTER).apply {
                topMargin = topInset + dp(12); bottomMargin = bottomInset + dp(12)
            })
            place(pickerBox, FrameLayout.LayoutParams(minOf(dp(460), w - dp(32)), -2, Gravity.CENTER))
            portraitTabs.visibility = if (live && (chromeShown || !guideCollapsed)) View.VISIBLE else View.GONE
            if (portraitTabs.visibility == View.VISIBLE) portraitTabs.alpha = 1f
            (portraitTabs.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = topInset; portraitTabs.layoutParams = it }
            if (live && !guideCollapsed) {
                // player · buttons · guide
                portraitBar.visibility = View.VISIBLE
                portraitBar.alpha = 1f
                portraitBar.layoutParams = FrameLayout.LayoutParams(-1, dp(52), Gravity.TOP).apply { topMargin = boxTop + boxH }
                val guideTop = boxTop + boxH + dp(52)
                place(epgBox, FrameLayout.LayoutParams(-1, h - guideTop - bottomInset - dp(8), Gravity.TOP).apply {
                    setMargins(dp(8), guideTop, dp(8), 0)
                })
                if (guideAnim == null && !epgDragging) {
                    epgBox.translationX = 0f
                    epgBox.alpha = 1f
                }
                epgBox.visibility = View.VISIBLE
                epgCloseButton.visibility = View.GONE
                info.visibility = View.GONE
                // menus float centred over the guide
                pickerLayer.setPadding(0, guideTop, 0, bottomInset)
                syncPortraitGuide()
            } else if (live) {
                // player only: card and buttons at the bottom
                epgBox.visibility = View.GONE
                place(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                    setMargins(dp(10), 0, dp(10), bottomInset + dp(10))
                })
                updateInfo()
                info.measure(View.MeasureSpec.makeMeasureSpec(w - dp(20), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
                portraitBar.layoutParams = FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM).apply {
                    bottomMargin = bottomInset + dp(14) + info.measuredHeight
                }
                if (chromeShown) {
                    portraitBar.visibility = View.VISIBLE
                    portraitBar.alpha = 1f
                    info.visibility = View.VISIBLE
                    info.alpha = 1f
                }
                pickerLayer.setPadding(0, topInset, 0, bottomInset)
            } else {
                // movie / episode: like the sideways player, upright
                portraitBar.visibility = View.GONE
                epgBox.visibility = View.GONE
                info.visibility = View.GONE
                place(vodBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(20), 0, dp(20), bottomInset + dp(16)) })
                pickerLayer.setPadding(0, topInset, 0, bottomInset)
            }
            updatePortraitBar()
        } else if (was) {
            for (v in landscapeParams.keys) restore(v)
            portraitBar.visibility = View.GONE
            portraitTabs.visibility = View.GONE
            epgBox.visibility = View.GONE
            info.visibility = View.GONE
            epgCloseButton.visibility = View.VISIBLE
            pickerLayer.setPadding(0, 0, 0, 0)
        }
        if (!portrait) (epgBox.layoutParams as FrameLayout.LayoutParams).let {
            val want = (w * 0.72f).toInt()
            if (it.width != want) { it.width = want; epgBox.layoutParams = it }
        }
        if (was != portrait) {
            if (videoW == 0) {
                val box = videoBox()
                val lp = surface.layoutParams as FrameLayout.LayoutParams
                lp.width = -1; lp.height = if (portrait) box[1] else -1; lp.gravity = Gravity.TOP; lp.topMargin = box[0]
                surface.layoutParams = lp
            }
            tileW = 0
            if (::grid.isInitialized) (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
            layoutSeries()
            if (browser.visibility == View.VISIBLE) root.post { refreshContinue() }
        }
        fitVideo()
    }

    // ---------------------------------------------------------------- diagnostics (shown with (i))

    private object Diag {
        var openAt = 0L; var firstFrameMs = -1L; var redirectMs = -1L
        var requests = 0; var errors = 0; var lastError = ""; var lastRequestMs = -1L; var bytes = 0L
        var bandwidth = 0L; var rebuffers = 0; var dropped = 0
        var videoDecoder = ""; var audioDecoder = ""; var wasReady = false
        var audioOut = ""; var underruns = 0
        fun reset() {
            underruns = 0
            openAt = SystemClock.elapsedRealtime(); firstFrameMs = -1; redirectMs = -1
            requests = 0; errors = 0; lastError = ""; lastRequestMs = -1; bytes = 0
            rebuffers = 0; dropped = 0; wasReady = false; LiveDataSource.reconnects = 0
        }
    }

    private val diagListener = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onLoadStarted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                   info: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData) {
            Diag.requests++
        }
        override fun onLoadCompleted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                     info: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData) {
            Diag.lastRequestMs = info.loadDurationMs
            Diag.bytes += info.bytesLoaded
        }
        override fun onLoadError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                 info: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData,
                                 error: java.io.IOException, wasCanceled: Boolean) {
            Diag.errors++
            Diag.lastError = (error.javaClass.simpleName + " " + (error.message ?: "")).take(60)
        }
        override fun onBandwidthEstimate(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                         totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
            Diag.bandwidth = bitrateEstimate
        }
        override fun onVideoDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                               decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            Diag.videoDecoder = decoderName
        }
        override fun onAudioUnderrun(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                     bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
            Diag.underruns++
        }
        override fun onAudioTrackInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                             c: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            val ch = Integer.bitCount(c.channelConfig)
            val enc = when (c.encoding) { C.ENCODING_PCM_16BIT -> "16 bits"; C.ENCODING_PCM_FLOAT -> "float"; else -> "cod ${c.encoding}" }
            val bytesPerSec = c.sampleRate.toLong() * ch * (if (c.encoding == C.ENCODING_PCM_FLOAT) 4 else 2)
            val ms = if (bytesPerSec > 0) c.bufferSize * 1000L / bytesPerSec else 0
            Diag.audioOut = "${c.sampleRate} Hz · $ch canales · $enc · búfer $ms ms" + if (c.tunneling) " · túnel" else ""
        }
        override fun onAudioDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                               decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            Diag.audioDecoder = decoderName
        }
        override fun onRenderedFirstFrame(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (Diag.firstFrameMs < 0) Diag.firstFrameMs = SystemClock.elapsedRealtime() - Diag.openAt
        }
        override fun onDroppedVideoFrames(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            Diag.dropped += droppedFrames
        }
        override fun onPlaybackStateChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, state: Int) {
            if (state == Player.STATE_READY) Diag.wasReady = true
            else if (state == Player.STATE_BUFFERING && Diag.wasReady) Diag.rebuffers++
        }
    }

    private fun secs(ms: Long) = if (ms < 0) "—" else String.format(Locale.US, "%.1f s", ms / 1000f)
    private fun mbps(bps: Long) = if (bps <= 0) "—" else String.format(Locale.US, "%.1f Mbps", bps / 1_000_000f)

    /** Extra lines under resolution · fps: where the time goes when a film is slow. */
    private fun diagText(p: ExoPlayer): String {
        val v = p.videoFormat
        val a = p.audioFormat
        val rate = listOf(v?.averageBitrate ?: -1, v?.bitrate ?: -1, v?.peakBitrate ?: -1).firstOrNull { it > 0 }?.toLong() ?: -1L
        fun short(name: String) = name.removePrefix("OMX.").take(34)
        val lines = mutableListOf<String>()
        if (vod != null) lines.add("Primer cuadro ${secs(Diag.firstFrameMs)}")
        lines.add("Velocidad ${mbps(Diag.bandwidth)}  ·  Video ${mbps(rate)}  ·  Buffer ${p.totalBufferedDuration / 1000} s")
        if (lastByteAt > 0) lines.add("Últimos datos hace ${(SystemClock.elapsedRealtime() - lastByteAt) / 1000} s")
        lines.add("Solicitudes ${Diag.requests} (última ${secs(Diag.lastRequestMs)})  ·  Reconexiones ${LiveDataSource.reconnects}  ·  Cortes ${Diag.rebuffers}  ·  Errores ${Diag.errors}")
        if (Diag.lastError.isNotEmpty()) lines.add("Último error: ${Diag.lastError}")
        if (guideBuilding) lines.add("Actualizando la guía en segundo plano…")
        lines.add("Video ${v?.sampleMimeType?.substringAfter('/') ?: "—"} (${short(Diag.videoDecoder).ifEmpty { "—" }})  ·  " +
            "Audio ${a?.sampleMimeType?.substringAfter('/') ?: "—"} (${short(Diag.audioDecoder).ifEmpty { "—" }})")
        if (Diag.audioOut.isNotEmpty()) lines.add("Salida de audio ${Diag.audioOut}  ·  Faltas de audio ${Diag.underruns}")
        if (Diag.dropped > 0) lines.add("Cuadros perdidos ${Diag.dropped}" + (p.videoDecoderCounters?.let { c ->
            val n = c.videoFrameProcessingOffsetCount
            "  ·  Atraso medio ${if (n > 0) -(c.totalVideoFrameProcessingOffsetUs / n / 1000) else 0} ms  ·  Seguidos ${c.maxConsecutiveDroppedBufferCount}"
        } ?: ""))
        if (playerRebuilds > 0) lines.add("Reproductor reiniciado ${playerRebuilds} veces (imagen congelada: $freezeFixes)")
        return lines.joinToString("\n")
    }

    // ---------------------------------------------------------------- stream info (i)

    private var lastFrames = -1
    private var lastFramesAt = 0L
    private var measuredFps = 0f

    private fun toggleStats() {
        val on = !statsOn
        statsOn = on
        prefs.edit().putBoolean("show_stats", on).apply()
        infoButton.setColorFilter(if (on) ACCENT else Color.WHITE)
        // the (i) under the picture too: yellow while the technical data is on screen
        if (::portraitInfo.isInitialized) portraitInfo.setColorFilter(if (on) ACCENT else Color.WHITE)
        lastFrames = -1
        main.removeCallbacks(statsTick)
        if (on) { statsView.text = "…"; statsView.visibility = View.VISIBLE; statsTick.run() }
        else statsView.visibility = View.GONE
    }

    private var statsOn = false

    private val statsTick = object : Runnable {
        override fun run() {
            // never over the catalog (it showed "Sin video" there)
            if (statsOn) statsView.visibility = if (browser.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
            val p = player
            val f = p?.videoFormat
            if (altOn) {
                statsView.text = alt.stats().ifEmpty { "Reproductor VLC" }
                main.postDelayed(this, 1000)
                return
            }
            if (p != null && f != null && f.width > 0) {
                // Frames really shown per second (the stream's declared rate is often missing in TV streams)
                val counters = p.videoDecoderCounters
                val now = SystemClock.elapsedRealtime()
                if (counters != null) {
                    counters.ensureUpdated()
                    val frames = counters.renderedOutputBufferCount
                    if (lastFrames >= 0 && now > lastFramesAt && frames >= lastFrames) {
                        val fps = (frames - lastFrames) * 1000f / (now - lastFramesAt)
                        measuredFps = if (measuredFps == 0f) fps else measuredFps * 0.6f + fps * 0.4f
                    }
                    lastFrames = frames
                    lastFramesAt = now
                }
                val fps = when {
                    measuredFps > 1f -> measuredFps
                    f.frameRate > 0f -> f.frameRate
                    else -> 0f
                }
                // by width too: cinema crops (1920×804) are still 1080p
                val label = when {
                    f.height >= 2000 || f.width >= 3800 -> "4K"
                    f.height >= 1000 || f.width >= 1900 -> "1080p"
                    f.height >= 700 || f.width >= 1260 -> "720p"
                    else -> "${f.height}p"
                }
                statsView.text = "$label  ·  ${f.width}×${f.height}" + (if (fps > 0f) "  ·  ${"%.0f".format(Locale.US, fps)} fps" else "") +
                    "\n" + diagText(p)
            } else {
                statsView.text = "Sin video"
                measuredFps = 0f
                lastFrames = -1
            }
            main.postDelayed(this, 1000)
        }
    }

    // ---------------------------------------------------------------- movies & series playback

    /**
     * A copy of the app can come with the service filled in: assets/account.json
     * {"server","user","pass","list"} (added to the APK by hand, never to the public repo).
     * Only fills what is still empty, so a later change in the settings is kept.
     */
    private fun applyBundledAccount() {
        val text = try { assets.open("account.json").bufferedReader().use { it.readText() } } catch (_: Exception) { return }
        try {
            val o = org.json.JSONObject(text)
            val e = prefs.edit()
            val list = o.optString("list").trim()
            if (prefs.getString("list", "").isNullOrEmpty() && list.startsWith("http")) e.putString("list", list)
            val acc = XtreamAccount(o.optString("server").trim(), o.optString("user").trim(), o.optString("pass").trim())
            if (prefs.getString("xt_server", "").isNullOrEmpty() && acc.valid)
                e.putString("xt_server", acc.base).putString("xt_user", acc.user).putString("xt_pass", acc.pass)
            e.apply()
        } catch (_: Exception) { }
    }

    private fun xtream(): XtreamAccount? {
        playlistAccount?.let { return it }
        val acc = XtreamAccount(
            prefs.getString("xt_server", "").orEmpty(),
            prefs.getString("xt_user", "").orEmpty(),
            prefs.getString("xt_pass", "").orEmpty(),
        )
        return acc.takeIf { it.valid }
    }

    private fun playVod(w: Watch) {
        stopAlt()
        val acc = xtream() ?: return
        saveVodProgress()
        if (portrait) root.post { applyLayoutMode() }
        hideKeyboard()
        browser.visibility = View.GONE
        panel.visibility = View.GONE
        hideInfo.run()
        vod = w
        codecMode = 0
        Deinterlace.live = false
        recoverAttempts = 0
        if (castingTo != null) {
            castMedia()?.let { caster?.send(it) }
            showCastCard()
            showVodBar()
            return
        }
        if (aspectMode != 0) { aspectMode = 0; fitVideo() }
        val local = downloads.localUri(w.key)
        // .ts films: ask the service for the same title as HLS (.m3u8). It comes in short pieces with
        // an index, so resuming goes straight to the minute (~5 s, like on the Roku) instead of
        // searching inside one huge file. If the service refuses it, the .ts is used as before.
        val hls = local == null && !vodPlainTs.contains(w.key) && w.ext.equals("ts", true)
        val ext = if (hls) "m3u8" else w.ext
        val url = local ?: if (w.episode) acc.episodeUrl(w.id, ext) else acc.movieUrl(w.id, ext)
        val item = MediaItem.Builder().setUri(url)
        if (ext.equals("m3u8", true)) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        shutter.visibility = View.VISIBLE
        val p = ensurePlayer()
        applyLanguages(p)
        val saved = history.get(w.key)
        val resumeAt = saved?.takeIf { !it.finished && it.position > 10_000 }?.position ?: 0L
        // The server allows one connection: close the channel/movie that was playing first and
        // give it a moment, otherwise the new request waits (that was the long "Cargando…").
        // The resume point goes with the item, so it opens straight there (no play-then-seek).
        val busy = local == null && p.playbackState != Player.STATE_IDLE
        p.playWhenReady = false
        p.stop()
        val token = ++playToken
        val started = SystemClock.elapsedRealtime()
        Diag.reset()
        lastByteAt = 0L
        // Resuming a film makes several requests (start of the file, its index at the end, then
        // the minute you left). Each went through the server's redirect first, and each time the
        // server could still count the previous connection as busy. Ask for the real address once
        // and give every request straight to it.
        Thread {
            val direct = url
            Diag.redirectMs = -1
            main.post {
                if (token != playToken || vod !== w) return@post
                val media = item.setUri(direct).setMediaId(url).build()
                val wait = (if (busy) 400L else 0L) - (SystemClock.elapsedRealtime() - started)
                val start = Runnable {
                    if (token == playToken && vod === w) {
                        p.setMediaItem(media, resumeAt)
                        p.prepare()
                        p.playWhenReady = true
                        stallSince = 0L
                    }
                }
                if (wait > 0) main.postDelayed(start, wait) else start.run()
            }
        }.start()
        subtitleText.text = ""
        subtitleText.visibility = View.GONE
        // Appears in "Seguir viendo" right away, not only after some minutes.
        history.update(w, resumeAt, saved?.duration ?: 0L)
        resumeNote = if (resumeAt > 0) "Continuando desde ${clock(resumeAt)}" else null
        if (resumeNote != null) showStatus("Cargando…\n$resumeNote")
        root.requestFocus()
        showVodBar()
        main.removeCallbacks(vodSaver)
        main.postDelayed(vodSaver, 10_000)
    }

    /** One hop of the server's redirect, without opening the video itself (keeps the single connection free). */
    private fun resolveRedirect(address: String): String {
        var c: java.net.HttpURLConnection? = null
        return try {
            c = java.net.URL(address).openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = false
            c.requestMethod = "HEAD"          // headers only: never starts sending the video
            c.connectTimeout = 6000
            c.readTimeout = 6000
            c.setRequestProperty("User-Agent", Net.USER_AGENT)
            c.setRequestProperty("Connection", "close")
            val code = c.responseCode
            val loc = c.getHeaderField("Location")
            if (code in 300..399 && loc != null) java.net.URL(java.net.URL(address), loc).toString() else address
        } catch (e: Exception) {
            address
        } finally {
            c?.disconnect()
        }
    }

    private val vodSaver = object : Runnable {
        override fun run() {
            if (vod != null && player?.isPlaying == true) saveVodProgress()
            if (vod != null) main.postDelayed(this, 10_000)
        }
    }

    private fun saveVodProgress() {
        val w = vod ?: return
        val p = player ?: return
        val pos = p.currentPosition
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        history.update(w, pos.coerceAtLeast(0), dur)
    }

    private fun vodEnded() {
        val w = vod ?: return
        val dur = player?.duration?.takeIf { it > 0 } ?: w.duration
        history.update(w, dur, dur)
        if (w.episode) {
            val idx = episodes.indexOfFirst { it.id == w.id }
            val next = episodes.getOrNull(idx + 1)
            val series = openSeries
            if (idx >= 0 && next != null && series != null) {
                playVod(episodeWatch(series, next))
                return
            }
        }
        leaveVod()
    }

    /** Back from a movie/episode: keep the progress and show the catalog again. */
    private fun leaveVod() {
        saveVodProgress()
        vod = null
        stopPlayback()
        hideVodBar()
        subtitleText.visibility = View.GONE
        browser.visibility = View.VISIBLE
        browser.alpha = 0f
        browser.animate().alpha(1f).setDuration(200).start()
        refreshContinue()
        updatePipParams()
        rowAdapter.notifyDataSetChanged()
        if (seriesView.visibility == View.VISIBLE) {
            episodeAdapter.notifyDataSetChanged()
            val lastId = history.continueWatching(true).firstOrNull { it.seriesId == openSeries?.id }?.id
            val lastSeason = episodes.firstOrNull { it.id == lastId }?.season
            if (lastSeason != null && lastSeason != selectedSeason) selectSeason(lastSeason, lastId)
            episodeList.requestFocus()
        } else {
            grid.requestFocus()
        }
    }

    /** True while the bar is on screen only because of ◀ ▶ seeking (arrows keep seeking). */
    private var seekMode = false

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0, dur))
        val wasVisible = vodBar.visibility == View.VISIBLE
        showVodBar()
        if (!wasVisible || !vodBar.hasFocus()) seekMode = true
    }

    private val hideVodBarTask: Runnable = object : Runnable {
        override fun run() {
            val p = player
            when {
                vod == null || vodBar.visibility != View.VISIBLE -> {}
                p != null && !p.playWhenReady -> {}                       // paused: stays until resumed
                pickerLayer.visibility == View.VISIBLE -> main.postDelayed(this, 3000)
                seekDragging -> main.postDelayed(this, 3000)
                else -> {
                    vodBar.visibility = View.GONE
                    topButtons.visibility = View.GONE
                    updateStatusBar()
                    seekMode = false
                    root.requestFocus()
                }
            }
        }
    }
    private val vodBarUpdater = object : Runnable {
        override fun run() {
            if (vodBar.visibility == View.VISIBLE) {
                updateVodBar()
                main.postDelayed(this, 1000)
            }
        }
    }

    private fun showVodBar(focusControls: Boolean = false) {
        val w = vod ?: return
        if (focusControls) {
            seekMode = false
            btnPlay.post { btnPlay.requestFocus() }
        }
        vodTitle.text = w.title
        vodSub.text = w.subtitle
        vodSub.visibility = if (w.subtitle.isEmpty()) View.GONE else View.VISIBLE
        vodBar.visibility = View.VISIBLE
        if (portrait) updateStatusBar()
        updateVodBar()
        main.removeCallbacks(vodBarUpdater)
        main.postDelayed(vodBarUpdater, 1000)
        main.removeCallbacks(hideVodBarTask)
        main.postDelayed(hideVodBarTask, 5000)
    }

    private fun hideVodBar() {
        vodBar.visibility = View.GONE
        if (portrait) updateStatusBar()
        topButtons.visibility = View.GONE
        if (vodBar.hasFocus()) root.requestFocus()
        main.removeCallbacks(vodBarUpdater)
    }

    private fun updateVodBar() {
        val p = player ?: return
        val pos = p.currentPosition
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        if (seekDragging || pendingSeekTarget >= 0) return
        vodProgress.progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0
        val state = if (!p.playWhenReady) "Pausa   ·   " else ""
        if (GLASS) {
            vodTime.text = clock(pos)
            vodRemain.text = if (dur > 0) "−" + clock((dur - pos).coerceAtLeast(0)) else ""
            if (centerPlay.tag == null) centerPlay.setImageResource(if (p.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
        } else vodTime.text = state + clock(pos) + (if (dur > 0) " / " + clock(dur) else "")
        btnPlay.text = if (p.playWhenReady) "❚❚  Pausa" else "▶  Reproducir"
        if (!p.playWhenReady) {
            vodBar.visibility = View.VISIBLE
        }
    }

    // Timeline: drag with the finger, or ◀ ▶ on the remote when the bar has focus.
    private var pendingSeekTarget = -1L
    private val applyKeySeek = Runnable {
        if (pendingSeekTarget >= 0) player?.seekTo(pendingSeekTarget)
        pendingSeekTarget = -1L
    }

    private fun timelinePreview(progress: Int, fromUser: Boolean) {
        if (!fromUser) return
        val p = player ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val target = dur * progress / 1000
        vodTime.text = "Ir a  " + clock(target) + " / " + clock(dur)
        main.removeCallbacks(hideVodBarTask)
        main.postDelayed(hideVodBarTask, 5000)
        if (!seekDragging) {
            // remote control: seek once the presses stop
            pendingSeekTarget = target
            main.removeCallbacks(applyKeySeek)
            main.postDelayed(applyKeySeek, 600)
        }
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }

    // ---------------------------------------------------------------- tabs

    private fun onTab(tab: Int) {
        closePicker(restoreFocus = false)
        when (tab) {
            TAB_LIVE -> {
                closeMore()
                if (browser.visibility == View.VISIBLE) closeBrowser()
                if (!portrait) showPanel()
            }
            TAB_MOVIES -> { closeMore(resume = false); openBrowser(false) }
            TAB_SERIES -> { closeMore(resume = false); openBrowser(true) }
            TAB_MORE -> openMore()
        }
    }

    private fun markTabs(tabs: List<TextView>, active: Int) {
        tabs.forEachIndexed { i, t ->
            t.setTextColor(if (i == active) ACCENT else Color.WHITE)
            t.background = focusBg(10, if (i == active) (if (GLASS) 0x29FFFFFF else 0x33FFFFFF) else Color.TRANSPARENT)
        }
    }

    // ---------------------------------------------------------------- "Más canales" (phones)
    // The provider's whole live list, grouped by its own categories. Nothing of it is downloaded
    // when the app opens: the categories load when this screen opens, and each category's
    // channels only when it is tapped.

    private lateinit var more: LinearLayout
    private lateinit var moreTitle: TextView
    private lateinit var moreSearch: EditText
    private lateinit var moreMsg: TextView
    private lateinit var moreList: ListView
    private var moreCats: List<Category> = emptyList()
    private var moreCat: Category? = null
    private var moreStreams: List<LiveStream> = emptyList()
    private val moreCache = HashMap<String, List<LiveStream>>()
    private var moreRows: List<Any> = emptyList()
    private var moreLoading = 0
    /** Every live channel, downloaded only the first time a channel name is searched. */
    private var moreAll: List<LiveStream>? = null
    private var moreAllLoading = false
    private var adultCatIds: Set<String> = emptySet()
    private val adultCategory = Regex("xxx|adult[oa]s|\\+18|18\\+|for adults|porn", RegexOption.IGNORE_CASE)

    private fun buildMore() {
        more = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            isClickable = true
            visibility = View.GONE
            if (isTv) setPadding(dp(56), dp(24), dp(56), dp(12)) else setPadding(dp(16), dp(6), dp(16), 0)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = text(24f, bold = true).apply {
            text = "‹"
            gravity = Gravity.CENTER
            background = focusBg()
            isClickable = true
            setOnClickListener { moreBack() }
        }
        head.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        moreTitle = text(18f, bold = true).apply { setPadding(dp(6), 0, dp(6), 0) }
        head.addView(moreTitle, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(iconButton(R.drawable.ic_search) {
            if (moreSearch.visibility == View.VISIBLE) {
                moreSearch.setText("")
                moreSearch.visibility = View.GONE
                hideKeyboard()
            } else {
                moreSearch.visibility = View.VISIBLE
                moreSearch.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .showSoftInput(moreSearch, 0)
            }
        }.apply { setPadding(dp(7), dp(7), dp(7), dp(7)) }, LinearLayout.LayoutParams(dp(38), dp(38)))
        more.addView(head, LinearLayout.LayoutParams(-1, dp(48)))
        moreSearch = searchBox("Buscar canal").apply {
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) { refreshMoreRows() }
            })
        }
        more.addView(moreSearch, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        moreMsg = text(15f, 0xB3FFFFFF.toInt()).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(24))
            visibility = View.GONE
        }
        more.addView(moreMsg, LinearLayout.LayoutParams(-1, -2))
        moreList = ListView(this).apply {
            divider = android.graphics.drawable.ColorDrawable(0x1AFFFFFF)
            dividerHeight = 1
            selector = android.graphics.drawable.ColorDrawable(0x22FFFFFF)
            adapter = moreAdapter
            setOnItemClickListener { _, _, pos, _ ->
                when (val row = moreRows.getOrNull(pos)) {
                    is Category -> openMoreCategory(row)
                    is LiveStream -> if (!isTv) playExtra(row) else {
                        // TV (remote control): watch it or add it from a menu
                        val inList = isFavoriteStream(row.id)
                        showPicker(row.name, listOf("Ver ahora", if (inList) "Ya está en tus canales" else "Agregar a mis canales…"), -1) { a ->
                            if (a == 0) playExtra(row) else if (!inList) main.post { addFavoriteFlow(row) }
                        }
                    }
                }
            }
        }
        more.addView(moreList, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(more, FrameLayout.LayoutParams(-1, -1))
    }

    private val moreAdapter = object : BaseAdapter() {
        override fun getCount() = moreRows.size
        override fun getItem(position: Int) = moreRows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (moreRows[position] is LiveStream) 1 else 0
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = moreRows[position]
            if (row is LiveStream) {
                val v = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    addView(ImageView(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = logoTile()
                        setPadding(dp(6), dp(4), dp(6), dp(4))
                    }, LinearLayout.LayoutParams(dp(76), dp(44)))
                    addView(text(16f).apply { setPadding(dp(14), 0, 0, 0); maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text(14f, bold = true).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        background = box(0x3DFFFFFF, 16)
                        isFocusable = false
                    }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
                }
                val logo = v.getChildAt(0) as ImageView
                logo.setImageDrawable(null)
                if (row.icon.isNotEmpty()) logos.load(row.icon, logo)
                (v.getChildAt(1) as TextView).text = row.name
                val add = v.getChildAt(2) as TextView
                if (isFavoriteStream(row.id)) {
                    add.text = "✓"
                    add.setOnClickListener(null)
                    add.isClickable = false
                } else {
                    add.text = "＋ Agregar"
                    if (isTv) { add.setOnClickListener(null); add.isClickable = false }
                    else add.setOnClickListener { addFavoriteFlow(row) }
                }
                return v
            }
            val c = row as Category
            val t = (convertView as? TextView) ?: text(16f).apply { setPadding(dp(8), dp(16), dp(8), dp(16)) }
            t.text = c.name
            return t
        }
    }

    private fun openMore() {
        if (xtream() == null) { showAccount(null); return }
        if (isTv) { hidePanel(); hideInfo.run() }
        if (::portraitTabViews.isInitialized) markTabs(portraitTabViews, TAB_MORE)
        if (::browserTabs.isInitialized) markTabs(browserTabs, TAB_MORE)
        // below the tabs when upright (they stay usable), full screen when sideways
        (more.layoutParams as FrameLayout.LayoutParams).topMargin =
            if (portrait && portraitTabs.visibility == View.VISIBLE) portraitTabs.height else 0
        more.requestLayout()
        // the channel stops while browsing the list (it comes back on leaving)
        if (more.visibility != View.VISIBLE && castingTo == null && vod == null) stopPlayback()
        more.visibility = View.VISIBLE
        more.alpha = 0f
        more.animate().alpha(1f).setDuration(180).start()
        if (moreCat == null) showMoreCategories() else refreshMoreRows()
        if (isTv) main.post { moreList.requestFocus() }
    }

    private fun closeMore(resume: Boolean = true) {
        if (!::more.isInitialized || more.visibility != View.VISIBLE) return
        hideKeyboard()
        more.visibility = View.GONE
        if (resume && castingTo == null && vod == null && browser.visibility != View.VISIBLE && channels.isNotEmpty()) {
            shutter.visibility = View.VISIBLE
            play(current)
        }
        if (::portraitTabViews.isInitialized) markTabs(portraitTabViews, if (browser.visibility == View.VISIBLE) (if (browserSeries) TAB_SERIES else TAB_MOVIES) else TAB_LIVE)
        if (::browserTabs.isInitialized) markTabs(browserTabs, if (browserSeries) TAB_SERIES else TAB_MOVIES)
        if (isTv) {
            if (browser.visibility == View.VISIBLE) grid.requestFocus() else root.requestFocus()
        }
    }

    private fun moreBack() {
        when {
            moreSearch.visibility == View.VISIBLE && moreSearch.text.isNotEmpty() -> { moreSearch.setText(""); moreSearch.visibility = View.GONE; hideKeyboard() }
            moreCat != null -> { moreCat = null; moreSearch.setText(""); showMoreCategories() }
            else -> closeMore()
        }
    }

    private fun moreMessage(text: String?) {
        moreMsg.text = text.orEmpty()
        moreMsg.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun refreshMoreRows() {
        val q = Search.normalize(moreSearch.text.toString().trim())
        moreRows = when {
            moreCat != null -> moreStreams.filter { q.isEmpty() || it.searchKey.contains(q) }
            q.isEmpty() -> { if (moreCats.isNotEmpty()) moreMessage(null); moreCats }
            else -> {
                // searching from the categories: look through every channel of the provider
                val all = moreAll
                if (all == null) { loadAllLive(); moreMessage("Buscando en todos los canales…"); emptyList() }
                else {
                    val hits = all.filter { it.categoryId !in adultCatIds && it.searchKey.contains(q) }.take(300)
                    moreMessage(if (hits.isEmpty()) "Ningún canal se llama así." else null)
                    hits
                }
            }
        }
        moreAdapter.notifyDataSetChanged()
    }

    private fun loadAllLive() {
        if (moreAllLoading) return
        val acc = xtream() ?: return
        moreAllLoading = true
        io.execute {
            val result = runCatching { Xtream.liveStreams(acc, null) }
            main.post {
                moreAllLoading = false
                result.onSuccess { moreAll = it; if (moreCat == null) refreshMoreRows() }
                    .onFailure { if (moreCat == null) moreMessage("No se pudo buscar: ${it.message ?: "sin conexión"}") }
            }
        }
    }

    private fun showMoreCategories() {
        moreTitle.text = "Más canales"
        moreStreams = emptyList()
        if (moreCats.isNotEmpty()) { moreMessage(null); refreshMoreRows(); moreList.setSelection(0); return }
        val acc = xtream() ?: return
        moreRows = emptyList(); moreAdapter.notifyDataSetChanged()
        moreMessage("Cargando categorías…")
        val ticket = ++moreLoading
        io.execute {
            val result = runCatching {
                val all = Xtream.liveCategories(acc)
                adultCatIds = all.filter { adultCategory.containsMatchIn(it.name) }.map { it.id }.toSet()
                all.filter { !adultCategory.containsMatchIn(it.name) }
            }
            main.post {
                if (ticket != moreLoading || moreCat != null) return@post
                result.onSuccess { moreCats = it; if (it.isEmpty()) moreMessage("El servidor no tiene categorías de canales.") else moreMessage(null); refreshMoreRows() }
                    .onFailure { moreMessage("No se pudo cargar: ${it.message ?: "sin conexión"}") }
            }
        }
    }

    private fun openMoreCategory(cat: Category) {
        val acc = xtream() ?: return
        moreCat = cat
        moreTitle.text = cat.name
        moreSearch.setText("")
        moreSearch.visibility = View.GONE
        hideKeyboard()
        moreCache[cat.id]?.let { moreStreams = it; moreMessage(if (it.isEmpty()) "Esta categoría no tiene canales." else null); refreshMoreRows(); moreList.setSelection(0); return }
        moreStreams = emptyList(); refreshMoreRows()
        moreMessage("Cargando canales…")
        val ticket = ++moreLoading
        io.execute {
            val result = runCatching { Xtream.liveStreams(acc, cat.id) }
            main.post {
                if (ticket != moreLoading || moreCat != cat) return@post
                result.onSuccess {
                    moreCache[cat.id] = it
                    moreStreams = it
                    moreMessage(if (it.isEmpty()) "Esta categoría no tiene canales." else null)
                    refreshMoreRows()
                    moreList.setSelection(0)
                }.onFailure { moreMessage("No se pudo cargar: ${it.message ?: "sin conexión"}") }
            }
        }
    }

    /** Plays a channel of the full list: it joins the end of the channel list for now (not saved). */
    private fun playExtra(s: LiveStream) {
        val acc = xtream() ?: return
        val base = channels.filter { !it.extra }
        val ch = Channel(
            number = (base.maxOfOrNull { it.number } ?: 0) + 1,
            name = s.name,
            tvgId = "",
            logo = s.icon,
            url = acc.liveUrl(s.id, "ts"),
            extra = true,
        )
        extraStreams[ch.url] = s
        setChannels(base + ch)
        closeMore(resume = false)
        if (browser.visibility == View.VISIBLE) {
            hideKeyboard()
            browser.visibility = View.GONE
            if (portrait) updateStatusBar()
            main.post { updatePipParams() }
            if (::portraitTabViews.isInitialized) markTabs(portraitTabViews, TAB_LIVE)
        }
        root.requestFocus()
        current = channels.size - 1
        shutter.visibility = View.VISIBLE
        // upright: the usual "guide folded" look (picture, buttons and the channel card at the bottom)
        if (portrait) { stopGuideAnim(); commitGuide(open = false) }
        play(current)
    }


    // ---------------------------------------------------------------- "Mis canales" (phones)
    // The channel list lives in the app and in the Google account (no M3U list): each channel keeps
    // the server's channel numbers of its options and where its guide comes from. A new account
    // starts with the default list. Android TV keeps its M3U list for now.

    private var favDoc: FavDoc? = null
    private val guideEngine by lazy { GuideEngine(filesDir).apply { if (isTv) retryEveryMs = 60 * 60_000L } }
    @Volatile private var guideBuilding = false
    private var guideAgain = false
    private var onboardingPending = false

    private fun favorites(ch: Channel): Favorite? = favDoc?.channels?.firstOrNull { it.key == ch.tvgId }

    /** Streams of the channels opened from "Más canales" (to add them with the star). */
    private val extraStreams = HashMap<String, LiveStream>()

    /** The star of the buttons: adds the channel being watched to "Mis canales" or takes it out. */
    private fun toggleFavoriteCurrent() {
        val ch = channels.getOrNull(current) ?: return
        if (ch.extra) {
            val s = extraStreams[ch.url]
                ?: LiveStream(ch.url.substringAfterLast('/').substringBefore('.'), ch.name, ch.logo, "")
            addFavoriteFlow(s)
            return
        }
        val f = favorites(ch) ?: return
        showPicker("¿Quitar ${f.name} de tus canales?", listOf("Quitar", "Cancelar"), -1) { c ->
            if (c != 0) return@showPicker
            // keeps playing (as a channel opened from "Más canales") until another one is chosen
            val keep = ch.copy(extra = true)
            extraStreams[keep.url] = LiveStream(keep.url.substringAfterLast('/').substringBefore('.'), ch.name, ch.logo,
                f.epg.firstOrNull { it.src == "srv" }?.id.orEmpty())
            setChannels(channels + keep)
            current = channels.size - 1
            updateFavorites { l -> l.filter { it.key != f.key } }
            Toast.makeText(this, "${f.name} quitado de tus canales.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isFavoriteStream(id: String) = favDoc?.channels?.any { f -> f.options.any { it.stream == id } } == true

    /** Phones: first start (Google account / server login) or straight to "Mis canales". */
    private fun startPhone() {
        // before "Mis canales" the server login could come inside the M3U list: keep it on its own
        val cached = File(filesDir, "list.m3u")
        if (cached.exists() && prefs.getString("xt_server", "").isNullOrEmpty()) {
            XtreamAccount.fromPlaylist(cached.readText())?.takeIf { it.valid }?.let { a ->
                prefs.edit().putString("xt_server", a.base).putString("xt_user", a.user).putString("xt_pass", a.pass).apply()
            }
        }
        playlistAccount = null
        if (xtream() == null) {
            if (!prefs.getBoolean("onboarded", false)) showOnboarding()
            else { onboardingPending = true; showAccount("Escribe los datos de tu servicio de TV (servidor, usuario y clave).") }
            return
        }
        prefs.edit().putBoolean("onboarded", true).apply()
        val doc = Favorites.load(prefs)
        if (doc != null) { applyFavorites(doc, startPlaying = true); return }
        showStatus("Cargando canales…")
        io.execute {
            val t = Favorites.fetchTemplate()
            main.post {
                if (t == null) { showStatus("No se pudo cargar la lista de canales. Revisa la conexión."); return@post }
                hideStatus()
                cloud.markChanged()
                applyFavorites(Favorites.save(prefs, t), startPlaying = true)
            }
        }
    }

    private fun showOnboarding() {
        onboardingPending = true
        showPicker("TVOD\nInicia sesión con Google para tener tus canales, lo que estás viendo y Ver más tarde iguales en todos tus equipos.\nAl iniciar sesión aceptas la política de privacidad.",
            listOf("Iniciar sesión con Google", "Continuar sin cuenta", "Ver política de privacidad"), -1) { pick ->
            if (pick == 2) {
                main.post { showPrivacy() }
                main.postDelayed({ if (onboardingPending && pickerLayer.visibility != View.VISIBLE) showOnboarding() }, 400)
                return@showPicker
            }
            if (pick == 1) { showAccount("Escribe los datos de tu servicio de TV (servidor, usuario y clave)."); return@showPicker }
            cloud.signIn(this) { error ->
                when {
                    error != null -> { Toast.makeText(this, error, Toast.LENGTH_LONG).show(); main.post { showOnboarding() } }
                    cloud.signedIn -> {
                        // the account already has the server's login (from another device, or prepared
                        // by the administrator)? straight in. The first sync takes a few seconds.
                        showStatus("Revisando tu cuenta…")
                        var waited = 0
                        val check = object : Runnable {
                            override fun run() {
                                if (xtream() != null) { hideStatus(); finishOnboarding(); return }
                                waited += 500
                                if (waited < 10_000) { main.postDelayed(this, 500); return }
                                hideStatus()
                                showAccount("Escribe los datos de tu servicio de TV. Se guardan en tu cuenta para tus otros equipos.")
                            }
                        }
                        main.postDelayed(check, 500)
                    }
                    else -> main.post { showOnboarding() }
                }
            }
        }
    }

    private fun finishOnboarding() {
        onboardingPending = false
        prefs.edit().putBoolean("onboarded", true).apply()
        cloud.markChanged()
        cloud.startWatching()
        startPhone()
    }

    /** The player's channels from "Mis canales" (+ a channel opened from "Más canales", for now). */
    /**
     * One-time list corrections (the saved list is the person's own, so the default list's fixes
     * don't reach it): truTV's option 1 is really Adult Swim, so it moves there as its option 1,
     * with Adult Swim's logo and guide. Done once per device; the result syncs to the others.
     */
    private fun fixedList(doc: FavDoc): FavDoc? {
        fixedOrder(doc)?.let { return it }
        if (prefs.getBoolean("fix_adultswim_13531", false)) return null
        val tru = doc.channels.firstOrNull { it.key == "trutv" || it.name.equals("truTV", true) } ?: return null
        val adult = doc.channels.firstOrNull { it.key == "adultswim" || it.name.equals("Adult Swim", true) } ?: return null
        prefs.edit().putBoolean("fix_adultswim_13531", true).apply()
        val move = tru.options.firstOrNull { it.stream == "13531" } ?: return null
        if (adult.options.any { it.stream == "13531" }) return null
        fun relabel(l: List<FavOption>) = l.mapIndexed { i, o -> if (o.label.matches(Regex("Opción \\d+"))) o.copy(label = "Opción ${i + 1}") else o }
        val newTru = tru.copy(options = relabel(tru.options.filter { it.stream != "13531" }))
        val newAdult = adult.copy(options = relabel(listOf(move) + adult.options))
        return doc.copy(channels = doc.channels.mapNotNull {
            when (it) {
                tru -> newTru.takeIf { t -> t.options.isNotEmpty() }
                adult -> newAdult
                else -> it
            }
        })
    }

    /** Adult Swim's real signal (848762) goes first; the one that came from truTV becomes option 2. */
    private fun fixedOrder(doc: FavDoc): FavDoc? {
        if (prefs.getBoolean("fix_adultswim_order", false)) return null
        val adult = doc.channels.firstOrNull { it.key == "adultswim" || it.name.equals("Adult Swim", true) } ?: return null
        // wait until the move from truTV has happened (here or on another device)
        if (adult.options.none { it.stream == "13531" }) return null
        prefs.edit().putBoolean("fix_adultswim_order", true).apply()
        val real = adult.options.firstOrNull { it.stream == "848762" } ?: return null
        if (adult.options.first() == real) return null
        val l = listOf(real) + adult.options.filter { it != real }
        val relabeled = l.mapIndexed { i, o -> if (o.label.matches(Regex("Opción \\d+"))) o.copy(label = "Opción ${i + 1}") else o }
        return doc.copy(channels = doc.channels.map { if (it == adult) adult.copy(options = relabeled) else it })
    }

    private fun applyFavorites(doc: FavDoc, startPlaying: Boolean) {
        fixedList(doc)?.let { fixed ->
            val saved = Favorites.save(prefs, fixed)
            cloud.markChanged()
            return applyFavorites(saved, startPlaying)
        }
        val acc = xtream() ?: return
        val guideChanged = favDoc?.let { old -> old.channels.map { it.key to it.epg } != doc.channels.map { it.key to it.epg } } ?: false
        favDoc = doc
        if (guideChanged) {
            main.post { refreshGuide(false) }
            // TV takes the guide from the phone/Mac: give it time to rebuild and upload it
            if (isTv) { main.postDelayed({ refreshGuide(false) }, 90_000); main.postDelayed({ refreshGuide(false) }, 300_000) }
        }
        val extra = channels.filter { it.extra }
        val list = Favorites.channels(doc, acc)
        val playing = channels.getOrNull(current)
        setChannels(list + extra.mapIndexed { i, c -> c.copy(number = list.size + i + 1) })
        if (startPlaying) {
            if (vod == null && browser.visibility != View.VISIBLE) play(startIndex()) else current = startIndex()
        } else if (playing != null) {
            (channels.indexOfFirst { it.name == playing.name }.takeIf { it >= 0 }
                ?: channels.indexOfFirst { it.url == playing.url }.takeIf { it >= 0 })?.let { current = it }
        }
        updateFavButton()
    }

    /** The guide uploaded by another device, if it is recent (built less than 20 h ago and still covering the next hours). */
    private fun cloudGuide(): Map<String, List<Program>>? {
        val g = cloud.fetchGuide() ?: return null
        val made = g.optLong("made") * 1000
        val now = System.currentTimeMillis()
        if (made <= 0 || now - made > 20 * 3600_000L) return null
        val chs = g.optJSONObject("channels") ?: return null
        val map = HashMap<String, List<Program>>()
        chs.keys().forEach { k ->
            val a = chs.optJSONArray(k) ?: return@forEach
            val list = (0 until a.length()).mapNotNull { i ->
                val p = a.optJSONArray(i) ?: return@mapNotNull null
                Program(p.optLong(0) * 1000, p.optLong(1) * 1000, p.optString(2), "")
            }
            if (list.isNotEmpty()) map[k] = list
        }
        if (map.isEmpty() || map.values.none { l -> l.any { it.stop > now + 3 * 3600_000L } }) return null
        cloudGuideUsed = true
        return map
    }
    @Volatile private var cloudGuideUsed = false

    private fun updateFavorites(change: (List<Favorite>) -> List<Favorite>) {
        val doc = favDoc ?: return
        val saved = Favorites.save(prefs, doc.copy(channels = change(doc.channels)))
        cloud.markChanged()
        applyFavorites(saved, startPlaying = false)
    }

    private fun updateDoc(change: (FavDoc) -> FavDoc) {
        val doc = favDoc ?: return
        val saved = Favorites.save(prefs, change(doc))
        cloud.markChanged()
        applyFavorites(saved, startPlaying = false)
    }

    /** The Roku shows a code; typing it here gives that Roku this account's channels, login and guide. */
    private fun linkRoku() {
        if (!cloud.signedIn) {
            Toast.makeText(this, "Primero inicia sesión con Google (Configuración > Cuenta de Google).", Toast.LENGTH_LONG).show()
            return
        }
        askText("Código que muestra el Roku", "", "Por ejemplo: K7P2-M9QX") { code ->
            val clean = code.uppercase().filter { it.isLetterOrDigit() }
            if (clean.length != 8) {
                Toast.makeText(this, "El código tiene 8 letras y números.", Toast.LENGTH_LONG).show()
                return@askText
            }
            cloud.markChanged()   // the Roku reads what is in the cloud: send this device's channels now
            cloud.linkRoku(clean) { msg -> main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
        }
    }

    private fun resetToDefault() {
        io.execute {
            val t = Favorites.fetchTemplate()
            main.post {
                if (t == null) { Toast.makeText(this, "No se pudo descargar la lista predeterminada.", Toast.LENGTH_LONG).show(); return@post }
                val keep = favDoc
                val saved = Favorites.save(prefs, t.copy(sources = keep?.sources ?: emptyMap(), sourceNames = keep?.sourceNames ?: emptyMap()))
                cloud.markChanged()
                applyFavorites(saved, startPlaying = true)
                Toast.makeText(this, "Lista predeterminada restaurada.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Text box in a dark dialog. */
    private fun askText(title: String, initial: String, hint: String, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            this.hint = hint
            setSingleLine()
            setSelection(text.length)
        }
        val wrap = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setView(wrap)
            .setPositiveButton("Aceptar") { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    /** Adds a channel of "Más canales" to "Mis canales", with the other signals of it the user picks. */
    private fun addFavoriteFlow(s: LiveStream) {
        val go = {
            val base = Favorites.baseName(s.name)
            val others = (moreAll ?: moreStreams).filter { it.id != s.id && base.isNotEmpty() && Favorites.baseName(it.name) == base }
            val list = listOf(s) + others
            val checked = BooleanArray(list.size) { it == 0 }
            android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Opciones del canal (marca las señales que quieres)")
                .setMultiChoiceItems(list.map { it.name + if (it.id == s.id) "  (elegido)" else "" }.toTypedArray(), checked) { _, i, v -> checked[i] = v }
                .setPositiveButton("Siguiente") { _, _ ->
                    val picked = list.filterIndexed { i, _ -> checked[i] }.ifEmpty { listOf(s) }
                    askText("Nombre del canal", s.name.substringAfter("|").trim(), "Nombre") { name ->
                        addFavorite(s, picked, name.ifEmpty { s.name })
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        if (moreAll != null) go() else {
            Toast.makeText(this, "Buscando otras señales del mismo canal…", Toast.LENGTH_SHORT).show()
            loadAllLiveThen { go() }
        }
    }

    private fun addFavorite(s: LiveStream, picked: List<LiveStream>, name: String) {
        val doc = favDoc ?: return
        var key = "x" + s.id
        while (doc.channels.any { it.key == key }) key += "b"
        val fav = Favorite(key, name, s.icon, picked.mapIndexed { i, o -> FavOption("Opción ${i + 1}", o.id) },
            if (s.epgId.isEmpty()) emptyList() else listOf(FavEpg("srv", s.epgId, 0)))
        // a channel opened from "Más canales" that is now in the list: drop the temporary copy
        setChannels(channels.filter { !(it.extra && it.name == s.name) })
        updateFavorites { it + fav }
        refreshMoreRows()
        Toast.makeText(this, "$name agregado a tus canales.", Toast.LENGTH_SHORT).show()
        // no guide in the server for it: look for the same name in the built-in sources
        val acc = xtream()
        io.execute {
            val m = try { guideEngine.autoMatch(name, favDoc, acc) } catch (e: Exception) { null } ?: return@execute
            main.post { updateFavorites { l -> l.map { if (it.key == key && m !in it.epg) it.copy(epg = it.epg + m) else it } } }
        }
    }

    private fun loadAllLiveThen(then: () -> Unit) {
        val acc = xtream() ?: return
        io.execute {
            val r = runCatching { Xtream.liveStreams(acc, null) }
            main.post {
                r.onSuccess { moreAll = it.filter { s -> s.categoryId !in adultCatIds }; then() }
                    .onFailure { Toast.makeText(this, "No se pudo cargar la lista del servidor.", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun streamName(id: String) = moreAll?.firstOrNull { it.id == id }?.name ?: "Señal $id"

    /** Edit one of "Mis canales": name, options, guide, order, remove. */
    private fun openChannelEditor(key: String) {
        val f = favDoc?.channels?.firstOrNull { it.key == key } ?: return
        if (moreAll == null) loadAllLiveThen { }
        val guideText = f.epg.firstOrNull()?.let { "${Favorites.sourceName(it.src, favDoc)} · ${it.id}" } ?: "sin guía"
        showPicker("Editar: ${f.name}", listOf(
            "Nombre:  ${f.name}",
            "Opciones (${f.options.size})",
            "Agregar otra señal…",
            "Guía:  $guideText",
            "Buscar programación…",
            "Subir en la lista",
            "Bajar en la lista",
            "Quitar de mis canales",
        ), -1) { pick ->
            when (pick) {
                0 -> askText("Nombre del canal", f.name, "Nombre") { n ->
                    if (n.isNotEmpty()) updateFavorites { l -> l.map { if (it.key == key) it.copy(name = n) else it } }
                    main.post { openChannelEditor(key) }
                }
                1 -> main.post { editOptions(key) }
                2 -> askText("Agregar señal", f.name, "Nombre de la señal en el servidor") { q -> pickStream(key, q) }
                3 -> main.post { editGuide(key) }
                4 -> askText("Buscar programación", f.name, "Nombre del canal en la guía") { q -> searchGuide(key, q) }
                5, 6 -> {
                    updateFavorites { l ->
                        val i = l.indexOfFirst { it.key == key }
                        val j = (i + if (pick == 5) -1 else 1).coerceIn(0, l.size - 1)
                        if (i < 0 || i == j) l else l.toMutableList().apply { add(j, removeAt(i)) }
                    }
                    main.post { openChannelEditor(key) }
                }
                7 -> showPicker("¿Quitar ${f.name} de tus canales?", listOf("Quitar", "Cancelar"), -1) { c ->
                    if (c == 0) updateFavorites { l -> l.filter { it.key != key } }
                }
            }
        }
    }

    private fun editOptions(key: String) {
        val f = favDoc?.channels?.firstOrNull { it.key == key } ?: return
        showPicker("Opciones de ${f.name}", f.options.mapIndexed { i, o -> "Opción ${i + 1}:  ${streamName(o.stream)}" }, -1) { i ->
            showPicker("Opción ${i + 1}", listOf("Subir", "Bajar", "Quitar"), -1) { a ->
                updateFavorites { l -> l.map { c ->
                    if (c.key != key) c else {
                        val o = c.options.toMutableList()
                        when (a) {
                            0 -> if (i > 0) o.add(i - 1, o.removeAt(i))
                            1 -> if (i < o.size - 1) o.add(i + 1, o.removeAt(i))
                            2 -> if (o.size > 1) o.removeAt(i)
                        }
                        c.copy(options = o)
                    }
                } }
                main.post { editOptions(key) }
            }
        }
    }

    private fun pickStream(key: String, query: String) {
        val go = {
            val q = Search.normalize(query)
            val hits = (moreAll ?: emptyList()).filter { it.searchKey.contains(q) }.take(60)
            if (hits.isEmpty()) Toast.makeText(this, "No se encontró en el servidor.", Toast.LENGTH_SHORT).show()
            else showPicker("Agregar como opción", hits.map { it.name }, -1) { i ->
                updateFavorites { l -> l.map { if (it.key == key) it.copy(options = it.options + FavOption("", hits[i].id)) else it } }
                main.post { editOptions(key) }
            }
        }
        if (moreAll != null) go() else loadAllLiveThen { go() }
    }

    private fun editGuide(key: String) {
        val f = favDoc?.channels?.firstOrNull { it.key == key } ?: return
        if (f.epg.isEmpty()) { askText("Buscar programación", f.name, "Nombre del canal en la guía") { q -> searchGuide(key, q) }; return }
        showPicker("Guía de ${f.name}\nSe usa la primera que tenga programación.",
            f.epg.map { "${Favorites.sourceName(it.src, favDoc)} · ${it.id}" + if (it.offset != 0) "  (${if (it.offset > 0) "+" else ""}${it.offset} min)" else "" }, -1) { i ->
            showPicker(f.epg[i].id, listOf("Usar primero", "Atrasar 30 min", "Adelantar 30 min", "Quitar"), -1) { a ->
                updateFavorites { l -> l.map { c ->
                    if (c.key != key) c else {
                        val e = c.epg.toMutableList()
                        when (a) {
                            0 -> e.add(0, e.removeAt(i))
                            1 -> e[i] = e[i].copy(offset = e[i].offset + 30)
                            2 -> e[i] = e[i].copy(offset = e[i].offset - 30)
                            3 -> e.removeAt(i)
                        }
                        c.copy(epg = e)
                    }
                } }
                refreshGuide(false)
                main.post { editGuide(key) }
            }
        }
    }

    private fun searchGuide(key: String, query: String) {
        if (query.isBlank()) return
        val doc = favDoc
        val acc = xtream()
        showStatus("Buscando programación…")
        io.execute {
            val hits = try { guideEngine.search(query, doc, acc) { m -> main.post { showStatus(m) } } } catch (e: Exception) { emptyList() }
            main.post {
                hideStatus()
                if (hits.isEmpty()) { Toast.makeText(this, "No se encontró en las fuentes de guía.", Toast.LENGTH_LONG).show(); return@post }
                showPicker("Elige la programación", hits.map { "${it.name}  ·  ${Favorites.sourceName(it.src, favDoc)}" }, -1) { i ->
                    val e = FavEpg(hits[i].src, hits[i].id, 0)
                    updateFavorites { l -> l.map { if (it.key == key) it.copy(epg = listOf(e) + it.epg.filter { x -> x.src != e.src || x.id != e.id }) else it } }
                    refreshGuide(false)
                    Toast.makeText(this, "Guía asignada.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openGuideSources() {
        val list = Favorites.sources(favDoc, xtream())
        showPicker("Fuentes de guía", list.map { s -> s.name + if (Favorites.builtin.any { it.key == s.key }) "  (incluida)" else "" } +
                "＋ Agregar una fuente…" + "↻ Actualizar la guía ahora" + "Ver qué pasó en la última actualización", -1) { i ->
            if (i == list.size + 1) {
                Toast.makeText(this, "Actualizando la guía… puede tardar unos minutos.", Toast.LENGTH_LONG).show()
                refreshGuide(true)
                return@showPicker
            }
            if (i == list.size + 2) {
                val text = guideEngine.logText().ifEmpty { "Todavía no hay registro: la guía no se ha actualizado desde que se abrió la app." }
                main.post { showPicker("Última actualización de la guía", text.lines().reversed(), -1) { } }
                return@showPicker
            }
            if (i == list.size) {
                askText("Dirección de la guía (XMLTV, .xml o .xml.gz)", "https://", "https://…") { url ->
                    if (!url.startsWith("http") || url.length < 12) return@askText
                    askText("Nombre de la fuente", "", "Por ejemplo: México") { name ->
                        val k = "u" + System.currentTimeMillis() / 1000
                        updateDoc { it.copy(sources = it.sources + (k to url), sourceNames = it.sourceNames + (k to name.ifEmpty { url })) }
                        main.post { openGuideSources() }
                    }
                }
            } else {
                val s = list[i]
                if (Favorites.builtin.none { it.key == s.key }) showPicker(s.name, listOf("Quitar esta fuente", "Cancelar"), -1) { c ->
                    if (c == 0) updateDoc { it.copy(sources = it.sources - s.key, sourceNames = it.sourceNames - s.key) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- movies & series browser

    private fun openBrowser(series: Boolean) {
        main.post { updatePipParams() }
        cloud.refresh()
        if (xtream() == null) {
            pendingSeries = series
            showAccount(null)
            return
        }
        hideKeyboard()
        panel.visibility = View.GONE
        hideInfo.run()
        stopPlayback()
        val switching = browserSeries != series || browser.visibility != View.VISIBLE
        if (browserSeries != series) {
            browserSeries = series
            closeSeriesView()
            closeSearch(restore = false)
            items = emptyList()
            rowAdapter.notifyDataSetChanged()
            cats = categoryCache[series].orEmpty()
        }
        markTabs(browserTabs, if (series) TAB_SERIES else TAB_MOVIES)
        if (browser.visibility != View.VISIBLE) {
            browser.alpha = 0f
            browser.visibility = View.VISIBLE
            if (portrait) { main.removeCallbacks(hideInfo); updateStatusBar() }
            browser.animate().alpha(1f).setDuration(220).start()
        } else if (switching) {
            grid.alpha = 0f
            grid.animate().alpha(1f).setDuration(220).start()
        }
        refreshContinue()
        if (cats.isEmpty()) {
            loadCategories()
        } else {
            buildChips()
            if (items.isEmpty()) selectCategory(selectedCat[series] ?: defaultCategory())
        }
        listToTop()
        grid.post {
            listToTop()
            val first = if (continueBox.visibility == View.VISIBLE) continueRow.getChildAt(0) else chips.firstOrNull()
            (first ?: grid).requestFocus()
            grid.post { listToTop() }
            grid.postDelayed({ listToTop() }, 250)
        }
    }

    /**
     * Back to the very top of the catalog ("Seguir viendo") by scrolling only. With the remote,
     * "selecting" row 0 was turned into selecting the first row of posters (the header rows can't
     * be selected), so the catalog opened past "Seguir viendo".
     */
    private fun listToTop() {
        if (grid.childCount == 0) return
        var guard = 0
        while (guard++ < 60) {
            val top = grid.getChildAt(0)?.top ?: 0
            if (grid.firstVisiblePosition == 0 && top >= 0) break
            grid.scrollListBy(if (grid.firstVisiblePosition == 0) top else -(grid.height.coerceAtLeast(1) - 1))
        }
    }

    /** Show the catalog from its first line ("Seguir viendo" or the categories). */
    private fun scrollCatalogTop() {
        listToTop()
        // The list scrolls the focused poster into view *after* this focus callback, which pushed
        // the "Seguir viendo" line under the tabs: snap again once that scroll is done.
        // (scrolled, not "selected": selecting the header row handed the focus back to the first
        // row of posters, which made the catalog flicker and refuse to go up)
        grid.post { listToTop() }
    }

    private fun closeBrowser() {
        hideKeyboard()
        browser.visibility = View.GONE
        main.post { updatePipParams() }
        if (portrait) updateStatusBar()
        root.requestFocus()
        shutter.visibility = View.VISIBLE
        if (channels.isNotEmpty()) play(current)
    }

    private fun gridStatus(text: String?) {
        browserMessage.text = text.orEmpty()
        browserMessage.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** Tile and poster size: 6 columns across the width, vertical 2:3 posters. */
    private fun measureTiles() {
        val width = (if (grid.width > 0) grid.width else root.width - dp(48)).coerceAtLeast(dp(300))
        tileW = width / gridColumns
        posterH = (tileW - dp(14)) * 3 / 2
    }

    private fun defaultCategory(): Category? {
        val list = visibleCats
        if (list.isEmpty()) return null
        fun key(c: Category) = Search.normalize(c.name).trim()
        return if (browserSeries) {
            list.firstOrNull { key(it) == "hbo" } ?: list.firstOrNull { key(it).contains("hbo") } ?: list.first()
        } else {
            list.firstOrNull { key(it) == "estrenos" }
                ?: list.firstOrNull { key(it).contains("estreno") && !key(it).contains("cam") }
                ?: list.first()
        }
    }

    private fun loadCategories(then: (() -> Unit)? = null) {
        val acc = xtream() ?: return
        val series = browserSeries
        categoryCache[series]?.let {
            cats = it
            buildChips()
            then?.invoke()
            return
        }
        val token = ++loadToken
        gridStatus("Cargando categorías…")
        io.execute {
            val result = runCatching { Xtream.categories(acc, series) }
            main.post {
                if (token != loadToken || series != browserSeries) return@post
                result.onSuccess {
                    categoryCache[series] = it
                    hideAdultByDefault(series, it)
                    cats = it
                    buildChips()
                    if (then != null) then() else selectCategory(selectedCat[series] ?: defaultCategory())
                }.onFailure {
                    gridStatus("No se pudo cargar: ${it.message}")
                }
            }
        }
    }

    /**
     * The first time the categories arrive, the adult ones (the service's last two, plus any whose
     * name says so) start switched off. Done once: turning them back on in the filter is respected.
     */
    private fun hideAdultByDefault(series: Boolean, list: List<Category>) {
        val done = if (series) "adult_off_series" else "adult_off_vod"
        if (prefs.getBoolean(done, false) || list.isEmpty()) return
        val rx = Regex("adult|xxx|\\+ ?18|porn|er[oó]tic", RegexOption.IGNORE_CASE)
        val set = hiddenCats(series)
        list.takeLast(2).forEach { set.add(it.id) }
        list.filter { rx.containsMatchIn(it.name) }.forEach { set.add(it.id) }
        prefs.edit().putStringSet(if (series) "hide_series" else "hide_vod", HashSet(set)).putBoolean(done, true).apply()
    }

    /** Horizontal row of category chips (hidden ones left out). */
    private fun buildChips() {
        visibleCats = cats.filter { it.id !in hiddenCats(browserSeries) }
        chipsRow.removeAllViews()
        chips = visibleCats.map { cat ->
            text(16f).apply {
                this.text = cat.name
                maxWidth = dp(260)
                setPadding(dp(16), dp(7), dp(16), dp(7))
                isFocusable = true
                isClickable = true
                setOnClickListener { selectCategory(cat) }
                setOnFocusChangeListener { _, has -> if (has) scrollCatalogTop() }
                // left/right stay on this line: the list used to send the focus down to the posters
                // when the next category was still off screen
                setOnKeyListener { v, keyCode, event ->
                    if (keyCode != KeyEvent.KEYCODE_DPAD_RIGHT && keyCode != KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener false
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val i = chips.indexOf(v)
                        val next = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) i + 1 else i - 1
                        val target: View? = chips.getOrNull(next)
                            ?: if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) chipsLine.getChildAt(1) else null
                        if (target != null) {
                            if (target.parent === chipsRow) {
                                val x = target.left - (chipsScroll.width - target.width) / 2
                                chipsScroll.smoothScrollTo(x.coerceAtLeast(0), 0)
                            }
                            target.requestFocus()
                        }
                    }
                    true
                }
            }
        }
        chips.forEach { chipsRow.addView(it, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }) }
        markChips()
    }

    private fun markChips() {
        val sel = if (gridMode == MODE_CATEGORY) selectedCat[browserSeries]?.id else null
        chips.forEachIndexed { i, chip ->
            val active = visibleCats.getOrNull(i)?.id == sel
            chip.background = focusBg(18, if (active) CHIP else 0x22FFFFFF)
            chip.setTextColor(if (active) Color.WHITE else MUTED)
        }
    }

    private fun selectCategory(cat: Category?) {
        closeSearch(restore = false)
        if (cat == null) {
            gridStatus(if (cats.isEmpty()) "El proveedor no tiene categorías aquí." else "Todas las categorías están ocultas (usa el filtro).")
            setItems(emptyList(), "")
            return
        }
        val series = browserSeries
        selectedCat[series] = cat
        gridMode = MODE_CATEGORY
        markChips()
        visibleCats.indexOfFirst { it.id == cat.id }.takeIf { it >= 0 }?.let { idx ->
            chips.getOrNull(idx)?.let { chip -> chipsScroll.post { chipsScroll.smoothScrollTo((chip.left - dp(40)).coerceAtLeast(0), 0) } }
        }
        val key = "$series:${cat.id}"
        itemCache[key]?.let {
            setItems(it, cat.name)
            gridStatus(if (it.isEmpty()) "Categoría vacía." else null)
            return
        }
        val acc = xtream() ?: return
        val token = ++loadToken
        setItems(emptyList(), cat.name)
        gridStatus("Cargando ${cat.name}…")
        io.execute {
            val result = runCatching { Xtream.items(acc, series, cat.id) }
            main.post {
                result.onSuccess { itemCache[key] = it }
                if (token != loadToken || series != browserSeries) return@post
                result.onSuccess {
                    setItems(it, cat.name)
                    gridStatus(if (it.isEmpty()) "Categoría vacía." else null)
                }.onFailure { gridStatus("No se pudo cargar: ${it.message}") }
            }
        }
    }

    private fun setItems(list: List<Any>, label: String) {
        items = list
        gridLabel.text = label
        gridLabel.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
        rowAdapter.notifyDataSetChanged()
        grid.alpha = 0.35f
        grid.animate().alpha(1f).setDuration(200).start()
    }

    /** Top section: "Seguir viendo" or "Ver más tarde", up to 5 posters plus "Ver todo". */
    private fun refreshContinue() {
        measureTiles()
        val cont = history.continueWatching(browserSeries)
        val saved = later.list(browserSeries)
        val dls = downloads.list(browserSeries)
        continueRow.removeAllViews()
        if (cont.isEmpty() && saved.isEmpty() && dls.isEmpty()) {
            continueBox.visibility = View.GONE
            return
        }
        val have = listOf(cont.isNotEmpty(), saved.isNotEmpty(), dls.isNotEmpty())
        if (!have[topMode]) topMode = have.indexOf(true)
        continueBox.visibility = View.VISIBLE
        topToggleContinue.visibility = if (cont.isEmpty()) View.GONE else View.VISIBLE
        topToggleLater.visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE
        topToggleDownloads.visibility = if (dls.isEmpty()) View.GONE else View.VISIBLE
        main.removeCallbacks(downloadTicker)
        if (topMode == 2 && dls.any { !it.done && !it.failed }) main.postDelayed(downloadTicker, 2000)
        topToggleDownloads.text = if (topMode == 2) downloadsLabel() else "Descargas"
        listOf(topToggleContinue to 0, topToggleLater to 1, topToggleDownloads to 2).forEach { (t, mode) ->
            val active = mode == topMode
            t.background = focusBg(16, if (active) CHIP else 0x22FFFFFF)
            t.setTextColor(if (active) Color.WHITE else MUTED)
        }
        val entries: List<Any> = when (topMode) { 0 -> cont; 1 -> saved; else -> dls }
        entries.take(gridColumns - 1).forEach { item ->
            val tile = makeTile()
            bindTile(tile, item)
            tile.setOnClickListener { onItem(item) }
            tile.setOnLongClickListener { itemMenu(item); true }
            tile.setOnFocusChangeListener { _, has -> if (has) scrollCatalogTop() }
            continueRow.addView(tile, LinearLayout.LayoutParams(tileW, -2))
        }
        val all = makeTile()
        bindMore(all, entries.size)
        all.setOnClickListener { showAllTop() }
        all.setOnFocusChangeListener { _, has -> if (has) scrollCatalogTop() }
        continueRow.addView(all, LinearLayout.LayoutParams(tileW, -2))
        // Posters added while the list is mid-layout were left unmeasured (blank line):
        // lay the header out and redraw it once the list settles.
        continueBox.post {
            continueRow.alpha = 1f
            continueRow.requestLayout()
            continueBox.requestLayout()
            continueRow.invalidate()
        }
    }

    private fun switchTop(mode: Int) {
        if (topMode == mode) return
        topMode = mode
        refreshContinue()
        continueRow.alpha = 0.3f
        continueRow.animate().alpha(1f).setDuration(200).start()
    }

    private fun showAllTop() {
        closeSearch(restore = false)
        if (topMode == 2) {
            gridMode = MODE_DOWNLOADS
            setItems(downloads.list(browserSeries), downloadsLabel())
        } else if (topMode == 0) {
            gridMode = MODE_CONTINUE
            setItems(history.continueWatching(browserSeries), "Seguir viendo · todo")
        } else {
            gridMode = MODE_LATER
            setItems(later.list(browserSeries), "Ver más tarde · todo")
        }
        markChips()
        gridStatus(null)
        grid.post { grid.setSelectionFromTop(grid.headerViewsCount, 0) }
    }

    private fun episodeWatch(series: VodItem, e: Episode) = Watch(
        episode = true,
        id = e.id,
        ext = e.ext,
        title = series.title,
        subtitle = "T${e.season} · E${e.number}  ${e.title}",
        poster = series.poster,
        seriesId = series.id,
    )

    private fun onItem(item: Any?) {
        hideKeyboard()
        when (item) {
            is Download -> when {
                item.done -> playVod(item.watch.copy())
                item.failed -> itemMenu(item)
                else -> Toast.makeText(this, "Descargando… ${item.percent} %", Toast.LENGTH_SHORT).show()
            }
            is Watch -> {
                // a series in "Seguir viendo": its episode list, standing on the one you were
                // watching; OK there resumes it
                if (item.episode && item.seriesId.isNotEmpty()) {
                    openSeriesView(VodItem(true, item.seriesId, item.title, item.poster, item.ext, "", ""), item.id)
                } else {
                    playVod(item)
                }
            }
            is VodItem -> if (item.series) openSeriesView(item)
            else playVod(Watch(false, item.id, item.ext, item.title, item.year, item.poster))
        }
    }

    private fun openSeriesView(series: VodItem, focusEpisodeId: String? = null) {
        openSeries = series
        episodes = emptyList()
        seasonEpisodes = emptyList()
        seasonRow.removeAllViews()
        episodeAdapter.notifyDataSetChanged()
        logos.load(series.poster, seriesPoster)
        seriesTitle.text = series.title
        seriesInfo.text = listOf(series.year, series.rating.ifEmpty { "" }.let { if (it.isEmpty()) "" else "★ $it" })
            .filter { it.isNotEmpty() }.joinToString("   ·   ")
        layoutSeries()
        seriesView.alpha = 0f
        seriesView.translationX = dp(40).toFloat()
        seriesView.visibility = View.VISIBLE
        if (GLASS) grid.animate().alpha(0f).setDuration(150).withEndAction { if (seriesView.visibility == View.VISIBLE) grid.visibility = View.INVISIBLE }.start()
        seriesView.animate().alpha(1f).translationX(0f).setDuration(220).start()
        loadEpisodes(series, null, focusEpisodeId)
    }

    private fun closeSeriesView() {
        if (!::seriesView.isInitialized) return
        seriesView.visibility = View.GONE
        grid.animate().cancel()
        grid.visibility = View.VISIBLE
        grid.alpha = 1f
        openSeries = null
        episodes = emptyList()
    }

    /** Season chips "T1  T2  T3…" above the episode list. */
    private fun buildSeasons(focusEpisodeId: String?) {
        seasonRow.removeAllViews()
        val seasons = episodes.map { it.season }.distinct()
        seasons.forEach { n ->
            seasonRow.addView(text(17f, bold = true).apply {
                this.text = if (n > 0) "T$n" else "Extras"
                tag = n
                gravity = Gravity.CENTER
                minWidth = dp(64)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                isFocusable = true
                isClickable = true
                setOnClickListener { selectSeason(n, null) }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        seasonScroll.visibility = if (seasons.size > 1) View.VISIBLE else View.GONE
        continueEpisode = focusEpisodeId
            ?: history.continueWatching(true).firstOrNull { it.seriesId == openSeries?.id && !it.finished }?.id
                ?.takeIf { id -> episodes.any { it.id == id } }
        val start = episodes.firstOrNull { it.id == focusEpisodeId }?.season
            ?: episodes.firstOrNull { e -> history.get("e:" + e.id)?.let { !it.finished } == true }?.season
            ?: seasons.firstOrNull() ?: -1
        selectSeason(start, focusEpisodeId)
    }

    private fun selectSeason(n: Int, focusEpisodeId: String?) {
        selectedSeason = n
        seasonEpisodes = episodes.filter { it.season == n }
        for (i in 0 until seasonRow.childCount) {
            val chip = seasonRow.getChildAt(i) as TextView
            val active = chip.tag == n
            chip.background = focusBg(16, if (active) CHIP else 0x22FFFFFF)
            chip.setTextColor(if (active) Color.WHITE else MUTED)
            if (active) seasonScroll.post { seasonScroll.smoothScrollTo((chip.left - dp(40)).coerceAtLeast(0), 0) }
        }
        episodeAdapter.notifyDataSetChanged()
        episodeList.alpha = 0.3f
        episodeList.animate().alpha(1f).setDuration(180).start()
        val idx = seasonEpisodes.indexOfFirst { it.id == focusEpisodeId }.takeIf { it >= 0 }
            ?: seasonEpisodes.indexOfFirst { e -> history.get("e:" + e.id)?.let { !it.finished } == true }
        episodeList.setSelection(idx.coerceAtLeast(0))
        if (idx > 0) episodeList.post { episodeList.setSelectionFromTop(idx, dp(24)) }
    }

    private fun loadEpisodes(series: VodItem, playAfter: Watch?, focusEpisodeId: String? = null) {
        val acc = xtream() ?: return
        val token = ++loadToken
        if (playAfter == null) {
            seriesInfo.text = "Cargando episodios…"
        }
        io.execute {
            val result = runCatching { Xtream.episodes(acc, series.id) }
            main.post {
                if (token != loadToken) return@post
                if (playAfter != null) {
                    // From "Seguir viendo": keep the series so "next episode" works.
                    openSeries = series
                    episodes = result.getOrDefault(emptyList())
                    logos.load(series.poster, seriesPoster)
                    seriesTitle.text = series.title
                    seriesInfo.text = "${episodes.size} episodios"
                    seriesView.visibility = View.VISIBLE
                    buildSeasons(playAfter.id)
                    playVod(playAfter)
                    return@post
                }
                result.onSuccess {
                    episodes = it
                    val seasons = it.map { e -> e.season }.distinct().size
                    seriesInfo.text = if (it.isEmpty()) "Esta serie no tiene episodios."
                    else "$seasons temporada${if (seasons == 1) "" else "s"}  ·  ${it.size} episodios"
                    buildSeasons(focusEpisodeId)
                    episodeList.requestFocus()
                }.onFailure { seriesInfo.text = "No se pudo cargar: ${it.message}" }
            }
        }
    }

    private fun browserBack() {
        when {
            seriesView.visibility == View.VISIBLE -> {
                loadToken++
                closeSeriesView()
                refreshContinue()
                rowAdapter.notifyDataSetChanged()
                grid.requestFocus()
            }
            gridMode == MODE_SEARCH || browserSearch.visibility == View.VISIBLE -> closeSearch(restore = true)
            gridMode == MODE_CONTINUE || gridMode == MODE_LATER || gridMode == MODE_DOWNLOADS -> selectCategory(selectedCat[browserSeries] ?: defaultCategory())
            else -> {
                loadToken++
                closeBrowser()
            }
        }
    }

    // ---------------------------------------------------------------- search

    private fun toggleBrowserSearch() {
        if (browserSearch.visibility == View.VISIBLE) {
            closeSearch(restore = true)
        } else {
            browserSearch.visibility = View.VISIBLE
            browserSearch.setText("")
            browserSearch.requestFocus()
            showKeyboard(browserSearch)
        }
    }

    private fun closeSearch(restore: Boolean) {
        main.removeCallbacks(searchDebounce)
        if (!::browserSearch.isInitialized) return
        val wasSearching = gridMode == MODE_SEARCH
        browserSearch.visibility = View.GONE
        hideKeyboard()
        if (wasSearching) {
            gridMode = MODE_CATEGORY
            if (restore) selectCategory(selectedCat[browserSeries] ?: defaultCategory())
        }
    }

    private val searchDebounce = Runnable { runSearch(browserSearch.text.toString()) }

    private fun runSearch(raw: String) {
        val query = raw.trim()
        if (query.length < 2) return
        val acc = xtream() ?: return
        val series = browserSeries
        gridMode = MODE_SEARCH
        markChips()
        val token = ++loadToken
        val show = { all: List<VodItem> ->
            val q = Search.normalize(query)
            val hidden = hiddenCats(series)
            val found = all.filter { it.categoryId !in hidden && it.searchKey.contains(q) }
            setItems(found.take(600), "Resultados para “$query” (${found.size})")
            gridStatus(if (found.isEmpty()) "Sin resultados para “$query”." else null)
        }
        val cached = catalogCache[series]
        if (cached != null) {
            show(cached)
            return
        }
        setItems(emptyList(), "Buscando “$query”…")
        gridStatus("Buscando en todo el catálogo…\nLa primera búsqueda tarda un poco.")
        io.execute {
            val result = runCatching { Xtream.items(acc, series, null) }
            main.post {
                result.onSuccess { catalogCache[series] = it }
                if (token != loadToken || series != browserSeries) return@post
                result.onSuccess { show(it) }.onFailure { gridStatus("No se pudo buscar: ${it.message}") }
            }
        }
    }

    private fun togglePanelSearch() {
        if (panelSearch.visibility == View.VISIBLE) {
            closePanelSearch()
        } else {
            panelSearch.visibility = View.VISIBLE
            panelSearch.setText("")
            panelSearch.requestFocus()
            showKeyboard(panelSearch)
        }
    }

    private fun closePanelSearch() {
        panelSearch.visibility = View.GONE
        hideKeyboard()
        if (channelQuery.isNotEmpty()) {
            channelQuery = ""
            rebuildShown()
        }
        list.requestFocus()
    }

    private fun showKeyboard(view: View) {
        view.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
    }

    // ---------------------------------------------------------------- hide categories / channels

    private fun openFilter(kind: Int) {
        when (kind) {
            TAB_LIVE -> {
                filterKey = "hide_ch"
                filterHidden = hiddenChannels
                filterEntries = channels.map { it.name to it.name }
                filterTitle.text = "Mostrar u ocultar canales"
            }
            else -> {
                val series = kind == TAB_SERIES
                if (categoryCache[series] == null) {
                    loadCategories { openFilter(kind) }
                    return
                }
                filterKey = if (series) "hide_series" else "hide_vod"
                filterHidden = hiddenCats(series)
                filterEntries = categoryCache[series].orEmpty().map { it.id to it.name }
                filterTitle.text = if (series) "Mostrar u ocultar categorías de series" else "Mostrar u ocultar categorías de películas"
            }
        }
        hideKeyboard()
        filterAdapter.notifyDataSetChanged()
        filterBox.alpha = 0f
        filterBox.visibility = View.VISIBLE
        filterBox.animate().alpha(1f).setDuration(180).start()
        filterList.requestFocus()
        filterList.setSelection(0)
    }

    private fun closeFilter() {
        filterBox.visibility = View.GONE
        prefs.edit().putStringSet(filterKey, HashSet(filterHidden)).apply()
        if (filterKey == "hide_ch") {
            rebuildShown()
            list.requestFocus()
        } else {
            buildChips()
            val sel = selectedCat[browserSeries]
            if (sel == null || sel.id in hiddenCats(browserSeries)) selectCategory(defaultCategory())
            chips.firstOrNull()?.requestFocus()
        }
    }

    // ---------------------------------------------------------------- keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && vod != null && vodBar.visibility == View.VISIBLE) {
            main.removeCallbacks(hideVodBarTask)
            main.postDelayed(hideVodBarTask, 5000)
        }
        // Menu key on a poster or episode = its options (Descargar, Ver más tarde…), same as a long press
        if (event.keyCode == KeyEvent.KEYCODE_MENU && vod == null && pickerLayer.visibility != View.VISIBLE &&
            browser.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val f = currentFocus
                if (f != null && f.isLongClickable) { f.performLongClick(); return true }
                if (f != null && f.parent is ListView) {
                    val list = f.parent as ListView
                    val pos = list.getPositionForView(f)
                    if (pos != ListView.INVALID_POSITION) {
                        list.onItemLongClickListener?.onItemLongClick(list, f, pos, list.getItemIdAtPosition(pos))
                        return true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_UP) return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (locked) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) showLockOnly()
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun overlayOpen() = (::more.isInitialized && more.visibility == View.VISIBLE) || setup.visibility == View.VISIBLE || account.visibility == View.VISIBLE ||
        browser.visibility == View.VISIBLE || filterBox.visibility == View.VISIBLE || pickerLayer.visibility == View.VISIBLE ||
        (epgBox.visibility == View.VISIBLE && !portrait)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (overlayOpen() || panel.visibility == View.VISIBLE) return super.onKeyDown(keyCode, event)
        if (vod != null) return vodKey(keyCode, event)
        when (keyCode) {
            // ▼ = next channel in the list, ▲ = previous (like the side list and the guide)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN -> zap(1)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP -> zap(-1)
            // OK: short press = card, then panel (on release); long press = other options of the channel
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) { okLong = false; okArmed = true }
                else if (okArmed && !okLong && event.repeatCount >= 2) { okLong = true; chooseOption() }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_TV_INPUT -> showPanel()
            KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_O -> chooseOption()
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_I -> toggleStats()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_GUIDE -> openEpg()
            KeyEvent.KEYCODE_INFO -> showInfo(false)
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> typeDigit(keyCode - KeyEvent.KEYCODE_0)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private var okLong = false
    private var okArmed = false

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (okArmed && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            okArmed = false
            if (!okLong && !event.isCanceled && vod == null && !overlayOpen() && panel.visibility != View.VISIBLE) {
                // 1st OK: channel card (with its options); OK again while it is on screen: side panel
                if (info.visibility == View.VISIBLE) showPanel() else showInfo(false)
            }
            okLong = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun vodKey(keyCode: Int, event: KeyEvent): Boolean {
        val p = player ?: return super.onKeyDown(keyCode, event)
        val step = when {
            event.repeatCount > 15 -> 60_000L
            event.repeatCount > 3 -> 30_000L
            else -> 15_000L
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // first press only brings the controls up; then OK works the focused button
                showVodBar(true)
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> togglePause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> { p.playWhenReady = true; showVodBar() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { p.playWhenReady = false; saveVodProgress(); showVodBar() }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val forward = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                when {
                    // moving between the buttons (done here: the key never reaches Android's own
                    // focus search once this method takes it); never seek, not even past the ends
                    vodBar.visibility == View.VISIBLE && vodBar.hasFocus() -> {
                        val buttons = vodControls.filter { it.visibility == View.VISIBLE }
                        val at = buttons.indexOfFirst { it.isFocused }
                        if (at >= 0) buttons.getOrNull(at + if (forward) 1 else -1)?.requestFocus()
                        else if (vodProgress.isFocused) vodProgress.onKeyDown(keyCode, event)
                        showVodBar()
                    }
                    // bar on screen but not from seeking: arrows go to the buttons
                    vodBar.visibility == View.VISIBLE && !seekMode -> showVodBar(true)
                    else -> seekBy(if (forward) step else -step)
                }
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-step)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(step)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU -> showVodBar(true)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    // ---------------------------------------------------------------- audio, subtitles, aspect

    private fun trackLabel(f: Format, n: Int): String {
        val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
            Locale(code).getDisplayLanguage(Locale("es")).replaceFirstChar { it.uppercase() }
        }
        val parts = listOfNotNull(
            f.label?.takeIf { it.isNotBlank() },
            lang,
            if (f.channelCount > 0) when (f.channelCount) { 1 -> "mono"; 2 -> "estéreo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${f.channelCount} canales" } else null,
        ).distinct()
        return parts.joinToString(" · ").ifEmpty { "Pista $n" }
    }

    private fun chooseTrack(type: Int) {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == type && it.isSupported }
        val choices = ArrayList<Pair<Tracks.Group, Int>>()
        groups.forEach { g -> for (i in 0 until g.length) if (g.isTrackSupported(i)) choices.add(g to i) }
        val textType = type == C.TRACK_TYPE_TEXT
        if (choices.isEmpty()) {
            Toast.makeText(this, if (textType) "Este contenido no trae subtítulos." else "Solo hay una pista de audio.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ArrayList<String>()
        if (textType) labels.add("Desactivados")
        choices.forEachIndexed { n, (g, i) -> labels.add(trackLabel(g.getTrackFormat(i), n + 1)) }
        val disabled = p.trackSelectionParameters.disabledTrackTypes.contains(type)
        var selected = choices.indexOfFirst { (g, i) -> g.isTrackSelected(i) }
        if (textType) selected = if (disabled || selected < 0) 0 else selected + 1
        showPicker(if (textType) "Subtítulos" else "Audio", labels, selected) { pick ->
            val params = p.trackSelectionParameters.buildUpon()
            if (textType && pick == 0) {
                params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            } else {
                val (g, i) = choices[if (textType) pick - 1 else pick]
                params.setTrackTypeDisabled(type, false)
                params.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
            }
            p.trackSelectionParameters = params.build()
        }
    }

    private fun chooseAspect() {
        showPicker("Relación de aspecto", listOf("Normal", "16:9", "4:3"), aspectMode) {
            aspectMode = it
            fitVideo()
        }
    }

    // ---------------------------------------------------------------- cast (Chromecast / Google TV)

    private fun castMedia(): CastMedia? {
        val w = vod
        if (w != null) {
            val acc = xtream() ?: return null
            val pos = player?.currentPosition ?: history.get(w.key)?.position ?: 0L
            return CastMedia(if (w.episode) acc.episodeUrl(w.id, w.ext) else acc.movieUrl(w.id, w.ext),
                w.title, w.subtitle, w.poster, live = false, ext = w.ext, positionMs = pos)
        }
        val ch = channels.getOrNull(current) ?: return null
        val now = Guide.nowNext(guide[ch.tvgId], System.currentTimeMillis()).first
        val urls = ch.options.map { it.url }
        val at = altIndex(ch)
        val others = (urls.drop(at + 1) + urls.take(at)).filter { it != streamUrl(ch) }
        return CastMedia(streamUrl(ch), ch.name, now?.title.orEmpty(), ch.logo, live = true, ext = "", positionMs = 0,
            alts = others, onOption = { url ->
                val i = ch.options.indexOfFirst { it.url == url }
                if (i >= 0) {
                    prefs.edit().putInt("alt_" + ch.name, i).apply()
                    if (::portraitOption.isInitialized) updatePortraitBar()
                    Toast.makeText(this, "La TV no reproduce esa señal de ${ch.name}: se usa ${ch.options[i].label}.", Toast.LENGTH_LONG).show()
                }
            })
    }

    private fun castMenu() {
        val c = caster
        val name = castingTo
        if (c != null && name != null) {
            showPicker("Transmitiendo a $name", listOf("Dejar de transmitir", "Seguir transmitiendo"), -1) { pick ->
                if (pick == 0) c.stop()
            }
            return
        }
        // TVs with TVOD open come first: they play every channel with their own player.
        // Chromecast's own receiver only plays some formats.
        var tvs: List<RemoteSender.Target> = emptyList()
        var cc: List<CastRoute> = emptyList()
        fun merged(): List<CastRoute> = tvs.map { CastRoute("${it.name} (app TVOD)", it) } + cc
        var searching = "Buscando Chromecast o Google TV…"
        fun refresh() {
            castRoutes = merged()
            if (pickerLayer.visibility != View.VISIBLE) return
            pickerOptions = if (castRoutes.isEmpty()) listOf(searching) else castRoutes.map { it.name }
            (pickerList.layoutParams as LinearLayout.LayoutParams).height = pickerOptions.size * (dp(46) + 1)
            pickerList.requestLayout()
            pickerAdapter.notifyDataSetChanged()
        }
        castRoutes = emptyList()
        showPicker("Transmitir a…", listOf(searching), -1) { pick ->
            val route = castRoutes.getOrNull(pick) ?: return@showPicker
            val target = route.handle as? RemoteSender.Target
            if (target != null) {
                sendToTv(target)
                return@showPicker
            }
            val media = castMedia() ?: return@showPicker
            c?.castTo(route, media)
            Toast.makeText(this, "Conectando con ${route.name}…", Toast.LENGTH_SHORT).show()
        }
        remoteSender?.start { list -> tvs = list; refresh() }
        val started = c?.startScan { routes -> cc = routes; refresh() } ?: false
        if (!started) {
            searching = if (c == null) "Google Cast no está disponible en este teléfono (servicios de Google Play)."
                else "Google Cast no pudo iniciar: ${c.lastError ?: "error desconocido"}"
            refresh()
        }
        // nothing after a while: say what to check instead of searching forever
        main.postDelayed({
            if (castRoutes.isEmpty() && pickerLayer.visibility == View.VISIBLE && started) {
                searching = "No aparece ninguna TV. Revisa que la TV esté encendida y en la misma red Wi-Fi que el teléfono."
                refresh()
            }
        }, 12_000)
        if (!started && remoteSender == null && c == null) {
            closePicker()
            Toast.makeText(this, "La transmisión no está disponible en este equipo.", Toast.LENGTH_LONG).show()
        }
    }

    /** Phone: the TV app plays what is on here (same channel and option, or the movie at the same minute). */
    private fun sendToTv(t: RemoteSender.Target) {
        val sender = remoteSender ?: return
        val w = vod
        val cmd = if (w != null) {
            val copy = w.copy(position = player?.currentPosition ?: w.position, duration = player?.duration?.takeIf { it > 0 } ?: w.duration)
            JSONObject().put("type", "vod").put("watch", copy.toJson())
        } else {
            val ch = channels.getOrNull(current) ?: return
            JSONObject().put("type", "live").put("name", ch.name).put("option", altIndex(ch))
        }
        Toast.makeText(this, "Enviando a ${t.name}…", Toast.LENGTH_SHORT).show()
        sender.send(t, cmd) { ok ->
            if (ok) {
                if (vod != null) saveVodProgress()
                stopPlayback()
                showStatus("Reproduciendo en ${t.name}\nToca un canal para volver a verlo aquí.")
            } else {
                Toast.makeText(this, "La TV no respondió. Revisa que TVOD esté abierto en la TV y en la misma red Wi-Fi.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** TV: a phone asked to play something here. */
    private fun handleRemote(cmd: JSONObject) {
        when (cmd.optString("type")) {
            "live" -> {
                val name = cmd.optString("name")
                val i = channels.indexOfFirst { it.name == name }
                if (i < 0) { Toast.makeText(this, "Este canal no está en la lista de la TV: $name", Toast.LENGTH_LONG).show(); return }
                if (cmd.has("option")) prefs.edit().putInt("alt_$name", cmd.optInt("option")).apply()
                hidePanel()
                if (browser.visibility == View.VISIBLE) { hideKeyboard(); browser.visibility = View.GONE }
                if (vod != null) { saveVodProgress(); vod = null; hideVodBar() }
                play(i)
                Toast.makeText(this, "Desde el teléfono: $name", Toast.LENGTH_SHORT).show()
            }
            "vod" -> {
                val o = cmd.optJSONObject("watch") ?: return
                val w = Watch.fromJson(o)
                if (w.id.isEmpty()) return
                // keep the phone's minute so the TV starts right there
                history.update(Watch.fromJson(o), w.position, w.duration)
                hidePanel()
                playVod(w)
                Toast.makeText(this, "Desde el teléfono: ${w.title}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun castStarted(device: String) {
        castingTo = device
        if (vod != null) saveVodProgress()
        stopPlayback()
        hideStatus()
        showTopButtons()
        showCastCard()
        updateCastLabel()
        phoneMedia?.hide()
        updatePipParams()
        askBackgroundPermissions()
        main.removeCallbacks(castTicker)
        main.postDelayed(castTicker, 1000)
    }

    private fun updatePhoneMedia() {
        val pm = phoneMedia ?: return
        val p = player
        if (p == null || castingTo != null) { pm.hide(); return }
        if (!p.isPlaying && !p.playWhenReady) { pm.hide(); return }
        val w = vod
        val title: String
        val subtitle: String
        val art: String
        if (w != null) {
            title = w.title; subtitle = w.subtitle; art = w.poster
        } else {
            val ch = channels.getOrNull(current) ?: return
            title = ch.name
            subtitle = Guide.nowNext(guide[ch.tvgId], System.currentTimeMillis()).first?.title.orEmpty()
            art = ch.logo
        }
        val bmp = logos.bitmap(art) { if (player != null) updatePhoneMedia() }
        pm.update(title, subtitle, bmp, p.isPlaying, w == null)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked_notif", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("asked_notif", true).apply()
            try { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 42) } catch (_: Exception) {}
        }
    }

    /** Rounded grey tile behind channel logos (black and white logos both read on it). */
    private fun logoTile() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.rgb(190, 190, 196), Color.rgb(150, 150, 157))).apply { cornerRadius = dp(20).toFloat() }

    /** Casting: black area with the logo of what the TV is showing (no frozen frame). */
    private fun showCastCard() {
        if (castingTo == null) return
        val image = vod?.poster ?: channels.getOrNull(current)?.logo.orEmpty()
        logos.load(image, castLogo)
        castLogo.visibility = View.VISIBLE
        shutter.visibility = View.VISIBLE
    }

    /** Casting keeps going with the app in the background: notifications on, battery limits off. */
    private fun askBackgroundPermissions() {
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
                return
            }
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(packageName) && !prefs.getBoolean("asked_battery", false)) {
                prefs.edit().putBoolean("asked_battery", true).apply()
                @Suppress("BatteryLife")
                startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && castingTo != null) main.postDelayed({ askBackgroundPermissions() }, 500)
    }

    /** Under the logo: "Transmitiendo a <TV>", plus one short line only when something is off. */
    private fun updateCastLabel() {
        val device = castingTo ?: return
        val d = caster?.detail
        castLabel.text = if (d == null) "Transmitiendo a $device" else "Transmitiendo a $device\n$d"
        castLabel.visibility = View.VISIBLE
    }

    /** While casting a channel, the phone says whether the TV is actually getting it. */
    private val castTicker = object : Runnable {
        override fun run() {
            castingTo ?: return
            updateCastLabel()
            main.postDelayed(this, 2000)
        }
    }

    private fun castEnded(lastPositionMs: Long) {
        castingTo = null
        main.removeCallbacks(castTicker)
        castLogo.visibility = View.GONE
        castLabel.visibility = View.GONE
        hideStatus()
        val w = vod
        if (w != null && lastPositionMs > 0) history.update(w, lastPositionMs, w.duration)
        // the app is closed or in the background (e.g. the TV was turned off): stay quiet;
        // coming back to the app starts the phone again
        if (!visibleNow) {
            releasePlayer()
            return
        }
        if (w != null) {
            showStatus("Cargando…")
            main.postDelayed({ if (castingTo == null && vod === w) playVod(w) }, 1200)
        } else if (channels.isNotEmpty() && browser.visibility != View.VISIBLE) {
            // the phone's casting connection to the provider closes first (one stream per account)
            showStatus("Cargando…")
            main.postDelayed({ if (castingTo == null && vod == null) play(current) }, 1200)
        }
    }

    // ---------------------------------------------------------------- channel options (Opción 2, 3…)

    private fun altIndex(ch: Channel) = prefs.getInt("alt_" + ch.name, 0).coerceIn(0, ch.alts.size)
    private fun streamUrl(ch: Channel) = ch.options[altIndex(ch)].url

    /**
     * TV, per channel, off by default ("Normal" = exactly the usual player): for channels the TV
     * shows choppy, the audio can go through FFmpeg and/or the video through the TV's next decoder.
     * Read when a channel starts (the TV stops between channels, so decoders are chosen again).
     */
    @Volatile private var codecMode = 0
    /** Mode the current player was opened with (TV). */
    private var playerCodecMode = 0
    private val codecModeNames = listOf("Normal", "Audio alternativo", "Video alternativo", "Audio y video alternativos",
        "Túnel (sincronía por hardware)", "Fluido (no saltar cuadros)", "Reproductor VLC")
    /** The channel's own mode if it has one, otherwise the general one (Configuración). */
    private fun codecModeOf(ch: Channel) = if (!isTv) 0 else
        prefs.getInt("codec_" + ch.name, -1).let { if (it in codecModeNames.indices) it else prefs.getInt("codec_all", 0).coerceIn(0, codecModeNames.size - 1) }
    private fun ownCodecMode(ch: Channel) = prefs.getInt("codec_" + ch.name, -1).takeIf { it in codecModeNames.indices }

    private val codecSelector = androidx.media3.exoplayer.mediacodec.MediaCodecSelector { mime, secure, tunneling ->
        val list = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
        val mode = if (codecMode > 3) 0 else codecMode   // Túnel / Fluido: the usual decoders
        when {
            mode == 0 -> list
            mime.startsWith("audio/") && (mode and 1) != 0 -> emptyList()          // FFmpeg plays the sound
            // another hardware decoder only: a software one can't keep up on a TV box and freezes the app
            mime.startsWith("video/") && (mode and 2) != 0 -> {
                val hw = list.filter { it.hardwareAccelerated }
                if (hw.size > 1) listOf(hw[1]) + list.filter { it !== hw[1] } else list
            }
            else -> list
        }
    }

    private fun chooseCodecMode(ch: Channel) {
        val before = codecModeOf(ch)
        val general = codecModeNames[prefs.getInt("codec_all", 0).coerceIn(0, codecModeNames.size - 1)]
        val own = ownCodecMode(ch)
        showPicker("${ch.name}: reproducción", listOf("Como el general ($general)") + codecModeNames, (own ?: -1) + 1) { pick ->
            prefs.edit().apply { if (pick == 0) remove("codec_" + ch.name) else putInt("codec_" + ch.name, pick - 1) }.apply()
            if (codecModeOf(ch) != before) {
                player?.stop()
                shutter.visibility = View.VISIBLE
                play(current)
            } else showInfo(false)
        }
    }

    /** Configuración (TV): the mode for every channel that has none of its own. */
    private fun chooseGeneralCodecMode() {
        val now = prefs.getInt("codec_all", 0).coerceIn(0, codecModeNames.size - 1)
        showPicker("Reproducción de todos los canales", codecModeNames, now) { pick ->
            if (pick == now) return@showPicker
            val ch = channels.getOrNull(current)
            val before = ch?.let { codecModeOf(it) }
            prefs.edit().putInt("codec_all", pick).apply()
            if (ch != null && vod == null && codecModeOf(ch) != before) {
                player?.stop()
                shutter.visibility = View.VISIBLE
                play(current)
            }
            Toast.makeText(this, "Reproducción general: ${codecModeNames[pick]}. Los canales con un modo propio lo mantienen.", Toast.LENGTH_LONG).show()
        }
    }

    private fun chooseOption() {
        val ch = channels.getOrNull(current) ?: return
        if (vod != null) return
        if (isTv) {
            // TV: the channel's options, plus the playback mode for this channel
            main.removeCallbacks(hideInfo)
            val fav = favorites(ch)
            val extras = when {
                fav != null -> listOf("Editar canal…", "Quitar de mis canales")
                ch.extra && favDoc != null -> listOf("Agregar a mis canales…")
                else -> emptyList()
            }
            // playback mode and diagnostics first, so they are always on screen; then the signals
            val top = listOf(
                "Códec de este canal: ${codecModeNames[codecModeOf(ch)]}" + if (ownCodecMode(ch) == null) " (general)" else "",
                "Diagnóstico en pantalla: ${if (statsOn) "Activado" else "Desactivado"}",
            )
            val first = top.size
            val labels = top + ch.options.map { it.label } + extras
            showPicker(ch.name, labels, first + altIndex(ch)) { pick ->
                val opt = pick - first
                when {
                    pick == 0 -> main.post { chooseCodecMode(ch) }
                    pick == 1 -> toggleStats()
                    opt >= ch.options.size -> when (labels[pick]) {
                        "Editar canal…" -> main.post { openChannelEditor(fav!!.key) }
                        else -> main.post { toggleFavoriteCurrent() }
                    }
                    opt != altIndex(ch) -> {
                        prefs.edit().putInt("alt_" + ch.name, opt).apply()
                        player?.stop()
                        shutter.visibility = View.VISIBLE
                        play(current)
                    }
                    else -> showInfo(false)
                }
            }
            return
        }
        val fav = favorites(ch)
        if (ch.alts.isEmpty() && fav == null) {
            Toast.makeText(this, "Este canal tiene una sola opción.", Toast.LENGTH_SHORT).show()
            return
        }
        main.removeCallbacks(hideInfo)
        // phones: the channel's options + "Editar canal…" for "Mis canales"
        val labels = ch.options.map { it.label } + (if (fav != null) listOf("Editar canal…") else emptyList())
        showPicker(ch.name, labels, altIndex(ch)) { pick ->
            if (fav != null && pick == ch.options.size) { main.post { openChannelEditor(fav.key) }; return@showPicker }
            if (pick != altIndex(ch)) {
                prefs.edit().putInt("alt_" + ch.name, pick).apply()
                player?.stop()
                shutter.visibility = View.VISIBLE
                play(current)
            } else showInfo(false)
        }
    }

    // ---------------------------------------------------------------- settings (audio / subtitles)

    private val audioChoices = listOf("es" to "Español", "en" to "Inglés", "" to "Original del contenido")
    private val subChoices = listOf("off" to "Desactivados", "es" to "Español", "en" to "Inglés")
    private fun audioPref() = prefs.getString("audio_lang", "es").orEmpty()
    private fun subPref() = prefs.getString("sub_lang", "off").orEmpty()

    /** Applies the general language settings (and drops choices made for the previous video). */
    private fun applyLanguages(p: ExoPlayer) {
        val b = p.trackSelectionParameters.buildUpon().clearOverrides()
        b.setPreferredAudioLanguage(audioPref().ifEmpty { null })
        val sub = subPref()
        if (sub == "off") {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            b.setPreferredTextLanguage(null)
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            b.setPreferredTextLanguage(sub)
            b.setSelectUndeterminedTextLanguage(true)
        }
        p.trackSelectionParameters = b.build()
    }

    private fun openSettings() {
        val audio = audioChoices.firstOrNull { it.first == audioPref() }?.second ?: "Español"
        val subs = subChoices.firstOrNull { it.first == subPref() }?.second ?: "Desactivados"
        val google = if (cloud.signedIn) "Cuenta de Google:  ${cloud.email ?: "conectada"}" else "Iniciar sesión con Google (sincronizar)"
        showPicker("Configuración", listOf(
            "Idioma del audio:  $audio",
            "Subtítulos:  $subs",
            "Cuenta de películas y series",
            "Fuentes de guía",
            google,
            "Diagnóstico (datos técnicos en pantalla):  ${if (statsOn) "Activado" else "Desactivado"}",
        ) + listOf(
            if (isTv) "Reproducción de todos los canales:  ${codecModeNames[prefs.getInt("codec_all", 0).coerceIn(0, codecModeNames.size - 1)]}" else "Quitar rayas en movimiento (entrelazado):  ${deintNames[prefs.getInt("deint", 0)]}",
            "Editar este canal" + (channels.getOrNull(current)?.let { ":  ${it.name}" } ?: ""),
            "Volver a la lista predeterminada de canales",
            "Vincular un Roku",
        ) + (if (cloud.isAdmin) listOf("Administrar cuentas") else emptyList()) + (if (isTv) listOf("Quitar rayas con VLC (entrelazado):  ${vlcDeintNames[prefs.getInt("vlc_deint", 0).coerceIn(0, 2)]}") else emptyList()) +
            listOf("Política de privacidad"), -1) { pick ->
            val privacyIndex = 10 + (if (cloud.isAdmin) 1 else 0) + (if (isTv) 1 else 0)
            if (pick == privacyIndex) { main.post { showPrivacy() }; return@showPicker }
            when (pick) {
                4 -> openGoogleAccount()
                5 -> toggleStats()
                6 -> if (isTv) main.post { chooseGeneralCodecMode() } else
                    showPicker("Quitar rayas en movimiento", deintNames.toList(), prefs.getInt("deint", 0)) { d ->
                    prefs.edit().putInt("deint", d).apply()
                    reopenPlayer()
                    openSettings()
                }
                0 -> showPicker("Idioma del audio", audioChoices.map { it.second }, audioChoices.indexOfFirst { it.first == audioPref() }) { a ->
                    prefs.edit().putString("audio_lang", audioChoices[a].first).apply()
                    player?.let(::applyLanguages)
                    openSettings()
                }
                1 -> showPicker("Subtítulos", subChoices.map { it.second }, subChoices.indexOfFirst { it.first == subPref() }) { t ->
                    prefs.edit().putString("sub_lang", subChoices[t].first).apply()
                    player?.let(::applyLanguages)
                    openSettings()
                }
                2 -> { pendingSeries = false; hidePanel(); browser.visibility = View.GONE; showAccount(null) }
                3 -> openGuideSources()
                7 -> channels.getOrNull(current)?.let { ch -> favorites(ch)?.let { openChannelEditor(it.key) } }
                8 -> showPicker("¿Volver a la lista predeterminada?\nTus canales se reemplazan por la lista inicial.", listOf("Volver a la lista predeterminada", "Cancelar"), -1) { c ->
                    if (c == 0) resetToDefault()
                }
                9 -> linkRoku()
                10 -> if (cloud.isAdmin) main.post { openAdmin() } else main.post { vlcDeintMenu() }
                11 -> main.post { vlcDeintMenu() }
            }
        }
    }

    /** The privacy policy, scrollable (also with the TV remote). Same text as tvod.vercel.app/privacidad. */
    private fun showPrivacy() {
        val body = TextView(this).apply {
            text = PRIVACY_TEXT.trim()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTv) 17f else 15f)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(body); isFocusable = true; isFocusableInTouchMode = true }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Política de privacidad")
            .setView(scroll)
            .setPositiveButton("Cerrar", null)
            .show()
        scroll.requestFocus()
    }

    private fun vlcDeintMenu() {
        showPicker("Quitar rayas con VLC", vlcDeintNames, prefs.getInt("vlc_deint", 0).coerceIn(0, 2)) { c ->
            prefs.edit().putInt("vlc_deint", c).apply()
            // the channel playing with VLC takes it right away
            if (altOn) channels.getOrNull(current)?.let { ch -> alt.play(streamUrl(ch), Net.USER_AGENT, c) }
        }
    }

    // ---------------------------------------------------------------- administrator: prepared accounts

    private fun openAdmin() {
        showStatus("Cargando cuentas…")
        cloud.listAccounts { list, err ->
            main.post {
                hideStatus()
                if (list == null) { Toast.makeText(this, err ?: "No se pudo leer.", Toast.LENGTH_LONG).show(); return@post }
                val labels = list.map { a -> a.email + (if (a.note.isNotEmpty()) "  ·  ${a.note}" else "") + "\n" + a.base.removePrefix("https://").removePrefix("http://") + "  ·  " + a.user } +
                    "＋ Agregar cuenta"
                showPicker("Cuentas con servidor precargado\nAl entrar con Google, esos correos no tienen que escribir los datos del servidor.", labels, -1) { i ->
                    if (i == list.size) main.post { editAdminAccount(null) }
                    else main.post {
                        val a = list[i]
                        showPicker(a.email, listOf("Editar", "Borrar", "Volver"), -1) { c ->
                            when (c) {
                                0 -> main.post { editAdminAccount(a) }
                                1 -> main.post {
                                    showPicker("¿Borrar ${a.email}?", listOf("Borrar", "Cancelar"), -1) { d ->
                                        if (d == 0) cloud.deleteAccount(a.email) { e -> main.post { Toast.makeText(this, e ?: "Cuenta borrada.", Toast.LENGTH_SHORT).show(); openAdmin() } }
                                    }
                                }
                                else -> main.post { openAdmin() }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Email, server, user and password, one after the other (the last account's server is suggested). */
    private fun editAdminAccount(a: Cloud.AdminAccount?) {
        val x = xtream()
        askText("Correo de Google", a?.email ?: "", "nombre@gmail.com") { email ->
            if (!email.contains("@")) { Toast.makeText(this, "Escribe un correo válido.", Toast.LENGTH_LONG).show(); return@askText }
            askText("Servidor", a?.base ?: x?.base ?: "https://", "https://servidor:puerto") { base ->
                askText("Usuario del servidor", a?.user ?: "", "") { user ->
                    askText("Contraseña del servidor", a?.pass ?: "", "") { pass ->
                        askText("Nota (opcional)", a?.note ?: "", "Ej.: nombre de la persona") { note ->
                            if (a != null && !a.email.equals(email.trim(), true)) cloud.deleteAccount(a.email) { }
                            cloud.saveAccount(Cloud.AdminAccount(email, base, user, pass, note)) { e ->
                                main.post { Toast.makeText(this, e ?: "Cuenta guardada.", Toast.LENGTH_SHORT).show(); openAdmin() }
                            }
                        }
                    }
                }
            }
        }
    }

    private val deintNames = arrayOf("Automático (canales en vivo)", "Siempre", "Nunca")

    /** Rebuilds the player so a video setting takes effect on what is playing. */
    private fun reopenPlayer() {
        if (player == null || castingTo != null) return
        val w = vod
        if (w != null) saveVodProgress()
        releasePlayer()
        val again = vod
        if (again != null) playVod(again) else if (channels.isNotEmpty()) play(current)
    }

    /** Google account: Seguir viendo, Ver más tarde, historial y opciones de canales en todos los equipos. */
    private fun openGoogleAccount() {
        if (!cloud.signedIn) {
            Toast.makeText(this, "Abriendo Google…", Toast.LENGTH_SHORT).show()
            cloud.signIn(this) { error ->
                when {
                    error != null -> Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    cloud.signedIn -> {
                        cloud.startWatching()
                        Toast.makeText(this, "Sesión iniciada: ${cloud.email}. Tus listas ya se sincronizan.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            return
        }
        showPicker("Cuenta de Google\n${cloud.email}\n${cloud.status}",
            listOf("Sincronizar ahora", "Cerrar sesión", "Borrar mis datos de la nube", "Política de privacidad"), -1) { pick ->
            when (pick) {
                2 -> main.post {
                    showPicker("¿Borrar tus datos de la nube?\nSe eliminan tu lista, historial, datos del servicio, Roku vinculados y tu cuenta en TVOD. Lo guardado en este equipo se mantiene.",
                        listOf("Borrar definitivamente", "Cancelar"), -1) { c ->
                        if (c == 0) cloud.deleteMyData { e -> main.post {
                            Toast.makeText(this, e?.let { "No se pudo borrar: $it" } ?: "Tus datos de la nube fueron borrados y la sesión se cerró.", Toast.LENGTH_LONG).show()
                        } }
                    }
                }
                3 -> main.post { showPrivacy() }
                0 -> cloud.syncNow { e -> Toast.makeText(this, e?.let { "No se pudo sincronizar: $it" } ?: "Sincronizado", Toast.LENGTH_LONG).show() }
                1 -> {
                    cloud.signOut()
                    Toast.makeText(this, "Sesión cerrada. Tus listas siguen guardadas en este equipo.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- picker

    private fun showPicker(title: String, options: List<String>, selected: Int, action: (Int) -> Unit) {
        pickerReturnFocus = currentFocus
        pickerTitle.text = title
        pickerOptions = options
        pickerSelected = selected
        pickerAction = action
        pickerAdapter.notifyDataSetChanged()
        main.removeCallbacks(hideVodBarTask)
        // While a movie plays, open in the upper half so the control bar stays visible.
        val h = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val rowH = dp(46)
        val maxList = if (vod != null) (h * 0.5f).toInt() - dp(90) else (h * (if (isTv) 0.85f else 0.7f)).toInt() - dp(90)
        val listH = if (isTv) options.size * (rowH + 1) else {
            // rows can take more than one line: measure them at the menu's width
            val screenW = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val w = minOf(dp(460), screenW - dp(32)) - dp(40)
            val spec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            options.indices.sumOf { i -> pickerAdapter.getView(i, null, pickerList).apply { measure(spec, free) }.measuredHeight + 1 }
        }
        (pickerList.layoutParams as LinearLayout.LayoutParams).height =
            listH.coerceAtMost(maxList.coerceAtLeast(rowH * 2))
        (pickerBox.layoutParams as FrameLayout.LayoutParams).apply {
            width = minOf(dp(460), (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - dp(32))
            gravity = if (vod != null) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
            topMargin = if (vod != null) dp(24) else 0
        }
        pickerBox.requestLayout()
        pickerLayer.animate().cancel()
        pickerLayer.alpha = 0f
        pickerBox.translationY = -dp(16).toFloat()
        pickerLayer.visibility = View.VISIBLE
        pickerLayer.animate().alpha(1f).setDuration(170).start()
        pickerBox.animate().translationY(0f).setDuration(170).start()
        pickerList.requestFocus()
        pickerList.setSelection(selected.coerceAtLeast(0))
    }

    /** Fades the menu out; [restoreFocus] = false when another screen is taking over. */
    private fun closePicker(restoreFocus: Boolean = true) {
        if (pickerLayer.visibility != View.VISIBLE) return
        if (castingTo == null) caster?.stopScan()
        remoteSender?.stop()
        pickerAction = null
        pickerLayer.animate().cancel()
        pickerLayer.animate().alpha(0f).setDuration(160).withEndAction {
            pickerLayer.visibility = View.GONE
            pickerLayer.alpha = 1f
        }.start()
        pickerBox.animate().translationY(-dp(12).toFloat()).setDuration(160).start()
        if (restoreFocus) {
            val back = pickerReturnFocus
            if (back != null && back.isShown) back.requestFocus() else root.requestFocus()
            if (vod != null) showVodBar()
        }
    }

    // ---------------------------------------------------------------- long press menu

    private fun downloadLabel(key: String) = if (downloads.get(key) != null) "Eliminar descarga" else "Descargar"

    /** Download (or delete the download of) a movie or episode. */
    private fun toggleDownload(w: Watch) {
        if (downloads.get(w.key) != null) {
            downloads.remove(w.key)
            Toast.makeText(this, "Descarga eliminada", Toast.LENGTH_SHORT).show()
        } else {
            val acc = xtream() ?: return
            if (w.ext.equals("m3u8", true)) {
                Toast.makeText(this, "Este contenido no se puede descargar.", Toast.LENGTH_SHORT).show(); return
            }
            val url = if (w.episode) acc.episodeUrl(w.id, w.ext) else acc.movieUrl(w.id, w.ext)
            confirmDownload(w, url)
            return
        }
        afterDownloadChange()
    }

    private fun gb(bytes: Long): String = when {
        bytes < 0 -> "?"
        bytes >= 1_000_000_000L -> String.format(Locale("es"), "%.1f GB", bytes / 1e9)
        else -> String.format(Locale("es"), "%.0f MB", bytes / 1e6)
    }

    /** Shows the size and the free space first, with a warning when it would not fit. */
    private fun confirmDownload(w: Watch, url: String) {
        if (player?.isPlaying == true && vod != null) saveVodProgress()
        Toast.makeText(this, "Calculando tamaño…", Toast.LENGTH_SHORT).show()
        Thread {
            val size = downloads.remoteSize(url)
            val free = downloads.freeBytes()
            main.post {
                if (isFinishing) return@post
                val fits = size < 0 || free < 0 || size + 200_000_000L < free
                val sizeText = if (size > 0) gb(size) else "tamaño desconocido"
                val title = if (fits) "${w.title}\nTamaño: $sizeText  ·  Libre: ${gb(free)}"
                    else "⚠ No hay espacio suficiente\n${w.title} ocupa $sizeText y quedan ${gb(free)} libres."
                val options = if (fits) listOf("Descargar ($sizeText)", "Cancelar")
                    else listOf("Descargar de todos modos", "Cancelar")
                showPicker(title, options, -1) { pick -> if (pick == 0) startDownload(w, url) }
            }
        }.start()
    }

    private fun startDownload(w: Watch, url: String) {
        run {
            if (downloads.start(w, url)) {
                topMode = 2
                Toast.makeText(this, "Descargando ${w.title}. Mientras baja, el servidor puede no permitir ver otra cosa al mismo tiempo.", Toast.LENGTH_LONG).show()
            } else Toast.makeText(this, "No se pudo iniciar la descarga.", Toast.LENGTH_SHORT).show()
        }
        afterDownloadChange()
    }

    private fun afterDownloadChange() {
        if (browser.visibility == View.VISIBLE) refreshContinue()
        if (gridMode == MODE_DOWNLOADS) setItems(downloads.list(browserSeries), downloadsLabel())
        if (::episodeList.isInitialized) episodeAdapter.notifyDataSetChanged()
    }

    private fun downloadsLabel() = "Descargas  ·  ${gb(downloads.freeBytes())} libres"

    private fun movieWatch(item: VodItem) = Watch(
        episode = false, id = item.id, ext = item.ext, title = item.title,
        subtitle = item.year, poster = item.poster,
    )

    private fun itemMenu(item: Any) {
        when (item) {
            is Download -> showPicker("${item.watch.title}\n${gb(downloads.fileBytes(item))} en el equipo  ·  ${gb(downloads.freeBytes())} libres",
                listOf("Reproducir", if (item.done || item.failed) "Eliminar descarga" else "Cancelar y eliminar descarga"), -1) { pick ->
                if (pick == 0) { if (item.done) playVod(item.watch.copy()) else onItem(item) } else toggleDownload(item.watch)
            }
            is VodItem -> {
                val inLater = later.contains(item)
                val open = if (item.series) "Abrir serie" else "Reproducir"
                val options = mutableListOf(open, if (inLater) "Quitar de Ver más tarde" else "Agregar a Ver más tarde")
                if (!item.series) options.add(downloadLabel("m:" + item.id))
                showPicker(item.title, options, -1) { pick ->
                    if (pick == 0) onItem(item)
                    else if (pick == 2) toggleDownload(movieWatch(item))
                    else {
                        if (inLater) later.remove(item) else later.add(item)
                        Toast.makeText(this, if (inLater) "Quitado de Ver más tarde" else "Agregado a Ver más tarde", Toast.LENGTH_SHORT).show()
                        if (!inLater) topMode = 1
                        refreshContinue()
                        if (gridMode == MODE_LATER) setItems(later.list(browserSeries), "Ver más tarde · todo")
                    }
                }
            }
            is Watch -> showPicker(item.title, listOf("Continuar", "Quitar de Seguir viendo", downloadLabel(item.key)), -1) { pick ->
                if (pick == 0) onItem(item)
                else if (pick == 2) toggleDownload(item)
                else {
                    history.remove(item)
                    refreshContinue()
                    if (gridMode == MODE_CONTINUE) setItems(history.continueWatching(browserSeries), "Seguir viendo · todo")
                }
            }
        }
    }

    private fun togglePause() {
        val p = player ?: return
        p.playWhenReady = !p.playWhenReady
        if (!p.playWhenReady) saveVodProgress()
        showVodBar()
    }

    private fun onBack() {
        when {
            pickerLayer.visibility == View.VISIBLE -> closePicker()
            account.visibility == View.VISIBLE -> closeAccount()
            ::more.isInitialized && more.visibility == View.VISIBLE -> moreBack()
            epgBox.visibility == View.VISIBLE && !portrait -> closeEpg()
            portrait && guideCollapsed && vod == null && browser.visibility != View.VISIBLE && panel.visibility != View.VISIBLE -> expandGuide()
            filterBox.visibility == View.VISIBLE -> closeFilter()
            panel.visibility == View.VISIBLE && panelSearch.visibility == View.VISIBLE -> closePanelSearch()
            panel.visibility == View.VISIBLE -> {
                hidePanel()
                armExit()
            }
            browser.visibility == View.VISIBLE -> browserBack()
            vod != null && vodBar.visibility == View.VISIBLE -> hideVodBar()
            vod != null -> leaveVod()
            setup.visibility == View.VISIBLE && channels.isNotEmpty() -> {
                hideSetup()
                play(current)
            }
            System.currentTimeMillis() - lastBack < 2500 -> finish()
            channels.isNotEmpty() -> showPanel()
            else -> armExit()
        }
    }

    private fun armExit() {
        lastBack = System.currentTimeMillis()
        Toast.makeText(this, "Presiona Atrás otra vez para salir", Toast.LENGTH_SHORT).show()
    }

    private fun typeDigit(d: Int) {
        if (digits.length >= 3) digits = ""
        digits += d
        numberView.text = digits
        numberView.visibility = View.VISIBLE
        main.removeCallbacks(jumpToDigits)
        main.postDelayed(jumpToDigits, 1500)
    }

    private val jumpToDigits = Runnable {
        val n = digits.toIntOrNull()
        digits = ""
        numberView.visibility = View.GONE
        if (n != null && n in 1..channels.size) play(n - 1)
    }

    // ---------------------------------------------------------------- touch (phones / tablets)

    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var dragging = false
    private var dragTarget = -1
    private var velocity: VelocityTracker? = null
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop }
    private var cardPending = false

    private fun onTouch(e: MotionEvent) {
        if (locked) {
            if (e.actionMasked == MotionEvent.ACTION_UP) showLockOnly()
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                tracking = true
                dragging = false
                dragTarget = -1
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                val dx = e.x - downX
                val dy = e.y - downY
                if (!dragging && tracking && canDrag()) {
                    // live: vertical drag changes channel; movies: horizontal drag seeks
                    if (vod == null && abs(dy) > slop * 2 && abs(dy) > abs(dx) * 1.3f) {
                        dragging = true
                        hideInfo.run()
                    } else if (vod != null && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.3f) {
                        dragging = true
                    } else if (vod != null && !isTv && abs(dy) > slop * 2 && abs(dy) > abs(dx) * 1.3f) {
                        // movies/series: left half = brightness, right half = volume
                        dragging = true
                        adjust = if (downX < root.width / 2f) 1 else 2
                        adjustStart = if (adjust == 1) currentBrightness() else currentVolume()
                    }
                }
                if (!dragging && (abs(dx) > slop * 2 || abs(dy) > slop * 2)) tracking = false
                if (dragging && vod == null) dragTo(dy)
                if (dragging && adjust != 0) {
                    val v = (adjustStart - dy / (root.height * 0.75f)).coerceIn(0f, 1f)
                    if (adjust == 1) setBrightness(v) else setVolume(v)
                    showAdjustHint(adjust == 1, v)
                }
            }
            MotionEvent.ACTION_UP -> {
                velocity?.addMovement(e)
                velocity?.computeCurrentVelocity(1000)
                val vy = velocity?.yVelocity ?: 0f
                val dx = e.x - downX
                val dy = e.y - downY
                val horizontalSwipe = abs(dx) > dp(80) && abs(dx) > abs(dy) * 1.5f
                when {
                    dragging && adjust != 0 -> {}
                    // one swipe = 10 s, like the buttons
                    dragging && vod != null -> seekBy(if (dx > 0) 10_000L else -10_000L)
                    dragging -> endDrag(dy, vy)
                    // live: finger to the right = channel list (from the left), to the left = guide (from the right)
                    !dragging && vod == null && !portrait && horizontalSwipe && !overlayOpen() && panel.visibility != View.VISIBLE ->
                        if (dx > 0) showPanel() else openEpg()
                    panel.visibility == View.VISIBLE && horizontalSwipe && dx < 0 -> hidePanel()
                    tracking && abs(dx) < slop * 2 && abs(dy) < slop * 2 -> onTap()
                }
                dragging = false
                tracking = false
                adjust = 0
                velocity?.recycle()
                velocity = null
            }
            MotionEvent.ACTION_CANCEL -> {
                adjust = 0
                if (dragging && vod == null) endDrag(0f, 0f)
                dragging = false
                tracking = false
            }
        }
    }

    /** Vertical swipe during movies: 0 none, 1 brightness, 2 volume. */
    private var adjust = 0
    private var adjustStart = 0f

    private fun currentVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    private var adjustHint: TextView? = null
    private val hideAdjustHint = Runnable { adjustHint?.animate()?.alpha(0f)?.setDuration(250)?.start() }

    /** Small glass pill (☀ / 🔊 and a percentage) while brightness or volume is changed by swiping. */
    private fun showAdjustHint(brightness: Boolean, v: Float) {
        val hint = adjustHint ?: text(15f, bold = true).apply {
            gravity = Gravity.CENTER
            compoundDrawablePadding = dp(8)
            setPadding(dp(16), dp(8), dp(18), dp(8))
            glassy(0xB3000000.toInt(), 18, 1)
            translationZ = dp(20).toFloat()
            root.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = topInset + dp(28) })
            adjustHint = this
        }
        (hint.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != topInset + dp(28)) { it.topMargin = topInset + dp(28); hint.layoutParams = it } }
        hint.setCompoundDrawablesWithIntrinsicBounds(if (brightness) R.drawable.ic_brightness else R.drawable.ic_volume, 0, 0, 0)
        hint.text = "${Math.round(v * 100)} %"
        hint.animate().cancel()
        hint.alpha = 1f
        hint.visibility = View.VISIBLE
        main.removeCallbacks(hideAdjustHint)
        main.postDelayed(hideAdjustHint, 900)
    }

    private fun canDrag() = !overlayOpen() && panel.visibility != View.VISIBLE &&
        (vod != null || channels.size > 1)

    /** Moves the video with the finger (up = next channel) while the next channel's card slides in. */
    private fun dragTo(dy: Float) {
        val h = videoBox()[1].toFloat()
        val target = neighbor(if (dy < 0) 1 else -1)
        if (target != dragTarget) {
            dragTarget = target
            fillCard(target)
        }
        surface.translationY = dy
        card.alpha = 1f
        card.translationX = 0f
        card.visibility = View.VISIBLE
        card.translationY = if (dy < 0) h + dy else -h + dy
    }

    private fun endDrag(dy: Float, vy: Float) {
        val h = videoBox()[1].toFloat()
        val fling = abs(vy) > dp(900) && (vy < 0) == (dy < 0)
        val commit = dragTarget >= 0 && dy != 0f && (abs(dy) > h * 0.25f || fling)
        if (commit) {
            val dir = if (dy < 0) -1f else 1f
            val target = dragTarget
            surface.animate().translationY(dir * h).setDuration(180).start()
            card.animate().translationY(0f).setDuration(180).withEndAction {
                surface.translationY = 0f
                cardPending = true
                play(target)
                main.removeCallbacks(cardTimeout)
                main.postDelayed(cardTimeout, 5000)
            }.start()
        } else {
            surface.animate().translationY(0f).setDuration(160).start()
            val away = if (card.translationY > 0) h else -h
            card.animate().translationY(away).setDuration(160).withEndAction { card.visibility = View.GONE }.start()
        }
    }

    private val cardTimeout = Runnable { fadeCard() }

    private fun fadeCard() {
        if (!cardPending || card.visibility != View.VISIBLE) return
        cardPending = false
        main.removeCallbacks(cardTimeout)
        card.animate().alpha(0f).setDuration(250).withEndAction {
            card.visibility = View.GONE
            card.alpha = 1f
        }.start()
    }

    private fun fillCard(index: Int) {
        val ch = channels.getOrNull(index) ?: return
        logos.load(ch.logo, cardLogo)
        cardName.text = "${ch.number}   ${ch.name}"
        val now = Guide.nowNext(guide[ch.tvgId], System.currentTimeMillis()).first
        cardNow.text = now?.let { "${hm.format(Date(it.start))} – ${hm.format(Date(it.stop))}   ${it.title}" } ?: ""
    }

    private fun onTap() {
        when {
            epgBox.visibility == View.VISIBLE && !portrait -> closeEpg()
            portrait && vod == null && !guideCollapsed -> {}
            overlayOpen() -> {}
            panel.visibility == View.VISIBLE -> hidePanel()
            vod != null -> if (vodBar.visibility == View.VISIBLE) hideVodBar() else { showVodBar(); showTopButtons() }
            info.visibility == View.VISIBLE && menuButton.visibility == View.VISIBLE -> hideInfo.run()
            else -> showInfo(true)
        }
    }

    // ---------------------------------------------------------------- program guide (EPG)

    private fun openEpg() {
        if (channels.isEmpty() || vod != null || portrait) return
        hideInfo.run()
        panel.visibility = View.GONE
        val rows = channels.filter { it.name !in hiddenChannels }.ifEmpty { channels }
        val currentRow = rows.indexOfFirst { it.number == channels.getOrNull(current)?.number }.coerceAtLeast(0)
        epgView.setData(rows, currentRow)
        if (guide.isEmpty()) refreshGuide(false)
        epgBox.animate().cancel()
        epgClosing = false
        epgBox.visibility = View.VISIBLE
        epgBox.translationY = 0f
        epgBox.translationX = root.width * 0.3f
        epgBox.alpha = 0f
        epgBox.animate().translationX(0f).alpha(1f).setDuration(220).start()
        epgView.requestFocus()
    }

    private var epgClosing = false

    private fun closeEpg() {
        if (epgBox.visibility != View.VISIBLE || epgClosing || portrait) return
        epgClosing = true
        root.requestFocus()
        epgBox.animate().cancel()
        epgBox.animate().translationX(epgBox.width.toFloat() * 0.6f).alpha(0f).setDuration(220).withEndAction {
            epgBox.visibility = View.GONE
            epgBox.translationX = 0f
            epgBox.alpha = 1f
            epgClosing = false
        }.start()
    }

    /** Finger dragging the guide to the right: it follows the finger; far enough closes it. */
    private var epgDragX = 0f
    private var epgDragging = false
    private var epgDragY = 0f
    private fun epgDrag(e: MotionEvent): Boolean {
        if (portrait) {
            // upright: drag the guide down to leave only the player
            val travel = (root.height - guideTopExpanded()).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { epgDragY = e.rawY; epgDragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - epgDragY
                    if (!epgDragging && dy > slop) { epgDragging = true; stopGuideAnim() }
                    if (epgDragging) guideProgress(1 - dy.coerceAtLeast(0f) / travel)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (epgDragging) settleGuide(open = (e.rawY - epgDragY) < travel * 0.3f)
                    val was = epgDragging
                    epgDragging = false
                    return was
                }
            }
            return epgDragging
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { epgDragX = e.rawX; epgDragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - epgDragX
                if (!epgDragging && dx > slop * 2) epgDragging = true
                if (epgDragging) epgBox.translationX = dx.coerceAtLeast(0f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (epgDragging) {
                    if (epgBox.translationX > dp(80)) closeEpg()
                    else epgBox.animate().translationX(0f).setDuration(160).start()
                }
                val was = epgDragging
                epgDragging = false
                return was
            }
        }
        return epgDragging
    }

    private val epgHost = object : EpgView.Host {
        override fun programs(channel: Channel) = guide[channel.tvgId]
        override fun logo(url: String) = logos.bitmap(url) { if (::epgView.isInitialized) epgView.invalidate() }
        override fun logoFailed(url: String) = logos.hasFailed(url)

        override fun onSelected(channel: Channel, program: Program?) {
            epgChannel.text = "${channel.number}   ${channel.name}"
            if (program == null) {
                epgTitle.text = "Sin información de guía"
                epgTime.text = ""
                epgDesc.text = ""
            } else {
                epgTitle.text = program.title
                val now = System.currentTimeMillis()
                val tag = when {
                    program.start <= now && program.stop > now -> "  ·  Ahora"
                    program.stop <= now -> "  ·  Ya emitido"
                    else -> ""
                }
                epgTime.text = hm.format(Date(program.start)) + " – " + hm.format(Date(program.stop)) + tag
                epgDesc.text = program.desc
            }
        }

        override fun onPullDown(e: MotionEvent) = epgDrag(e)

        override fun onPlay(channel: Channel) {
            val index = channels.indexOfFirst { it.number == channel.number }
            closeEpg()
            if (index >= 0 && index != current) play(index) else showInfo(false)
        }
    }

    // ---------------------------------------------------------------- overlays

    private val hideInfo = Runnable {
        if (portrait && guideCollapsed && vod == null) { if (browser.visibility != View.VISIBLE) hidePortraitChrome() }
        else if (!portrait || vod != null) info.visibility = View.GONE
        menuButton.visibility = View.GONE
        if (vod == null || locked) topButtons.visibility = View.GONE
    }

    /** Cast + picture-in-picture buttons (top right), only on phones/tablets. */
    private fun showTopButtons() {
        if (isTv || (portrait && vod == null && !locked)) return
        if (portrait) (topButtons.layoutParams as FrameLayout.LayoutParams).let {
            if (it.topMargin != topInset + dp(12)) { it.topMargin = topInset + dp(12); topButtons.layoutParams = it }
        } else (topButtons.layoutParams as FrameLayout.LayoutParams).let {
            if (it.topMargin != dp(SIDE_TOP)) { it.topMargin = dp(SIDE_TOP); topButtons.layoutParams = it }
        }
        castButton.visibility = if ((caster != null || remoteSender != null) && !locked) View.VISIBLE else View.GONE
        pipButton.visibility = if (pipAllowed && castingTo == null && !locked) View.VISIBLE else View.GONE
        infoButton.visibility = if (castingTo == null && !locked) View.VISIBLE else View.GONE
        lockButton.visibility = View.VISIBLE
        closeButton.visibility = if (vod != null && !locked && GLASS) View.VISIBLE else View.GONE
        if (GLASS) {
            val row = vod != null
            if ((topButtons.orientation == LinearLayout.HORIZONTAL) != row) {
                topButtons.orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                for (i in 0 until topButtons.childCount) {
                    val b = topButtons.getChildAt(i)
                    b.background = if (row) null else surfaceBg(0xE6101114.toInt(), 24)
                    if (Build.VERSION.SDK_INT >= 21) b.elevation = if (row) 0f else dp(6).toFloat()
                    (b.layoutParams as LinearLayout.LayoutParams).let {
                        it.bottomMargin = if (row) 0 else dp(10)
                        it.leftMargin = if (row) dp(6) else 0
                        b.layoutParams = it
                    }
                }
            }
        }
        topButtons.visibility = View.VISIBLE
        placeSideButtons()
        castButton.alpha = if (castingTo != null) 1f else 0.9f
        castButton.setColorFilter(if (castingTo != null) ACCENT else Color.WHITE)
    }

    private fun showInfo(touch: Boolean) {
        if (channels.isEmpty()) return
        if (portrait) {   // upright: the guide (or the card at the bottom) shows the programme
            updatePortraitBar()
            if (guideCollapsed) {
                if (touch && chromeShown && info.visibility == View.VISIBLE) hideInfo.run() else showPortraitChrome()
            }
            return
        }
        updateInfo()
        info.visibility = View.VISIBLE
        if (touch) {
            menuButton.visibility = View.VISIBLE
            showTopButtons()
        }
        main.removeCallbacks(hideInfo)
        main.postDelayed(hideInfo, if (touch) 6000 else 5000)
    }

    private fun updateInfo() {
        val ch = channels.getOrNull(current) ?: return
        logos.load(ch.logo, infoLogo)
        infoTitle.text = "${ch.number}   ${ch.name}"
        val now = System.currentTimeMillis()
        val (cur, next) = Guide.nowNext(guide[ch.tvgId], now)
        if (cur != null) {
            infoNow.text = "Ahora  ${hm.format(Date(cur.start))} – ${hm.format(Date(cur.stop))}   ${cur.title}"
            infoProgress.visibility = View.VISIBLE
            infoProgress.progress = (((now - cur.start) * 1000) / (cur.stop - cur.start).coerceAtLeast(1)).toInt()
        } else {
            infoNow.text = "Sin información de guía"
            infoProgress.visibility = View.INVISIBLE
        }
        infoNext.text = next?.let { "Después  ${hm.format(Date(it.start))}   ${it.title}" } ?: ""
        infoNext.visibility = if (next == null) View.GONE else View.VISIBLE
        if (ch.alts.isEmpty() || portrait) infoOptions.visibility = View.GONE
        else {
            val label = ch.options[altOverride?.takeIf { it < ch.options.size } ?: altIndex(ch)].label
            infoOptions.text = if (isTv) "$label  ·  mantén OK" else label
            infoOptions.visibility = View.VISIBLE
        }
    }

    private fun showPanel() {
        closePicker(restoreFocus = false)
        if (channels.isEmpty()) {
            // "Mis canales" still loading (or no server login yet)
            if (xtream() == null) startPhone()
            return
        }
        hideInfo.run()
        markTabs(panelTabs, TAB_LIVE)
        adapter.notifyDataSetChanged()
        if (panel.visibility != View.VISIBLE) {
            panel.alpha = 0f
            panel.translationX = -dp(60).toFloat()
            panel.visibility = View.VISIBLE
            panel.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
        list.requestFocus()
        val pos = shown.indexOf(current).coerceAtLeast(0)
        list.setSelectionFromTop(pos, dp(140))
    }

    private fun hidePanel() {
        if (panelSearch.visibility == View.VISIBLE) {
            panelSearch.visibility = View.GONE
            if (channelQuery.isNotEmpty()) {
                channelQuery = ""
                rebuildShown()
            }
        }
        hideKeyboard()
        panel.visibility = View.GONE
        root.requestFocus()
    }

    private var resumeNote: String? = null

    /** Center message; while a movie plays it sits higher so it never covers the control bar. */
    private fun showStatus(text: String) {
        status.text = text
        status.translationY = if (vod == null) 0f else if (GLASS) -dp(120).toFloat() else -root.height * 0.22f
        status.visibility = View.VISIBLE
    }

    private fun showingStatus() = ::status.isInitialized && status.visibility == View.VISIBLE

    private fun hideStatus() {
        status.visibility = View.GONE
    }

    private fun showSetup(message: String?) {
        hidePanel()
        hideStatus()
        releasePlayer()
        setupInput.setText(prefs.getString("list", "").orEmpty().ifEmpty { "https://tinyurl.com/" })
        setupInput.setSelection(setupInput.text.length)
        setupMessage.text = message ?: "Escribe la dirección de tu lista de canales (la misma del Roku)."
        setup.visibility = View.VISIBLE
        setupInput.requestFocus()
    }

    private fun hideSetup() {
        setup.visibility = View.GONE
        hideKeyboard()
        root.requestFocus()
    }

    private fun saveSetup() {
        val url = setupInput.text.toString().trim()
        if (!url.startsWith("http://") && !url.startsWith("https://") || url.length < 12) {
            setupMessage.text = "La dirección debe empezar con https://"
            return
        }
        prefs.edit().putString("list", url).apply()
        File(filesDir, "list.m3u").delete()
        channels = emptyList()
        current = 0
        start()
    }

    private fun showAccount(message: String?) {
        panel.visibility = View.GONE
        accServer.setText(prefs.getString("xt_server", "").orEmpty().ifEmpty { DEFAULT_SERVER })
        accUser.setText(prefs.getString("xt_user", "").orEmpty())
        accPass.setText(prefs.getString("xt_pass", "").orEmpty())
        accMessage.text = message ?: if (playlistAccount != null)
            "Tu lista ya trae la cuenta; lo que escribas aquí solo se usa si la quitas de la lista."
        else "Para ver películas y series escribe tu cuenta Xtream (se guarda solo en este equipo)."
        fitAccount()
        account.visibility = View.VISIBLE
        updateBackdrop()
        (if (accUser.text.isEmpty()) accUser else accServer).requestFocus()
    }

    /** Leaves the account form without saving (back gesture or "Cancelar"). */
    private fun closeAccount() {
        account.visibility = View.GONE
        hideKeyboard()
        updateBackdrop()
        if (onboardingPending) return
        if (browser.visibility != View.VISIBLE && vod == null) {
            if (player?.isPlaying != true) play(current)
            root.requestFocus()
        }
    }

    /** Fits the form to narrow phone screens (it was wider than the screen and got cut off). */
    private fun fitAccount() {
        val w = minOf(dp(560), resources.displayMetrics.widthPixels - dp(36 * 2 + 32))
        for (v in listOf(accMessage, accServer, accUser, accPass)) {
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { width = w }
        }
    }

    private fun saveAccount() {
        val acc = XtreamAccount(accServer.text.toString().trim(), accUser.text.toString().trim(), accPass.text.toString().trim())
        if (!acc.valid) {
            accMessage.text = "Completa servidor (https://…), usuario y clave."
            return
        }
        prefs.edit().putString("xt_server", acc.base).putString("xt_user", acc.user).putString("xt_pass", acc.pass).apply()
        categoryCache.clear()
        itemCache.clear()
        catalogCache.clear()
        cats = emptyList()
        account.visibility = View.GONE
        hideKeyboard()
        if (onboardingPending) { finishOnboarding(); return }
        if (favDoc == null) { startPhone(); return }
        openBrowser(pendingSeries)
    }

    // ---------------------------------------------------------------- UI helpers

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun text(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun box(color: Int, radius: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    /**
     * Floating surface. TV app: the plain [tvColor] box. Phone app: "liquid glass" — a
     * translucent smoky fill, a soft light sheen at the top and a thin bright rim.
     * [level] 0 = light (bars, buttons), 1 = panels, 2 = dialogs (more opaque, easier to read).
     */
    private fun surfaceBg(tvColor: Int, tvRadius: Int, level: Int = 0, radius: Int = tvRadius + 8): Drawable {
        if (!GLASS) return box(tvColor, tvRadius)
        val r = dp(radius).toFloat()
        val (top, bottom) = when (level) {
            0 -> 0x80262A33.toInt() to 0x99121418.toInt()
            1 -> 0xB3262A33.toInt() to 0xC70F1114.toInt()
            else -> 0xD92A2E37.toInt() to 0xE6121418.toInt()
        }
        val fill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply { cornerRadius = r }
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x2EFFFFFF, 0x0AFFFFFF, 0x00FFFFFF)).apply { cornerRadius = r }
        val rim = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = r
            setStroke(dp(1).coerceAtLeast(1), 0x40FFFFFF)
        }
        return LayerDrawable(arrayOf(fill, sheen, rim))
    }

    /** Applies [surfaceBg] plus a soft shadow on phones. */
    private fun View.glassy(tvColor: Int, tvRadius: Int, level: Int = 0, radius: Int = tvRadius + 8) {
        background = surfaceBg(tvColor, tvRadius, level, radius)
        if (GLASS && Build.VERSION.SDK_INT >= 21) elevation = dp(if (level == 0) 6 else 10).toFloat()
    }

    // ---------------------------------------------------------------- blur behind the glass (phones, Android 12+)

    private var blurred = false
    private var blurRadius = 0f
    private var blurAnim: ValueAnimator? = null

    /** Blurs the video while a panel, the guide or a menu is open (like ColorOS / iOS). */
    private fun updateBackdrop() {
        if (!GLASS || Build.VERSION.SDK_INT < 31 || !::surface.isInitialized) return
        val want = !(Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode) && (panel.visibility == View.VISIBLE || (epgBox.visibility == View.VISIBLE && !portrait) ||
            pickerLayer.visibility == View.VISIBLE || filterBox.visibility == View.VISIBLE ||
            setup.visibility == View.VISIBLE || account.visibility == View.VISIBLE)
        if (want == blurred) return
        blurred = want
        blurAnim?.cancel()
        blurAnim = ValueAnimator.ofFloat(blurRadius, if (want) dp(26).toFloat() else 0f).apply {
            duration = 240
            addUpdateListener {
                blurRadius = it.animatedValue as Float
                surface.setRenderEffect(if (blurRadius < 0.5f) null
                    else RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP))
            }
            start()
        }
    }

    /** Blue when focused (remote) or pressed (touch), [base] otherwise. */
    private fun focusBg(radius: Int = 10, base: Int = Color.TRANSPARENT): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), box(BLUE, radius))
        addState(intArrayOf(android.R.attr.state_pressed), box(BLUE, radius))
        addState(intArrayOf(), if (base == Color.TRANSPARENT) ColorDrawable(Color.TRANSPARENT) else box(base, radius))
    }

    private fun input(hint: String, password: Boolean = false) = EditText(this).apply {
        setTextColor(Color.WHITE)
        setHintTextColor(HINT)
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or
            if (password) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_NEXT
        // dark field with a yellow edge when focused (the system's default was white on white on some phones)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(10).toFloat(); setStroke(dp(2), ACCENT) })
            addState(intArrayOf(), GradientDrawable().apply { setColor(0x22FFFFFF); cornerRadius = dp(10).toFloat() })
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun styledList() = ListView(this).apply {
        divider = ColorDrawable(0x22FFFFFF)
        dividerHeight = 1
        selector = box(BLUE, 8)
        isVerticalScrollBarEnabled = false
        itemsCanFocus = false
        isFocusable = true
    }

    private fun iconButton(icon: Int, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = focusBg(22)
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** "Canales  Películas  Series" (+ optional search / filter icons). Same fixed size everywhere. */
    private fun topBar(onSearch: (() -> Unit)?, onFilter: (() -> Unit)?): Pair<LinearLayout, List<TextView>> {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // phones also get "Más canales" (the provider's whole list, by its categories)
        val labels = listOf("Canales", "Películas", "Series", "Más canales")
        val tabs = labels.mapIndexed { i, label ->
            text(if (isTv) 15f else 14f, bold = true).apply {
                this.text = label
                gravity = Gravity.CENTER
                background = focusBg()
                isFocusable = true
                isClickable = true
                setOnClickListener { onTab(i) }
            }
        }
        if (isTv) tabs.forEach {
            it.setPadding(dp(11), 0, dp(11), 0)
            bar.addView(it, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(3) })
        }
        else tabs.forEach {
            it.setPadding(dp(10), 0, dp(10), 0)
            bar.addView(it, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(2) })
        }
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        fun icon(res: Int, action: () -> Unit) = iconButton(res, action).apply {
            if (isTv) setPadding(dp(7), dp(7), dp(7), dp(7))
            else { setPadding(dp(8), dp(8), dp(8), dp(8)); background = surfaceBg(0xE6101114.toInt(), 19, 0, 19) }
        }
        val s = if (isTv) dp(34) else dp(36)
        val gap = if (isTv) dp(2) else dp(5)
        if (onSearch != null) bar.addView(icon(R.drawable.ic_search, onSearch), LinearLayout.LayoutParams(s, s))
        if (onFilter != null) bar.addView(icon(R.drawable.ic_filter, onFilter), LinearLayout.LayoutParams(s, s).apply { leftMargin = gap })
        bar.addView(icon(R.drawable.ic_settings) { openSettings() }, LinearLayout.LayoutParams(s, s).apply { leftMargin = gap })
        return bar to tabs
    }

    private fun searchBox(hint: String) = input(hint).apply {
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        background = box(0x33FFFFFF, 8)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        visibility = View.GONE
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }
            setOnTouchListener { _, e -> onTouch(e); true }
            if (GLASS) viewTreeObserver.addOnGlobalLayoutListener { updateBackdrop(); syncSliders() }
        }
        surface = if (GLASS) TextureView(this) else SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        altLayer = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(altLayer, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        if (alt.available) alt.attach(altLayer)
        shutter = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        root.addView(shutter, FrameLayout.LayoutParams(-1, -1))
        // while casting: the channel's logo instead of a frozen picture
        castLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            // grey tile: many logos are dark (HBO…) and vanish on black
            background = logoTile()
            setPadding(dp(14), dp(10), dp(14), dp(10))
            clipToOutline = true
        }
        (shutter as FrameLayout).addView(castLogo, FrameLayout.LayoutParams(dp(150), dp(84), Gravity.CENTER).apply { bottomMargin = dp(34) })
        castLabel = TextView(this).apply {
            setTextColor(0xE6FFFFFF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            maxLines = 3
            visibility = View.GONE
            setPadding(dp(16), 0, dp(16), 0)
        }
        (shutter as FrameLayout).addView(castLabel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { topMargin = dp(84) })

        // Card of the channel that slides in while swiping
        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
        }
        cardLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            // phones: the logo sits on a rounded grey tile (like Apple TV icons), so black logos show on black
            if (GLASS) { background = logoTile(); setPadding(dp(18), dp(14), dp(18), dp(14)) }
        }
        card.addView(cardLogo, LinearLayout.LayoutParams(dp(220), dp(124)).apply { bottomMargin = dp(18) })
        cardName = text(30f, bold = true).apply { gravity = Gravity.CENTER }
        cardNow = text(18f, MUTED).apply { gravity = Gravity.CENTER }
        card.addView(cardName)
        card.addView(cardNow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        root.addView(card, FrameLayout.LayoutParams(-1, -1))

        // Bottom info banner (live)
        // Phones get a compact card (on a TV it is read from the sofa)
        val compact = !isTv
        info = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (compact) setPadding(dp(12), dp(8), dp(10), dp(8)) else setPadding(dp(20), dp(14), dp(20), dp(14))
            glassy(0xE6101114.toInt(), if (compact) 12 else 14)
            visibility = View.GONE
        }
        infoLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        info.addView(infoLogo, if (compact) LinearLayout.LayoutParams(dp(64), dp(36)).apply { rightMargin = dp(12) }
            else LinearLayout.LayoutParams(dp(120), dp(68)).apply { rightMargin = dp(18) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        infoTitle = text(if (compact) 15f else 24f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        infoNow = text(if (compact) 13f else 18f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        infoNext = text(if (compact) 12f else 16f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        infoProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        col.addView(infoTitle)
        col.addView(infoNow)
        col.addView(infoProgress, LinearLayout.LayoutParams(-1, dp(if (compact) 3 else 6)).apply {
            topMargin = dp(if (compact) 3 else 4); bottomMargin = dp(if (compact) 2 else 4)
        })
        col.addView(infoNext)
        info.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        info.setOnTouchListener { _, e -> cardTouch(e) }
        info.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            // the icon row sits right above the card, whatever height the card really got
            if (bottom > top && portrait && guideCollapsed && vod == null && ::portraitBar.isInitialized) {
                (portraitBar.layoutParams as FrameLayout.LayoutParams).let {
                    val want = bottomInset + dp(14) + (bottom - top)
                    if (it.gravity == Gravity.BOTTOM && it.bottomMargin != want) {
                        it.bottomMargin = want
                        portraitBar.post { portraitBar.layoutParams = it }
                    }
                }
            }
        }
        // ⇄ Opción N: other streams of the same channel
        infoOptions = text(if (compact) 13f else 16f, bold = true).apply {
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_swap, 0, 0, 0)
            compoundDrawablePadding = dp(6)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(if (compact) 7 else 9), dp(14), dp(if (compact) 7 else 9))
            background = box(0x33FFFFFF, 20)
            isClickable = true
            visibility = View.GONE
            setOnClickListener { chooseOption() }
        }
        info.addView(infoOptions, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        root.addView(info, if (compact) FrameLayout.LayoutParams(dp(600), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(14)
        } else FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(40); rightMargin = dp(40); bottomMargin = dp(28)
        })

        fun roundButton(icon: Int, action: () -> Unit) = ImageView(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            glassy(0xE6101114.toInt(), 24)
            isClickable = true
            setOnClickListener { action() }
        }

        // Round icon button (touch) that opens the side panel (channels, movies, series)
        menuButton = roundButton(R.drawable.ic_menu) { showPanel() }.apply { visibility = View.GONE }
        menuButton.setPadding(dp(10), dp(10), dp(10), dp(10))
        root.addView(menuButton, FrameLayout.LayoutParams(dp(SIDE_BUTTON), dp(SIDE_BUTTON), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(SIDE_TOP); leftMargin = dp(24)
        })
        leftButtons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        sidePlay = roundButton(R.drawable.ic_pause) { toggleLivePause() }
        sideFav = roundButton(R.drawable.ic_star_border) { toggleFavoriteCurrent() }
        listOf(sidePlay, sideFav).forEach {
            it.setPadding(dp(10), dp(10), dp(10), dp(10))
            leftButtons.addView(it, LinearLayout.LayoutParams(dp(SIDE_BUTTON), dp(SIDE_BUTTON)).apply { topMargin = dp(10) })
        }
        root.addView(leftButtons, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(SIDE_TOP + SIDE_BUTTON); leftMargin = dp(24)
        })
        if (!isTv) root.viewTreeObserver.addOnPreDrawListener {
            // they come and go with the menu button (live channels, sideways)
            val want = if (menuButton.visibility == View.VISIBLE && !portrait && vod == null && !locked && channels.isNotEmpty()) View.VISIBLE else View.GONE
            if (leftButtons.visibility != want) {
                leftButtons.visibility = want
                if (want == View.VISIBLE) { updatePlayButton(); updateFavButton() }
                false
            } else true
        }

        // Cast + PiP (phones/tablets only)
        // Right side, one column centred in the black bar: cast, picture in picture, stream info
        topButtons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        castButton = roundButton(R.drawable.ic_cast) { castMenu() }
        pipButton = roundButton(R.drawable.ic_pip) { enterPipNow(onlyIfPlaying = false) }
        infoButton = roundButton(R.drawable.ic_info) { toggleStats() }
        lockButton = roundButton(R.drawable.ic_lock_open) { toggleLock() }
        closeButton = roundButton(R.drawable.ic_close) { onBack() }.apply { visibility = View.GONE }
        listOf(castButton, pipButton, infoButton, lockButton, closeButton).forEach {
            it.setPadding(dp(10), dp(10), dp(10), dp(10))
            topButtons.addView(it, LinearLayout.LayoutParams(dp(SIDE_BUTTON), dp(SIDE_BUTTON)).apply { bottomMargin = dp(10) })
        }
        root.addView(topButtons, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(SIDE_TOP); rightMargin = dp(24)
        })

        // Brightness (left) and volume (right) sliders, lower half of each side
        brightSlider = VerticalSlider(this, getDrawable(R.drawable.ic_brightness)!!.mutate()).apply {
            background = surfaceBg(0xE6101114.toInt(), 22, 0, 22)
            visibility = View.GONE
            onChange = { setBrightness(it) }
            onTouchState = { holdControls(it) }
        }
        volSlider = VerticalSlider(this, getDrawable(R.drawable.ic_volume)!!.mutate()).apply {
            background = surfaceBg(0xE6101114.toInt(), 22, 0, 22)
            visibility = View.GONE
            onChange = { setVolume(it) }
            onTouchState = { holdControls(it) }
        }
        root.addView(brightSlider, FrameLayout.LayoutParams(dp(SIDE_BUTTON), dp(140), Gravity.TOP or Gravity.START))
        root.addView(volSlider, FrameLayout.LayoutParams(dp(SIDE_BUTTON), dp(140), Gravity.TOP or Gravity.END))

        // Minimal stream info (resolution · fps) over the video, toggled with (i)
        statsView = text(12f, bold = true).apply {
            maxLines = 12
            ellipsize = null
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            glassy(0xB3000000.toInt(), 14)
            visibility = View.GONE
        }
        root.addView(statsView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(14)
        })
        if (GLASS) buildPortraitBar()

        // Bottom bar (movies / series)
        vodBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(14))
            glassy(0xE6101114.toInt(), 14)
            visibility = View.GONE
        }
        val compactBar = GLASS
        if (compactBar) {
            vodBar.setPadding(dp(18), dp(8), dp(14), dp(8))
            vodBar.gravity = Gravity.CENTER_VERTICAL
        }
        vodTitle = text(if (compactBar) 17f else 24f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        vodSub = text(if (compactBar) 13f else 17f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        vodProgress = SeekBar(this).apply {
            max = 1000
            keyProgressIncrement = 10
            isFocusable = true
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = timelinePreview(progress, fromUser)
                override fun onStartTrackingTouch(bar: SeekBar) {
                    seekDragging = true
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    seekDragging = false
                    val p = player ?: return
                    val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
                    p.seekTo(dur * bar.progress / 1000)
                    showVodBar()
                }
            })
        }
        vodTime = text(if (compactBar) 13f else 17f, if (compactBar) MUTED else Color.WHITE)
        vodRemain = text(13f, MUTED).apply { gravity = Gravity.END }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        vodBar.isClickable = true
        if (!compactBar) {
            vodBar.addView(vodTitle)
            vodBar.addView(vodSub)
            vodBar.addView(vodProgress, LinearLayout.LayoutParams(-1, dp(28)).apply { topMargin = dp(4); bottomMargin = dp(2) })
            vodBar.addView(vodTime)
        } else {
            // Apple TV style: no box; small line above a bold title, icons on the right,
            // a thin timeline, elapsed time on the left and time left on the right
            vodBar.background = null
            vodBar.setPadding(0, 0, 0, 0)
            if (Build.VERSION.SDK_INT >= 21) vodBar.elevation = 0f
            vodTitle.textSize = 20f
            vodSub.textSize = 13f
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(vodSub)
            names.addView(vodTitle)
            head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(controls, LinearLayout.LayoutParams(-2, -2))
            vodBar.addView(head, LinearLayout.LayoutParams(-1, -2))
            // thin timeline with a small white knob
            val track = GradientDrawable().apply { setColor(0x59FFFFFF); cornerRadius = dp(2).toFloat() }
            val fill = android.graphics.drawable.ClipDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(2).toFloat() },
                Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
            vodProgress.progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
                setId(0, android.R.id.background); setId(1, android.R.id.progress)
            }
            vodProgress.thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setSize(dp(14), dp(14)) }
            vodProgress.splitTrack = false
            vodProgress.minimumHeight = dp(4)
            if (Build.VERSION.SDK_INT >= 29) { vodProgress.minHeight = dp(4); vodProgress.maxHeight = dp(4) }
            vodProgress.setPadding(dp(8), 0, dp(8), 0)
            head.setPadding(dp(8), 0, 0, 0)
            vodBar.addView(vodProgress, LinearLayout.LayoutParams(-1, dp(28)).apply { topMargin = dp(8) })
            val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
            times.addView(vodTime, LinearLayout.LayoutParams(0, -2, 1f))
            times.addView(vodRemain, LinearLayout.LayoutParams(-2, -2))
            vodBar.addView(times, LinearLayout.LayoutParams(-1, -2))
        }
        fun control(label: String, action: () -> Unit) = text(if (compactBar) 13f else 16f, bold = true).apply {
            this.text = label
            gravity = Gravity.CENTER
            if (compactBar) setPadding(dp(11), dp(6), dp(11), dp(6)) else setPadding(dp(14), dp(8), dp(14), dp(8))
            background = focusBg(18, 0x22FFFFFF)
            isFocusable = true
            isClickable = true
            setOnClickListener {
                action()
                if (vod != null) showVodBar()
            }
        }
        btnPlay = control("❚❚  Pausa") { togglePause() }
        fun iconControl(icon: Int, action: () -> Unit) = text(1f).apply {
            setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            isClickable = true
            setOnClickListener { action(); if (vod != null) showVodBar() }
        }
        val extras = if (compactBar) listOf(
            iconControl(R.drawable.ic_subtitles) { chooseTrack(C.TRACK_TYPE_TEXT) },
            iconControl(R.drawable.ic_audio) { chooseTrack(C.TRACK_TYPE_AUDIO) },
            iconControl(R.drawable.ic_aspect) { chooseAspect() },
        ) else listOf(
            control("Audio") { chooseTrack(C.TRACK_TYPE_AUDIO) },
            control("Subtítulos") { chooseTrack(C.TRACK_TYPE_TEXT) },
            control("Aspecto") { chooseAspect() },
            control("Info") { toggleStats() },
        )
        vodControls = if (compactBar) extras else listOf(
            control("−10 s") { seekBy(-10_000) },
            btnPlay,
            control("+10 s") { seekBy(10_000) },
        ) + extras
        vodControls.forEach { controls.addView(it, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(if (compactBar) 2 else 8) }) }
        if (!compactBar) vodBar.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Phones: separate round buttons in the middle of the picture
        vodCenter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        fun bigButton(icon: Int, size: Int, action: () -> Unit) = ImageView(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = size / 8
            setPadding(pad, pad, pad, pad)
            isClickable = true
            // press: sinks a little; release: springs back
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.8f).scaleY(0.8f).alpha(0.7f).setDuration(110).setInterpolator(ease).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320).setInterpolator(OvershootInterpolator(2.2f)).start()
                }
                false
            }
            setOnClickListener {
                action()
                showVodBar()
            }
        }
        // ⟲ / ⟳: the arrow spins a little and a "−10 s" / "+10 s" floats away
        fun seekFeedback(v: View, forward: Boolean) {
            v.animate().cancel()
            v.rotation = 0f
            v.animate().rotation(if (forward) 50f else -50f).setDuration(120).setInterpolator(ease).withEndAction {
                v.animate().rotation(0f).setDuration(300).setInterpolator(OvershootInterpolator(1.6f)).start()
            }.start()
            val label = text(15f, bold = true).apply { this.text = if (forward) "+10 s" else "−10 s" }
            root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
            label.post {
                val loc = IntArray(2); v.getLocationInWindow(loc)
                val rl = IntArray(2); root.getLocationInWindow(rl)
                label.translationZ = dp(14).toFloat()
                label.x = (loc[0] - rl[0] + v.width / 2 - label.width / 2).toFloat()
                label.y = (loc[1] - rl[1] - label.height - dp(6)).toFloat()
                label.alpha = 0f
                label.animate().alpha(1f).translationYBy(-dp(14).toFloat()).setDuration(160).withEndAction {
                    label.animate().alpha(0f).translationYBy(-dp(10).toFloat()).setStartDelay(250).setDuration(260)
                        .withEndAction { root.removeView(label) }.start()
                }.start()
            }
        }
        lateinit var back10: ImageView
        lateinit var fwd10: ImageView
        centerPlay = bigButton(R.drawable.ic_pause, 64) {
            togglePause()
            // icon swap with a quick shrink / grow
            centerPlay.tag = "anim"
            centerPlay.animate().scaleX(0.55f).scaleY(0.55f).alpha(0f).setDuration(90).withEndAction {
                centerPlay.setImageResource(if (player?.playWhenReady == true) R.drawable.ic_pause else R.drawable.ic_play)
                centerPlay.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260)
                    .setInterpolator(OvershootInterpolator(2f)).withEndAction { centerPlay.tag = null }.start()
            }.start()
        }
        back10 = bigButton(R.drawable.ic_replay10, 46) { seekBy(-10_000); seekFeedback(back10, false) }
        fwd10 = bigButton(R.drawable.ic_forward10, 46) { seekBy(10_000); seekFeedback(fwd10, true) }
        vodCenter.addView(back10, LinearLayout.LayoutParams(dp(46), dp(46)))
        vodCenter.addView(centerPlay, LinearLayout.LayoutParams(dp(64), dp(64)).apply { leftMargin = dp(52); rightMargin = dp(52) })
        vodCenter.addView(fwd10, LinearLayout.LayoutParams(dp(46), dp(46)))

        subtitleText = text(24f).apply {
            maxLines = 4
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            setPadding(dp(10), dp(2), dp(10), dp(2))
            setBackgroundColor(0x66000000)
            visibility = View.GONE
        }
        root.addView(subtitleText, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(48); leftMargin = dp(60); rightMargin = dp(60)
        })
        root.addView(vodBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(40); rightMargin = dp(40); bottomMargin = dp(28)
        })
        root.addView(vodCenter, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // dark fade at the top and bottom while the controls are up (keeps white text readable)
        vodScrim = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99000000.toInt(), 0x22000000, 0x22000000, 0x22000000, 0xCC000000.toInt()))
            visibility = View.GONE
        }
        root.addView(vodScrim, root.indexOfChild(vodBar), FrameLayout.LayoutParams(-1, -1))

        status = text(22f).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(14), dp(24), dp(14))
            glassy(0xCC000000.toInt(), 12, 1)
            visibility = View.GONE
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Channel side panel
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            if (GLASS) glassy(0, 0, 1, 26) else setBackgroundColor(0xF2000000.toInt())
            setPadding(dp(14), dp(14), dp(14), dp(10))
            visibility = View.GONE
        }
        val (panelBar, pTabs) = topBar({ togglePanelSearch() }, { openFilter(TAB_LIVE) })
        panelTabs = pTabs
        panel.addView(panelBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        panelSearch = searchBox("Buscar canal").apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    channelQuery = s?.toString().orEmpty()
                    rebuildShown()
                }
            })
            setOnEditorActionListener { _, _, _ -> hideKeyboard(); list.requestFocus(); true }
        }
        panel.addView(panelSearch, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        list = styledList().apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                when {
                    position < shown.size -> {
                        hidePanel()
                        play(shown[position])
                    }
                    position == shown.size -> openSettings()
                    position == shown.size + 1 -> {
                        pendingSeries = false
                        showAccount(null)
                    }
                    else -> { hidePanel(); openGuideSources() }
                }
            }
        }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(text(13f, HINT).apply {
            this.text = "OK: ver  ·  Atrás: cerrar  ·  ▲▼ en pantalla cambia canal"
        })
        root.addView(panel, FrameLayout.LayoutParams(dp(if (isTv) 500 else 400), -1, Gravity.START).apply {
            if (GLASS) setMargins(dp(10), dp(10), 0, dp(10))
        })

        // Movies / series browser
        browser = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            if (GLASS) background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFA1A1C22.toInt(), 0xFF070809.toInt()))
            else setBackgroundColor(0xFA000000.toInt())
            setPadding(dp(24), dp(14), dp(24), dp(4))
            visibility = View.GONE
        }
        val (browserBar, bTabs) = topBar(null, null)
        browserTabs = bTabs
        browser.addView(browserBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        val content = FrameLayout(this)
        grid = ListView(this).apply {
            divider = null
            dividerHeight = 0
            selector = ColorDrawable(Color.TRANSPARENT)
            itemsCanFocus = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
        }
        // Header 1: "Seguir viendo"
        continueBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        topToggleContinue = text(17f, bold = true).apply {
            this.text = "Seguir viendo"
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isFocusable = true
            isClickable = true
            setOnClickListener { switchTop(0) }
            setOnFocusChangeListener { _, has -> if (has) { switchTop(0); scrollCatalogTop() } }
        }
        topToggleLater = text(17f, bold = true).apply {
            this.text = "Ver más tarde"
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isFocusable = true
            isClickable = true
            setOnClickListener { switchTop(1) }
            setOnFocusChangeListener { _, has -> if (has) { switchTop(1); scrollCatalogTop() } }
        }
        topHead.addView(topToggleContinue, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        topHead.addView(topToggleLater, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        topToggleDownloads = text(17f, bold = true).apply {
            this.text = "Descargas"
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isFocusable = true
            isClickable = true
            setOnClickListener { switchTop(2) }
            setOnFocusChangeListener { _, has -> if (has) { switchTop(2); scrollCatalogTop() } }
        }
        topHead.addView(topToggleDownloads)
        // left/right between "Seguir viendo", "Ver más tarde" and "Descargas" (the list sent the focus
        // down to the posters instead)
        val toggles = listOf(topToggleContinue, topToggleLater, topToggleDownloads)
        toggles.forEach { t ->
            t.setOnKeyListener { v, keyCode, event ->
                if (keyCode != KeyEvent.KEYCODE_DPAD_RIGHT && keyCode != KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val shown = toggles.filter { it.visibility == View.VISIBLE }
                    val i = shown.indexOf(v)
                    shown.getOrNull(if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) i + 1 else i - 1)?.requestFocus()
                }
                true
            }
        }
        continueBox.addView(topHead, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4); bottomMargin = dp(8) })
        continueRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        continueBox.addView(continueRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        grid.addHeaderView(continueBox, null, false)
        // Header 2: categories + search + filter
        val catalogHead = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chipsLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
        }
        chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipsScroll.addView(chipsRow)
        chipsLine.addView(chipsScroll, LinearLayout.LayoutParams(0, -2, 1f))
        chipsLine.addView(iconButton(R.drawable.ic_search) { toggleBrowserSearch() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(10) })
        chipsLine.addView(iconButton(R.drawable.ic_filter) { openFilter(if (browserSeries) TAB_SERIES else TAB_MOVIES) },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        catalogHead.addView(chipsLine, LinearLayout.LayoutParams(-1, -2))
        browserSearch = searchBox("Buscar en todo el catálogo").apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    main.removeCallbacks(searchDebounce)
                    if ((s?.length ?: 0) >= 2) main.postDelayed(searchDebounce, 900)
                }
            })
            setOnEditorActionListener { _, _, _ ->
                main.removeCallbacks(searchDebounce)
                runSearch(text.toString())
                hideKeyboard()
                true
            }
        }
        catalogHead.addView(browserSearch, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        gridLabel = text(15f, MUTED).apply { visibility = View.GONE }
        catalogHead.addView(gridLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); leftMargin = dp(6) })
        browserMessage = text(18f, MUTED).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(0, dp(30), 0, dp(30))
            visibility = View.GONE
        }
        catalogHead.addView(browserMessage, LinearLayout.LayoutParams(-1, -2))
        catalogHead.setPadding(0, 0, 0, dp(8))
        grid.addHeaderView(catalogHead, null, false)
        grid.adapter = rowAdapter
        content.addView(grid, FrameLayout.LayoutParams(-1, -1))

        // Series detail: poster + episodes
        seriesView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isClickable = true
            // phones: no box of its own, it shares the catalogue's background (the grid is hidden meanwhile)
            if (!GLASS) setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
        }
        val seriesLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        seriesPoster = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(if (GLASS) 0xFF1E2027.toInt() else 0xFF1C1D21.toInt(), 8)
        }
        seriesLeft.addView(seriesPoster, LinearLayout.LayoutParams(dp(180), dp(270)))
        seriesText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        seriesTitle = text(20f, bold = true).apply { maxLines = 3 }
        seriesText.addView(seriesTitle, LinearLayout.LayoutParams(-1, -2))
        seriesInfo = text(15f, MUTED).apply { maxLines = 3 }
        seriesText.addView(seriesInfo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        seriesLeft.addView(seriesText, LinearLayout.LayoutParams(dp(180), -2).apply { topMargin = dp(10) })
        seriesView.addView(seriesLeft, LinearLayout.LayoutParams(-2, -1).apply { rightMargin = dp(24) })
        seriesHeader = seriesLeft
        val seriesRight = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        seriesBody = seriesRight
        seasonScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        seasonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        seasonScroll.addView(seasonRow)
        seriesRight.addView(seasonScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        episodeList = styledList().apply {
            adapter = episodeAdapter
            setOnItemClickListener { _, _, position, _ ->
                val s = openSeries ?: return@setOnItemClickListener
                seasonEpisodes.getOrNull(position)?.let { playVod(episodeWatch(s, it)) }
            }
            setOnItemLongClickListener { _, _, position, _ ->
                val s = openSeries ?: return@setOnItemLongClickListener false
                val e = seasonEpisodes.getOrNull(position) ?: return@setOnItemLongClickListener false
                val w = episodeWatch(s, e)
                showPicker(cleanEpisodeTitle(e.title, e.number), listOf("Reproducir", downloadLabel(w.key)), -1) { pick ->
                    if (pick == 0) playVod(w) else toggleDownload(w)
                }
                true
            }
        }
        seriesRight.addView(episodeList, LinearLayout.LayoutParams(-1, 0, 1f))
        seriesView.addView(seriesRight, LinearLayout.LayoutParams(0, -1, 1f))
        content.addView(seriesView, FrameLayout.LayoutParams(-1, -1))
        browser.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(browser, FrameLayout.LayoutParams(-1, -1))
        grid.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol) {
                measureTiles()
                if (browser.visibility == View.VISIBLE) {
                    refreshContinue()
                    rowAdapter.notifyDataSetChanged()
                }
            }
        }

        numberView = text(48f, bold = true).apply {
            setPadding(dp(18), dp(6), dp(18), dp(6))
            glassy(0xCC000000.toInt(), 12, 1)
            visibility = View.GONE
        }
        root.addView(numberView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(30); rightMargin = dp(40)
        })

        // Hide categories / channels dialog
        filterBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(24), dp(20), dp(24), dp(16))
            glassy(0xFF101114.toInt(), 16, 2)
            visibility = View.GONE
        }
        filterTitle = text(22f, bold = true)
        filterBox.addView(filterTitle)
        filterBox.addView(text(15f, MUTED).apply { this.text = "OK o toque para mostrar u ocultar. Lo oculto no aparece en listas ni búsquedas." },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4); bottomMargin = dp(10) })
        filterList = styledList().apply {
            adapter = filterAdapter
            setOnItemClickListener { _, _, position, _ ->
                val id = filterEntries.getOrNull(position)?.first ?: return@setOnItemClickListener
                if (!filterHidden.remove(id)) filterHidden.add(id)
                filterAdapter.notifyDataSetChanged()
            }
        }
        filterBox.addView(filterList, LinearLayout.LayoutParams(-1, 0, 1f))
        filterBox.addView(Button(this).apply {
            this.text = "Listo"
            setOnClickListener { closeFilter() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = dp(8) })
        root.addView(filterBox, FrameLayout.LayoutParams(dp(560), -1, Gravity.CENTER).apply {
            topMargin = dp(30); bottomMargin = dp(30)
        })

        // Program guide: details on top, grid below, over the video
        epgBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            if (GLASS) glassy(0, 0, 1, 26) else setBackgroundColor(0xF2000000.toInt())
            setPadding(dp(20), dp(12), dp(20), dp(10))
            visibility = View.GONE
        }
        val epgHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val epgInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        epgChannel = text(15f, ACCENT, bold = true)
        epgTitle = text(21f, bold = true)
        epgTime = text(15f, MUTED)
        epgDesc = text(14f, MUTED).apply { maxLines = 2 }
        epgInfo.addView(epgChannel)
        epgInfo.addView(epgTitle)
        epgInfo.addView(epgTime)
        epgInfo.addView(epgDesc)
        epgHead.addView(epgInfo, LinearLayout.LayoutParams(0, -2, 1f))
        epgHead.setOnTouchListener { _, e -> epgDrag(e); true }
        epgCloseButton = text(16f, bold = true).apply {
            this.text = "Cerrar"
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = focusBg(18, 0x33FFFFFF)
            isClickable = true
            isFocusable = false
            setOnClickListener { closeEpg() }
        }
        epgHead.addView(epgCloseButton, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        epgBox.addView(epgHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        epgView = EpgView(this, epgHost).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        epgBox.addView(epgView, LinearLayout.LayoutParams(-1, 0, 1f))
        // The guide is a panel on the right (the channel list is on the left); video stays visible at the left.
        root.addView(epgBox, FrameLayout.LayoutParams(-1, -1, Gravity.END).apply {
            if (GLASS) setMargins(0, dp(10), dp(10), dp(10))
        })
        root.post {
            (epgBox.layoutParams as FrameLayout.LayoutParams).width = (root.width * 0.72f).toInt()
            epgBox.requestLayout()
        }
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                root.post { applyLayoutMode() }
            }
        }

        // Option picker (audio / subtitles / aspect / item menu)
        pickerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(20), dp(18), dp(20), dp(14))
            glassy(0xF2101114.toInt(), 16, 2)
        }
        pickerTitle = text(21f, bold = true).apply { maxLines = 4; ellipsize = null }
        pickerBox.addView(pickerTitle, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        pickerList = styledList().apply {
            adapter = pickerAdapter
            setOnItemClickListener { _, _, position, _ ->
                val action = pickerAction
                closePicker()
                action?.invoke(position)
            }
        }
        pickerBox.addView(pickerList, LinearLayout.LayoutParams(-1, -2))
        buildMore()
        pickerLayer = FrameLayout(this).apply {
            setBackgroundColor(0x55000000)
            isClickable = true
            visibility = View.GONE
            setOnClickListener { closePicker() }
        }
        pickerLayer.addView(pickerBox, FrameLayout.LayoutParams(minOf(dp(460), resources.displayMetrics.widthPixels - dp(32)), -2, Gravity.CENTER))
        root.addView(pickerLayer, FrameLayout.LayoutParams(-1, -1))

        // Playlist setup screen
        setup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            setPadding(dp(36), dp(28), dp(36), dp(28))
            glassy(0xFF101114.toInt(), 16, 2)
            visibility = View.GONE
        }
        setup.addView(text(30f, bold = true).apply { this.text = getString(R.string.app_name) })
        setupMessage = text(18f, MUTED).apply { maxLines = 3; gravity = Gravity.CENTER }
        setup.addView(setupMessage, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); bottomMargin = dp(16) })
        setupInput = input("https://…").apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ -> saveSetup(); true }
        }
        setup.addView(setupInput, LinearLayout.LayoutParams(dp(560), -2))
        setup.addView(Button(this).apply {
            this.text = "Guardar y conectar"
            setOnClickListener { saveSetup() }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        root.addView(setup, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Xtream account screen
        account = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            setPadding(dp(36), dp(28), dp(36), dp(28))
            glassy(0xFF101114.toInt(), 16, 2)
            visibility = View.GONE
        }
        account.addView(text(28f, bold = true).apply { this.text = "Películas y series" })
        accMessage = text(17f, MUTED).apply { maxLines = 3; gravity = Gravity.CENTER }
        account.addView(accMessage, LinearLayout.LayoutParams(dp(560), -2).apply { topMargin = dp(8); bottomMargin = dp(12) })
        accServer = input("Servidor (https://…)")
        accUser = input("Usuario")
        accPass = input("Clave", password = true).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ -> saveAccount(); true }
        }
        account.addView(accServer, LinearLayout.LayoutParams(dp(560), -2))
        account.addView(accUser, LinearLayout.LayoutParams(dp(560), -2).apply { topMargin = dp(10) })
        account.addView(accPass, LinearLayout.LayoutParams(dp(560), -2).apply { topMargin = dp(10) })
        account.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Button(this@MainActivity).apply {
                this.text = "Cancelar"
                setOnClickListener { closeAccount() }
            })
            addView(Button(this@MainActivity).apply {
                this.text = "Guardar"
                setOnClickListener { saveAccount() }
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        root.addView(account, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        setContentView(root)
        root.requestFocus()
    }


    private fun makeRow(logoW: Int, logoH: Int, compact: Boolean = false): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val pad = if (compact) dp(5) else dp(7)
        setPadding(dp(6), pad, dp(6), pad)
        addView(text(if (compact) 15f else 18f, HINT).apply { gravity = Gravity.END },
            LinearLayout.LayoutParams(dp(if (compact) 30 else 40), -2).apply { rightMargin = dp(if (compact) 8 else 12) })
        addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(dp(logoW), dp(logoH)).apply { rightMargin = dp(if (compact) 8 else 12) })
        val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(if (compact) 16f else 19f, bold = true))
        col.addView(text(if (compact) 13f else 15f, MUTED))
        addView(col, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun fillRow(row: LinearLayout, number: String, logo: String, title: String, sub: String, highlight: Boolean = false) {
        (row.getChildAt(0) as TextView).apply {
            text = if (highlight) "▶" else number
            setTextColor(if (highlight) ACCENT else HINT)
        }
        logos.load(logo, row.getChildAt(1) as ImageView)
        val col = row.getChildAt(2) as LinearLayout
        (col.getChildAt(0) as TextView).apply {
            text = title
            setTextColor(if (highlight) ACCENT else Color.WHITE)
        }
        (col.getChildAt(1) as TextView).apply {
            text = sub
            visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount() = if (channels.isEmpty()) 0 else shown.size + 3
        override fun getItem(position: Int): Any? = shown.getOrNull(position)?.let { channels.getOrNull(it) }
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = (convertView as? LinearLayout) ?: makeRow(56, 32, compact = true)
            when {
                position < shown.size -> {
                    val index = shown[position]
                    val ch = channels[index]
                    val program = Guide.nowNext(guide[ch.tvgId], System.currentTimeMillis()).first
                    fillRow(row, ch.number.toString(), ch.logo, ch.name, program?.title.orEmpty(), vod == null && index == current)
                }
                position == shown.size -> fillRow(row, "⚙", "", "Configuración", "Idioma del audio y subtítulos")
                position == shown.size + 1 -> fillRow(row, "⚙", "", "Cuenta de películas y series", "")
                else -> fillRow(row, "⚙", "", "Fuentes de guía", "De dónde sale la programación")
            }
            return row
        }
    }

    // ---------------------------------------------------------------- poster tiles

    private fun makeTile(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(5), dp(5), dp(5), dp(5))
        background = focusBg(10, Color.TRANSPARENT)
        isFocusable = true
        isClickable = true
        val frame = FrameLayout(this@MainActivity)
        val poster = ImageView(this@MainActivity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(if (GLASS) 0xFF1E2027.toInt() else 0xFF1C1D21.toInt(), 8)
        }
        frame.addView(poster, FrameLayout.LayoutParams(-1, -1))
        val placeholder = text(15f, MUTED).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0)
        }
        frame.addView(placeholder, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val badge = text(12f, bold = true).apply {
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = box(0xCC000000.toInt(), 6)
        }
        frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(5); bottomMargin = dp(5) })
        val bar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        frame.addView(bar, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM))
        addView(frame, LinearLayout.LayoutParams(-1, posterH.coerceAtLeast(dp(90))))
        addView(text(13f, bold = true).apply {
            maxLines = 2
            gravity = Gravity.CENTER_HORIZONTAL
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        addView(text(12f, MUTED).apply { gravity = Gravity.CENTER_HORIZONTAL }, LinearLayout.LayoutParams(-1, -2))
    }

    private class TileParts(val frame: FrameLayout, val poster: ImageView, val placeholder: TextView,
                            val badge: TextView, val bar: ProgressBar, val title: TextView, val sub: TextView)

    private fun parts(tile: LinearLayout): TileParts {
        val frame = tile.getChildAt(0) as FrameLayout
        return TileParts(frame, frame.getChildAt(0) as ImageView, frame.getChildAt(1) as TextView,
            frame.getChildAt(2) as TextView, frame.getChildAt(3) as ProgressBar,
            tile.getChildAt(1) as TextView, tile.getChildAt(2) as TextView)
    }

    private fun bindTile(tile: LinearLayout, item: Any) {
        val p = parts(tile)
        val lp = p.frame.layoutParams
        if (lp.height != posterH && posterH > 0) {
            lp.height = posterH
            p.frame.layoutParams = lp
        }
        p.poster.visibility = View.VISIBLE
        when (item) {
            is VodItem -> {
                logos.load(item.poster, p.poster)
                p.placeholder.text = if (item.poster.isEmpty()) item.title else ""
                p.title.text = item.title
                val saved = if (item.series) null else history.get("m:" + item.id)
                val sub = when {
                    saved?.finished == true -> "Vista"
                    later.contains(item) -> listOf(item.year, "Ver más tarde").filter { it.isNotEmpty() }.joinToString(" · ")
                    else -> item.year
                }
                p.sub.text = sub
                p.sub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
                p.badge.text = item.rating.take(3)
                p.badge.visibility = if (item.rating.isEmpty()) View.GONE else View.VISIBLE
                val part = saved?.takeIf { !it.finished && it.duration > 0 && it.position > 0 }
                p.bar.visibility = if (part == null) View.GONE else View.VISIBLE
                if (part != null) p.bar.progress = (part.position * 1000 / part.duration).toInt()
            }
            is Download -> bindDownload(tile, item)
            is Watch -> {
                logos.load(item.poster, p.poster)
                p.placeholder.text = if (item.poster.isEmpty()) item.title else ""
                p.title.text = item.title
                p.sub.text = if (item.episode) item.subtitle.substringBefore("  ") else "Quedaste en ${clock(item.position)}"
                p.sub.visibility = View.VISIBLE
                p.badge.visibility = View.GONE
                p.bar.visibility = if (item.duration > 0) View.VISIBLE else View.GONE
                if (item.duration > 0) p.bar.progress = (item.position * 1000 / item.duration).toInt()
            }
        }
    }

    private fun bindDownload(tile: LinearLayout, d: Download) {
        val p = parts(tile)
        val w = d.watch
        logos.load(w.poster, p.poster)
        p.placeholder.text = if (w.poster.isEmpty()) w.title else ""
        p.title.text = w.title
        val ep = if (w.episode) w.subtitle.substringBefore("  ") + "  ·  " else ""
        p.sub.text = ep + when {
            d.done -> "Descargado · ${gb(downloads.fileBytes(d))}"
            d.failed -> "Error al descargar"
            else -> "Descargando ${d.percent} %"
        }
        p.sub.visibility = View.VISIBLE
        p.badge.text = if (d.done) "⬇" else ""
        p.badge.visibility = if (d.done) View.VISIBLE else View.GONE
        p.bar.visibility = if (d.done || d.failed) View.GONE else View.VISIBLE
        p.bar.progress = d.percent * 10
    }

    private val downloadTicker = Runnable {
        if (browser.visibility == View.VISIBLE) {
            if (topMode == 2) refreshContinue()
            if (gridMode == MODE_DOWNLOADS) (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
        }
    }

    private fun bindMore(tile: LinearLayout, total: Int) {
        val p = parts(tile)
        logos.load("", p.poster)
        p.placeholder.text = "Ver todo\n($total)"
        p.placeholder.setTextColor(Color.WHITE)
        p.title.text = ""
        p.sub.visibility = View.GONE
        p.badge.visibility = View.GONE
        p.bar.visibility = View.GONE
        val lp = p.frame.layoutParams
        if (lp.height != posterH && posterH > 0) {
            lp.height = posterH
            p.frame.layoutParams = lp
        }
    }

    // ---------------------------------------------------------------- adapters

    /** Each list row holds 6 poster tiles. */
    private inner class GridRowAdapter : BaseAdapter() {
        override fun getCount() = (items.size + gridColumns - 1) / gridColumns
        override fun getItem(position: Int): Any? = null
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            if (tileW == 0) measureTiles()
            val cols = gridColumns
            val row = (convertView as? LinearLayout)?.takeIf { it.tag == posterH * 10 + cols } ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                tag = posterH * 10 + cols
                repeat(cols) { addView(makeTile(), LinearLayout.LayoutParams(tileW, -2)) }
            }
            for (i in 0 until cols) {
                val tile = row.getChildAt(i) as LinearLayout
                val item = items.getOrNull(position * cols + i)
                if (item == null) {
                    tile.visibility = View.INVISIBLE
                    tile.setOnClickListener(null)
                    tile.setOnLongClickListener(null)
                } else {
                    tile.visibility = View.VISIBLE
                    bindTile(tile, item)
                    tile.setOnClickListener { onItem(item) }
                    tile.setOnLongClickListener { itemMenu(item); true }
                }
            }
            return row
        }
    }

    /** "Futurama - S01E01 - Space Pilot 3000" → "Space Pilot 3000" (falls back to "Episodio N"). */
    private fun cleanEpisodeTitle(raw: String, number: Int): String {
        var t = raw
        val show = openSeries?.title?.replace(Regex("""\s*\(\d{4}\)\s*$"""), "")?.trim().orEmpty()
        if (show.isNotEmpty() && t.startsWith(show, ignoreCase = true)) t = t.substring(show.length)
        t = t.replace(Regex("""(?i)^[\s\-–:|·]*(S\d{1,2}\s*E\d{1,3}|\d{1,2}x\d{1,3}|E\d{1,3})[\s\-–:|·]*"""), "")
        t = t.trim(' ', '-', '–', ':', '|', '·')
        return t.ifEmpty { "Episodio $number" }
    }

    private inner class EpisodeAdapter : BaseAdapter() {
        override fun getCount() = seasonEpisodes.size
        override fun getItem(position: Int): Any? = seasonEpisodes.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = (convertView as? LinearLayout) ?: makeRow(96, 54).apply {
                val col = getChildAt(2) as LinearLayout
                (col.getChildAt(0) as TextView).apply { textSize = 16f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
                (col.getChildAt(1) as TextView).textSize = 13f
            }
            val e = seasonEpisodes[position]
            val w = history.get("e:" + e.id)
            val progress = when {
                w == null -> ""
                w.finished -> "Visto"
                w.position > 30_000 -> "Quedaste en ${clock(w.position)}"
                else -> ""
            }
            val dl = downloads.get("e:" + e.id)?.let { if (it.done) "⬇ Descargado" else if (it.failed) "" else "⬇ ${it.percent} %" }.orEmpty()
            val here = e.id == continueEpisode
            val sub = listOf(if (here) "▶ Continuar aquí" else "", "Episodio ${e.number}", progress, dl)
                .filter { it.isNotEmpty() }.joinToString("  ·  ")
            fillRow(row, e.number.toString(), e.image, cleanEpisodeTitle(e.title, e.number), sub)
            // the episode you were watching stands out (a list selection is invisible on touch screens)
            row.background = focusBg(14, if (here) 0x40FFC857 else Color.TRANSPARENT)
            return row
        }
    }

    private inner class PickerAdapter : BaseAdapter() {
        override fun getCount() = pickerOptions.size
        override fun getItem(position: Int): Any? = pickerOptions.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: if (isTv) text(18f).apply {
                setPadding(dp(12), 0, dp(12), 0)
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = android.widget.AbsListView.LayoutParams(-1, dp(46))
            } else text(16f).apply {
                // phones: the whole text, on more lines when it is long
                maxLines = 4
                ellipsize = null
                setPadding(dp(12), dp(11), dp(12), dp(11))
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(46)
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            }
            val sel = position == pickerSelected
            tv.text = (if (pickerSelected >= 0) (if (sel) "●   " else "○   ") else "") + pickerOptions[position]
            tv.setTextColor(if (sel) ACCENT else Color.WHITE)
            return tv
        }
    }

    private inner class FilterAdapter : BaseAdapter() {
        override fun getCount() = filterEntries.size
        override fun getItem(position: Int): Any? = filterEntries.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: text(19f).apply { setPadding(dp(12), dp(10), dp(12), dp(10)) }
            val (id, name) = filterEntries[position]
            val hidden = id in filterHidden
            tv.text = (if (hidden) "☐   " else "☑   ") + name + if (hidden) "   (oculto)" else ""
            tv.setTextColor(if (hidden) HINT else Color.WHITE)
            return tv
        }
    }
}
