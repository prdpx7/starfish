import SwiftUI
import StarfishCore

struct SettingsScreen: View {
    @ObservedObject var store: AppStore
    @State private var connection: String?
    @State private var confirmSignOut = false
    private let services = [("seerr", "Seerr"), ("radarr", "Radarr"), ("prowlarr", "Prowlarr"), ("qbit", "qBittorrent")]
    var body: some View {
        ScrollView { VStack(alignment: .leading, spacing: 20) {
            if let session = store.state.session {
                Text(session.userName).font(.largeTitle.bold())
                Text(session.server).foregroundStyle(StarfishColor.secondary)
                Text(session.proxyOrigin == nil ? "Connected directly to your existing services. Credentials stay in this device's Keychain; SQLite holds only bounded metadata." : "Legacy proxy connection. Sign out and connect directly to change this setup.")
                    .font(.footnote).foregroundStyle(StarfishColor.secondary)
                Toggle(isOn: Binding(get: { store.state.autoplay }, set: { store.model.setAutoplay(enabled: $0) })) {
                    VStack(alignment: .leading, spacing: 6) { Text("Autoplay next episode"); Text("Off by default. This preference is local.").font(.footnote).foregroundStyle(StarfishColor.secondary) }
                }.tint(StarfishColor.brand)
                if let error = store.state.error { ErrorNotice(error) }
                if session.proxyOrigin == nil {
                    Text("Connections").font(.title2.bold())
                    ForEach(services, id: \.0) { id, name in
                        Button { connection = connection == id ? nil : id } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(name).font(.headline)
                                Text(address(id, session: session) ?? "Not configured · optional").font(.footnote).foregroundStyle(StarfishColor.secondary)
                            }.padding(16).frame(maxWidth: .infinity, alignment: .leading).background(StarfishColor.surface, in: RoundedRectangle(cornerRadius: 6))
                        }.buttonStyle(.plain)
                        if connection == id { ServiceForm(store: store, service: id, session: session) { connection = nil }.id(id) }
                    }
                }
                if let error = store.state.seerrError { ErrorNotice(error) }
                if let error = store.state.connectionError { ErrorNotice(error) }
                if let message = store.state.connectionMessage { Text(message).foregroundStyle(StarfishColor.secondary) }
                Text("Storage & devices").font(.title2.bold())
                Text("Each device has its own cache. Jellyfin supplies acknowledged progress and library favorites. Phone-to-TV QR setup is not available yet.")
                    .foregroundStyle(StarfishColor.secondary)
                Button("Clear metadata cache") { store.model.clearMetadataCache() }.disabled(store.state.busy)
                Button("Sign out", role: .destructive) { confirmSignOut = true }.disabled(store.state.busy)
            }
        }.padding(20).frame(maxWidth: 700, alignment: .leading).frame(maxWidth: .infinity) }
        .confirmationDialog("Sign out of this device?", isPresented: $confirmSignOut, titleVisibility: .visible) {
            Button("Sign out", role: .destructive) { store.model.signOut() }
        } message: { Text("Your service library and other devices are not deleted or reset.") }
    }
}
private func address(_ id: String, session: Session) -> String? {
    switch id { case "seerr": return session.seerrUrl; case "radarr": return session.radarr?.url; case "prowlarr": return session.prowlarr?.url; default: return session.downloader?.url }
}
private struct ServiceForm: View {
    @ObservedObject var store: AppStore
    let service: String
    let close: () -> Void
    @State private var server: String
    @State private var user: String
    @State private var secret = ""
    @Environment(\.scenePhase) private var phase
    init(store: AppStore, service: String, session: Session, close: @escaping () -> Void) {
        self.store = store; self.service = service; self.close = close
        _server = State(initialValue: address(service, session: session) ?? "")
        _user = State(initialValue: service == "qbit" ? session.downloader?.username ?? "" : session.userName)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            ConnectionInput("Server address", value: $server, address: true)
            if ["seerr", "qbit"].contains(service) { ConnectionInput(service == "seerr" ? "Jellyfin username" : "Downloader username", value: $user) }
            ConnectionInput(["seerr", "qbit"].contains(service) ? "Password" : "API key", value: $secret, secret: true)
            Text(service == "seerr" ? "Uses Seerr's Jellyfin sign-in and verifies your identity." : "Owner connection only. This does not change Seerr request permissions.")
                .font(.footnote).foregroundStyle(StarfishColor.secondary)
            Button(store.state.busy ? "Checking…" : "Verify and save") {
                if service == "seerr" { store.model.connectSeerr(server: server, username: user, password: secret) }
                else { store.model.configureTracking(service: service, server: server, credential: secret, username: user) }
                secret = ""
            }.buttonStyle(CinemaPrimary()).disabled(store.state.busy || server.isEmpty || secret.isEmpty)
            if service != "seerr" { Button("Remove this connection") { store.model.configureTracking(service: service, server: "", credential: "", username: ""); secret = "" }.disabled(store.state.busy) }
            Button("Close") { secret = ""; close() }
        }.onChange(of: phase) { if $0 != .active { secret = "" } }.onDisappear { secret = "" }
    }
}
