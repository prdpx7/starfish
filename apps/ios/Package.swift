// swift-tools-version: 5.9
import PackageDescription

// Linux runs the actual Foundation-only transport logic, not a fake SwiftUI or KMP SDK.
// The application itself is built by Finesse.xcodeproj and still needs an Apple SDK.
let package = Package(
    name: "FinesseAppleTransportChecks",
    products: [.library(name: "AppleTransportLogic", targets: ["AppleTransportLogic"])],
    targets: [
        .target(name: "AppleTransportLogic", path: "Finesse/Playback",
                exclude: ["ApplePlayback.swift", "AuthenticatedMedia.swift"], sources: ["HLSPlaylist.swift", "RelayRequest.swift"]),
        .testTarget(name: "AppleTransportLogicTests", dependencies: ["AppleTransportLogic"], path: "TransportTests")
    ]
)
