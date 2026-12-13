import Cocoa
import AuthenticationServices

/// Google account + Supabase: "Seguir viendo" (history), "Ver más tarde" and the option chosen for
/// each channel, the same on the TV, the phone and this Mac.
///
/// Cloud row (public.user_data), shared with the Android apps:
///   history: [{episode,id,ext,title,subtitle,poster,seriesId,position ms,duration ms,updated epoch ms}]
///   later: [{series,id,title,poster,ext,year,rating,cat}]   channel_options: {channel name: option index}
final class Cloud: NSObject, ObservableObject, ASWebAuthenticationPresentationContextProviding {
    static let shared = Cloud()

    @Published private(set) var email: String? = UserDefaults.standard.string(forKey: "cloud_email")
    @Published var busy = false
    /// Result of the last sync, shown under the account in Configuración.
    @Published var lastError: String?
    @Published var lastOK: Date?
    var signedIn: Bool { UserDefaults.standard.string(forKey: "cloud_refresh") != nil }
    var configured: Bool { !CloudConfig.url.isEmpty && !CloudConfig.key.isEmpty }

    /// Called on the main thread after another device's copy replaced the local lists.
    var onApplied: (() -> Void)?

    private let d = UserDefaults.standard
    private let queue = DispatchQueue(label: "cloud")
    private var dirty: Bool { get { d.bool(forKey: "cloud_dirty") } set { d.set(newValue, forKey: "cloud_dirty") } }
    private var pushTimer: Timer?
    private var authSession: ASWebAuthenticationSession?

    override init() {
        super.init()
        NotificationCenter.default.addObserver(forName: NSApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.refresh()
        }
        // while the app is in front: look for changes from other devices every 20 s (a tiny request)
        Timer.scheduledTimer(withTimeInterval: 20, repeats: true) { [weak self] _ in
            if NSApp.isActive { self?.refresh() }
        }
    }

    // MARK: Sign in / out

    func signIn(done: @escaping (String?) -> Void) {
        guard configured else { done("La sincronización no está configurada."); return }
        var c = URLComponents(string: CloudConfig.url + "/auth/v1/authorize")!
        c.queryItems = [URLQueryItem(name: "provider", value: "google"), URLQueryItem(name: "redirect_to", value: "aeriolite://login")]
        let session = ASWebAuthenticationSession(url: c.url!, callbackURLScheme: "aeriolite") { [weak self] url, error in
            guard let self = self else { return }
            if let e = error as? ASWebAuthenticationSessionError, e.code == .canceledLogin { done(nil); return }
            guard let url = url, let fragment = url.fragment ?? url.query else { done("Google no entregó una cuenta."); return }
            var p: [String: String] = [:]
            for pair in fragment.split(separator: "&") {
                let kv = pair.split(separator: "=", maxSplits: 1).map { String($0).removingPercentEncoding ?? String($0) }
                if kv.count == 2 { p[kv[0]] = kv[1] }
            }
            guard let access = p["access_token"], let refresh = p["refresh_token"] else {
                done(p["error_description"].map { "No se pudo iniciar sesión: \($0)" } ?? "No se pudo iniciar sesión."); return
            }
            self.saveSession(access: access, refresh: refresh, expiresIn: Double(p["expires_in"] ?? "") ?? 3600)
            self.busy = true
            self.queue.async {
                let err: String?
                do {
                    let user = try self.json(self.request("/auth/v1/user", method: "GET", auth: true)) as? [String: Any]
                    self.d.set(user?["id"] as? String, forKey: "cloud_user")
                    let mail = user?["email"] as? String
                    self.d.set(mail, forKey: "cloud_email")
                    DispatchQueue.main.async { self.email = mail }
                    try self.firstSync()
                    err = nil
                } catch { err = "No se pudo iniciar sesión: \(error.localizedDescription)" }
                DispatchQueue.main.async { self.busy = false; done(err) }
            }
        }
        session.presentationContextProvider = self
        session.prefersEphemeralWebBrowserSession = false
        authSession = session
        session.start()
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        NSApp.keyWindow ?? NSApp.windows.first ?? ASPresentationAnchor()
    }

