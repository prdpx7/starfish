import SwiftUI
import StarfishCore

struct HomeScreen: View {
    @ObservedObject var store: AppStore
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 24) {
                VStack(alignment: .leading, spacing: 12) {
                    if let error = store.state.error { ErrorNotice(error) { store.model.refresh(force: true) } }
                    if store.state.cached { Text("Saved library · \(checkedTime(store.state.cachedAt))").font(.footnote).foregroundStyle(StarfishColor.warning) }
                    if store.state.loading && store.state.items.isEmpty { ProgressView("Finding your stories…") }
                }.padding(.horizontal, 20)
                if let hero = store.state.items.first, let session = store.state.session {
                    ZStack(alignment: .bottomLeading) {
                        Artwork(item: hero, session: session, backdrop: true)
                        LinearGradient(colors: [.clear, StarfishColor.canvas], startPoint: .top, endPoint: .bottom)
                        VStack(alignment: .leading, spacing: 14) {
                            Text("IN YOUR LIBRARY").font(.caption).tracking(2).foregroundStyle(StarfishColor.secondary)
                            Text(hero.name).font(.largeTitle.bold()).lineLimit(2)
                            Text(metadata(hero)).font(.footnote).foregroundStyle(StarfishColor.secondary)
                            Text(hero.overview).lineLimit(2)
                            ViewThatFits(in: .horizontal) {
                                HStack(spacing: 16) { heroActions(hero) }
                                VStack(alignment: .leading, spacing: 12) { heroActions(hero) }
                            }
                        }.padding(20)
                    }.frame(minHeight: 390)
                }
                if !store.state.resume.isEmpty { MediaRow(store: store, title: "Continue watching", items: store.state.resume, progress: true) }
                if !store.state.requests.isEmpty {
                    Text("\(store.state.requests.count) requests · Open Requests for the latest status").font(.footnote)
                        .foregroundStyle(StarfishColor.secondary).padding(.horizontal, 20)
                }
                if !store.state.items.isEmpty { MediaRow(store: store, title: "Recently added", items: store.state.items) }
                if !store.state.favorites.isEmpty { MediaRow(store: store, title: "My List", items: store.state.favorites) }
                if store.state.items.isEmpty && !store.state.loading {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(store.state.error == nil ? "Your library is quiet." : "Your library is unavailable.").font(.title2.bold())
                        Text(store.state.error == nil ? "Find something you'd love to watch in Discover." : "Reconnect to refresh your titles. No sample titles are substituted.")
                            .foregroundStyle(StarfishColor.secondary)
                    }.padding(20)
                }
                if store.state.items.count < min(Int(store.state.total), 200) {
                    Button("More titles") { store.model.loadMore() }.disabled(store.state.loading).padding(.horizontal, 20)
                }
            }.padding(.bottom, 24)
        }.background(StarfishColor.canvas)
    }
    @ViewBuilder private func heroActions(_ hero: MediaItem) -> some View {
        Button(hero.type == "Series" ? "Episodes" : (hero.resumeTicks > 0 ? "Resume" : "Play")) {
            if hero.type == "Series" { store.model.select(item: hero) }
            else { store.model.play(item: hero, compatible: false, sourceId: nil) }
        }.buttonStyle(CinemaPrimary()).disabled(store.state.busy || ["Virtual", "Offline"].contains(hero.location ?? ""))
        Button("More info") { store.model.select(item: hero) }.frame(minHeight: 44)
    }
}
struct MediaRow: View {
    @ObservedObject var store: AppStore
    let title: String
    let items: [MediaItem]
    var progress = false
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title).font(.title3.bold()).padding(.horizontal, 20)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(items, id: \.id) { item in
                        MediaCard(store: store, item: item, progress: progress).frame(width: progress ? 236 : 142)
                    }
                }.padding(.horizontal, 20)
            }
        }
    }
}
struct MediaCard: View {
    @ObservedObject var store: AppStore
    let item: MediaItem
    var progress = false
    var body: some View {
        Button { store.model.select(item: item) } label: {
            VStack(alignment: .leading, spacing: 8) {
                if let session = store.state.session {
                    Artwork(item: item, session: session, backdrop: progress)
                        .aspectRatio(progress ? 16.0/9.0 : 2.0/3.0, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 6))
                }
                if progress && item.runtimeTicks != nil { ProgressView(value: Double(item.progress)).tint(StarfishColor.brand) }
                Text(item.title).font(.subheadline).lineLimit(2).multilineTextAlignment(.leading)
                if item.type == "Episode" { Text(item.name).font(.caption).foregroundStyle(StarfishColor.secondary).lineLimit(2) }
            }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(item.name)
    }
}
struct LibraryGrid: View {
    @ObservedObject var store: AppStore
    let title: String
    let items: [MediaItem]
    let empty: String
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                Text(title).font(.largeTitle.bold())
                if items.isEmpty { Text(empty).foregroundStyle(StarfishColor.secondary) }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 128), spacing: 16)], alignment: .leading, spacing: 20) {
                    ForEach(items, id: \.id) { item in MediaCard(store: store, item: item) }
                }
            }.padding(20)
        }.background(StarfishColor.canvas)
    }
}
struct DiscoverScreen: View {
    @ObservedObject var store: AppStore
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                Text("Find your next story.").font(.largeTitle.bold())
                TextField("Search movies and series", text: Binding(get: { store.state.query }, set: { store.model.discover(query: $0, force: false) }))
                    .textFieldStyle(.roundedBorder).autocorrectionDisabled().submitLabel(.search)
                if let error = store.state.librarySearchError { ErrorNotice(error) { store.model.search(query: store.state.query) } }
                if let error = store.state.catalogError { ErrorNotice(error) { store.model.discover(query: store.state.query, force: true) } }
                if store.state.catalogCachedAt != nil { Text("Saved catalog results").foregroundStyle(StarfishColor.warning) }
                if store.state.session?.seerrConnected != true { Text("Library search is available. Connect Seerr in Settings for catalog discovery and requests.").font(.footnote).foregroundStyle(StarfishColor.secondary) }
                if store.state.searching { ProgressView("Searching…") }
                if !store.state.search.isEmpty { Text("In your library").font(.title3.bold()) }
                ForEach(store.state.search, id: \.id) { item in
                    Button { store.model.select(item: item) } label: {
                        VStack(alignment: .leading, spacing: 8) { Text(item.name); Text("In your library · \(metadata(item))").font(.caption).foregroundStyle(StarfishColor.secondary) }
                            .frame(maxWidth: .infinity, alignment: .leading).padding(16).background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                    }.buttonStyle(.plain)
                }
                if !store.state.visibleCatalog.isEmpty { Text("From Seerr").font(.title3.bold()) }
                ForEach(store.state.visibleCatalog, id: \.catalogIdentity) { title in
                    Button { store.model.selectCatalog(item: title) } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(title.name).font(.headline)
                            Text("\(title.year) · \(title.type == "tv" ? "Series" : "Movie")").font(.caption).foregroundStyle(StarfishColor.secondary)
                            Text(title.overview).font(.subheadline).lineLimit(2).foregroundStyle(StarfishColor.secondary)
                        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                    }.buttonStyle(.plain)
                }
                if !store.state.query.isEmpty && !store.state.searching && store.state.search.isEmpty && store.state.catalog.isEmpty && store.state.catalogError == nil && store.state.librarySearchError == nil {
                    Text("No matching titles. Try another name.").foregroundStyle(StarfishColor.secondary)
                }
            }.padding(20)
        }.background(StarfishColor.canvas)
    }
}
