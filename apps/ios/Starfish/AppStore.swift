import Foundation
import SwiftUI
import StarfishCore

@MainActor
final class AppStore: ObservableObject {
    @Published private(set) var state: LibraryState
    let model: LibraryModel
    private let client: AppleClient
    private let owner: LibraryOwner
    private var observation: StateObservation?

    init() {
        let keychain = AppleKeychain()
        client = AppleClient(metadata: AppleMetadata(), sessions: AppleSessions(keychain: keychain), settings: AppleSettings(keychain: keychain))
        owner = LibraryOwner(runtime: client.runtime)
        model = owner.model
        state = model.snapshot()
        observation = model.observeState { [weak self] next in
            // The common model emits from Main; keep the SwiftUI boundary explicit.
            DispatchQueue.main.async { self?.state = next }
        }
    }
    deinit {
        observation?.cancel()
        let owner = owner, client = client
        DispatchQueue.main.async { owner.close(); client.close() }
    }
    func back() {
        if state.request != nil { model.selectRequest(request: nil) }
        else if state.catalogTitle != nil { model.selectCatalog(item: nil) }
        else { model.select(item: nil) }
    }
}
