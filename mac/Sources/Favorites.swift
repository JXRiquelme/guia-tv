import SwiftUI
import AppKit

// MARK: - "Mis canales" (favorites)
//
// The channel list now lives in the app (and in the Google account), not in an M3U file:
// each channel keeps the server's channel numbers of its options and where its guide comes
// from. A new account starts with the default list (favoritos.json in the repository, with
// no credentials: each app builds the addresses with the account it has).

struct FavOption: Codable, Hashable {
    var label: String
    var stream: String
}

struct FavEpg: Codable, Hashable {
    var src: String       // source key: srv (the server), cl, ar, es, dtv, or one added by the user
    var id: String        // channel id inside that source
    var offset: Int = 0   // minutes
}

struct Favorite: Codable, Hashable, Identifiable {
    var key: String
    var name: String
    var logo: String
    var options: [FavOption]
    var epg: [FavEpg]
    var id: String { key }
}

struct FavDoc: Codable, Equatable {
    var channels: [Favorite]
    /// Guide sources added by the user (key -> address).
    var sources: [String: String] = [:]
    var sourceNames: [String: String] = [:]
    /// When it was last changed (ms), to know which copy is newer between devices.
    var updated: Double = 0
}

/// A live channel of the server's full list ("Más canales").
struct LiveStream: Hashable, Identifiable {
    let id: String
    let name: String
    let icon: String
    let epgId: String
    let categoryId: String
    var searchKey: String { Search.normalize(name) }
}

/// Channels without a logo in the server: uniform tiles kept in the repository.
func fallbackLogo(_ name: String) -> String {
    let n = name.lowercased()
    for k in ["premiere", "cinema", "comedy", "crime", "reality"] where n.contains("universal " + k) {
        return "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/logos/universal-\(k).png"
    }
    return ""
}

enum Favorites {
    static let templateURL = "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/favoritos.json"

    /// Guide sources that come with the app.
    static let builtin: [(key: String, name: String, url: String)] = [
        ("srv", "Tu servidor", ""),
        ("cl", "Chile (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_CL1.xml.gz"),
        ("ar", "Argentina (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_AR1.xml.gz"),
        ("es", "España (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_ES1.xml.gz"),
        ("dtv", "DirecTV Sports (epgshare01)", "https://epgshare01.online/epgshare01/epg_ripper_DIRECTVSPORTS1.xml.gz"),
    ]

    static func load() -> FavDoc? { Store.load("favorites", FavDoc.self) }

    static func save(_ doc: FavDoc, sync: Bool = true) {
        var d = doc
        if sync { d.updated = Date().timeIntervalSince1970 * 1000 }
        Store.save("favorites", d, sync: false)
        if sync { Cloud.shared.markDirty() }
    }

    /// All sources: built-in + the user's. Address of "srv" comes from the account.
    static func sources(_ doc: FavDoc?, _ acc: XtreamAccount?) -> [(key: String, name: String, url: String)] {
        var out = builtin.map { ($0.key, $0.name, $0.key == "srv" ? (acc?.xmltvURL ?? "") : $0.url) }
        for (k, u) in (doc?.sources ?? [:]).sorted(by: { $0.key < $1.key }) {
            out.append((k, doc?.sourceNames[k] ?? u, u))
        }
        return out.filter { !$0.2.isEmpty }.map { (key: $0.0, name: $0.1, url: $0.2) }
    }

    static func sourceName(_ key: String, _ doc: FavDoc?) -> String {
        builtin.first { $0.key == key }?.name ?? doc?.sourceNames[key] ?? key
    }

    static func fetchTemplate(_ done: @escaping (FavDoc?) -> Void) {
        Net.get(templateURL) { r in
            guard case .success(let data) = r,
                  let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                  let list = root["channels"] as? [[String: Any]] else { done(nil); return }
            var used = Set<String>()
            var out: [Favorite] = []
            for (i, o) in list.enumerated() {
                let name = o["name"] as? String ?? "Canal \(i + 1)"
                var key = (o["tvgId"] as? String ?? "").trimmingCharacters(in: .whitespaces)
                if key.isEmpty || used.contains(key) { key = "c\(i + 1)" }
                used.insert(key)
                let options = ((o["options"] as? [[String: Any]]) ?? []).compactMap { p -> FavOption? in
                    let s = "\(p["stream"] ?? "")"
                    return s.isEmpty ? nil : FavOption(label: p["label"] as? String ?? "", stream: s)
                }
                let epg = ((o["epg"] as? [[String: Any]]) ?? []).compactMap { e -> FavEpg? in
                    guard let src = e["src"] as? String, let id = e["id"] as? String else { return nil }
                    return FavEpg(src: src, id: id, offset: (e["offset"] as? NSNumber)?.intValue ?? 0)
                }
                if options.isEmpty { continue }
                out.append(Favorite(key: key, name: name, logo: o["logo"] as? String ?? "", options: options, epg: epg))
            }
            done(out.isEmpty ? nil : FavDoc(channels: out))
        }
    }

    /// The channels the player uses (addresses built with this account).
    static func channels(_ doc: FavDoc, _ acc: XtreamAccount) -> [Channel] {
        doc.channels.enumerated().map { i, f in
            var ch = Channel(number: i + 1, name: f.name, tvgId: f.key, logo: fallbackLogo(f.name).isEmpty ? f.logo : fallbackLogo(f.name), url: acc.liveURL(f.options[0].stream))
            ch.alts = f.options.dropFirst().enumerated().map { j, o in Alt(label: "Opción \(j + 2)", url: acc.liveURL(o.stream)) }
            return ch
        }
    }