    func signOut() {
        for k in ["cloud_access", "cloud_refresh", "cloud_expires", "cloud_email", "cloud_user", "cloud_stamp", "cloud_dirty"] { d.removeObject(forKey: k) }
        email = nil
    }

    // MARK: Sync

    /// A list or a channel option changed here: send it a moment later.
    func markDirty() {
        guard signedIn, configured else { return }
        dirty = true
        pushTimer?.invalidate()
        pushTimer = Timer.scheduledTimer(withTimeInterval: 4, repeats: false) { [weak self] _ in
            self?.queue.async { self?.record { try self?.push() } }
        }
    }

    func refresh() {
        guard signedIn, configured else { return }
        queue.async { [weak self] in self?.record { try self?.pullOrPush() } }
    }

    func syncNow(done: @escaping (String?) -> Void) {
        queue.async { [weak self] in
            var err: String?
            err = self?.record { try self?.pullOrPush() }
            DispatchQueue.main.async { done(err) }
        }
    }

    @discardableResult
    private func record(_ block: () throws -> Void) -> String? {
        do {
            try block()
            DispatchQueue.main.async { self.lastOK = Date(); self.lastError = nil }
            return nil
        } catch {
            let m = error.localizedDescription
            DispatchQueue.main.async { self.lastError = m }
            return m
        }
    }

    private func pullOrPush() throws {
        if Store.load("xtream", XtreamAccount.self) == nil { applyPreload() }
        // cheap check first: only the date of the last save
        if !dirty {
            let head = try json(request("/rest/v1/user_data?select=updated_at", method: "GET", auth: true)) as? [[String: Any]]
            if let s = head?.first?["updated_at"] as? String, s == d.string(forKey: "cloud_stamp") { return }
        }
        let remote = try fetch()
        let stamp = d.string(forKey: "cloud_stamp") ?? ""
        guard let r = remote else { try push(); return }
        let changed = (r["updated_at"] as? String ?? "") != stamp
        if changed && !dirty { apply(r) }
        else if changed && dirty { apply(merge(r)); try push() }
        else if dirty { try push() }
    }

    private func firstSync() throws {
        if let r = try fetch() { apply(merge(r)) }
        applyPreload()
        try push()
    }

    /// Gmail ignores dots and letter case: jordan.riquelmeusa@ and jordanriquelmeusa@ are the same mailbox.
    private func normEmail(_ e: String?) -> String {
        let m = (e ?? "").trimmingCharacters(in: .whitespaces).lowercased()
        guard let at = m.lastIndex(of: "@") else { return m }
        let dom = String(m[m.index(after: at)...])
        guard dom == "gmail.com" || dom == "googlemail.com" else { return m }
        let local = String(m[..<at]).split(separator: "+", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        return local.replacingOccurrences(of: ".", with: "") + "@gmail.com"
    }

    /// No server login yet: the one the administrator prepared for this Google account (table
    /// "accounts"), so the person isn't asked for it.
    private func applyPreload() {
        guard let rows = try? json(request("/rest/v1/accounts?select=xtream&limit=1&email=eq." + (normEmail(d.string(forKey: "cloud_email")).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""), method: "GET", auth: true)) as? [[String: Any]],
              let x = rows.first?["xtream"] as? [String: Any] else { return }
        let a = XtreamAccount(base: (x["base"] as? String ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "/")),
                              user: x["user"] as? String ?? "", pass: x["pass"] as? String ?? "")
        guard a.valid else { return }
        DispatchQueue.main.async {
            if Store.load("xtream", XtreamAccount.self) == nil { Store.save("xtream", a, sync: true) }
        }
    }

