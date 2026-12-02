import AVKit
import SwiftUI
import StarfishCore

@MainActor
final class ApplePlayback: ObservableObject {
    let player = AVPlayer()
    @Published var error: String?
    @Published var buffering = true
    @Published private(set) var positionMs: Int64 = 0
    private let playback: Playback
    private let model: LibraryModel
    private let media: AuthenticatedMedia
    private var itemStatus: NSKeyValueObservation?
    private var controlStatus: NSKeyValueObservation?
    private var notices: [NSObjectProtocol] = []
    private var itemNotices: [NSObjectProtocol] = []
    private var timer: Any?
    private var localURL: URL?
    private var started = false
    private var finished = false
    private var closed = false
    private var active = false
    private var lastHeartbeat: TimeInterval = 0
    private var preparingSeek = true

    init(playback: Playback, model: LibraryModel) {
        self.playback = playback; self.model = model; self.media = AuthenticatedMedia(playback: playback)
        positionMs = max(0, playback.item.resumeTicks / 10_000)
        controlStatus = player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in
            DispatchQueue.main.async { self?.controlChanged() }
        }
        timer = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 1, preferredTimescale: 1000), queue: .main) { [weak self] _ in
            guard let self, !self.closed else { return }
            self.updatePosition()
            let now = ProcessInfo.processInfo.systemUptime
            if self.player.timeControlStatus == .playing && now - self.lastHeartbeat >= 10 {
                self.lastHeartbeat = now; self.progress()
            }
        }
        let center = NotificationCenter.default
        notices.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] _ in
            self?.player.pause()
        })
        notices.append(center.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] notification in
            if let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
               AVAudioSession.RouteChangeReason(rawValue: reason) == .oldDeviceUnavailable { self?.player.pause() }
        })
        media.start(ready: { [weak self] url in
            DispatchQueue.main.async { self?.localURL = url; self?.prepare() }
        }, failed: { [weak self] in
            DispatchQueue.main.async { self?.error = "The authenticated media connection could not be opened. Retry playback." }
        })
    }
    private func updatePosition() {
        guard !preparingSeek, player.currentItem?.status == .readyToPlay else { return }
        let seconds = player.currentTime().seconds
        if seconds.isFinite && seconds >= 0 { positionMs = Int64(seconds * 1000) }
    }
    private func prepare() {
        guard !closed, let localURL else { return }
        error = nil; buffering = true; preparingSeek = true
        for notice in itemNotices { NotificationCenter.default.removeObserver(notice) }; itemNotices.removeAll()
        let item = AVPlayerItem(url: localURL)
        itemStatus?.invalidate()
        itemStatus = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
            DispatchQueue.main.async {
                guard let self, !self.closed, self.player.currentItem === item else { return }
                if item.status == .failed {
                    self.player.pause(); self.buffering = false
                    self.error = "Playback stopped. Retry or choose a compatible stream. Your position is kept."
                } else if item.status == .readyToPlay {
                    let position = CMTime(value: self.positionMs, timescale: 1000)
                    self.player.seek(to: position, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
                        DispatchQueue.main.async {
                            guard let self, !self.closed, self.player.currentItem === item else { return }
                            self.preparingSeek = false; self.updatePosition(); self.progress()
                            if self.active { self.player.play() }
                        }
                    }
                }
            }
        }
        let center = NotificationCenter.default
        itemNotices.append(center.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
            guard let self, !self.finished, !self.closed, self.player.currentItem === item else { return }
            self.finished = true; self.updatePosition(); self.model.finishPlayback(playback: self.playback, positionMs: self.positionMs)
        })
        itemNotices.append(center.addObserver(forName: .AVPlayerItemTimeJumped, object: item, queue: .main) { [weak self] _ in
            guard let self, !self.closed, self.player.currentItem === item else { return }
            self.updatePosition(); self.progress()
        })
        player.replaceCurrentItem(with: item)
    }
    private func controlChanged() {
        guard !closed else { return }
        buffering = player.timeControlStatus == .waitingToPlayAtSpecifiedRate
        UIApplication.shared.isIdleTimerDisabled = player.timeControlStatus == .playing
        updatePosition()
        if player.timeControlStatus == .playing && !started && !finished {
            started = true; lastHeartbeat = ProcessInfo.processInfo.systemUptime
            model.report(p: playback, position: positionMs, paused: false, event: "Playing")
        } else { progress() }
    }
    private func progress() {
        guard started, !finished, !closed, !preparingSeek else { return }
        model.report(p: playback, position: positionMs, paused: player.timeControlStatus != .playing, event: "Playing/Progress")
    }
    func setActive(_ value: Bool) {
        active = value
        if !value { player.pause() } // Foreground return never silently resumes.
        else {
            do {
                try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
                try AVAudioSession.sharedInstance().setActive(true)
            } catch { self.error = "Audio playback is unavailable. Retry when the interruption has ended." }
        }
    }
    func retry() {
        updatePosition()
        // A failed listener cannot be repaired by replacing an AVPlayerItem alone.
        model.retryPlayback(positionMs: positionMs, compatible: false); close()
    }
    func exit() { updatePosition(); model.closePlayer(positionMs: positionMs); close() }
    func compatible() {
        updatePosition()
        model.retryPlayback(positionMs: positionMs, compatible: true); close()
    }
    func close() {
        guard !closed else { return }; closed = true
        player.pause(); itemStatus?.invalidate(); controlStatus?.invalidate()
        if let timer { player.removeTimeObserver(timer) }; timer = nil
        for notice in notices + itemNotices { NotificationCenter.default.removeObserver(notice) }; notices.removeAll(); itemNotices.removeAll()
        player.replaceCurrentItem(with: nil); media.stop()
        UIApplication.shared.isIdleTimerDisabled = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}