    /// "ESP | Teledeporte HD" and "Teledeporte FHD" → "teledeporte": to find the other signals of a channel.
    static func baseName(_ s: String) -> String {
        var t = Search.normalize(s)
        if let bar = t.firstIndex(of: "|") { t = String(t[t.index(after: bar)...]) }
        t = t.replacingOccurrences(of: "\\([^)]*\\)", with: " ", options: .regularExpression)
        t = t.replacingOccurrences(of: "[^a-z0-9+&]+", with: " ", options: .regularExpression)
        let drop: Set<String> = ["hd", "fhd", "sd", "uhd", "4k", "hevc", "h265", "op", "opcion", "latam", "la", "usa", "us", "backup", "alt"]
        return t.split(separator: " ").map(String.init).filter { !drop.contains($0) }.joined(separator: " ")
    }
}

// MARK: - Server: live categories and channels

enum XtreamLive {
    private static func str(_ v: Any?) -> String {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return n.stringValue }
        return ""
    }

    static func categories(_ acc: XtreamAccount, _ done: @escaping (Result<[Category], Error>) -> Void) {
        Net.get(acc.api("get_live_categories")) { r in
            done(r.flatMap { data in
                Result {
                    guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
                        throw NSError(domain: "Lite", code: 3, userInfo: [NSLocalizedDescriptionKey: "Usuario o clave incorrectos"])
                    }
                    return arr.compactMap { o in
                        let id = str(o["category_id"])
                        return id.isEmpty ? nil : Category(id: id, name: str(o["category_name"]).isEmpty ? id : str(o["category_name"]))
                    }
                }
            })
        }
    }

    static func streams(_ acc: XtreamAccount, category: String?, _ done: @escaping (Result<[LiveStream], Error>) -> Void) {
        let url = category.map { acc.api("get_live_streams", [("category_id", $0)]) } ?? acc.api("get_live_streams")
        Net.get(url) { r in
            done(r.flatMap { data in
                Result {
                    guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
                    return arr.compactMap { o in
                        let id = str(o["stream_id"])
                        let name = str(o["name"])
                        if id.isEmpty || name.isEmpty { return nil }
                        return LiveStream(id: id, name: name, icon: str(o["stream_icon"]), epgId: str(o["epg_channel_id"]),
                                          categoryId: str(o["category_id"]))
                    }
                }
            })
        }
    }

    /// Checks the account against the server (used on first start).
    static func check(_ acc: XtreamAccount, _ done: @escaping (String?) -> Void) {
        Net.get(acc.api("get_live_categories")) { r in
            switch r {
            case .failure(let e): done("No se pudo conectar con el servidor (\(e.localizedDescription)).")
            case .success(let data):
                let ok = ((try? JSONSerialization.jsonObject(with: data)) as? [Any]) != nil
                done(ok ? nil : "El servidor no aceptó el usuario o la clave.")
            }
        }
    }
}

// MARK: - Guide built by the app

/// Downloads only the sources that the channels use (every 6 h), keeps only those channels,
/// and picks for each one the first of its sources that has programs. Big files are read
/// from disk as they go. The result also goes to the Google account (for the Roku).
final class GuideEngine {
    static let shared = GuideEngine()
    private let queue = DispatchQueue(label: "guide", qos: .utility)
    private(set) var lastRefresh: Date?
    private var busy = false
    private var indexCache: [String: [(id: String, name: String)]] = [:]

    private func file(_ key: String) -> URL { Store.cacheDir.appendingPathComponent("epg-\(key).xml") }

    /// Small record of what happened with each source (no addresses or passwords), to find problems.
    private var logLines: [String] = []
    private func log(_ line: String) {
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        logLines.append(f.string(from: Date()) + "  " + line)
        if logLines.count > 200 { logLines.removeFirst(logLines.count - 200) }
        try? logLines.joined(separator: "\n").write(to: Store.cacheDir.appendingPathComponent("guia-registro.txt"), atomically: true, encoding: .utf8)
    }
    private lazy var session: URLSession = {
        let c = URLSessionConfiguration.default
        c.timeoutIntervalForRequest = 90
        c.timeoutIntervalForResource = 900
        c.waitsForConnectivity = true
        return URLSession(configuration: c)
    }()
    private var retryAt: Date?

