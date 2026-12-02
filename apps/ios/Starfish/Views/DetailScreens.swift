import SwiftUI
import StarfishCore

extension CatalogTitle { var catalogIdentity: String { "\(type):\(id)" } }
struct TitleScreen: View {
    @ObservedObject var store: AppStore
    var body: some View {
        Group {
            if let request = store.state.request { JourneyScreen(store: store, request: request) }
            else if let title = store.state.catalogTitle { CatalogScreen(store: store, title: title).id(title.catalogIdentity) }
            else if let item = store.state.selected { LibraryDetailScreen(store: store, item: item) }
        }.background(StarfishColor.canvas)
    }
}
struct LibraryDetailScreen: View {
    @ObservedObject var store: AppStore
    let item: MediaItem
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                if let session = store.state.session { Artwork(item: item, session: session, backdrop: true).frame(height: 220) }
                VStack(alignment: .leading, spacing: 20) {
                    Text(item.name).font(.largeTitle.bold())
                    Text(metadata(item)).foregroundStyle(StarfishColor.secondary)
                    if item.type != "Series" {
                        Button(store.state.busy ? "Opening…" : item.resumeTicks > 0 ? "Resume" : "Play") {
                            store.model.play(item: item, compatible: false, sourceId: nil)
                        }.buttonStyle(CinemaPrimary()).disabled(store.state.busy || ["Virtual", "Offline"].contains(item.location ?? ""))
                    }
                    Button(item.userData.favorite ? "Remove from My List" : "Add to My List") { store.model.toggleFavorite(item: item) }.disabled(store.state.busy)
                    if let error = store.state.error { ErrorNotice(error) }
                    Text(item.overview.isEmpty ? "No synopsis is available." : item.overview).foregroundStyle(StarfishColor.secondary)
                    if let series = store.state.series {
                        Text("Episodes").font(.title2.bold())
                        Picker("Season", selection: Binding(get: { series.seasonId ?? "" }, set: { store.model.selectSeason(id: $0, force: false) })) {
                            ForEach(series.seasons, id: \.id) { Text($0.name).tag($0.id) }
                        }.pickerStyle(.menu)
                        if series.loading { ProgressView("Loading episodes…") }
                        if let error = series.error { ErrorNotice(error) { store.model.retrySeries() } }
                        if !series.loading && series.error == nil && series.episodes.isEmpty { Text("No available episodes in this season.").foregroundStyle(StarfishColor.secondary) }
                        ForEach(series.episodes, id: \.id) { episode in
                            Button { store.model.play(item: episode, compatible: false, sourceId: nil) } label: {
                                VStack(alignment: .leading, spacing: 8) {
                                    Text("\(episode.episodeLabel()) · \(episode.name)").font(.headline)
                                    Text(episode.resumeTicks > 0 ? "Resume episode" : "Play episode").font(.caption).foregroundStyle(StarfishColor.secondary)
                                }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                            }.buttonStyle(.plain).disabled(store.state.busy || ["Virtual", "Offline"].contains(episode.location ?? ""))
                        }
                        if series.nextIndex < series.total && !series.loading { Button("More episodes") { store.model.loadMoreEpisodes() } }
                    }
                }.padding(.horizontal, 20)
            }.padding(.bottom, 24)
        }
    }
}
struct CatalogScreen: View {
    @ObservedObject var store: AppStore
    let title: CatalogTitle
    @State private var seasons: Set<Int32> = []
    var body: some View {
        ScrollView { VStack(alignment: .leading, spacing: 20) {
            Text(title.name).font(.largeTitle.bold())
            Text("\(title.year) · \(title.type == "tv" ? "Series" : "Movie")").foregroundStyle(StarfishColor.secondary)
            switch title.availability {
            case "checking": ProgressView("Checking your library…")
            case "available": Button("Open library copy") { store.model.openAvailable(item: title) }.buttonStyle(CinemaPrimary()).disabled(store.state.busy)
            case "requested":
                Text("This title is already requested.")
                if let id = title.requestId { Button("View journey") { store.model.openCatalogRequest(id: id.int32Value) } }
            case "requestable":
                if title.type == "tv" {
                    Text("Choose the seasons to request. Your Seerr policy still applies.").foregroundStyle(StarfishColor.secondary)
                    ForEach(title.seasons, id: \.int32Value) { number in
                        Toggle(number.int32Value == 0 ? "Specials" : "Season \(number.int32Value)", isOn: Binding(
                            get: { seasons.contains(number.int32Value) }, set: { if $0 { seasons.insert(number.int32Value) } else { seasons.remove(number.int32Value) } }))
                            .tint(StarfishColor.brand)
                    }
                    if title.seasons.isEmpty { Text("No requestable season scope was returned.").foregroundStyle(StarfishColor.warning) }
                } else { Text("Submit once to Seerr. Approval and acquisition follow your existing policy.").foregroundStyle(StarfishColor.secondary) }
                Button(store.state.busy ? "Requesting…" : title.type == "tv" ? "Request selected seasons" : "Request movie") {
                    store.model.submitRequest(item: title, seasons: seasons.sorted().map { KotlinInt(int: $0) })
                }.buttonStyle(CinemaPrimary()).disabled(store.state.busy || (title.type != "movie" && seasons.isEmpty))
            default:
                Text("Availability could not be confirmed. No request has been sent.").foregroundStyle(StarfishColor.warning)
                Button("Check again") { store.model.selectCatalog(item: title) }
            }
            if let error = store.state.error { ErrorNotice(error) }
            Text(title.overview.isEmpty ? "No synopsis is available." : title.overview).foregroundStyle(StarfishColor.secondary)
        }.padding(20).frame(maxWidth: 800, alignment: .leading).frame(maxWidth: .infinity) }
    }
}
struct RequestsScreen: View {
    @ObservedObject var store: AppStore
    let settings: () -> Void
    var body: some View {
        ScrollView { LazyVStack(alignment: .leading, spacing: 20) {
            Text("Good things are coming.").font(.largeTitle.bold())
            Text("Your requests, from first search to ready to watch.").foregroundStyle(StarfishColor.secondary)
            if let error = store.state.requestsError { ErrorNotice(error) { store.model.loadRequests(force: true, start: store.state.requestsStart) } }
            if let cached = store.state.requestsCachedAt { Text("Saved requests · \(checkedTime(cached))").foregroundStyle(StarfishColor.warning) }
            if store.state.requestsLoading { ProgressView("Checking requests…") }
            if store.state.session?.seerrConnected != true {
                Text("Connect Seerr to submit and follow requests. Jellyfin viewing remains available.").foregroundStyle(StarfishColor.secondary)
                Button("Connect Seerr in Settings", action: settings)
            } else if !store.state.requestsLoading && store.state.requests.isEmpty && store.state.requestsError == nil {
                Text("No requests yet. Find something in Discover.").foregroundStyle(StarfishColor.secondary)
            }
            ForEach(store.state.requests, id: \.id) { request in
                Button { store.model.selectRequest(request: request) } label: {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(request.title).font(.title3.bold())
                        Text(CatalogKt.requestLabel(stage: request.stage)).foregroundStyle(request.stage == "ready" ? StarfishColor.success : StarfishColor.warning)
                        TransferProgress(request: request)
                        Text("View journey")
                    }.padding(20).frame(maxWidth: .infinity, alignment: .leading).background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                }.buttonStyle(.plain)
            }
            HStack(spacing: 20) {
                if store.state.requestsStart > 0 { Button("Previous") { store.model.loadRequests(force: true, start: max(0, store.state.requestsStart - 20)) } }
                if let next = store.state.requestsNextStart { Button("More requests") { store.model.loadRequests(force: true, start: next.int32Value) } }
            }.disabled(store.state.requestsLoading)
        }.padding(20) }.background(StarfishColor.canvas)
    }
}
struct JourneyScreen: View {
    @ObservedObject var store: AppStore
    let request: RequestStatus
    @State private var evidence = false
    var body: some View {
        ScrollView { LazyVStack(alignment: .leading, spacing: 20) {
            Text(request.title).font(.largeTitle.bold())
            if !request.seasons.isEmpty { Text("Seasons \(request.seasons.map { $0.stringValue }.joined(separator: ", "))").foregroundStyle(StarfishColor.secondary) }
            Text(CatalogKt.requestLabel(stage: request.stage)).font(.title2.bold())
            Text(CatalogKt.requestSummary(stage: request.stage)).foregroundStyle(StarfishColor.secondary)
            TransferProgress(request: request)
            if let error = store.state.error { ErrorNotice(error) }
            if request.stage == "ready" && request.jellyfinItemId != nil && !request.progressStale {
                Button(store.state.busy ? "Opening…" : "Play now") { store.model.playRequest(request: request) }.buttonStyle(CinemaPrimary()).disabled(store.state.busy)
            }
            Button("Check again") { store.model.selectRequest(request: request) }.disabled(store.state.busy)
            ForEach(request.steps, id: \.id) { step in
                VStack(alignment: .leading, spacing: 8) {
                    Text("\(step.id.capitalized) · \(step.status)").font(.headline)
                    Text(step.detail).foregroundStyle(StarfishColor.secondary)
                    if let checked = step.checkedAt { Text("Checked \(checkedTime(checked))").font(.caption).foregroundStyle(StarfishColor.secondary) }
                }
            }
            DisclosureGroup("What happened", isExpanded: $evidence) {
                VStack(alignment: .leading, spacing: 14) {
                    if request.evidence.isEmpty { Text("No additional observations are available.") }
                    ForEach(Array(request.evidence.enumerated()), id: \.offset) { Text($0.element) }
                    ForEach(Array(request.history.enumerated()), id: \.offset) { _, event in Text("\(CatalogKt.requestLabel(stage: event.stage)) · \(event.observedAt)") }
                }.foregroundStyle(StarfishColor.secondary).padding(.top, 12)
            }
        }.padding(20).frame(maxWidth: 800, alignment: .leading).frame(maxWidth: .infinity) }
    }
}
private struct TransferProgress: View {
    let request: RequestStatus
    var body: some View {
        if let percent = request.percent?.doubleValue, percent.isFinite {
            VStack(alignment: .leading, spacing: 8) {
                Text("\(request.progressStale ? "Last confirmed · " : "")\(Int(min(100, max(0, percent))))% transferred").font(.footnote).foregroundStyle(StarfishColor.secondary)
                ProgressView(value: min(1, max(0, percent / 100))).tint(StarfishColor.transferProgress)
                if percent >= 100 && request.stage != "ready" { Text("Transfer complete is not playback readiness.").font(.footnote).foregroundStyle(StarfishColor.warning) }
            }
        }
    }
}
