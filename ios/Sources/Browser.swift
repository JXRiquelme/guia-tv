import SwiftUI

struct BrowserView: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            header
            if m.openSeries == nil {
                chips
                grid
            } else {
                SeriesView()
            }
        }
        .padding(.horizontal, 24)
        .padding(.top, 16)
        .background(Color(red: 0.055, green: 0.06, blue: 0.067).ignoresSafeArea())
        .foregroundColor(.white)
    }

    var header: some View {
        HStack(spacing: 10) {
            tab("TV en vivo", "dot.radiowaves.left.and.right", selected: false) { m.go(.live) }
            tab("Películas", "film", selected: m.section == .movies) { m.go(.movies) }
            tab("Series", "tv", selected: m.section == .series) { m.go(.series) }
            Spacer()
            HStack {
                Image(systemName: "magnifyingglass").foregroundColor(.white.opacity(0.5))
                TextField(m.browserSeries ? "Buscar series" : "Buscar películas", text: $m.searchText)
                    .textFieldStyle(.plain)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .onSubmit { m.runSearch() }
                    .onChange(of: m.searchText) { _ in m.scheduleSearch() }
                if !m.searchText.isEmpty {
                    Button { m.searchText = ""; m.selectCategory(m.selectedCat[m.browserSeries]) } label: { Image(systemName: "xmark.circle.fill").foregroundColor(.white.opacity(0.5)) }
                }
            }
            .padding(10)
            .frame(width: 300)
            .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
            Button { m.showSettings = true } label: { Image(systemName: "gearshape").font(.title2) }.buttonStyle(.plain).padding(.leading, 6)
        }
    }

    func tab(_ title: String, _ icon: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.headline)
                .padding(.horizontal, 16).padding(.vertical, 9)
                .background(selected ? accent : Color.white.opacity(0.1), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    var chips: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(m.visibleCats) { c in
                        let on = m.gridMode == .category && m.selectedCat[m.browserSeries] == c.id
                        Button { m.selectCategory(c.id) } label: {
                            Text(c.name).font(.callout.weight(.medium)).lineLimit(1)
                                .padding(.horizontal, 14).padding(.vertical, 8)
                                .background(on ? accent : Color.white.opacity(0.08), in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .id(c.id)
                    }
                }
            }
            .onAppear { if let s = m.selectedCat[m.browserSeries] { proxy.scrollTo(s, anchor: .center) } }
        }
    }

    var grid: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if m.gridMode == .category {
                    let cont = m.continueList
                    if !cont.isEmpty {
                        rowHeader("Seguir viendo") { m.showAll(continueRow: true) }
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(spacing: 16) { ForEach(cont.prefix(24)) { w in WatchCard(w: w) } }
                        }
                    }
                    let lat = m.laterList
                    if !lat.isEmpty {
                        rowHeader("Ver más tarde") { m.showAll(continueRow: false) }
                        ScrollView(.horizontal, showsIndicators: false) {
                            LazyHStack(spacing: 16) { ForEach(lat.prefix(24)) { v in PosterCard(v: v) } }
                        }
                    }
                } else if m.gridMode != .search {
                    Button { m.selectCategory(m.selectedCat[m.browserSeries]) } label: { Label("Volver al catálogo", systemImage: "chevron.left") }
                        .buttonStyle(.bordered)
                }
                Text(m.gridLabel).font(.title2.bold())
                if let msg = m.gridMessage {
                    Text(msg).font(.title3).foregroundColor(.white.opacity(0.6)).multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity).padding(.top, 60)
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 190), spacing: 18)], alignment: .leading, spacing: 22) {
                    ForEach(m.entries) { e in
                        switch e {
                        case .item(let v): PosterCard(v: v)
                        case .watch(let w): WatchCard(w: w)
                        }
                    }
                }
                .padding(.bottom, 40)
            }
        }
    }

    func rowHeader(_ title: String, all: @escaping () -> Void) -> some View {
        HStack {
            Text(title).font(.title2.bold())
            Spacer()
            Button("Ver todo", action: all).buttonStyle(.bordered)
        }
    }
}

struct PosterCard: View {
    @EnvironmentObject var m: AppModel
    let v: VodItem

