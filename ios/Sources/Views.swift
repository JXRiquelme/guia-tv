import SwiftUI

let accent = Color(red: 0.58, green: 0.20, blue: 0.92)
let accentLight = Color(red: 0.75, green: 0.52, blue: 0.99)
let gold = Color(red: 1.0, green: 0.82, blue: 0.48)
let panelBg = Color(red: 0.06, green: 0.067, blue: 0.08).opacity(0.94)
let cardBg = Color(red: 0.11, green: 0.114, blue: 0.13)

func hhmm(_ d: Date) -> String {
    let f = DateFormatter()
    f.dateFormat = "HH:mm"
    return f.string(from: d)
}

// MARK: - Root

struct RootView: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VideoView().ignoresSafeArea()
            if m.shutter && !m.browserOpen { Color.black.ignoresSafeArea() }
            if m.vod != nil {
                VodOverlay()
            } else if !m.browserOpen {
                LiveOverlay()
            } else {
                BrowserView().transition(.opacity)
            }
            if let s = m.status, !(m.browserOpen && m.vod == nil) {
                Text(s)
                    .font(.title3.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .foregroundColor(.white)
                    .padding(22)
                    .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 16))
                    .allowsHitTesting(false)
            }
            if m.showStats && !m.statsText.isEmpty && !(m.browserOpen && m.vod == nil) {
                VStack {
                    HStack {
                        Text(m.statsText).font(.footnote.monospacedDigit()).foregroundColor(.white)
                            .padding(10).background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 10))
                        Spacer()
                    }
                    Spacer()
                }
                .padding(18)
                .allowsHitTesting(false)
            }
            if let t = m.toast {
                VStack {
                    Text(t).font(.callout).foregroundColor(.white).multilineTextAlignment(.center)
                        .padding(.horizontal, 18).padding(.vertical, 12)
                        .background(.black.opacity(0.75), in: Capsule())
                        .padding(.top, 70)
                    Spacer()
                }
                .allowsHitTesting(false)
            }
        }
        .preferredColorScheme(.dark)
        .tint(accentLight)
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
        .sheet(isPresented: $m.showSettings) { SettingsView().environmentObject(m) }
        .sheet(isPresented: $m.showSetup) { SetupView().environmentObject(m).interactiveDismissDisabled(m.channels.isEmpty) }
        .sheet(isPresented: $m.showAccount) { AccountView().environmentObject(m) }
        .fullScreenCover(isPresented: $m.showGuide) { GuideView().environmentObject(m) }
    }
}

// MARK: - Live

struct LiveOverlay: View {
    @EnvironmentObject var m: AppModel
    @State private var drag: CGSize = .zero

    var body: some View {
        ZStack(alignment: .leading) {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture {
                    if m.showPanel { withAnimation { m.showPanel = false } }
                    else if m.showInfo { withAnimation { m.showInfo = false } }
                    else { m.flashInfo() }
                }
                .gesture(
                    DragGesture(minimumDistance: 30)
                        .onEnded { g in
                            let dx = g.translation.width, dy = g.translation.height
                            if abs(dy) > abs(dx), abs(dy) > 60 { m.zap(dy < 0 ? 1 : -1) }
                            else if dx > 80 { withAnimation(.spring(response: 0.3)) { m.showPanel = true } }
                            else if dx < -80 { if m.showPanel { withAnimation { m.showPanel = false } } else { m.showGuide = true } }
                        }
                )
            if m.showInfo {
                VStack {
                    TopBar()
                    Spacer()
                    InfoCard().padding(.horizontal, 24).padding(.bottom, 24)
                }
                .transition(.opacity)
            }
            if m.showPanel {
                ChannelPanel()
                    .frame(width: 400)
                    .transition(.move(edge: .leading))
            }
        }
    }
}

