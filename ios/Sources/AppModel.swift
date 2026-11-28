import UIKit
import SwiftUI

enum GridEntry: Identifiable, Hashable {
    case item(VodItem)
    case watch(Watch)
    var id: String {
        switch self {
        case .item(let v): return "i" + v.id
        case .watch(let w): return "w" + w.id
        }
    }
}

enum GridMode { case category, continueAll, laterAll, search }
enum AppSection: Int { case live = 0, movies = 1, series = 2 }

/// All app state and behaviour. Lives on the main thread.
final class AppModel: ObservableObject {
    static let guideURL = "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/guia.xml"
    static let startChannel = "Canal 13"

    let mpv = MPV.shared
    private let d = UserDefaults.standard

    // Live
    @Published var channels: [Channel] = []
    @Published var current = 0
    @Published var guide: [String: [Program]] = [:]
    @Published var guideLoaded = false
    @Published var status: String?
    @Published var shutter = true
    @Published var showInfo = false
    @Published var showPanel = false
    @Published var showGuide = false
    @Published var panelQuery = ""
    @Published var hiddenChannels: Set<String>
    @Published var now = Date()
    @Published var altOverride: Int?
    @Published var altVersion = 0
    @Published var toast: String?

    // Setup
    @Published var showSetup = false
    @Published var setupMessage = ""
    @Published var listURL: String
    @Published var showAccount = false
    @Published var accountMessage = ""
    @Published var showSettings = false
    var playlistAccount: XtreamAccount?

    @Published var audioLang = UserDefaults.standard.string(forKey: "audio_lang") ?? "es" {
        didSet { d.set(audioLang, forKey: "audio_lang"); applyLanguages() }
    }
    @Published var subLang = UserDefaults.standard.string(forKey: "sub_lang") ?? "off" {
        didSet { d.set(subLang, forKey: "sub_lang"); applyLanguages() }
    }
    @Published var showStats = UserDefaults.standard.bool(forKey: "show_stats") {
        didSet { d.set(showStats, forKey: "show_stats") }
    }
    @Published var statsText = ""

    // Movies / series playback
    @Published var vod: Watch?
    @Published var showVodBar = false
    @Published var aspect = "no"

    // Browser
    @Published var section = AppSection.live
    @Published var categories: [Bool: [Category]] = [:]
    @Published var selectedCat: [Bool: String] = [:]
    @Published var entries: [GridEntry] = []
    @Published var gridLabel = ""
    @Published var gridMessage: String?
    @Published var gridMode = GridMode.category
    @Published var searchText = ""
    @Published var openSeries: VodItem?
    @Published var episodes: [Episode] = []
    @Published var season = 0
    @Published var seriesInfo = ""
    @Published var continueEpisode: String?
    @Published var hiddenMovieCats: Set<String>
    @Published var hiddenSeriesCats: Set<String>
    @Published var history: [Watch]
    @Published var later: [VodItem]

    var browserOpen: Bool { section != .live }
    var browserSeries: Bool { section == .series }

    private var itemCache: [String: [VodItem]] = [:]
    private var catalogCache: [Bool: [VodItem]] = [:]
    private var loadToken = 0
    private var playToken = 0
    private var infoTimer: Timer?
    private var vodBarTimer: Timer?
    private var zapTimer: Timer?
    private var saveTimer: Timer?
    private var clockTimer: Timer?
    private var toastTimer: Timer?
    private var searchDebounce: Timer?