    /// The account's table may not have the newer columns yet ("Mis canales", server login, guide):
    /// then everything else keeps syncing as before.
    private var extrasOK: Bool?

    private func fetch() throws -> [String: Any]? {
        if extrasOK != false {
            do {
                let a = try json(request("/rest/v1/user_data?select=history,later,channel_options,favorites,xtream,updated_at", method: "GET", auth: true)) as? [[String: Any]]
                extrasOK = true
                return a?.first
            } catch {
                extrasOK = false
            }
        }
        let a = try json(request("/rest/v1/user_data?select=history,later,channel_options,updated_at", method: "GET", auth: true)) as? [[String: Any]]
        return a?.first
    }

    // MARK: Guide for the other devices (Roku): sent on its own, it doesn't count as a change of the lists

    private var pendingGuide: [String: Any]?

    func setGuide(_ g: [String: Any]) {
        guard signedIn, configured else { return }
        queue.async { [weak self] in
            guard let self = self else { return }
            self.pendingGuide = g
            if self.extrasOK == nil { _ = try? self.fetch() }
            guard self.extrasOK == true, let user = self.d.string(forKey: "cloud_user"), let guide = self.pendingGuide else { return }
            if let body = try? JSONSerialization.data(withJSONObject: [["user_id": user, "guide": guide]]),
               (try? self.request("/rest/v1/user_data?on_conflict=user_id", method: "POST", auth: true, body: body,
                                  prefer: "resolution=merge-duplicates,return=minimal")) != nil {
                self.pendingGuide = nil
            }
        }
    }

    private static func favoritesDict() -> Any? {
        guard let doc = Favorites.load(), let data = try? JSONEncoder().encode(doc) else { return nil }
        return try? JSONSerialization.jsonObject(with: data)
    }

    private static func xtreamDict() -> Any? {
        guard let a = Store.load("xtream", XtreamAccount.self), a.valid else { return nil }
        return ["base": a.base, "user": a.user, "pass": a.pass]
    }

    private func push() throws {
        guard let user = d.string(forKey: "cloud_user") else { return }
        if extrasOK == nil { _ = try? fetch() }
        var doc = local()
        doc["user_id"] = user
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        doc["updated_at"] = f.string(from: Date())
        let body = try JSONSerialization.data(withJSONObject: [doc])
        let saved = try json(request("/rest/v1/user_data?on_conflict=user_id", method: "POST", auth: true, body: body,
                                     prefer: "resolution=merge-duplicates,return=representation")) as? [[String: Any]]
        d.set(saved?.first?["updated_at"] as? String ?? doc["updated_at"] as? String, forKey: "cloud_stamp")
        dirty = false
    }

    // MARK: Local <-> cloud format

    private func local() -> [String: Any] {
        var history: [[String: Any]] = []
        for w in Store.load("history", [Watch].self) ?? [] {
            var o: [String: Any] = [:]
            o["episode"] = w.episode
            o["id"] = w.streamId
            o["ext"] = w.ext
            o["title"] = w.title
            o["subtitle"] = w.subtitle
            o["poster"] = w.poster
            o["seriesId"] = w.seriesId
            o["position"] = Int64(w.position * 1000)
            o["duration"] = Int64(w.duration * 1000)
            o["updated"] = Int64(w.updated.timeIntervalSince1970 * 1000)
            history.append(o)
        }
        var later: [[String: Any]] = []
        for v in Store.load("later", [VodItem].self) ?? [] {
            var o: [String: Any] = [:]
            o["series"] = v.series
            o["id"] = v.streamId
            o["title"] = v.title
            o["poster"] = v.poster
            o["ext"] = v.ext
            o["year"] = v.year
            o["rating"] = v.rating
            o["cat"] = v.categoryId
            later.append(o)
        }
        var options: [String: Int] = [:]
        for (k, v) in d.dictionaryRepresentation() where k.hasPrefix("alt_") {
            if let n = v as? Int { options[String(k.dropFirst(4))] = n }
        }
        var out: [String: Any] = ["history": history, "later": later, "channel_options": options]
        if extrasOK == true {
            if let f = Self.favoritesDict() { out["favorites"] = f }
            if let x = Self.xtreamDict() { out["xtream"] = x }
        }
        return out
    }