struct TopBar: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        HStack(spacing: 10) {
            pill("Canales", "list.bullet") { withAnimation(.spring(response: 0.3)) { m.showPanel = true; m.showInfo = false } }
            pill("Guía", "calendar") { m.showGuide = true }
            pill("Películas", "film") { m.go(.movies) }
            pill("Series", "tv") { m.go(.series) }
            if let ch = m.currentChannel, !ch.alts.isEmpty {
                Menu {
                    ForEach(Array(ch.options.enumerated()), id: \.offset) { i, o in
                        Button { m.chooseOption(i) } label: {
                            if i == m.altIndex(ch) { Label(o.label, systemImage: "checkmark") } else { Text(o.label) }
                        }
                    }
                } label: {
                    pillLabel(ch.options[m.altIndex(ch)].label, "antenna.radiowaves.left.and.right")
                }
            }
            pill("Ajustes", "gearshape") { m.showSettings = true }
        }
        .padding(.top, 18)
    }

    func pill(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { pillLabel(title, icon) }.buttonStyle(.plain)
    }

    func pillLabel(_ title: String, _ icon: String) -> some View {
        Label(title, systemImage: icon)
            .font(.callout.weight(.medium))
            .foregroundColor(.white)
            .padding(.horizontal, 14).padding(.vertical, 9)
            .background(.ultraThinMaterial, in: Capsule())
    }
}

struct InfoCard: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        if let ch = m.currentChannel {
            let (now, next) = GuideParser.nowNext(m.programs(ch), at: m.now)
            HStack(alignment: .top, spacing: 18) {
                RemoteImage(url: ch.logo, fit: true).frame(width: 120, height: 68)
                VStack(alignment: .leading, spacing: 6) {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text("\(ch.number)").font(.title2.bold()).foregroundColor(accentLight)
                        Text(ch.name).font(.title2.bold()).foregroundColor(.white).lineLimit(1)
                        if !ch.alts.isEmpty {
                            Text(m.altOverride.map { ch.options.indices.contains($0) ? ch.options[$0].label + " (automática)" : "" } ?? ch.options[m.altIndex(ch)].label)
                                .font(.footnote).foregroundColor(.white.opacity(0.55))
                        }
                    }
                    if let p = now {
                        HStack(spacing: 12) {
                            Text("\(hhmm(p.start)) – \(hhmm(p.stop))   \(p.title)").font(.body).foregroundColor(.white).lineLimit(1)
                            ProgressView(value: max(0, min(1, m.now.timeIntervalSince(p.start) / max(1, p.stop.timeIntervalSince(p.start)))))
                                .tint(accent).frame(width: 160)
                        }
                    } else {
                        Text(m.guideLoaded ? "Sin información de programación" : "Cargando guía…").foregroundColor(.white.opacity(0.6))
                    }
                    if let n = next {
                        Text("Luego: \(hhmm(n.start))  \(n.title)").font(.callout).foregroundColor(.white.opacity(0.55)).lineLimit(1)
                    }
                }
                Spacer()
                Text(hhmm(m.now)).font(.title3.bold()).foregroundColor(.white.opacity(0.8))
            }
            .padding(20)
            .background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 20))
            .onTapGesture { m.showGuide = true }
        }
    }
}

struct ChannelPanel: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Canales").font(.title2.bold()).foregroundColor(.white)
                Spacer()
                Button { withAnimation { m.showPanel = false } } label: { Image(systemName: "xmark.circle.fill").font(.title2).foregroundColor(.white.opacity(0.6)) }
            }
            TextField("Buscar canal…", text: $m.panelQuery)
                .textFieldStyle(.plain)
                .padding(10)
                .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 10))
                .foregroundColor(.white)
                .autocorrectionDisabled()
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 2) {
                        ForEach(m.visibleChannels, id: \.number) { ch in
                            ChannelRow(ch: ch, playing: ch.number == m.currentChannel?.number)
                                .id(ch.number)
                                .onTapGesture { m.playChannel(ch) }
                                .contextMenu {
                                    Button(role: .destructive) { m.toggleHidden(channel: ch.name) } label: { Label("Ocultar este canal", systemImage: "eye.slash") }
                                }
                        }
                    }
                }
                .onAppear { if let n = m.currentChannel?.number { proxy.scrollTo(n, anchor: .center) } }
            }
        }
        .padding(18)
        .frame(maxHeight: .infinity)
        .background(panelBg)
    }
}

