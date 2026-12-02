import SwiftUI
import StarfishCore

@main
struct StarfishApp: App {
    @StateObject private var store = AppStore()
    var body: some Scene {
        WindowGroup { LibraryShell(store: store).preferredColorScheme(.dark).tint(StarfishColor.ink) }
    }
}

private enum Page: String, CaseIterable {
    case home = "Home", discover = "Discover", list = "My List", requests = "Requests"
    var icon: String { switch self { case .home: return "house.fill"; case .discover: return "magnifyingglass"; case .list: return "heart"; case .requests: return "list.bullet" } }
}
struct LibraryShell: View {
    @ObservedObject var store: AppStore
    @State private var page = Page.home
    @State private var settings = false
    @Environment(\.scenePhase) private var phase
    private var detail: Bool { store.state.selected != nil || store.state.catalogTitle != nil || store.state.request != nil }
    private var overlay: Bool { detail || settings }
    var body: some View {
        NavigationStack {
            ZStack {
                StarfishColor.canvas.ignoresSafeArea()
                if store.state.booting { ProgressView("Opening your library…") }
                else if store.state.session == nil { ConnectScreen(store: store) }
                else {
                    TabView(selection: $page) {
                        HomeScreen(store: store).tag(Page.home).tabItem { Label(Page.home.rawValue, systemImage: Page.home.icon) }
                        DiscoverScreen(store: store).tag(Page.discover).tabItem { Label(Page.discover.rawValue, systemImage: Page.discover.icon) }
                        LibraryGrid(store: store, title: "My List", items: store.state.favorites, empty: "Your next watch starts here. Save a title from its detail page.")
                            .tag(Page.list).tabItem { Label(Page.list.rawValue, systemImage: Page.list.icon) }
                        RequestsScreen(store: store) { settings = true }.tag(Page.requests).tabItem { Label(Page.requests.rawValue, systemImage: Page.requests.icon) }
                    }.opacity(overlay ? 0 : 1).allowsHitTesting(!overlay).accessibilityHidden(overlay)
                    // Keep the tab trees mounted so title/settings return retains their scroll state.
                    if detail { TitleScreen(store: store).background(StarfishColor.canvas).frame(maxWidth: .infinity, maxHeight: .infinity) }
                    else if settings { SettingsScreen(store: store).background(StarfishColor.canvas).frame(maxWidth: .infinity, maxHeight: .infinity) }
                }
            }
            .toolbar {
                ToolbarItem(placement: .principal) {
                    Text(overlay ? (settings && !detail ? "Settings" : "") : "starfish")
                        .font(.title2.bold()).foregroundStyle(overlay ? StarfishColor.ink : StarfishColor.brand)
                }
                ToolbarItem(placement: .navigationBarLeading) {
                    if overlay { Button { if detail { store.back() } else { settings = false } } label: { Label("Back", systemImage: "chevron.left") } }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    if store.state.session != nil && !overlay { Button { settings = true } label: { Label("Settings", systemImage: "gearshape") } }
                }
            }
            .toolbarBackground(StarfishColor.canvas, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
        }
        .fullScreenCover(isPresented: Binding(get: { store.state.playback != nil }, set: { _ in })) {
            if let playback = store.state.playback {
                ApplePlayerScreen(store: store, playback: playback).id(ObjectIdentifier(playback)).interactiveDismissDisabled()
            }
        }
        .task(id: "\(page.rawValue)-\(phase == .active)-\(store.state.session?.userId ?? "")-\(overlay)-\(store.state.request?.id ?? -1)-\(store.state.playback != nil)") {
            guard phase == .active, store.state.session != nil, store.state.playback == nil, !settings else { return }
            if !detail && page == .home { store.model.refresh(force: false) }
            if !detail && page == .discover { store.model.discover(query: store.state.query, force: false) }
            do {
                while !Task.isCancelled {
                    if let request = store.state.request { store.model.selectRequest(request: request) }
                    else if !detail && page == .requests { store.model.loadRequests(force: false, start: store.state.requestsStart) }
                    else { return }
                    try await Task.sleep(nanoseconds: store.state.request == nil ? 30_000_000_000 : 10_000_000_000)
                }
            } catch { /* Screen/background exit cancels polling. */ }
        }
        .onChange(of: store.state.session?.userId) { _ in settings = false; page = .home }
    }
}

struct ConnectScreen: View {
    @ObservedObject var store: AppStore
    @State private var server = ""
    @State private var user = ""
    @State private var password = ""
    @State private var seerr = ""
    @Environment(\.scenePhase) private var phase
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if store.state.startupFailed {
                    Text(store.state.connectionRemovalPending ? "Finish removing this connection" : "Your saved connection needs attention").font(.title.bold())
                    if let error = store.state.error { ErrorNotice(error) }
                    Text(store.state.connectionRemovalPending
                         ? "Sign-in stays closed until removal is verified. Retrying will not reopen the previous viewer."
                         : "Retry protected storage first. If the connection cannot be recovered, you can remove its saved credentials and sign in again.")
                        .foregroundStyle(StarfishColor.secondary)
                    Button(store.state.busy ? "Removing saved connection…" : (store.state.connectionRemovalPending ? "Retry removal" : "Retry saved connection")) {
                        store.model.retrySavedConnection()
                    }.buttonStyle(CinemaPrimary()).disabled(store.state.busy)
                    if !store.state.connectionRemovalPending {
                        Button("Remove saved connection") { store.model.requestConnectionReset() }
                    }
                } else {
                    Text("Your own\nlittle cinema.").font(.largeTitle.bold())
                    Text("Sign in to your Jellyfin library. Your existing servers do the rest.").foregroundStyle(StarfishColor.secondary)
                    if let message = store.state.connectionMessage { Text(message).foregroundStyle(StarfishColor.secondary) }
                    Text("Include http:// or https:// in server addresses, plus a port if needed.")
                        .font(.footnote).foregroundStyle(StarfishColor.secondary)
                    ConnectionInput("Jellyfin address", value: $server, address: true)
                    ConnectionInput("Username", value: $user)
                    ConnectionInput("Password", value: $password, secret: true)
                    ConnectionInput("Seerr address (optional)", value: $seerr, address: true)
                    Button(store.state.busy ? "Connecting…" : "Connect library") {
                        store.model.login(server: server, user: user, password: password, seerrUrl: seerr); password = ""
                    }.buttonStyle(CinemaPrimary()).disabled(store.state.busy || server.isEmpty || user.isEmpty)
                    if let error = store.state.error { ErrorNotice(error) }
                    Text("No Starfish backend or account is required. Use HTTPS outside your trusted home network.")
                        .font(.footnote).foregroundStyle(StarfishColor.secondary)
                }
            }.padding(20).frame(maxWidth: 600, alignment: .leading).frame(maxWidth: .infinity)
        }
        .alert("Remove saved connection?", isPresented: Binding(
            get: { store.state.confirmConnectionReset },
            set: { if !$0 { store.model.cancelConnectionReset() } }
        )) {
            Button("Keep connection", role: .cancel) { store.model.cancelConnectionReset() }
            Button("Remove connection", role: .destructive) { store.model.confirmConnectionReset() }
        } message: {
            Text("Remove the saved sign-in and service credentials from this device. You will need to enter them again. Your media, requests and server accounts are not changed. This does not revoke credentials on your servers.")
        }
        .onChange(of: phase) { if $0 != .active { password = ""; store.model.cancelConnectionReset() } }
        .onDisappear { password = ""; store.model.cancelConnectionReset() }
    }
}
struct ConnectionInput: View {
    let title: String
    @Binding var value: String
    var secret = false
    var address = false
    init(_ title: String, value: Binding<String>, secret: Bool = false, address: Bool = false) {
        self.title = title; _value = value; self.secret = secret; self.address = address
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.caption).foregroundStyle(StarfishColor.secondary)
            Group {
                if secret { SecureField(title, text: $value).textContentType(.password).privacySensitive() }
                else { TextField(address ? "https://media.example.com" : title, text: $value).keyboardType(address ? .URL : .default) }
            }.textInputAutocapitalization(.never).autocorrectionDisabled().padding(12).frame(minHeight: 48)
                .background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(StarfishColor.secondary.opacity(0.6)))
        }
    }
}
