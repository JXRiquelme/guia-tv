import UIKit
import SwiftUI
import Libmpv

// end-file "reason" is an int or an enum depending on the libmpv version
private func code(_ v: Int32) -> Int { Int(v) }
private func code(_ v: mpv_end_file_reason) -> Int { Int(v.rawValue) }

/// Audio / subtitle track reported by mpv.
struct Track: Identifiable, Hashable {
    let id: Int
    let type: String
    let title: String
    let selected: Bool
}

/// Metal layer mpv draws into (MoltenVK). MoltenVK sometimes sets the size to 1×1 to finish a
/// frame: that is ignored so the picture keeps its real size.
final class MetalLayer: CAMetalLayer {
    override var drawableSize: CGSize {
        get { super.drawableSize }
        set {
            if Int(newValue.width) > 1 && Int(newValue.height) > 1 { super.drawableSize = newValue }
        }
    }
}

/// View holding the video layer (only one exists).
final class VideoUIView: UIView {
    let metal = MetalLayer()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        metal.contentsScale = UIScreen.main.nativeScale
        metal.framebufferOnly = true
        metal.backgroundColor = UIColor.black.cgColor
        metal.frame = bounds
        layer.addSublayer(metal)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        metal.frame = bounds
        CATransaction.commit()
    }
}

struct VideoView: UIViewRepresentable {
    func makeUIView(context: Context) -> VideoUIView {
        let v = MPV.shared.view
        return v
    }
    func updateUIView(_ uiView: VideoUIView, context: Context) {}
}

/// Thin wrapper around libmpv. Used from the main thread.
final class MPV: ObservableObject {
    static let shared = MPV()
    static let userAgent = "VLC/3.0.20 LibVLC/3.0.20"

    let view = VideoUIView(frame: CGRect(x: 0, y: 0, width: 640, height: 360))
    private(set) var handle: OpaquePointer?

    @Published var position: Double = 0
    @Published var duration: Double = 0
    @Published var paused = false
    @Published var buffering = false

    /// error = playback failed, eof = reached the end of a movie.
    var onEndFile: ((_ error: Bool, _ eof: Bool) -> Void)?
    var onReady: (() -> Void)?

    private init() {
        handle = mpv_create()
        guard let h = handle else { return }
        var layer = view.metal
        mpv_set_option(h, "wid", MPV_FORMAT_INT64, &layer)
        let options: [(String, String)] = [
            ("vo", "gpu-next"),
            ("gpu-api", "vulkan"),
            ("hwdec", "videotoolbox"),
            ("video-rotate", "no"),
            ("user-agent", MPV.userAgent),
            ("network-timeout", "15"),
            ("cache", "yes"),
            ("demuxer-max-bytes", "150MiB"),
            ("demuxer-readahead-secs", "60"),
            ("cache-pause-wait", "8"),
            ("keep-open", "no"),
            ("idle", "yes"),
            ("input-default-bindings", "no"),
            ("osc", "no"),
            ("osd-level", "0"),
            ("terminal", "no"),
            ("audio-client-name", "TVOD"),
            ("alang", "es,spa,lat,es-419"),
            ("slang", "es,spa,lat,es-419"),
            ("sub-font-size", "46"),
            ("sub-border-size", "2.5"),
            ("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5"),
        ]
        for (k, v) in options { mpv_set_option_string(h, k, v) }
        mpv_initialize(h)
        mpv_observe_property(h, 0, "time-pos", MPV_FORMAT_DOUBLE)
        mpv_observe_property(h, 0, "duration", MPV_FORMAT_DOUBLE)
        mpv_observe_property(h, 0, "pause", MPV_FORMAT_FLAG)
        mpv_observe_property(h, 0, "paused-for-cache", MPV_FORMAT_FLAG)
        mpv_set_wakeup_callback(h, { ctx in
            guard let ctx = ctx else { return }
            let me = Unmanaged<MPV>.fromOpaque(ctx).takeUnretainedValue()
            DispatchQueue.main.async { me.drainEvents() }
        }, Unmanaged.passUnretained(self).toOpaque())
    }

    // MARK: commands

    func command(_ args: [String]) {
        guard let h = handle else { return }
        var cargs: [UnsafePointer<CChar>?] = args.map { UnsafePointer(strdup($0)) }
        cargs.append(nil)
        mpv_command(h, &cargs)
        for p in cargs { if let p = p { free(UnsafeMutablePointer(mutating: p)) } }
    }

    func setProperty(_ name: String, _ value: String) {
        guard let h = handle else { return }
        mpv_set_property_string(h, name, value)
    }