struct ChannelRow: View {
    @EnvironmentObject var m: AppModel
    let ch: Channel
    let playing: Bool

    var body: some View {
        let (p, _) = GuideParser.nowNext(m.programs(ch), at: m.now)
        HStack(spacing: 12) {
            Text("\(ch.number)").font(.callout.bold().monospacedDigit()).foregroundColor(playing ? accentLight : .white.opacity(0.5)).frame(width: 34, alignment: .trailing)
            RemoteImage(url: ch.logo, fit: true).frame(width: 70, height: 40)
            VStack(alignment: .leading, spacing: 2) {
                Text(ch.name).font(.body.weight(.semibold)).foregroundColor(playing ? accentLight : .white).lineLimit(1)
                if let p = p { Text("\(hhmm(p.start))  \(p.title)").font(.caption).foregroundColor(.white.opacity(0.55)).lineLimit(1) }
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 8).padding(.horizontal, 8)
        .background(playing ? Color.white.opacity(0.1) : Color.clear, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
    }
}

// MARK: - Guide

struct GuideView: View {
    @EnvironmentObject var m: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var windowStart = GuideView.defaultStart()
    @State private var selected: (Channel, Program)?

    static func defaultStart() -> Date {
        let half: TimeInterval = 1800
        return Date(timeIntervalSince1970: floor(Date().timeIntervalSince1970 / half) * half - half)
    }

    let span: TimeInterval = 3 * 3600
    let nameW: CGFloat = 170

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Guía").font(.largeTitle.bold())
                Spacer()
                Button { windowStart = windowStart.addingTimeInterval(-3600) } label: { Label("Antes", systemImage: "chevron.left") }.buttonStyle(.bordered)
                Button { windowStart = GuideView.defaultStart() } label: { Text("Ahora") }.buttonStyle(.bordered)
                Button { windowStart = windowStart.addingTimeInterval(3600) } label: { Label("Después", systemImage: "chevron.right") }.buttonStyle(.bordered)
                Button { dismiss() } label: { Image(systemName: "xmark.circle.fill").font(.title) }.buttonStyle(.plain).padding(.leading, 8)
            }
            if let sel = selected {
                let ch = sel.0, p = sel.1
                VStack(alignment: .leading, spacing: 4) {
                    Text("\(ch.name)  ·  \(hhmm(p.start)) – \(hhmm(p.stop))  \(p.title)").font(.headline)
                    if !p.desc.isEmpty { Text(p.desc).font(.callout).foregroundColor(.secondary).lineLimit(3) }
                    Button { m.playChannel(ch) } label: { Label("Ver \(ch.name)", systemImage: "play.fill") }.buttonStyle(.borderedProminent).tint(accent).padding(.top, 4)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(14).background(cardBg, in: RoundedRectangle(cornerRadius: 14))
            }
            GeometryReader { geo in
                let w = max(200, geo.size.width - nameW)
                VStack(spacing: 6) {
                    ruler(width: w)
                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(spacing: 6) {
                                ForEach(m.guideRows, id: \.number) { ch in
                                    row(ch, width: w).id(ch.number)
                                }
                            }
                        }
                        .onAppear { if let n = m.currentChannel?.number { proxy.scrollTo(n, anchor: .center) } }
                    }
                }
            }
        }
        .padding(24)
        .background(Color(red: 0.05, green: 0.055, blue: 0.065).ignoresSafeArea())
        .preferredColorScheme(.dark)
        .tint(accentLight)
    }

    func x(_ d: Date, _ w: CGFloat) -> CGFloat { CGFloat(d.timeIntervalSince(windowStart) / span) * w }

    func ruler(width w: CGFloat) -> some View {
        ZStack(alignment: .topLeading) {
            ForEach(0..<6) { k in
                let t = windowStart.addingTimeInterval(Double(k) * 1800)
                Text(hhmm(t)).font(.caption.bold()).foregroundColor(.secondary).offset(x: nameW + x(t, w) + 4)
            }
        }
        .frame(height: 18, alignment: .leading)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    func row(_ ch: Channel, width w: CGFloat) -> some View {
        let end = windowStart.addingTimeInterval(span)
        let list = (m.programs(ch) ?? []).filter { $0.stop > windowStart && $0.start < end }
        let playing = ch.number == m.currentChannel?.number
        return HStack(spacing: 0) {
            Text("\(ch.number)  \(ch.name)").font(.callout.weight(.semibold)).foregroundColor(playing ? accentLight : .white).lineLimit(1)
                .frame(width: nameW - 8, alignment: .leading).padding(.trailing, 8)
                .contentShape(Rectangle())
                .onTapGesture { m.playChannel(ch) }
            ZStack(alignment: .leading) {
                if list.isEmpty {
                    RoundedRectangle(cornerRadius: 6).fill(cardBg).frame(width: w - 4, height: 46)
                        .overlay(Text("Sin información").font(.caption).foregroundColor(.secondary).padding(.leading, 10), alignment: .leading)
                        .onTapGesture { m.playChannel(ch) }
                }
                ForEach(list, id: \.self) { p in
                    let x0 = max(0, x(p.start, w)), x1 = min(w, x(p.stop, w))
                    let onAir = p.start <= m.now && p.stop > m.now
                    let isSel = selected.map { $0.0.number == ch.number && $0.1 == p } ?? false
                    Text(p.title).font(.caption.weight(onAir ? .semibold : .regular)).foregroundColor(.white).lineLimit(2)
                        .padding(.horizontal, 8)
                        .frame(width: max(2, x1 - x0 - 3), height: 46, alignment: .leading)
                        .background(isSel ? accent : (onAir ? Color(white: 0.2) : cardBg), in: RoundedRectangle(cornerRadius: 6))
                        .offset(x: x0)
                        .onTapGesture { selected = (ch, p) }
                }
                let nx = x(m.now, w)
                if nx > 0 && nx < w { Rectangle().fill(gold).frame(width: 2, height: 52).offset(x: nx) }
            }
            .frame(width: w, height: 52, alignment: .leading)
            .clipped()
        }
    }
}