    private func age(_ url: URL) -> TimeInterval {
        let d = (try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
        return Date().timeIntervalSince(d)
    }

    /// Makes sure the source is on disk (decompressed) and not older than maxAge.
    private func ensure(_ key: String, _ url: String, maxAge: TimeInterval) -> URL? {
        let dest = file(key)
        if FileManager.default.fileExists(atPath: dest.path), age(dest) < maxAge { return dest }
        guard let remote = URL(string: url), !url.isEmpty else {
            log("\(key): sin dirección")
            return FileManager.default.fileExists(atPath: dest.path) ? dest : nil
        }
        var got: URL?
        for attempt in 1...3 where got == nil {
            let sem = DispatchSemaphore(value: 0)
            var req = URLRequest(url: remote)
            req.setValue("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15", forHTTPHeaderField: "User-Agent")
            let started = Date()
            session.downloadTask(with: req) { loc, resp, err in
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                if let loc = loc, code > 0, code < 400 {
                    let keep = Store.cacheDir.appendingPathComponent("epg-\(key).download")
                    try? FileManager.default.removeItem(at: keep)
                    try? FileManager.default.moveItem(at: loc, to: keep)
                    got = keep
                    let size = (try? keep.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
                    self.log("\(key): descargado (\(code), \(size / 1024) KB, \(Int(Date().timeIntervalSince(started))) s)")
                } else {
                    self.log("\(key): intento \(attempt) falló (\(code)) \(err?.localizedDescription ?? "")")
                }
                sem.signal()
            }.resume()
            sem.wait()
            if got == nil && attempt < 3 { Thread.sleep(forTimeInterval: Double(attempt) * 5) }
        }
        guard let got = got else { return FileManager.default.fileExists(atPath: dest.path) ? dest : nil }
        defer { try? FileManager.default.removeItem(at: got) }
        let head = (try? FileHandle(forReadingFrom: got))?.readData(ofLength: 2) ?? Data()
        let out = Store.cacheDir.appendingPathComponent("epg-\(key).new")
        try? FileManager.default.removeItem(at: out)
        if head.count == 2 && head[0] == 0x1f && head[1] == 0x8b {
            // compressed (.gz): macOS's own gzip unpacks it
            FileManager.default.createFile(atPath: out.path, contents: nil)
            guard let fh = try? FileHandle(forWritingTo: out) else { return nil }
            let p = Process()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/gzip")
            p.arguments = ["-dc", got.path]
            p.standardOutput = fh
            p.standardError = FileHandle.nullDevice
            do { try p.run(); p.waitUntilExit() } catch { return nil }
            try? fh.close()
            if p.terminationStatus != 0 {
                log("\(key): no se pudo descomprimir")
                return FileManager.default.fileExists(atPath: dest.path) ? dest : nil
            }
        } else {
            try? FileManager.default.moveItem(at: got, to: out)
        }
        try? FileManager.default.removeItem(at: dest)
        try? FileManager.default.moveItem(at: out, to: dest)
        indexCache[key] = nil
        return dest
    }

    /// A source failed last time: try again (every 10 minutes) instead of waiting hours.
    var needsRetry: Bool { retryAt.map { Date() >= $0 } ?? false }

    func refresh(doc: FavDoc, acc: XtreamAccount?, force: Bool, done: @escaping ([String: [Program]]) -> Void) {
        queue.async {
            if self.busy { return }
            self.busy = true
            defer { self.busy = false }
            let srcs = Dictionary(uniqueKeysWithValues: Favorites.sources(doc, acc).map { ($0.key, $0.url) })
            var wanted: [String: Set<String>] = [:]
            for f in doc.channels { for e in f.epg { wanted[e.src, default: []].insert(e.id) } }
            var found: [String: [String: [Program]]] = [:]
            var failed = false
            func build() -> [String: [Program]] {
                let now = Date()
                var map: [String: [Program]] = [:]
                for f in doc.channels {
                    for e in f.epg {
                        guard let items = found[e.src]?[e.id],
                              items.contains(where: { $0.stop > now && $0.start < now.addingTimeInterval(12 * 3600) }) else { continue }
                        let shift = TimeInterval(e.offset * 60)
                        map[f.key] = items.map { Program(start: $0.start.addingTimeInterval(shift), stop: $0.stop.addingTimeInterval(shift),
                                                         title: $0.title, desc: $0.desc) }
                        break
                    }
                }
                return map
            }
            let order = wanted.keys.sorted { a, b in (a == "srv" ? 1 : 0, a) < (b == "srv" ? 1 : 0, b) }
            for src in order {
                guard let ids = wanted[src] else { continue }
                guard let url = srcs[src], let path = self.ensure(src, url, maxAge: force ? 600 : 6 * 3600) else {
                    failed = true
                    continue
                }
                let got = GuideParser.parse(file: path, wanted: ids)
                found[src] = got
                self.log("\(src): \(got.count) de \(ids.count) canales con programación")
                // what's ready shows up right away (the server's file is big and can take minutes)
                let partial = build()
                DispatchQueue.main.async { done(partial) }
            }
            let map = build()
            self.log("guía lista: \(map.count) de \(doc.channels.count) canales")
            self.lastRefresh = Date()
            self.retryAt = failed ? Date().addingTimeInterval(600) : nil
            Cloud.shared.setGuide(Self.summary(map))
            DispatchQueue.main.async { done(map) }
        }
    }

    /// Compact copy for other devices: {channel: [[start, stop, title], …]} (epoch seconds).
    private static func summary(_ map: [String: [Program]]) -> [String: Any] {
        let from = Date().addingTimeInterval(-2 * 3600), to = Date().addingTimeInterval(36 * 3600)
        var out: [String: Any] = [:]
        for (k, list) in map {
            out[k] = list.filter { $0.stop > from && $0.start < to }.map { [Int($0.start.timeIntervalSince1970), Int($0.stop.timeIntervalSince1970), $0.title] as [Any] }
        }
        return ["made": Int(Date().timeIntervalSince1970), "channels": out]
    }

    /// Channels of a source (id + name), read only from the start of the file.
    private func index(_ key: String, _ url: String) -> [(id: String, name: String)] {
        if let c = indexCache[key] { return c }
        guard let path = ensure(key, url, maxAge: 24 * 3600), let parser = XMLParser(contentsOf: path) else { return [] }
        let d = ChannelIndexParser()
        parser.delegate = d
        parser.parse()
        indexCache[key] = d.list
        return d.list
    }

    /// Looks for a channel name in every source; best matches first.
    func search(_ query: String, doc: FavDoc?, acc: XtreamAccount?, progress: @escaping (String) -> Void,
                done: @escaping ([(src: String, id: String, name: String)]) -> Void) {
        let q = Favorites.baseName(query)
        let words = q.split(separator: " ").map(String.init)
        queue.async {
            var hits: [(src: String, id: String, name: String, score: Int)] = []
            for s in Favorites.sources(doc, acc) {
                DispatchQueue.main.async { progress("Revisando \(s.name)…") }
                for c in self.index(s.key, s.url) {
                    let n = Favorites.baseName(c.name + " " + c.id.replacingOccurrences(of: ".", with: " "))
                    guard !words.isEmpty, words.allSatisfy({ n.contains($0) }) else { continue }
                    let exact = Favorites.baseName(c.name) == q
                    hits.append((s.key, c.id, c.name, (exact ? 0 : 10) + n.count / 8))
                }
            }
            let sorted = hits.sorted { $0.score < $1.score }.prefix(80).map { (src: $0.src, id: $0.id, name: $0.name) }
            DispatchQueue.main.async { done(Array(sorted)) }
        }
    }

    /// For a channel added from "Más canales" without guide: the clearest match in the built-in sources.
    func autoMatch(name: String, doc: FavDoc?, acc: XtreamAccount?, done: @escaping (FavEpg?) -> Void) {
        let q = Favorites.baseName(name)
        queue.async {
            var best: FavEpg?
            outer: for s in Favorites.sources(doc, acc) where s.key != "srv" {
                for c in self.index(s.key, s.url) where Favorites.baseName(c.name) == q {
                    best = FavEpg(src: s.key, id: c.id, offset: 0)
                    break outer
                }
            }
            DispatchQueue.main.async { done(best) }
        }
    }
}

/// Reads <channel id><display-name> and stops at the first program.
final class ChannelIndexParser: NSObject, XMLParserDelegate {
    var list: [(id: String, name: String)] = []
    private var id: String?
    private var name = ""
    private var text = ""
    private var inName = false

    func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?,
                attributes: [String: String] = [:]) {
        if name == "programme" { parser.abortParsing(); return }
        if name == "channel" { id = attributes["id"]; self.name = "" }
        if name == "display-name" { inName = self.name.isEmpty; text = "" }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) { if inName { text += string } }

    func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
        if name == "display-name", inName { self.name = text.trimmingCharacters(in: .whitespacesAndNewlines); inName = false }
        if name == "channel", let i = id { list.append((i, self.name.isEmpty ? i : self.name)); id = nil }
    }
}