    private func merge(_ remote: [String: Any]) -> [String: Any] {
        let mine = local()
        var byKey: [String: [String: Any]] = [:]
        var order: [String] = []
        func add(_ list: Any?) {
            for o in (list as? [[String: Any]]) ?? [] {
                let k = ((o["episode"] as? Bool ?? false) ? "e:" : "m:") + "\(o["id"] ?? "")"
                let new = (o["updated"] as? NSNumber)?.int64Value ?? 0
                if let old = byKey[k], ((old["updated"] as? NSNumber)?.int64Value ?? 0) >= new { continue }
                if byKey[k] == nil { order.append(k) }
                byKey[k] = o
            }
        }
        add(remote["history"]); add(mine["history"])
        let history = order.compactMap { byKey[$0] }
            .sorted { (($0["updated"] as? NSNumber)?.int64Value ?? 0) > (($1["updated"] as? NSNumber)?.int64Value ?? 0) }
            .prefix(60)
        var later: [[String: Any]] = []
        var seen = Set<String>()
        for list in [remote["later"], mine["later"]] {
            for o in (list as? [[String: Any]]) ?? [] where seen.insert("\(o["series"] ?? false)\(o["id"] ?? "")").inserted { later.append(o) }
        }
        var options = (mine["channel_options"] as? [String: Any]) ?? [:]
        for (k, v) in (remote["channel_options"] as? [String: Any]) ?? [:] { options[k] = v }
        var out: [String: Any] = ["history": Array(history), "later": later, "channel_options": options, "updated_at": remote["updated_at"] ?? ""]
        // "Mis canales": the newer copy wins; the server login: this Mac's if it has one
        let rf = remote["favorites"] as? [String: Any], mf = mine["favorites"] as? [String: Any]
        let ru = (rf?["updated"] as? NSNumber)?.doubleValue ?? 0, mu = (mf?["updated"] as? NSNumber)?.doubleValue ?? 0
        if let f = (mu >= ru ? mf : rf) ?? rf ?? mf { out["favorites"] = f }
        if let x = mine["xtream"] ?? remote["xtream"] { out["xtream"] = x }
        return out
    }