// MARK: - Movies & series player

struct VodOverlay: View {
    @EnvironmentObject var m: AppModel
    @ObservedObject var mpv = MPV.shared
    @State private var scrub: Double?

    var body: some View {
        ZStack {
            Color.clear.contentShape(Rectangle())
                .onTapGesture(count: 2) { m.togglePause() }
                .onTapGesture { if m.showVodBar { withAnimation { m.showVodBar = false } } else { m.flashVodBar() } }
            if m.showVodBar, let w = m.vod {
                VStack {
                    HStack {
                        Button { m.leaveVod() } label: { Label("Volver", systemImage: "chevron.left").font(.headline) }
                            .buttonStyle(.bordered).tint(.white)
                        VStack(alignment: .leading) {
                            Text(w.title).font(.title3.bold()).lineLimit(1)
                            if !w.subtitle.isEmpty { Text(w.subtitle).font(.callout).foregroundColor(.white.opacity(0.7)).lineLimit(1) }
                        }
                        .padding(.leading, 8)
                        Spacer()
                    }
                    .padding(20)
                    .background(LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .top, endPoint: .bottom))
                    Spacer()
                    controls
                }
                .foregroundColor(.white)
                .transition(.opacity)
            }
        }
    }

    var controls: some View {
        VStack(spacing: 12) {
            HStack(spacing: 14) {
                Text(m.clock(scrub ?? mpv.position)).font(.callout.monospacedDigit())
                Slider(value: Binding(get: { scrub ?? mpv.position }, set: { scrub = $0 }),
                       in: 0...max(1, mpv.duration),
                       onEditingChanged: { editing in
                           m.scrubbing = editing
                           if !editing, let s = scrub { mpv.seek(to: s); scrub = nil; m.flashVodBar() }
                       })
                    .tint(accent)
                Text(mpv.duration > 0 ? m.clock(mpv.duration) : "--:--").font(.callout.monospacedDigit())
            }
            HStack(spacing: 28) {
                Button { m.seek(-60) } label: { Image(systemName: "gobackward.60") }
                Button { m.seek(-10) } label: { Image(systemName: "gobackward.10") }
                Button { m.togglePause() } label: { Image(systemName: mpv.paused ? "play.fill" : "pause.fill").font(.system(size: 40)) }
                Button { m.seek(10) } label: { Image(systemName: "goforward.10") }
                Button { m.seek(60) } label: { Image(systemName: "goforward.60") }
                Spacer().frame(width: 30)
                Menu {
                    Section("Audio") {
                        ForEach(mpv.tracks("audio")) { t in
                            Button { mpv.selectAudio(t.id) } label: { if t.selected { Label(t.title, systemImage: "checkmark") } else { Text(t.title) } }
                        }
                    }
                    Section("Subtítulos") {
                        Button { mpv.selectSubtitle(nil) } label: { Text("Sin subtítulos") }
                        ForEach(mpv.tracks("sub")) { t in
                            Button { mpv.selectSubtitle(t.id) } label: { if t.selected { Label(t.title, systemImage: "checkmark") } else { Text(t.title) } }
                        }
                    }
                } label: { Image(systemName: "captions.bubble") }
                Menu {
                    ForEach([("Original", "no"), ("16:9", "16:9"), ("4:3", "4:3"), ("21:9", "2.35:1")], id: \.1) { label, v in
                        Button { m.setAspect(v) } label: { if m.aspect == v { Label(label, systemImage: "checkmark") } else { Text(label) } }
                    }
                } label: { Image(systemName: "aspectratio") }
            }
            .font(.title)
            .buttonStyle(.plain)
        }
        .padding(24)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.75)], startPoint: .top, endPoint: .bottom))
    }
}