    var body: some View {
        let w = m.watchFor(v)
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottom) {
                RemoteImage(url: v.poster).frame(width: 160, height: 240).clipShape(RoundedRectangle(cornerRadius: 12))
                if let w = w, !w.finished, w.duration > 0 {
                    ProgressView(value: w.position / w.duration).tint(accent).padding(8)
                }
            }
            Text(v.title).font(.subheadline.weight(.semibold)).lineLimit(2).frame(width: 160, alignment: .leading)
            Text([v.year, v.rating.isEmpty ? "" : "★ \(v.rating)"].filter { !$0.isEmpty }.joined(separator: "  ·  "))
                .font(.caption).foregroundColor(.white.opacity(0.5))
        }
        .frame(width: 160)
        .contentShape(Rectangle())
        .onTapGesture { m.open(.item(v)) }
        .contextMenu {
            Button { m.toggleLater(v) } label: {
                Label(m.isLater(v) ? "Quitar de Ver más tarde" : "Agregar a Ver más tarde", systemImage: m.isLater(v) ? "star.slash" : "star")
            }
            if let w = w {
                Button(role: .destructive) { m.removeFromHistory(w) } label: { Label("Quitar de Seguir viendo", systemImage: "xmark") }
            }
        }
    }
}

struct WatchCard: View {
    @EnvironmentObject var m: AppModel
    let w: Watch

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottom) {
                RemoteImage(url: w.poster).frame(width: 160, height: 240).clipShape(RoundedRectangle(cornerRadius: 12))
                if w.duration > 0 { ProgressView(value: min(1, w.position / w.duration)).tint(accent).padding(8) }
            }
            Text(w.title).font(.subheadline.weight(.semibold)).lineLimit(2).frame(width: 160, alignment: .leading)
            Text(w.episode ? w.subtitle : (w.duration > 0 ? "Quedan \(max(1, Int((w.duration - w.position) / 60))) min" : w.subtitle))
                .font(.caption).foregroundColor(.white.opacity(0.5)).lineLimit(1).frame(width: 160, alignment: .leading)
        }
        .frame(width: 160)
        .contentShape(Rectangle())
        .onTapGesture { m.open(.watch(w)) }
        .contextMenu {
            Button(role: .destructive) { m.removeFromHistory(w) } label: { Label("Quitar de Seguir viendo", systemImage: "xmark") }
        }
    }
}

struct SeriesView: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        if let s = m.openSeries {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .top, spacing: 22) {
                    RemoteImage(url: s.poster).frame(width: 150, height: 225).clipShape(RoundedRectangle(cornerRadius: 12))
                    VStack(alignment: .leading, spacing: 10) {
                        Button { m.closeSeries() } label: { Label("Volver", systemImage: "chevron.left") }.buttonStyle(.bordered)
                        Text(s.title).font(.largeTitle.bold()).lineLimit(2)
                        Text(m.seriesInfo).foregroundColor(.white.opacity(0.6))
                        Button { m.toggleLater(s) } label: {
                            Label(m.isLater(s) ? "En Ver más tarde" : "Ver más tarde", systemImage: m.isLater(s) ? "checkmark" : "plus")
                        }
                        .buttonStyle(.borderedProminent).tint(m.isLater(s) ? accent : Color.white.opacity(0.15))
                    }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(m.seasons, id: \.self) { n in
                            Button { m.season = n } label: {
                                Text(n == 0 ? "Especiales" : "Temporada \(n)").font(.callout.weight(.medium))
                                    .padding(.horizontal, 14).padding(.vertical, 8)
                                    .background(n == m.season ? accent : Color.white.opacity(0.08), in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 8) {
                            ForEach(m.seasonEpisodes) { e in
                                EpisodeRow(series: s, e: e).id(e.id)
                            }
                        }
                        .padding(.bottom, 40)
                    }
                    .onAppear { if let c = m.continueEpisode { proxy.scrollTo(c, anchor: .center) } }
                    .onChange(of: m.continueEpisode) { c in if let c = c { withAnimation { proxy.scrollTo(c, anchor: .center) } } }
                }
            }
        }
    }
}

struct EpisodeRow: View {
    @EnvironmentObject var m: AppModel
    let series: VodItem
    let e: Episode

    var body: some View {
        let w = m.history.first { $0.id == "e:" + e.id }
        let isContinue = e.id == m.continueEpisode
        HStack(spacing: 18) {
            RemoteImage(url: e.image.isEmpty ? series.poster : e.image).frame(width: 190, height: 107).clipShape(RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 6) {
                Text("\(e.number).  \(e.title)").font(.headline).lineLimit(2)
                if let w = w, w.duration > 0 {
                    Text(w.finished ? "Visto" : "Vas en \(m.clock(w.position)) de \(m.clock(w.duration))").font(.caption).foregroundColor(.white.opacity(0.55))
                    ProgressView(value: w.finished ? 1 : w.position / w.duration).tint(w.finished ? .gray : accent).frame(width: 260)
                }
                if isContinue { Label("Continuar aquí", systemImage: "play.fill").font(.callout.bold()).foregroundColor(gold) }
            }
            Spacer()
        }
        .padding(10)
        .background(isContinue ? gold.opacity(0.16) : Color.clear, in: RoundedRectangle(cornerRadius: 12))
        .contentShape(Rectangle())
        .onTapGesture { m.playVod(m.episodeWatch(series, e)) }
    }
}