// MARK: - Model glue

extension AppModel {
    /// The player's channels from "Mis canales" (+ a channel opened from "Más canales", for now).
    func applyFavorites(_ doc: FavDoc, keepPlaying: Bool = true) {
        guard let acc = xtream() else { return }
        favDoc = doc
        var list = Favorites.channels(doc, acc)
        if let x = extraStream {
            var ch = Channel(number: list.count + 1, name: x.name, tvgId: "x:" + x.id, logo: x.icon, url: acc.liveURL(x.id))
            ch.alts = []
            list.append(ch)
        }
        let playing = currentChannel
        channels = list
        if keepPlaying, let p = playing,
           let same = list.firstIndex(where: { $0.name == p.name }) ?? list.firstIndex(where: { $0.url == p.url }) { current = same }
        refreshGuide(force: false)
    }

    func startFavorites() {
        guard xtream() != nil else { onboarding = .account; return }
        if let doc = Favorites.load(), !doc.channels.isEmpty {
            applyFavorites(doc, keepPlaying: false)
            if vod == nil && !browserOpen { play(startIndex()) }
            return
        }
        status = "Cargando canales…"
        Favorites.fetchTemplate { [weak self] doc in
            guard let self = self else { return }
            guard let doc = doc else { self.status = "No se pudo cargar la lista de canales. Revisa la conexión."; return }
            Favorites.save(doc)
            self.status = nil
            self.applyFavorites(doc, keepPlaying: false)
            self.play(self.startIndex())
        }
    }

    func resetToDefault() {
        Favorites.fetchTemplate { [weak self] doc in
            guard let self = self, var doc = doc else { return }
            doc.sources = self.favDoc?.sources ?? [:]
            doc.sourceNames = self.favDoc?.sourceNames ?? [:]
            Favorites.save(doc)
            self.applyFavorites(doc, keepPlaying: false)
            self.play(self.startIndex())
        }
    }

    func updateFavorites(_ change: (inout FavDoc) -> Void) {
        var doc = favDoc ?? FavDoc(channels: [])
        change(&doc)
        Favorites.save(doc)
        applyFavorites(doc)
        guideVersion += 1
    }

    func favorite(for ch: Channel) -> Favorite? { favDoc?.channels.first { $0.key == ch.tvgId } }

    func isFavorite(stream id: String) -> Bool {
        favDoc?.channels.contains { $0.options.contains { $0.stream == id } } ?? false
    }

    func moveFavorite(_ key: String, by step: Int) {
        updateFavorites { doc in
            guard let i = doc.channels.firstIndex(where: { $0.key == key }) else { return }
            let j = max(0, min(doc.channels.count - 1, i + step))
            let f = doc.channels.remove(at: i)
            doc.channels.insert(f, at: j)
        }
    }

    func removeFavorite(_ key: String) {
        updateFavorites { $0.channels.removeAll { $0.key == key } }
    }

    // MARK: Más canales