private struct NativeVideo: UIViewControllerRepresentable {
    let player: AVPlayer
    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController(); controller.player = player
        controller.allowsPictureInPicturePlayback = false
        return controller
    }
    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) { controller.player = player }
    static func dismantleUIViewController(_ controller: AVPlayerViewController, coordinator: ()) { controller.player = nil }
}

struct ApplePlayerScreen: View {
    @ObservedObject var store: AppStore
    let playback: Playback
    @StateObject private var binding: ApplePlayback
    @Environment(\.scenePhase) private var phase
    @State private var cancelled = false
    @State private var countdown: Int?
    init(store: AppStore, playback: Playback) {
        self.store = store; self.playback = playback
        _binding = StateObject(wrappedValue: ApplePlayback(playback: playback, model: store.model))
    }
    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            if binding.error == nil && !store.state.playbackEnded {
                NativeVideo(player: binding.player).ignoresSafeArea()
                VStack(alignment: .leading, spacing: 8) {
                    Button("Back to title", action: binding.exit)
                    Text(playback.item.playbackTitle).font(.headline)
                    Text(playback.method).font(.caption).foregroundStyle(StarfishColor.secondary)
                    if !playback.subtitles.isEmpty { Text("External subtitle sidecars are not supported in this Apple alpha. Embedded or HLS tracks are available through the player when present.").font(.caption).foregroundStyle(StarfishColor.warning) }
                    else if let notice = playback.subtitleNotice { Text(notice).font(.caption).foregroundStyle(StarfishColor.warning) }
                }.padding().background(.black.opacity(0.8))
                if binding.buffering { ProgressView("Loading video…").frame(maxWidth: .infinity, maxHeight: .infinity) }
            } else {
                ScrollView { VStack(alignment: .leading, spacing: 20) {
                    if let error = binding.error {
                        Text("Playback needs attention").font(.title2.bold()); Text(error).foregroundStyle(StarfishColor.error)
                        Button("Retry", action: binding.retry).buttonStyle(CinemaPrimary())
                        Button("Try compatible stream", action: binding.compatible)
                    } else {
                        Text("Finished · \(playback.item.playbackTitle)").font(.title2.bold())
                        if let next = store.state.nextEpisode {
                            if next.loading { ProgressView("Checking the next episode…") }
                            if let error = next.error { ErrorNotice(error) { store.model.refreshNextEpisode() } }
                            if let continuation = next.continuation {
                                Text("Up next · \(continuation.item.name)")
                                if let countdown { Text("Starting in \(countdown) seconds") }
                                Button("Play next episode") { cancelled = true; store.model.playNextEpisode() }.buttonStyle(CinemaPrimary())
                                if countdown != nil { Button("Cancel autoplay") { cancelled = true } }
                            } else if !next.loading && next.error == nil { Text("No next episode is available in your library.") }
                        }
                        if let error = store.state.error { ErrorNotice(error) }
                    }
                    Button("Back to title", action: binding.exit)
                }.padding(24).frame(maxWidth: 700, alignment: .leading) }
            }
        }
        .onAppear { binding.setActive(phase == .active) }
        .onChange(of: phase) { binding.setActive($0 == .active) }
        .onDisappear { binding.close() }
        .task(id: "\(store.state.playbackEnded)-\(store.state.autoplay)-\(store.state.nextEpisode?.continuation?.canAutoplay == true)-\(cancelled)-\(phase == .active)") {
            guard store.state.playbackEnded, store.state.autoplay, !cancelled, phase == .active,
                  store.state.nextEpisode?.continuation?.canAutoplay == true else { return }
            defer { countdown = nil }
            do {
                for second in (1...5).reversed() { countdown = second; try await Task.sleep(nanoseconds: 1_000_000_000) }
                try Task.checkCancellation(); cancelled = true; store.model.playNextEpisode()
            } catch { /* Background/cancellation must never start the next episode. */ }
        }
    }
}