    private func apply(_ doc: [String: Any]) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            func str(_ o: [String: Any], _ k: String) -> String {
                if let s = o[k] as? String { return s }
                if let n = o[k] as? NSNumber { return n.stringValue }
                return ""
            }
            func num(_ o: [String: Any], _ k: String) -> Double { (o[k] as? NSNumber)?.doubleValue ?? 0 }
            let history = ((doc["history"] as? [[String: Any]]) ?? []).map { o in
                Watch(episode: o["episode"] as? Bool ?? false, streamId: str(o, "id"), ext: str(o, "ext").isEmpty ? "mp4" : str(o, "ext"),
                      title: str(o, "title"), subtitle: str(o, "subtitle"), poster: str(o, "poster"), seriesId: str(o, "seriesId"),
                      position: num(o, "position") / 1000, duration: num(o, "duration") / 1000,
                      updated: Date(timeIntervalSince1970: num(o, "updated") / 1000))
            }
            let later = ((doc["later"] as? [[String: Any]]) ?? []).map { o in
                VodItem(series: o["series"] as? Bool ?? false, streamId: str(o, "id"), title: str(o, "title"), poster: str(o, "poster"),
                        ext: str(o, "ext"), year: str(o, "year"), rating: str(o, "rating"), categoryId: str(o, "cat"))
            }
            Store.save("history", history, sync: false)
            Store.save("later", later, sync: false)
            for k in self.d.dictionaryRepresentation().keys where k.hasPrefix("alt_") { self.d.removeObject(forKey: k) }
            for (k, v) in (doc["channel_options"] as? [String: Any]) ?? [:] {
                if let n = (v as? NSNumber)?.intValue { self.d.set(n, forKey: "alt_" + k) }
            }
            if let f = doc["favorites"] as? [String: Any], let data = try? JSONSerialization.data(withJSONObject: f),
               let remote = try? JSONDecoder().decode(FavDoc.self, from: data), !remote.channels.isEmpty,
               remote.updated >= (Favorites.load()?.updated ?? 0) {
                Favorites.save(remote, sync: false)
            }
            if Store.load("xtream", XtreamAccount.self) == nil, let x = doc["xtream"] as? [String: Any] {
                let a = XtreamAccount(base: x["base"] as? String ?? "", user: x["user"] as? String ?? "", pass: x["pass"] as? String ?? "")
                if a.valid { Store.save("xtream", a, sync: false) }
            }
            if let s = doc["updated_at"] as? String, !s.isEmpty { self.d.set(s, forKey: "cloud_stamp") }
            self.onApplied?()
        }
    }

    // MARK: Supabase REST

    private func saveSession(access: String, refresh: String, expiresIn: Double) {
        d.set(access, forKey: "cloud_access")
        d.set(refresh, forKey: "cloud_refresh")
        d.set(Date().timeIntervalSince1970 + expiresIn, forKey: "cloud_expires")
        d.synchronize()
    }

    private func token() throws -> String {
        guard let refresh = d.string(forKey: "cloud_refresh") else { throw CloudError("Sin sesión") }
        if Date().timeIntervalSince1970 < d.double(forKey: "cloud_expires") - 60, let a = d.string(forKey: "cloud_access") { return a }
        let body = try JSONSerialization.data(withJSONObject: ["refresh_token": refresh])
        let r: [String: Any]?
        do {
            r = try json(request("/auth/v1/token?grant_type=refresh_token", method: "POST", auth: false, body: body)) as? [String: Any]
        } catch {
            let m = error.localizedDescription
            if m.localizedCaseInsensitiveContains("refresh token") || m.contains("refresh_token_not_found") || m.contains("session_not_found") {
                // the session no longer exists on the server: sign out here (lists stay on this Mac)
                DispatchQueue.main.async { self.signOut() }
                throw CloudError("Tu sesión de Google venció. Vuelve a iniciarla en Configuración.")
            }
            throw error
        }
        guard let access = r?["access_token"] as? String, let newRefresh = r?["refresh_token"] as? String else { throw CloudError("Sesión vencida") }
        saveSession(access: access, refresh: newRefresh, expiresIn: (r?["expires_in"] as? NSNumber)?.doubleValue ?? 3600)
        return access
    }

    /// Synchronous request (always called from the cloud queue).
    private func request(_ path: String, method: String, auth: Bool, body: Data? = nil, prefer: String? = nil) throws -> Data {
        var req = URLRequest(url: URL(string: CloudConfig.url + path)!, timeoutInterval: 20)
        req.httpMethod = method
        req.setValue(CloudConfig.key, forHTTPHeaderField: "apikey")
        // the publishable key goes only as apikey; Authorization carries the user's session
        if auth { req.setValue("Bearer " + (try token()), forHTTPHeaderField: "Authorization") }
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let prefer = prefer { req.setValue(prefer, forHTTPHeaderField: "Prefer") }
        req.httpBody = body
        let sem = DispatchSemaphore(value: 0)
        var out: (Data?, URLResponse?, Error?) = (nil, nil, nil)
        URLSession.shared.dataTask(with: req) { a, b, c in out = (a, b, c); sem.signal() }.resume()
        sem.wait()
        if let e = out.2 { throw e }
        let code = (out.1 as? HTTPURLResponse)?.statusCode ?? 0
        let data = out.0 ?? Data()
        guard (200..<300).contains(code) else {
            let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            let msg = (o?["msg"] ?? o?["message"] ?? o?["error_description"]) as? String
            throw CloudError(msg ?? "HTTP \(code)")
        }
        return data
    }

    // MARK: Administrator: accounts with the server prepared (table "accounts")

    /// "Borrar mis datos de la nube": the account's row, its Roku links and the account itself; then signs out here.
    func deleteMyData(done: @escaping (String?) -> Void) {
        guard signedIn, configured else { done("Primero inicia sesión con Google."); return }
        queue.async {
            var err: String?
            do {
                let r = String(data: try self.request("/rest/v1/rpc/delete_my_data", method: "POST", auth: true, body: Data("{}".utf8)), encoding: .utf8) ?? ""
                if r.trimmingCharacters(in: .whitespacesAndNewlines) != "true" { err = "La nube no confirmó el borrado." }
            } catch {
                let t = error.localizedDescription
                err = (t.contains("delete_my_data") || t.contains("404") || t.contains("PGRST")) ? "Falta preparar la nube (las líneas de CUENTAS.sql)." : t
            }
            DispatchQueue.main.async {
                if err == nil { self.signOut() }
                done(err)
            }
        }
    }

    static let adminEmail = "jordanriquelmeusa@gmail.com"
    var isAdmin: Bool { signedIn && normEmail(email) == Cloud.adminEmail }

    struct AdminAccount: Identifiable, Equatable {
        var email = "", base = "https://", user = "", pass = "", note = ""
        var id: String { email }
    }

    func listAccounts(done: @escaping ([AdminAccount]?, String?) -> Void) {
        queue.async {
            do {
                let rows = try self.json(self.request("/rest/v1/accounts?select=email,xtream,note&order=email", method: "GET", auth: true)) as? [[String: Any]] ?? []
                let list = rows.map { o -> AdminAccount in
                    let x = o["xtream"] as? [String: Any] ?? [:]
                    return AdminAccount(email: o["email"] as? String ?? "", base: x["base"] as? String ?? "", user: x["user"] as? String ?? "",
                                        pass: x["pass"] as? String ?? "", note: o["note"] as? String ?? "")
                }
                DispatchQueue.main.async { done(list, nil) }
            } catch { DispatchQueue.main.async { done(nil, error.localizedDescription) } }
        }
    }

    func saveAccount(_ a: AdminAccount, done: @escaping (String?) -> Void) {
        queue.async {
            do {
                let body = try JSONSerialization.data(withJSONObject: [[
                    "email": self.normEmail(a.email), "note": a.note.trimmingCharacters(in: .whitespaces),
                    "xtream": ["base": a.base.trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: "/")),
                               "user": a.user.trimmingCharacters(in: .whitespaces), "pass": a.pass.trimmingCharacters(in: .whitespaces)],
                ]])
                _ = try self.request("/rest/v1/accounts?on_conflict=email", method: "POST", auth: true, body: body, prefer: "resolution=merge-duplicates,return=minimal")
                DispatchQueue.main.async { done(nil) }
            } catch { DispatchQueue.main.async { done(error.localizedDescription) } }
        }
    }

    func deleteAccount(_ email: String, done: @escaping (String?) -> Void) {
        queue.async {
            do {
                _ = try self.request("/rest/v1/accounts?email=eq." + (email.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""), method: "DELETE", auth: true)
                DispatchQueue.main.async { done(nil) }
            } catch { DispatchQueue.main.async { done(error.localizedDescription) } }
        }
    }

    private func json(_ data: Data) throws -> Any {
        data.isEmpty ? [Any]() : try JSONSerialization.jsonObject(with: data)
    }
}

struct CloudError: LocalizedError {
    let message: String
    init(_ m: String) { message = m }
    var errorDescription: String? { message }
}