    func openMore() {
        guard let acc = xtream() else { onboarding = .account; return }
        showPanel = false
        showEPG = false
        if browserOpen { browserOpen = false; openSeries = nil }
        // the channel stops while browsing the list (it comes back on leaving)
        else if !moreOpen && vod == nil { zapTimer?.invalidate(); mpv.stop() }
        withAnimation(.easeOut(duration: 0.2)) { moreOpen = true }
        if moreCats.isEmpty {
            moreMessage = "Cargando categorías…"
            XtreamLive.categories(acc) { [weak self] r in
                guard let self = self else { return }
                switch r {
                case .failure(let e): self.moreMessage = "No se pudo cargar: \(e.localizedDescription)"
                case .success(let all):
                    let adult = try! NSRegularExpression(pattern: "xxx|adult[oa]s|\\+18|18\\+|for adults|porn", options: .caseInsensitive)
                    func isAdult(_ s: String) -> Bool { adult.firstMatch(in: s, range: NSRange(location: 0, length: (s as NSString).length)) != nil }
                    self.adultCats = Set(all.filter { isAdult($0.name) }.map { $0.id })
                    self.moreCats = all.filter { !isAdult($0.name) }
                    self.moreMessage = self.moreCats.isEmpty ? "El servidor no tiene categorías de canales." : nil
                    if let first = self.moreCats.first, self.moreCat == nil { self.selectMoreCategory(first.id) }
                }
            }
        }
    }

    func closeMore(resume: Bool = true) {
        guard moreOpen else { return }
        withAnimation(.easeOut(duration: 0.2)) { moreOpen = false }
        if resume && !browserOpen && vod == nil && !channels.isEmpty { play(current) }
    }

    // MARK: Star (add / remove the channel being watched)

    func toggleFavoriteCurrent() {
        guard vod == nil, let ch = currentChannel else { return }
        if let f = favorite(for: ch) { removeAsk = f; return }
        if ch.tvgId.hasPrefix("x:") {
            let id = String(ch.tvgId.dropFirst(2))
            addFromPlayer = (extraStream?.id == id ? extraStream : nil)
                ?? LiveStream(id: id, name: ch.name, icon: ch.logo, epgId: "", categoryId: "")
        }
    }

    /// Takes it out of "Mis canales" and keeps it playing (as if opened from "Más canales").
    func removeCurrentFavorite(_ f: Favorite) {
        if let ch = currentChannel, favorite(for: ch)?.key == f.key {
            let opt = f.options.indices.contains(altIndex(ch)) ? f.options[altIndex(ch)] : f.options.first
            if let o = opt {
                extraStream = LiveStream(id: o.stream, name: f.name, icon: f.logo,
                                         epgId: f.epg.first { $0.src == "srv" }?.id ?? "", categoryId: "")
            }
        }
        removeFavorite(f.key)
    }

    func selectMoreCategory(_ id: String) {
        guard let acc = xtream() else { return }
        moreCat = id
        moreQuery = ""
        if let c = moreCache[id] { moreStreams = c; moreMessage = c.isEmpty ? "Esta categoría no tiene canales." : nil; return }
        moreStreams = []
        moreMessage = "Cargando canales…"
        XtreamLive.streams(acc, category: id) { [weak self] r in
            guard let self = self, self.moreCat == id else { return }
            switch r {
            case .failure(let e): self.moreMessage = "No se pudo cargar: \(e.localizedDescription)"
            case .success(let list):
                self.moreCache[id] = list
                self.moreStreams = list
                self.moreMessage = list.isEmpty ? "Esta categoría no tiene canales." : nil
            }
        }
    }

    /// Every channel of the server: downloaded only when a name is searched (or to find a channel's other signals).
    func loadAllLive(_ then: (() -> Void)? = nil) {
        if moreAll != nil { then?(); return }
        guard let acc = xtream() else { return }
        if moreAllLoading { return }
        moreAllLoading = true
        XtreamLive.streams(acc, category: nil) { [weak self] r in
            guard let self = self else { return }
            self.moreAllLoading = false
            if case .success(let list) = r { self.moreAll = list.filter { !self.adultCats.contains($0.categoryId) } }
            else { self.moreMessage = "No se pudo buscar. Revisa la conexión." }
            then?()
        }
    }

    var moreRows: [LiveStream] {
        let q = Search.normalize(moreQuery.trimmingCharacters(in: .whitespaces))
        if q.isEmpty { return moreStreams }
        guard let all = moreAll else { return [] }
        return Array(all.filter { $0.searchKey.contains(q) }.prefix(300))
    }

    func playExtra(_ s: LiveStream) {
        extraStream = s
        if let doc = favDoc { applyFavorites(doc, keepPlaying: false) }
        closeMore(resume: false)
        if let i = channels.firstIndex(where: { $0.tvgId == "x:" + s.id }) { play(i) }
    }

    /// Other signals of the same channel in the server (by name), the chosen one first.
    func candidates(for s: LiveStream) -> [LiveStream] {
        let base = Favorites.baseName(s.name)
        let others = (moreAll ?? moreStreams).filter { $0.id != s.id && !base.isEmpty && Favorites.baseName($0.name) == base }
        return [s] + others
    }

    func addFavorite(_ s: LiveStream, options: [LiveStream], name: String) {
        var key = "x" + s.id
        while favDoc?.channels.contains(where: { $0.key == key }) ?? false { key += "b" }
        let opts = options.enumerated().map { i, o in FavOption(label: "Opción \(i + 1)", stream: o.id) }
        let epg = s.epgId.isEmpty ? [] : [FavEpg(src: "srv", id: s.epgId, offset: 0)]
        let fav = Favorite(key: key, name: name, logo: s.icon, options: opts, epg: epg)
        if extraStream?.id == s.id { extraStream = nil }
        updateFavorites { $0.channels.append(fav) }
        // no guide in the server for it: look for the same name in the built-in sources
        GuideEngine.shared.autoMatch(name: name, doc: favDoc, acc: xtream()) { [weak self] e in
            guard let self = self, let e = e else { return }
            self.updateFavorites { doc in
                guard let i = doc.channels.firstIndex(where: { $0.key == key }) else { return }
                if !doc.channels[i].epg.contains(e) { doc.channels[i].epg.append(e) }
            }
        }
    }
}