// MARK: - Images

final class ImageStore {
    static let shared = ImageStore()
    let cache = NSCache<NSString, UIImage>()
    let session: URLSession = {
        let c = URLSessionConfiguration.default
        c.urlCache = URLCache(memoryCapacity: 32 << 20, diskCapacity: 400 << 20)
        c.requestCachePolicy = .returnCacheDataElseLoad
        c.httpAdditionalHeaders = ["User-Agent": MPV.userAgent]
        return URLSession(configuration: c)
    }()
    init() { cache.countLimit = 600 }
}

struct RemoteImage: View {
    let url: String
    var fit = false
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            if let img = image {
                Image(uiImage: img).resizable().aspectRatio(contentMode: fit ? .fit : .fill)
            } else if !fit {
                Rectangle().fill(Color(white: 0.15))
            }
        }
        .task(id: url) { await load() }
    }

    func load() async {
        if let c = ImageStore.shared.cache.object(forKey: url as NSString) { image = c; return }
        image = nil
        guard let u = URL(string: url), url.hasPrefix("http") else { return }
        guard let (data, _) = try? await ImageStore.shared.session.data(from: u), let img = UIImage(data: data) else { return }
        // decoded small: big posters made scrolling heavy
        let maxSide: CGFloat = 360
        let scale = min(1, maxSide / max(img.size.width, img.size.height))
        let small = scale < 1 ? (img.preparingThumbnail(of: CGSize(width: img.size.width * scale, height: img.size.height * scale)) ?? img) : img
        ImageStore.shared.cache.setObject(small, forKey: url as NSString)
        if !Task.isCancelled { image = small }
    }
}