    init() {
        Self.applyBundledAccount()
        listURL = UserDefaults.standard.string(forKey: "list") ?? ""
        hiddenChannels = Set(UserDefaults.standard.stringArray(forKey: "hide_ch") ?? [])
        hiddenMovieCats = Set(UserDefaults.standard.stringArray(forKey: "hide_vod") ?? [])
        hiddenSeriesCats = Set(UserDefaults.standard.stringArray(forKey: "hide_series") ?? [])
        history = Store.load("history", [Watch].self) ?? []
        later = Store.load("later", [VodItem].self) ?? []

        Cloud.shared.onApplied = { [weak self] in
            // another device saved: its "Seguir viendo", "Ver más tarde" and channel options
            guard let self = self else { return }
            self.history = Store.load("history", [Watch].self) ?? []
            self.later = Store.load("later", [VodItem].self) ?? []
            self.altVersion += 1
        }
        Cloud.shared.refresh()

        mpv.onReady = { [weak self] in self?.playbackReady() }
        mpv.onEndFile = { [weak self] error, eof in self?.playbackEnded(error: error, eof: eof) }

        clockTimer = Timer.scheduledTimer(withTimeInterval: 30, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            self.now = Date()
            if let age = self.fileAge(self.guideFile), age > 3 * 3600 { self.refreshGuide(force: true) }
        }
        if listURL.isEmpty { openSetup(nil) } else { start() }
        // automatic test (simulator): open one screen to take a picture of it
        if let i = ProcessInfo.processInfo.arguments.firstIndex(of: "-show"), i + 1 < ProcessInfo.processInfo.arguments.count {
            let what = ProcessInfo.processInfo.arguments[i + 1]
            DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
                guard let self = self else { return }
                switch what {
                case "panel": self.showPanel = true
                case "guide": self.showGuide = true
                case "settings": self.showSettings = true
                default: self.infoTimer?.invalidate(); self.showInfo = true
                }
            }
        }
    }

    /// account.json inside the app (added only to the copy handed over): service filled in from the start.
    private static func applyBundledAccount() {
        guard let url = Bundle.main.url(forResource: "account", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return }
        let d = UserDefaults.standard
        let s = { (k: String) in ((o[k] as? String) ?? "").trimmingCharacters(in: .whitespaces) }
        if (d.string(forKey: "list") ?? "").isEmpty, s("list").hasPrefix("http") { d.set(s("list"), forKey: "list") }
        let acc = XtreamAccount(base: s("server"), user: s("user"), pass: s("pass"))
        if Store.load("xtream", XtreamAccount.self) == nil, acc.valid { Store.save("xtream", acc, sync: false) }
    }

    func say(_ text: String, seconds: Double = 3) {
        toast = text
        toastTimer?.invalidate()
        toastTimer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            withAnimation { self?.toast = nil }
        }
    }

    // MARK: - Live data

    private var listFile: URL { Store.cacheDir.appendingPathComponent("list.m3u") }
    private var guideFile: URL { Store.cacheDir.appendingPathComponent("guia.xml") }

    private func fileAge(_ url: URL) -> TimeInterval? {
        (try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate).map { Date().timeIntervalSince($0) }
    }

    func start() {
        showSetup = false
        let text = (try? String(contentsOf: listFile, encoding: .utf8)) ?? ""
        let cached = Playlist.parse(text)
        playlistAccount = XtreamAccount.fromPlaylist(text)
        if !cached.isEmpty {
            channels = cached
            play(startIndex())
            refreshGuide(force: false)
            refreshList(silent: true)
        } else {
            status = "Cargando canales…"
            refreshList(silent: false)
        }
    }

    private func startIndex() -> Int {
        if let last = d.string(forKey: "last_channel"), let i = channels.firstIndex(where: { $0.name == last }) { return i }
        if let i = channels.firstIndex(where: { $0.name.caseInsensitiveCompare(Self.startChannel) == .orderedSame }) { return i }
        if let i = channels.firstIndex(where: { $0.name.localizedCaseInsensitiveContains(Self.startChannel) }) { return i }
        return 0
    }

    private func refreshList(silent: Bool) {
        Net.get(listURL) { [weak self] r in
            guard let self = self else { return }
            switch r {
            case .failure(let e):
                if !silent { self.status = nil; self.openSetup("No se pudo descargar la lista (\(e.localizedDescription)).") }
            case .success(let data):
                let text = String(decoding: data, as: UTF8.self)
                let list = Playlist.parse(text)
                self.playlistAccount = XtreamAccount.fromPlaylist(text)
                if list.isEmpty {
                    if !silent { self.status = nil; self.openSetup("La dirección no contiene una lista M3U válida.") }
                    return
                }
                try? data.write(to: self.listFile)
                if list == self.channels { return }
                let playing = self.channels.indices.contains(self.current) ? self.channels[self.current] : nil
                self.channels = list
                self.refreshGuide(force: false)
                if let p = playing, let same = list.firstIndex(where: { $0.url == p.url || $0.name == p.name }) {
                    self.current = same
                } else if self.vod == nil && !self.browserOpen {
                    self.status = nil
                    self.play(self.startIndex())
                } else {
                    self.current = self.startIndex()
                }
            }
        }
    }

    func refreshGuide(force: Bool) {
        let wanted = Set(channels.map { $0.tvgId }.filter { !$0.isEmpty })
        guard !wanted.isEmpty else { return }
        let file = guideFile
        let age = fileAge(file) ?? .infinity
        let parse: (Data) -> Void = { [weak self] data in
            DispatchQueue.global(qos: .utility).async {
                let map = GuideParser.parse(data: data, wanted: wanted)
                DispatchQueue.main.async { self?.guide = map; self?.guideLoaded = true }
            }
        }
        if force || age > 3 * 3600 {
            Net.get(Self.guideURL) { r in
                if case .success(let data) = r, !data.isEmpty {
                    try? data.write(to: file)
                    parse(data)
                } else if let data = try? Data(contentsOf: file) {
                    parse(data)
                }
            }
        } else if let data = try? Data(contentsOf: file) {
            parse(data)
        }
    }

    var visibleChannels: [Channel] {
        let q = Search.normalize(panelQuery.trimmingCharacters(in: .whitespaces))
        return channels.filter { !hiddenChannels.contains($0.name) && (q.isEmpty || Search.normalize($0.name).contains(q)) }
    }

    var guideRows: [Channel] {
        let r = channels.filter { !hiddenChannels.contains($0.name) }
        return r.isEmpty ? channels : r
    }

    var currentChannel: Channel? { channels.indices.contains(current) ? channels[current] : nil }

    func programs(_ ch: Channel) -> [Program]? { guide[ch.tvgId] }

    // MARK: - Live playback

    func play(_ index: Int) {
        guard !channels.isEmpty else { return }
        zapTimer?.invalidate()
        saveVodProgress()
        vod = nil
        showVodBar = false
        shutter = true
        aspect = "no"
        mpv.setAspect("no")
        current = max(0, min(index, channels.count - 1))
        recoverAttempts = 0
        stallSince = nil
        altOverride = nil
        playToken += 1
        status = nil
        applyLanguages()
        d.set(channels[current].name, forKey: "last_channel")
        mpv.load(liveURL())
        startHealth()
        flashInfo()
    }

    func altIndex(_ ch: Channel) -> Int {
        max(0, min(ch.alts.count, d.integer(forKey: "alt_" + ch.name)))
    }

    func chooseOption(_ i: Int) {
        guard vod == nil, let ch = currentChannel, ch.options.indices.contains(i) else { return }
        if i != altIndex(ch) {
            d.set(i, forKey: "alt_" + ch.name)
            Cloud.shared.markDirty()
            altVersion += 1
            play(current)
            say("\(ch.name)  ·  \(ch.options[i].label)")
        } else { flashInfo() }
    }

    func applyLanguages() { mpv.applyLanguages(audio: audioLang, subtitles: subLang) }

    func liveURL() -> String {
        guard let ch = currentChannel else { return "" }
        if let o = altOverride, ch.options.indices.contains(o) { return ch.options[o].url }
        return ch.options[altIndex(ch)].url
    }

    // MARK: - Self-healing playback

    private var healthTimer: Timer?
    private var stallSince: Date?
    private var lastPos: Double = -1
    private var recoverAttempts = 0
    private var recovering = false

    private func startHealth() {
        lastPos = -1
        guard healthTimer == nil else { return }
        healthTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in self?.healthTick() }
    }

    private func healthTick() {
        updateStats()
        guard !recovering, !showSetup, vod == nil, currentChannel != nil, !mpv.paused, !browserOpen else {
            stallSince = nil; return
        }
        if zapTimer?.isValid == true { stallSince = nil; return }
        let pos = mpv.position
        let moving = abs(pos - lastPos) > 0.05
        lastPos = pos
        if moving && !mpv.buffering { stallSince = nil; return }
        let now = Date()
        if stallSince == nil { stallSince = now }
        let limit: Double = recoverAttempts == 0 ? 10 : 6
        if now.timeIntervalSince(stallSince!) >= limit { recover() }
    }

    private func recover() {
        recoverAttempts += 1
        stallSince = Date()
        recovering = true
        let token = playToken
        if let w = vod, let acc = xtream() {
            let pos = mpv.position > 1 ? mpv.position : w.position
            if recoverAttempts >= 2 { status = "Recuperando la conexión…" }
            mpv.stop()
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self = self, token == self.playToken else { return }
                self.recovering = false
                self.mpv.load(self.vodURL(acc, w, self.vodHLS ? "m3u8" : w.ext), start: pos)
            }
            return
        }
        guard let ch = currentChannel else { recovering = false; return }
        if recoverAttempts % 3 == 0 && !ch.alts.isEmpty {
            altOverride = ((altOverride ?? altIndex(ch)) + 1) % ch.options.count
        }
        if recoverAttempts >= 3 * ch.options.count + 3 {
            status = "Sin señal en \(ch.name).\nSigue intentando… o prueba otro canal."
        } else if recoverAttempts >= 3 {
            status = "Recuperando la señal…"
        }
        mpv.stop()   // frees the (single) connection
        DispatchQueue.main.asyncAfter(deadline: .now() + (recoverAttempts > 6 ? 4 : 0.8)) { [weak self] in
            guard let self = self, token == self.playToken, self.vod == nil else { return }
            self.recovering = false
            self.mpv.load(self.liveURL())
        }
    }

    func updateStats() {
        guard showStats else { if !statsText.isEmpty { statsText = "" }; return }
        let w = Int(mpv.getString("video-params/w") ?? "") ?? 0
        let h = Int(mpv.getString("video-params/h") ?? "") ?? 0
        guard w > 0, h > 0 else { statsText = "Sin video"; return }
        let fps = Double(mpv.getString("estimated-vf-fps") ?? "") ?? Double(mpv.getString("container-fps") ?? "") ?? 0
        let label = (h >= 2000 || w >= 3800) ? "4K" : (h >= 1000 || w >= 1900) ? "1080p" : (h >= 700 || w >= 1260) ? "720p" : "\(h)p"
        var text = "\(label)  ·  \(w)×\(h)" + (fps > 0 ? "  ·  \(Int(fps.rounded())) fps" : "")
        let cache = Double(mpv.getString("demuxer-cache-duration") ?? "") ?? -1
        let speed = Double(mpv.getString("cache-speed") ?? "") ?? -1
        var line: [String] = []
        if speed >= 0 { line.append(String(format: "Velocidad %.1f Mbps", speed * 8 / 1_000_000)) }
        if cache >= 0 { line.append("Buffer \(Int(cache)) s") }
        if !line.isEmpty { text += "\n" + line.joined(separator: "  ·  ") }
        statsText = text
    }

    private func playbackReady() {
        recoverAttempts = 0
        stallSince = nil
        status = nil
        shutter = false
    }

    /// Titles whose HLS version failed (played as the .ts file instead).
    private var plainTs = Set<String>()
    private var vodHLS = false

    private func playbackEnded(error: Bool, eof: Bool) {
        if let w = vod {
            if eof {
                var done = w
                done.position = mpv.duration > 0 ? mpv.duration : w.duration
                done.duration = done.position
                recordHistory(done)
                if w.episode, let s = openSeries, let i = episodes.firstIndex(where: { $0.id == w.streamId }), i + 1 < episodes.count {
                    playVod(episodeWatch(s, episodes[i + 1]))
                } else {
                    leaveVod()
                }
            } else if error && vodHLS && !plainTs.contains(w.id) {
                plainTs.insert(w.id)
                playVod(w)
            } else if error {
                if !recovering { recover() }
            }
        } else if (error || eof) && !recovering && !browserOpen {
            recover()
        }
    }

    private func neighbor(_ step: Int) -> Int {
        var order = channels.indices.filter { !hiddenChannels.contains(channels[$0].name) }
        if order.isEmpty { order = Array(channels.indices) }
        guard let pos = order.firstIndex(of: current) else { return order.first(where: { $0 > current }) ?? order[0] }
        return order[(pos + step + order.count) % order.count]
    }

    /// Swipe up/down: the banner follows, the stream opens when swipes stop.
    func zap(_ step: Int) {
        guard !channels.isEmpty, vod == nil else { return }
        current = neighbor(step)
        mpv.stop()
        shutter = true
        status = nil
        flashInfo()
        zapTimer?.invalidate()
        let target = current
        zapTimer = Timer.scheduledTimer(withTimeInterval: 0.6, repeats: false) { [weak self] _ in self?.play(target) }
    }

    func flashInfo() {
        withAnimation(.easeOut(duration: 0.15)) { showInfo = true }
        infoTimer?.invalidate()
        infoTimer = Timer.scheduledTimer(withTimeInterval: 5, repeats: false) { [weak self] _ in
            withAnimation(.easeIn(duration: 0.2)) { self?.showInfo = false }
        }
    }

    func playChannel(_ ch: Channel) {
        guard let i = channels.firstIndex(where: { $0.number == ch.number }) else { return }
        withAnimation { showPanel = false; showGuide = false }
        if section != .live { section = .live; openSeries = nil }
        if i != current || vod != nil || mpv.getString("path") == nil { play(i) } else { flashInfo() }
    }

    func toggleHidden(channel name: String) {
        if hiddenChannels.contains(name) { hiddenChannels.remove(name) } else { hiddenChannels.insert(name) }
        d.set(Array(hiddenChannels), forKey: "hide_ch")
    }

    // MARK: - Setup

    func openSetup(_ message: String?) {
        setupMessage = message ?? "Escribe la dirección de tu lista de canales (la misma del Roku)."
        if listURL.isEmpty { listURL = "https://tinyurl.com/" }
        mpv.stop()
        showSetup = true
    }

    func saveSetup() {
        let url = listURL.trimmingCharacters(in: .whitespaces)
        guard url.hasPrefix("http"), url.count >= 12 else {
            setupMessage = "La dirección debe empezar con https://"
            return
        }
        listURL = url
        d.set(url, forKey: "list")
        try? FileManager.default.removeItem(at: listFile)
        channels = []
        start()
    }

    func xtream() -> XtreamAccount? {
        if let a = playlistAccount { return a }
        let a = Store.load("xtream", XtreamAccount.self)
        return (a?.valid ?? false) ? a : nil
    }

    func saveAccount(_ acc: XtreamAccount) -> Bool {
        guard acc.valid else {
            accountMessage = "Completa servidor (https://…), usuario y clave."
            return false
        }
        Store.save("xtream", acc, sync: false)
        categories = [:]
        itemCache = [:]
        catalogCache = [:]
        showAccount = false
        return true
    }

    // MARK: - Movies & series playback

    func vodURL(_ acc: XtreamAccount, _ w: Watch, _ ext: String) -> String {
        w.episode ? acc.episodeURL(w.streamId, ext) : acc.movieURL(w.streamId, ext)
    }

    func playVod(_ w: Watch) {
        guard let acc = xtream() else { return }
        saveVodProgress()
        zapTimer?.invalidate()
        showPanel = false
        showInfo = false
        shutter = true
        aspect = "no"
        mpv.setAspect("no")
        recoverAttempts = 0
        stallSince = nil
        playToken += 1
        let token = playToken
        let saved = history.first { $0.id == w.id }
        let resume = (saved.map { !$0.finished && $0.position > 10 } ?? false) ? saved!.position : 0
        var entry = w
        entry.position = resume
        entry.duration = saved?.duration ?? 0
        vod = entry
        recordHistory(entry)
        status = resume > 0 ? "Cargando…\nContinuando desde \(clock(resume))" : nil
        applyLanguages()
        // .ts films: the HLS version resumes straight at the minute; if missing, the .ts file
        let hls = w.ext.lowercased() == "ts" && !plainTs.contains(w.id)
        vodHLS = hls
        let url = vodURL(acc, w, hls ? "m3u8" : w.ext)
        mpv.stop()
        recovering = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in
            guard let self = self, token == self.playToken else { return }
            self.recovering = false
            self.mpv.load(url, start: resume)
        }
        startHealth()
        flashVodBar()
        saveTimer?.invalidate()
        saveTimer = Timer.scheduledTimer(withTimeInterval: 10, repeats: true) { [weak self] _ in
            guard let self = self, self.vod != nil, !self.mpv.paused else { return }
            self.saveVodProgress()
        }
    }

    func saveVodProgress() {
        guard var w = vod else { return }
        w.position = max(0, mpv.position)
        if mpv.duration > 0 { w.duration = mpv.duration }
        vod = w
        recordHistory(w)
    }

    private func recordHistory(_ w: Watch) {
        var entry = w
        entry.updated = Date()
        history.removeAll { $0.id == w.id }
        history.insert(entry, at: 0)
        if history.count > 60 { history = Array(history.prefix(60)) }
        Store.save("history", history)
    }

    func leaveVod() {
        saveVodProgress()
        saveTimer?.invalidate()
        vod = nil
        showVodBar = false
        status = nil
        mpv.stop()
        if section == .live { section = vodSection }
        refreshSpecialRows()
    }

    /// The section a movie / episode was opened from.
    var vodSection: AppSection = .movies

    func flashVodBar() {
        withAnimation(.easeOut(duration: 0.15)) { showVodBar = true }
        vodBarTimer?.invalidate()
        vodBarTimer = Timer.scheduledTimer(withTimeInterval: 5, repeats: false) { [weak self] _ in
            guard let self = self, !self.mpv.paused, !self.scrubbing else { return }
            withAnimation(.easeIn(duration: 0.2)) { self.showVodBar = false }
        }
    }

    var scrubbing = false

    func seek(_ seconds: Double) {
        mpv.seek(by: seconds)
        flashVodBar()
    }

    func togglePause() {
        mpv.togglePause()
        if !mpv.paused { saveVodProgress() }
        flashVodBar()
    }

    func setAspect(_ a: String) {
        aspect = a
        mpv.setAspect(a)
    }

    func clock(_ s: Double) -> String {
        let t = Int(max(0, s))
        return t >= 3600 ? String(format: "%d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60) : String(format: "%02d:%02d", t / 60, t % 60)
    }

    // MARK: - Browser

    func go(_ s: AppSection) {
        if s == .live {
            if section != .live || vod != nil {
                section = .live
                openSeries = nil
                if !channels.isEmpty { play(current) }
            } else {
                withAnimation { showPanel.toggle() }
            }
            return
        }
        guard xtream() != nil else {
            accountMessage = "Para ver películas y series escribe tu cuenta (se guarda solo en este iPad)."
            showAccount = true
            return
        }
        if vod != nil { saveVodProgress(); vod = nil; showVodBar = false; saveTimer?.invalidate() }
        showPanel = false
        showGuide = false
        showInfo = false
        zapTimer?.invalidate()
        mpv.stop()
        status = nil
        if section != s {
            section = s
            vodSection = s
            openSeries = nil
            entries = []
            searchText = ""
            gridMode = .category
        }
        if categories[browserSeries] == nil { loadCategories() } else if entries.isEmpty { selectCategory(selectedCat[browserSeries] ?? defaultCategory()?.id) }
    }

    var hiddenCats: Set<String> { browserSeries ? hiddenSeriesCats : hiddenMovieCats }

    var visibleCats: [Category] { (categories[browserSeries] ?? []).filter { !hiddenCats.contains($0.id) } }

    func defaultCategory() -> Category? {
        let list = visibleCats
        func key(_ c: Category) -> String { Search.normalize(c.name).trimmingCharacters(in: .whitespaces) }
        if browserSeries {
            return list.first { key($0) == "hbo" } ?? list.first { key($0).contains("hbo") } ?? list.first
        }
        return list.first { key($0) == "estrenos" } ?? list.first { key($0).contains("estreno") && !key($0).contains("cam") } ?? list.first
    }

    /// First time the categories arrive: the adult ones (the service's last two, plus any whose name says so)
    /// start switched off. Done once: turning them back on is respected.
    private func hideAdultByDefault(series: Bool, _ list: [Category]) {
        let done = series ? "adult_off_series" : "adult_off_vod"
        guard !d.bool(forKey: done), !list.isEmpty else { return }
        let words = ["adult", "xxx", "+18", "+ 18", "porn", "erotic", "erótic"]
        var ids = Set(list.suffix(2).map { $0.id })
        for c in list where words.contains(where: { c.name.lowercased().contains($0) }) { ids.insert(c.id) }
        if series {
            hiddenSeriesCats.formUnion(ids)
            d.set(Array(hiddenSeriesCats), forKey: "hide_series")
        } else {
            hiddenMovieCats.formUnion(ids)
            d.set(Array(hiddenMovieCats), forKey: "hide_vod")
        }
        d.set(true, forKey: done)
    }

    private func loadCategories() {
        guard let acc = xtream() else { return }
        let series = browserSeries
        loadToken += 1
        let token = loadToken
        gridMessage = "Cargando categorías…"
        Xtream.categories(acc, series: series) { [weak self] r in
            guard let self = self else { return }
            if case .success(let cats) = r {
                self.hideAdultByDefault(series: series, cats)
                self.categories[series] = cats
            }
            guard token == self.loadToken, series == self.browserSeries else { return }
            switch r {
            case .success:
                self.selectCategory(self.selectedCat[series] ?? self.defaultCategory()?.id)
            case .failure(let e):
                self.gridMessage = "No se pudo cargar: \(e.localizedDescription)"
            }
        }
    }

    func selectCategory(_ id: String?) {
        searchText = ""
        guard let id = id, let cat = visibleCats.first(where: { $0.id == id }) ?? defaultCategory() else {
            entries = []
            gridMessage = (categories[browserSeries] ?? []).isEmpty ? "El proveedor no tiene categorías aquí." : "Todas las categorías están ocultas (Configuración → Categorías)."
            return
        }
        let series = browserSeries
        selectedCat[series] = cat.id
        gridMode = .category
        gridLabel = cat.name
        let key = "\(series):\(cat.id)"
        if let cached = itemCache[key] {
            entries = cached.map { .item($0) }
            gridMessage = cached.isEmpty ? "Categoría vacía." : nil
            return
        }
        guard let acc = xtream() else { return }
        loadToken += 1
        let token = loadToken
        entries = []
        gridMessage = "Cargando \(cat.name)…"
        Xtream.items(acc, series: series, category: cat.id) { [weak self] r in
            guard let self = self else { return }
            if case .success(let list) = r { self.itemCache[key] = list }
            guard token == self.loadToken, series == self.browserSeries else { return }
            switch r {
            case .success(let list):
                self.entries = list.map { .item($0) }
                self.gridMessage = list.isEmpty ? "Categoría vacía." : nil
            case .failure(let e):
                self.gridMessage = "No se pudo cargar: \(e.localizedDescription)"
            }
        }
    }

    /// For series: one entry each, the most advanced episode started (season, then number).
    var continueList: [Watch] {
        var out: [Watch] = []
        var at: [String: Int] = [:]
        for w in history where w.episode == browserSeries && !w.finished {
            guard w.episode else { out.append(w); continue }
            let key = w.seriesId.isEmpty ? w.streamId : w.seriesId
            if let i = at[key] {
                if episodeOrder(w) > episodeOrder(out[i]) { out[i] = w }
            } else {
                at[key] = out.count
                out.append(w)
            }
        }
        return out
    }

    private func episodeOrder(_ w: Watch) -> Int {
        let parts = w.subtitle.split(separator: " ")
        guard parts.count >= 3, parts[0].hasPrefix("T"), parts[2].hasPrefix("E"),
              let s = Int(parts[0].dropFirst()), let e = Int(parts[2].dropFirst()) else { return -1 }
        return s * 10_000 + e
    }

    var laterList: [VodItem] { later.filter { $0.series == browserSeries } }

    func showAll(continueRow: Bool) {
        gridMode = continueRow ? .continueAll : .laterAll
        gridLabel = continueRow ? "Seguir viendo" : "Ver más tarde"
        refreshSpecialRows()
        gridMessage = entries.isEmpty ? (continueRow ? "Nada a medio ver." : "Mantén presionado un póster para agregarlo.") : nil
    }

    func refreshSpecialRows() {
        if gridMode == .continueAll { entries = continueList.map { .watch($0) } }
        if gridMode == .laterAll { entries = laterList.map { .item($0) } }
    }

    func scheduleSearch() {
        searchDebounce?.invalidate()
        let q = searchText.trimmingCharacters(in: .whitespaces)
        if q.isEmpty, gridMode == .search { selectCategory(selectedCat[browserSeries]); return }
        guard q.count >= 2 else { return }
        searchDebounce = Timer.scheduledTimer(withTimeInterval: 0.8, repeats: false) { [weak self] _ in self?.runSearch() }
    }

    func runSearch() {
        let query = searchText.trimmingCharacters(in: .whitespaces)
        guard query.count >= 2, let acc = xtream() else { return }
        let series = browserSeries
        gridMode = .search
        openSeries = nil
        loadToken += 1
        let token = loadToken
        let show: ([VodItem]) -> Void = { [weak self] all in
            guard let self = self else { return }
            let q = Search.normalize(query)
            let hidden = self.hiddenCats
            let found = all.filter { !hidden.contains($0.categoryId) && $0.searchKey.contains(q) }
            self.entries = found.prefix(600).map { .item($0) }
            self.gridLabel = "Resultados para “\(query)” (\(found.count))"
            self.gridMessage = found.isEmpty ? "Sin resultados para “\(query)”." : nil
        }
        if let cached = catalogCache[series] { show(cached); return }
        entries = []
        gridLabel = "Buscando “\(query)”…"
        gridMessage = "Buscando en todo el catálogo…\nLa primera búsqueda tarda un poco."
        Xtream.items(acc, series: series, category: nil) { [weak self] r in
            guard let self = self else { return }
            if case .success(let list) = r { self.catalogCache[series] = list }
            guard token == self.loadToken, series == self.browserSeries else { return }
            switch r {
            case .success(let list): show(list)
            case .failure(let e): self.gridMessage = "No se pudo buscar: \(e.localizedDescription)"
            }
        }
    }

    func open(_ entry: GridEntry) {
        switch entry {
        case .item(let v):
            if v.series { openSeriesView(v) } else { playVod(movieWatch(v)) }
        case .watch(let w):
            if w.episode, !w.seriesId.isEmpty {
                let s = VodItem(series: true, streamId: w.seriesId, title: w.title, poster: w.poster, ext: w.ext, year: "", rating: "", categoryId: "")
                openSeriesView(s, focus: w.streamId)
            } else {
                playVod(w)
            }
        }
    }

    func movieWatch(_ v: VodItem) -> Watch {
        Watch(episode: false, streamId: v.streamId, ext: v.ext, title: v.title, subtitle: v.year, poster: v.poster)
    }

    func isLater(_ v: VodItem) -> Bool { later.contains { $0.id == v.id } }

    func toggleLater(_ v: VodItem) {
        if isLater(v) { later.removeAll { $0.id == v.id } } else { later.insert(v, at: 0); say("“\(v.title)” quedó en Ver más tarde") }
        Store.save("later", later)
        refreshSpecialRows()
    }

    func removeFromHistory(_ w: Watch) {
        if w.episode, !w.seriesId.isEmpty { history.removeAll { $0.seriesId == w.seriesId } } else { history.removeAll { $0.id == w.id } }
        Store.save("history", history)
        refreshSpecialRows()
    }

    func watchFor(_ v: VodItem) -> Watch? { history.first { $0.id == "m:" + v.streamId } }

    // MARK: Series

    func openSeriesView(_ s: VodItem, focus: String? = nil) {
        openSeries = s
        episodes = []
        continueEpisode = nil
        seriesInfo = "Cargando episodios…"
        guard let acc = xtream() else { return }
        loadToken += 1
        let token = loadToken
        Xtream.episodes(acc, seriesId: s.streamId) { [weak self] r in
            guard let self = self, token == self.loadToken else { return }
            let list = (try? r.get()) ?? []
            self.episodes = list
            let recent = self.continueList.first { $0.episode && $0.seriesId == s.streamId }?.streamId
            let target = focus ?? recent
            let resume = list.first { e in self.history.first { $0.id == "e:" + e.id }.map { !$0.finished } ?? false }
            self.continueEpisode = list.contains { $0.id == target } ? target : resume?.id
            self.season = list.first { $0.id == self.continueEpisode }?.season ?? resume?.season ?? self.seasons.first ?? 0
            if case .failure(let e) = r {
                self.seriesInfo = "No se pudo cargar: \(e.localizedDescription)"
            } else {
                let n = self.seasons.count
                self.seriesInfo = list.isEmpty ? "Esta serie no tiene episodios." : "\(n) temporada\(n == 1 ? "" : "s")  ·  \(list.count) episodios"
            }
        }
    }

    func episodeWatch(_ s: VodItem, _ e: Episode) -> Watch {
        Watch(episode: true, streamId: e.id, ext: e.ext, title: s.title, subtitle: "T\(e.season) · E\(e.number)  \(e.title)",
              poster: s.poster, seriesId: s.streamId)
    }

    var seasons: [Int] { Array(Set(episodes.map { $0.season })).sorted() }
    var seasonEpisodes: [Episode] { episodes.filter { $0.season == season } }

    func closeSeries() {
        loadToken += 1
        openSeries = nil
        episodes = []
        refreshSpecialRows()
    }

    func toggleHidden(category id: String, series: Bool) {
        if series {
            if hiddenSeriesCats.contains(id) { hiddenSeriesCats.remove(id) } else { hiddenSeriesCats.insert(id) }
            d.set(Array(hiddenSeriesCats), forKey: "hide_series")
        } else {
            if hiddenMovieCats.contains(id) { hiddenMovieCats.remove(id) } else { hiddenMovieCats.insert(id) }
            d.set(Array(hiddenMovieCats), forKey: "hide_vod")
        }
        if browserOpen, browserSeries == series, let sel = selectedCat[series], hiddenCats.contains(sel), gridMode == .category {
            selectCategory(defaultCategory()?.id)
        }
    }

    /// The app went to the background: keep the place of what was being watched.
    func pause() {
        saveVodProgress()
    }
}