// MARK: - Views

/// First start: Google account, then the server account (only if that Google account has none).
struct OnboardingView: View {
    @EnvironmentObject var app: AppModel
    @ObservedObject var cloud = Cloud.shared
    @State private var server = AppModel.defaultServer
    @State private var user = ""
    @State private var pass = ""
    @State private var message: String?
    @State private var checking = false
    @State private var showPrivacy = false

    var body: some View {
        ZStack {
            Color.black
            VStack(spacing: 16) {
                Text("TVOD").font(.system(size: 40, weight: .heavy))
                if app.onboarding == .welcome {
                    Text("Inicia sesión con Google para tener tus canales, lo que estás viendo y Ver más tarde iguales en todos tus equipos.")
                        .font(.system(size: 16)).foregroundColor(Theme.muted).multilineTextAlignment(.center).frame(width: 460)
                    Button {
                        message = nil
                        cloud.signIn { e in
                            if let e = e { message = e; return }
                            guard cloud.signedIn else { return }
                            // the account already has the server's login (from another device)? straight in
                            // (or prepared by the administrator): the first sync takes a few seconds
                            message = "Revisando tu cuenta…"
                            func check(_ left: Int) {
                                DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
                                    if app.xtream() != nil { message = nil; app.finishOnboarding() }
                                    else if left > 0 { check(left - 1) }
                                    else { message = nil; app.onboarding = .account }
                                }
                            }
                            check(20)
                        }
                    } label: {
                        Text(cloud.busy ? "Conectando…" : "Iniciar sesión con Google").font(.system(size: 17, weight: .bold))
                            .frame(width: 300, height: 44).background(Color.white).foregroundColor(.black).clipShape(Capsule())
                    }.buttonStyle(.plain).disabled(cloud.busy)
                    Button("Continuar sin cuenta") { app.onboarding = .account }
                        .buttonStyle(.plain).foregroundColor(Theme.muted).font(.system(size: 15))
                    Button("Al iniciar sesión aceptas la política de privacidad") { showPrivacy = true }
                        .buttonStyle(.plain).foregroundColor(Theme.hint).font(.system(size: 12))
                } else {
                    Text("Escribe los datos de tu servicio de TV (servidor, usuario y clave).")
                        .font(.system(size: 16)).foregroundColor(Theme.muted).multilineTextAlignment(.center)
                    TextField("Servidor (https://…)", text: $server).textFieldStyle(.roundedBorder)
                    TextField("Usuario", text: $user).textFieldStyle(.roundedBorder)
                    SecureField("Clave", text: $pass).textFieldStyle(.roundedBorder).onSubmit { save() }
                    Button(checking ? "Revisando…" : "Continuar") { save() }.keyboardShortcut(.defaultAction).disabled(checking)
                    if cloud.signedIn, let mail = cloud.email {
                        Text("Se guardará en tu cuenta \(mail) para tus otros equipos.").font(.system(size: 13)).foregroundColor(Theme.hint)
                    }
                }
                if let m = message { Text(m).font(.system(size: 14)).foregroundColor(.orange).multilineTextAlignment(.center) }
            }
            .font(.system(size: 17))
            .foregroundColor(.white)
            .frame(width: 480)
            .padding(36).glass(26, dark: 0.45)
        }
        .sheet(isPresented: $showPrivacy) { PrivacyView() }
        .onAppear {
            if let a = Store.load("xtream", XtreamAccount.self) { server = a.base; user = a.user; pass = a.pass }
        }
    }

    private func save() {
        let acc = XtreamAccount(base: server.trimmingCharacters(in: .whitespaces), user: user.trimmingCharacters(in: .whitespaces),
                                pass: pass.trimmingCharacters(in: .whitespaces))
        guard acc.valid else { message = "Completa servidor (https://…), usuario y clave."; return }
        checking = true
        message = nil
        XtreamLive.check(acc) { err in
            checking = false
            if let e = err { message = e; return }
            Store.save("xtream", acc, sync: false)
            Cloud.shared.markDirty()
            app.finishOnboarding()
        }
    }
}