    func getString(_ name: String) -> String? {
        guard let h = handle, let c = mpv_get_property_string(h, name) else { return nil }
        defer { mpv_free(c) }
        return String(cString: c)
    }

    func load(_ url: String, start: Double = 0) {
        setProperty("start", start > 1 ? String(Int(start)) : "none")
        setProperty("pause", "no")
        position = 0
        duration = 0
        buffering = true
        command(["loadfile", url, "replace"])
    }

    func stop() {
        command(["stop"])
        buffering = false
    }

    func togglePause() { setProperty("pause", paused ? "no" : "yes") }
    func setPaused(_ p: Bool) { setProperty("pause", p ? "yes" : "no") }
    func seek(by seconds: Double) { command(["seek", String(seconds), "relative"]) }
    func seek(to seconds: Double) { command(["seek", String(seconds), "absolute"]) }
    /// "16:9", "4:3" or "no" (original).
    func setAspect(_ value: String) { setProperty("video-aspect-override", value) }

    func tracks(_ type: String) -> [Track] {
        let count = Int(getString("track-list/count") ?? "0") ?? 0
        var out: [Track] = []
        for i in 0..<count {
            guard getString("track-list/\(i)/type") == type,
                  let id = Int(getString("track-list/\(i)/id") ?? "") else { continue }
            let lang = getString("track-list/\(i)/lang") ?? ""
            let title = getString("track-list/\(i)/title") ?? ""
            let channels = getString("track-list/\(i)/demux-channel-count") ?? ""
            var parts: [String] = []
            if !title.isEmpty { parts.append(title) }
            if !lang.isEmpty, lang != "und" {
                let name = Locale(identifier: "es").localizedString(forLanguageCode: lang) ?? lang
                parts.append(name.prefix(1).uppercased() + name.dropFirst())
            }
            if let ch = Int(channels), ch > 0 { parts.append(ch == 2 ? "estéreo" : ch == 6 ? "5.1" : ch == 8 ? "7.1" : "\(ch) canales") }
            var seen = Set<String>()
            let label = parts.filter { seen.insert($0).inserted }.joined(separator: " · ")
            out.append(Track(id: id, type: type, title: label.isEmpty ? "Pista \(out.count + 1)" : label,
                             selected: getString("track-list/\(i)/selected") == "yes"))
        }
        return out
    }

    func selectAudio(_ id: Int) { setProperty("aid", String(id)) }
    func selectSubtitle(_ id: Int?) { setProperty("sid", id.map(String.init) ?? "no") }

    /// General language settings, applied before each file (also drops the previous manual choice).
    func applyLanguages(audio: String, subtitles: String) {
        let langs = ["es": "es,spa,lat,es-419", "en": "en,eng"]
        setProperty("alang", langs[audio] ?? "")
        setProperty("aid", "auto")
        if subtitles == "off" {
            setProperty("sid", "no")
        } else {
            setProperty("slang", langs[subtitles] ?? "")
            setProperty("sid", "auto")
        }
    }

    // MARK: events

    private func drainEvents() {
        guard let h = handle else { return }
        while true {
            guard let ev = mpv_wait_event(h, 0)?.pointee else { break }
            if ev.event_id == MPV_EVENT_NONE { break }
            switch ev.event_id {
            case MPV_EVENT_PROPERTY_CHANGE:
                guard let data = ev.data else { break }
                let prop = data.assumingMemoryBound(to: mpv_event_property.self).pointee
                let name = String(cString: prop.name)
                if prop.format == MPV_FORMAT_DOUBLE, let v = prop.data?.assumingMemoryBound(to: Double.self).pointee {
                    if name == "time-pos" { position = v }
                    if name == "duration" { duration = v }
                } else if prop.format == MPV_FORMAT_FLAG, let v = prop.data?.assumingMemoryBound(to: Int32.self).pointee {
                    if name == "pause" { paused = v != 0 }
                    if name == "paused-for-cache" { buffering = v != 0 }
                }
            case MPV_EVENT_PLAYBACK_RESTART:
                buffering = false
                onReady?()
            case MPV_EVENT_END_FILE:
                guard let data = ev.data else { break }
                let end = data.assumingMemoryBound(to: mpv_event_end_file.self).pointee
                if code(end.reason) == code(MPV_END_FILE_REASON_ERROR) {
                    onEndFile?(true, false)
                } else if code(end.reason) == code(MPV_END_FILE_REASON_EOF) {
                    onEndFile?(false, true)
                }
            default:
                break
            }
        }
    }
}