/// "Más canales": every channel of the server, by its categories.
struct MoreChannelsView: View {
    @EnvironmentObject var app: AppModel
    @State private var adding: LiveStream?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                TopTabs(active: .more)
                Spacer()
                IconButton(system: "gearshape") { app.showSettings = true }
            }
            HStack(alignment: .top, spacing: 16) {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 2) {
                        ForEach(app.moreCats) { c in
                            Text(c.name).font(.system(size: 15, weight: c.id == app.moreCat ? .bold : .regular))
                                .foregroundColor(c.id == app.moreCat ? .white : Theme.muted)
                                .lineLimit(1)
                                .padding(.vertical, 7).padding(.horizontal, 10)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(c.id == app.moreCat ? Theme.blue : Color.clear).cornerRadius(8)
                                .contentShape(Rectangle())
                                .onTapGesture { app.selectMoreCategory(c.id) }
                        }
                    }
                }
                .frame(width: 280)
                VStack(alignment: .leading, spacing: 8) {
                    TextField("Buscar canal en todo el servidor", text: $app.moreQuery)
                        .textFieldStyle(.roundedBorder).font(.system(size: 16))
                        .onChange(of: app.moreQuery) { v in if !v.trimmingCharacters(in: .whitespaces).isEmpty { app.loadAllLive() } }
                    if !app.moreQuery.trimmingCharacters(in: .whitespaces).isEmpty && app.moreAll == nil {
                        Text("Buscando en todos los canales…").font(.system(size: 15)).foregroundColor(Theme.muted)
                    } else if let m = app.moreMessage, app.moreQuery.isEmpty {
                        Text(m).font(.system(size: 16)).foregroundColor(Theme.muted).padding(.vertical, 20)
                    }
                    ScrollView {
                        LazyVStack(spacing: 2) {
                            ForEach(app.moreRows) { s in
                                HStack(spacing: 12) {
                                    RemoteImage(url: s.icon).frame(width: 64, height: 36)
                                        .padding(4).background(LogoTile()).clipShape(RoundedRectangle(cornerRadius: 8))
                                    Text(s.name).font(.system(size: 15, weight: .semibold)).foregroundColor(.white).lineLimit(1)
                                    Spacer()
                                    if app.isFavorite(stream: s.id) {
                                        Label("En mis canales", systemImage: "checkmark").font(.system(size: 13)).foregroundColor(Theme.hint)
                                    } else {
                                        Button { adding = s; app.loadAllLive() } label: {
                                            Label("Agregar", systemImage: "plus").font(.system(size: 13, weight: .bold))
                                                .padding(.horizontal, 10).padding(.vertical, 5).background(Theme.chip).clipShape(Capsule())
                                        }.buttonStyle(.plain).foregroundColor(.white)
                                    }
                                }
                                .padding(.vertical, 4).padding(.horizontal, 6)
                                .contentShape(Rectangle())
                                .onTapGesture { app.playExtra(s) }
                            }
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 26).padding(.top, 38).padding(.bottom, 16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Theme.deep)
        .sheet(item: $adding) { s in AddFavoriteView(stream: s).environmentObject(app) }
    }
}

struct LogoTile: View {
    var body: some View {
        LinearGradient(colors: [Color(white: 0.75), Color(white: 0.59)], startPoint: .top, endPoint: .bottom)
    }
}

/// Adds a channel of the server to "Mis canales", with the other signals of it that the user picks.
struct AddFavoriteView: View {
    @EnvironmentObject var app: AppModel
    @Environment(\.dismiss) var dismiss
    let stream: LiveStream
    @State private var name = ""
    @State private var picked: Set<String> = []

    var body: some View {
        let list = app.candidates(for: stream)
        VStack(alignment: .leading, spacing: 12) {
            Text("Agregar a mis canales").font(.system(size: 20, weight: .bold))
            TextField("Nombre", text: $name).textFieldStyle(.roundedBorder)
            Text("Opciones del canal: marca las señales que quieres como Opción 1, 2, 3…")
                .font(.system(size: 13)).foregroundColor(.secondary)
            if app.moreAllLoading { Text("Buscando otras señales del mismo canal…").font(.system(size: 13)).foregroundColor(.secondary) }
            ScrollView {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(list) { s in
                        Toggle(isOn: Binding(get: { picked.contains(s.id) }, set: { v in if v { picked.insert(s.id) } else { picked.remove(s.id) } })) {
                            Text(s.name + (s.id == stream.id ? "  (elegido)" : "")).lineLimit(1)
                        }
                    }
                }
            }.frame(height: 220)
            HStack {
                Spacer()
                Button("Cancelar") { dismiss() }
                Button("Agregar") {
                    let opts = list.filter { picked.contains($0.id) }
                    app.addFavorite(stream, options: opts.isEmpty ? [stream] : opts, name: name.isEmpty ? stream.name : name)
                    dismiss()
                }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(22).frame(width: 520)
        .onAppear { name = stream.name; picked = [stream.id]; app.loadAllLive() }
    }
}

/// Edit one of "Mis canales": name, options, guide, order, remove.
struct ChannelEditorView: View {
    @EnvironmentObject var app: AppModel
    @Environment(\.dismiss) var dismiss
    let key: String
    @State private var fav = Favorite(key: "", name: "", logo: "", options: [], epg: [])
    @State private var query = ""
    @State private var searching: String?
    @State private var results: [(src: String, id: String, name: String)] = []
    @State private var addingOption = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Editar canal").font(.system(size: 20, weight: .bold))
            TextField("Nombre", text: $fav.name).textFieldStyle(.roundedBorder)

            Text("Opciones").font(.system(size: 15, weight: .semibold))
            ForEach(Array(fav.options.enumerated()), id: \.offset) { i, o in
                HStack {
                    Text("Opción \(i + 1)").frame(width: 80, alignment: .leading)
                    Text(app.moreAll?.first { $0.id == o.stream }?.name ?? "Señal \(o.stream)").foregroundColor(.secondary).lineLimit(1)
                    Spacer()
                    Button { move(&fav.options, i, -1) } label: { Image(systemName: "chevron.up") }.disabled(i == 0)
                    Button { move(&fav.options, i, 1) } label: { Image(systemName: "chevron.down") }.disabled(i == fav.options.count - 1)
                    Button { fav.options.remove(at: i) } label: { Image(systemName: "xmark") }.disabled(fav.options.count == 1)
                }
            }
            HStack {
                TextField("Agregar otra señal: escribe su nombre", text: $addingOption).textFieldStyle(.roundedBorder)
                    .onChange(of: addingOption) { v in if !v.isEmpty { app.loadAllLive() } }
            }
            if !addingOption.trimmingCharacters(in: .whitespaces).isEmpty {
                let q = Search.normalize(addingOption)
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach((app.moreAll ?? []).filter { $0.searchKey.contains(q) }.prefix(40)) { s in
                            Button { fav.options.append(FavOption(label: "", stream: s.id)); addingOption = "" } label: {
                                Text("+ " + s.name).frame(maxWidth: .infinity, alignment: .leading)
                            }.buttonStyle(.plain)
                        }
                    }
                }.frame(height: 110)
            }

            Text("Guía de programación").font(.system(size: 15, weight: .semibold))
            if fav.epg.isEmpty { Text("Sin guía asignada.").foregroundColor(.secondary) }
            ForEach(Array(fav.epg.enumerated()), id: \.offset) { i, e in
                HStack {
                    Text(Favorites.sourceName(e.src, app.favDoc)).frame(width: 190, alignment: .leading).lineLimit(1)
                    Text(e.id).foregroundColor(.secondary).lineLimit(1)
                    Spacer()
                    Stepper("Ajuste \(e.offset >= 0 ? "+" : "")\(e.offset) min", value: $fav.epg[i].offset, in: -720...720, step: 30)
                        .font(.system(size: 12)).fixedSize()
                    Button { move(&fav.epg, i, -1) } label: { Image(systemName: "chevron.up") }.disabled(i == 0)
                    Button { fav.epg.remove(at: i) } label: { Image(systemName: "xmark") }
                }
            }
            Text("Si hay varias, se usa la primera que tenga programación.").font(.system(size: 12)).foregroundColor(.secondary)
            HStack {
                TextField("Buscar programación por nombre", text: $query).textFieldStyle(.roundedBorder).onSubmit { search() }
                Button("Buscar") { search() }.disabled(searching != nil)
            }
            if let s = searching { Text(s).font(.system(size: 12)).foregroundColor(.secondary) }
            if !results.isEmpty {
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(Array(results.enumerated()), id: \.offset) { _, r in
                            Button {
                                let e = FavEpg(src: r.src, id: r.id, offset: 0)
                                fav.epg.removeAll { $0.src == e.src && $0.id == e.id }
                                fav.epg.insert(e, at: 0)
                                results = []
                            } label: {
                                HStack {
                                    Text(r.name).lineLimit(1)
                                    Spacer()
                                    Text(Favorites.sourceName(r.src, app.favDoc)).foregroundColor(.secondary).font(.system(size: 12))
                                }.contentShape(Rectangle())
                            }.buttonStyle(.plain)
                        }
                    }
                }.frame(height: 150)
            }

            HStack {
                Button("Quitar de mis canales", role: .destructive) { app.removeFavorite(key); dismiss() }
                Spacer()
                Button("Cancelar") { dismiss() }
                Button("Guardar") {
                    let edited = fav
                    app.updateFavorites { doc in
                        if let i = doc.channels.firstIndex(where: { $0.key == key }) { doc.channels[i] = edited }
                    }
                    dismiss()
                }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(22).frame(width: 640)
        .onAppear {
            if let f = app.favDoc?.channels.first(where: { $0.key == key }) { fav = f; query = f.name }
            app.loadAllLive()   // to show each option's name
        }
    }

    private func search() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return }
        searching = "Buscando…"
        GuideEngine.shared.search(q, doc: app.favDoc, acc: app.xtream(), progress: { searching = $0 }) { r in
            results = r
            searching = r.isEmpty ? "No se encontró en las fuentes de guía." : nil
        }
    }

    private func move<T>(_ list: inout [T], _ i: Int, _ step: Int) {
        let j = i + step
        guard list.indices.contains(i), list.indices.contains(j) else { return }
        list.swapAt(i, j)
    }
}

/// Guide sources: the ones that come with the app and the user's own.
struct GuideSourcesView: View {
    @EnvironmentObject var app: AppModel
    @Environment(\.dismiss) var dismiss
    @State private var name = ""
    @State private var url = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Fuentes de guía").font(.system(size: 20, weight: .bold))
            ForEach(Favorites.sources(app.favDoc, app.xtream()), id: \.key) { s in
                HStack {
                    VStack(alignment: .leading) {
                        Text(s.name)
                        if s.key != "srv" { Text(s.url).font(.system(size: 11)).foregroundColor(.secondary).lineLimit(1) }
                    }
                    Spacer()
                    if Favorites.builtin.contains(where: { $0.key == s.key }) {
                        Text("Incluida").font(.system(size: 12)).foregroundColor(.secondary)
                    } else {
                        Button { app.updateFavorites { $0.sources[s.key] = nil; $0.sourceNames[s.key] = nil } } label: { Image(systemName: "trash") }
                    }
                }
            }
            Divider()
            Text("Agregar una fuente (dirección de una guía XMLTV, .xml o .xml.gz)").font(.system(size: 13)).foregroundColor(.secondary)
            TextField("Nombre", text: $name).textFieldStyle(.roundedBorder)
            TextField("https://…", text: $url).textFieldStyle(.roundedBorder)
            HStack {
                Spacer()
                Button("Agregar") {
                    let u = url.trimmingCharacters(in: .whitespaces)
                    guard u.hasPrefix("http") else { return }
                    let key = "u\(Int(Date().timeIntervalSince1970))"
                    let n = name.trimmingCharacters(in: .whitespaces)
                    app.updateFavorites { $0.sources[key] = u; $0.sourceNames[key] = n.isEmpty ? u : n }
                    name = ""; url = ""
                }
                Button("Listo") { dismiss() }.keyboardShortcut(.defaultAction)
            }
        }
        .padding(22).frame(width: 560)
    }
}
