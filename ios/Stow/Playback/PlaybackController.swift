import AVFoundation
import Observation
import os
import StowKit
import UIKit

/// The app's one player, shared by the watch page, the mini player, Picture in Picture and the
/// lock screen (Android's PlayerConnection and PlaybackService).
///
/// Plays a queue of video ids: a downloaded video from its file, any other streamed from YouTube
/// (asked directly, else through yt-dlp, which takes a few seconds, unless it was looked up
/// already; see `DirectStream` and `StreamCache`). "Play next" and "Add to queue" put videos after the one playing (`PlayQueue`);
/// while one plays, the next streamed one is looked up, so it starts at once. Like Android it
/// saves where you are in each video, marks it watched at 90%, counts the time watched per
/// channel for "Your week", and stops at the end of each video unless autoplay is on (or you
/// queued what comes next).
@MainActor
@Observable
final class PlaybackController {
    /// Each double-tap skips this far (taps in a row add up).
    static let skipSeconds: Double = 5
    /// The longest a stream's details wait for its first picture.
    static let detailsPatience: Duration = .seconds(5)
    /// How fast the video plays while you hold it.
    static let holdRate: Float = 2

    let repository: Repository
    /// Playing a video whose start was loaded ahead brings its own player (see `take`).
    @ObservationIgnored private(set) var player = AVPlayer()
    /// The start of videos on screen, loaded before they're tapped.
    @ObservationIgnored private(set) lazy var loadAhead = LoadAhead(repository: repository) { [weak self] in self?.currentId }
    /// The view the video draws in; the watch page or the mini player holds it (see `VideoSurface`).
    @ObservationIgnored let videoView = PlayerVideoView()
    @ObservationIgnored private(set) lazy var pictureInPicture = PictureInPicture(controller: self)
    @ObservationIgnored private lazy var nowPlaying = NowPlaying(controller: self)

    /// The play order: the list you started from, with the videos you queued after the one playing.
    private(set) var order = PlayQueue()
    /// Video ids in play order.
    var queue: [String] { order.ids }
    /// The video loaded (playing or paused); nil when the player is closed.
    private(set) var currentId: String?
    /// Playing, or waiting to (buffering) because you pressed play.
    private(set) var isPlaying = false
    private(set) var isBuffering = false
    /// Looking up the stream.
    private(set) var isResolving = false
    /// Why the video can't play; cleared by the next try.
    private(set) var error: String?
    /// Seconds.
    private(set) var position: Double = 0
    private(set) var duration: Double = 0
    private(set) var buffered: Double = 0
    /// Stopped at the end (autoplay off, or nothing next).
    private(set) var ended = false
    /// Held down: playing at 2× until let go.
    private(set) var isHolding = false
    /// Streamed rather than played from a downloaded file.
    private(set) var isStreaming = false
    /// The downloaded file playing, for frames while scrubbing.
    private(set) var fileURL: URL?
    private(set) var isPictureInPictureActive = false
    /// The most the stream playing may show: Settings' streaming quality, until picked in the
    /// player (for this video only, as on YouTube).
    private(set) var quality: StreamQuality = .auto
    /// Playing just the stream's sound ("Listen only"), for this video only, like quality.
    private(set) var isListening = false
    /// The stream has its sound on its own, so "Listen only" can be picked.
    private(set) var canListen = false
    /// The video's real length while listening: AVFoundation reads YouTube's AAC files as twice
    /// as long as they are (it plays on in silence to that), so this length and its end count.
    @ObservationIgnored private var listenLength: Double?
    /// The stream adapts (YouTube's HLS), so any quality can be picked. Otherwise it's one fixed file.
    private(set) var isAdaptive = false
    /// The fixed file's height, when yt-dlp said (streams without HLS).
    private(set) var fixedHeight: Int?
    /// What's on screen now, e.g. 720 (from the item's presentation size); nil until it plays.
    private(set) var playingHeight: Int?
    /// The video's first picture is on screen; until then a stream shows its thumbnail.
    private(set) var hasFirstFrame = false {
        didSet {
            guard hasFirstFrame, !oldValue, let startedAt else { return }
            self.startedAt = nil
            log.info("First picture \(ContinuousClock.now - startedAt, privacy: .public) after the tap")
        }
    }
    /// When the stream playing was asked for, until its first picture (for the log).
    @ObservationIgnored private var startedAt: ContinuousClock.Instant?
    /// The description, counts, chapters and storyboard of the video loaded, once known (with
    /// a stream's lookup, else looked up beside playback; never waited for).
    private(set) var details: VideoDetails?
    /// The seek bar's previews of a stream (from its storyboard) and the chapters' pictures.
    @ObservationIgnored let storyboardFrames = StoryboardFrames()
    @ObservationIgnored let detailsStore: VideoDetailsStore

    /// Asks the app to show the watch page (Picture in Picture's "back to the app" button).
    @ObservationIgnored var onExpand: (() -> Void)?

    @ObservationIgnored private var loadTask: Task<Void, Never>?
    /// The list the player was last asked to play within: asked again, it's no change.
    @ObservationIgnored private var context: [String] = []
    /// What the stream playing was looked up as (to swap in its sound alone, or back).
    @ObservationIgnored private var streamInfo: StreamInfo?
    @ObservationIgnored private var detailsTask: Task<Void, Never>?
    /// Old saved details go once a run, after the first lookup (when the downloads are known).
    @ObservationIgnored private var prunedDetails = false
    @ObservationIgnored private var tickTask: Task<Void, Never>?
    @ObservationIgnored private var timeObserver: Any?
    @ObservationIgnored private var observations: [NSKeyValueObservation] = []
    @ObservationIgnored private var playerObservation: NSKeyValueObservation?
    @ObservationIgnored private var itemObservations: [NSKeyValueObservation] = []
    @ObservationIgnored private var markedWatched: Set<String> = []
    /// Where to start once the new item can seek.
    @ObservationIgnored private var pendingSeek: Double?
    @ObservationIgnored private var lastTick: Date?
    @ObservationIgnored private var watchedSeconds: [String: Double] = [:]
    @ObservationIgnored private var holdResumesPlaying = false
    /// A stream that stopped working (its URL expired) is looked up again, once per video.
    @ObservationIgnored private var recoveredStream: String?
    @ObservationIgnored private let log = Logger(subsystem: "dev.stow.ios", category: "player")

    /// - Parameter detailsDirectory: where the watch page's details are kept (tests pass their own).
    init(repository: Repository, detailsDirectory: URL = PlaybackController.detailsDirectory) {
        self.repository = repository
        detailsStore = VideoDetailsStore(directory: detailsDirectory) { [repository] video in
            let cookies = video.isMembersOnly ? await repository.cookiesFile() : nil
            defer { if let cookies { try? FileManager.default.removeItem(at: cookies) } }
            return try await repository.youtube.info(videoId: video.id, cookies: cookies)
        }
        observe()
        adopt(player)
    }

    // MARK: - What's playing

    var current: VideoItem? { currentId.flatMap(repository.item) }
    private var index: Int? { currentId.flatMap { queue.firstIndex(of: $0) } }
    var hasPrevious: Bool { (index ?? 0) > 0 }
    var hasNext: Bool { index.map { $0 < queue.count - 1 } ?? false }
    var upNext: [VideoItem] {
        guard let index else { return [] }
        return queue.dropFirst(index + 1).compactMap(repository.item)
    }
    /// The videos you queued, playing next (Up next shows them first).
    var queuedUpNext: [VideoItem] { order.queuedAfter(currentId).compactMap(repository.item) }
    /// The rest of Up next: the list you started from.
    var laterUpNext: [VideoItem] {
        order.after(currentId).dropFirst(order.queuedAfter(currentId).count).compactMap(repository.item)
    }
    var speed: Double { repository.prefs.playbackSpeed }
    /// 0…1 of the way through.
    var fraction: Double { duration > 0 ? min(max(position / duration, 0), 1) : 0 }

    // MARK: - Playing

    /// Plays `request.startId` within `request.queue`, resuming where you left off. The same video
    /// in the same queue just carries on.
    func play(_ request: PlaybackRequest) {
        if currentId == request.startId, context == request.queue, error == nil, player.currentItem != nil || isResolving {
            if !isPlaying, !ended { resume() }
            return
        }
        // A new list replaces the old, but what you queued and haven't watched yet stays next.
        order = order.startWith(current: currentId, context: request.queue, start: request.startId)
        context = request.queue
        log.info("Playing \(request.startId, privacy: .public) in a queue of \(request.queue.count)")
        start(request.startId)
    }

    /// Plays another video of the queue (Up next), or one on its own.
    func jump(to id: String) {
        if !queue.contains(id) {
            order = order.startWith(current: currentId, context: [id], start: id)
            context = [id]
        }
        start(id)
    }

    func next() {
        guard let index, index < queue.count - 1 else { return }
        start(queue[index + 1])
    }

    func previous() {
        guard let index, index > 0 else { return }
        start(queue[index - 1])
    }

    // MARK: - The queue

    /// "Play next": straight after the video playing, before what you queued already.
    func playNext(_ id: String) {
        changeOrder(order.playNext(current: currentId, id))
    }

    /// "Add to queue": after what you queued already, before the rest of the list.
    func addToQueue(_ id: String) {
        changeOrder(order.addToQueue(current: currentId, id))
    }

    func removeFromQueue(_ id: String) {
        guard id != currentId else { return }
        changeOrder(order.removing(id))
    }

    /// Takes out what you queued and haven't watched yet.
    func clearQueue() {
        changeOrder(order.clearingQueue(current: currentId))
    }

    private func changeOrder(_ new: PlayQueue) {
        guard new != order else { return }
        order = new
        lookAheadNext()
        nowPlaying.updateTime()
    }

    /// Tries the video again after an error (with a new stream lookup).
    func retry() {
        guard let currentId else { return }
        recoveredStream = nil
        start(currentId, freshStream: true)
    }

    func togglePlay() {
        if isPlaying { pause() } else { resume() }
    }

    func resume() {
        guard currentId != nil else { return }
        if ended {
            ended = false
            seek(to: 0)
        }
        activateAudio()
        player.play()
    }

    func pause() {
        player.pause()
        savePosition()
    }

    /// Stops and closes the player.
    func stop() {
        savePosition()
        loadTask?.cancel()
        loadTask = nil
        if isHolding { endHold() }
        player.pause()
        clearItem()
        currentId = nil
        order = PlayQueue()
        context = []
        streamInfo = nil
        isListening = false
        listenLength = nil
        canListen = false
        repository.lookAheadStream(nil)
        error = nil
        isResolving = false
        ended = false
        position = 0
        duration = 0
        buffered = 0
        fileURL = nil
        hasFirstFrame = false
        detailsTask?.cancel()
        setDetails(nil)
        nowPlaying.clear()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    func seek(to seconds: Double) {
        let target = duration > 0 ? min(max(seconds, 0), duration) : max(seconds, 0)
        position = target
        if ended, target < duration - 0.5 { ended = false }
        guard player.currentItem?.status == .readyToPlay else {
            pendingSeek = target
            return
        }
        // Exact for files (cheap); streams may land on the nearest segment boundary instead.
        let tolerance = isStreaming ? CMTime(seconds: 0.5, preferredTimescale: 600) : .zero
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600), toleranceBefore: tolerance, toleranceAfter: tolerance) { [weak self] _ in
            Task { @MainActor in self?.nowPlaying.updateTime() }
        }
    }

    /// Double-tap: 5 s back or forward.
    func skip(forward: Bool) {
        seek(to: position + (forward ? Self.skipSeconds : -Self.skipSeconds))
    }

    /// Caps the stream playing at `quality`, at once and in place: the player switches at its next
    /// segment. Only for adaptive streams (a fixed file has just its one).
    func setQuality(_ quality: StreamQuality) {
        guard isStreaming, isAdaptive else { return }
        self.quality = quality
        player.currentItem?.preferredMaximumResolution = quality.maximumResolution
        log.info("Streaming quality \(quality.label, privacy: .public)")
    }

    /// "Listen only": swaps the stream for its sound alone (or back), carrying on from the same
    /// place, playing or paused as it was. The thumbnail shows meanwhile; the sound carries on
    /// in the background and on the lock screen like any video's.
    func setListening(_ on: Bool) {
        guard isStreaming, !isResolving, on != isListening, let info = streamInfo, let id = currentId, !on || info.listenURL != nil else { return }
        if isHolding { endHold() }
        let at = position
        // The player's own state: `isPlaying` follows it a moment later.
        let playing = player.timeControlStatus != .paused
        savePosition()
        loadTask?.cancel()
        isListening = on
        listenLength = on ? knownLength(id) : nil
        hasFirstFrame = false
        playingHeight = nil
        log.info("\(on ? "Listening only" : "Watching again", privacy: .public) at \(at, format: .fixed(precision: 1)) s")
        loadTask = Task { [weak self] in
            guard let self else { return }
            do {
                let item = try await makeItem(info)
                guard !Task.isCancelled, currentId == id, isListening == on else { return }
                load(item, from: at, playing: playing)
                nowPlaying.updateTime()
            } catch {
                guard !Task.isCancelled, currentId == id, !(error is CancellationError) else { return }
                // The old item is still there: it carries on as it was.
                isListening = !on
                listenLength = isListening ? knownLength(id) : nil
                log.warning("Couldn't switch \(id, privacy: .public): \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    func setSpeed(_ speed: Double) {
        repository.prefs.playbackSpeed = speed
        player.defaultRate = Float(speed)
        if isPlaying, !isHolding { player.rate = Float(speed) }
        nowPlaying.updateTime()
    }

    /// Held down: 2× until let go, then back as it was.
    func beginHold() {
        guard currentId != nil, !isHolding, !ended else { return }
        holdResumesPlaying = isPlaying
        isHolding = true
        log.info("Holding at 2×")
        activateAudio()
        player.rate = Self.holdRate
    }

    func endHold() {
        guard isHolding else { return }
        isHolding = false
        if holdResumesPlaying { player.rate = Float(speed) } else { player.pause() }
    }

    // MARK: - Loading

    private func start(_ id: String, freshStream: Bool = false) {
        savePosition()
        loadTask?.cancel()
        loadTask = nil
        if isHolding { endHold() }
        // A retry or a fresh stream of the same video isn't another watch.
        let isNewVideo = currentId != id
        currentId = id
        error = nil
        ended = false
        position = 0
        buffered = 0
        pendingSeek = nil
        quality = repository.prefs.streamQuality
        isListening = false
        listenLength = nil
        canListen = false
        streamInfo = nil
        isAdaptive = false
        fixedHeight = nil
        playingHeight = nil
        hasFirstFrame = false
        detailsTask?.cancel()
        setDetails(knownDetails(id))
        guard let item = repository.item(id) else {
            clearItem()
            error = tr("This video isn't on the phone any more.")
            return
        }
        duration = Double(item.durationMs) / 1000
        if isNewVideo { repository.recordHistory(item.video) }
        if item.isPlayable, let file = repository.fileURL(for: id) {
            isStreaming = false
            isResolving = false
            fileURL = file
            load(AVPlayerItem(asset: AVURLAsset(url: file)), from: resumePosition(item))
            lookUpDetails(item.video)
        } else {
            stream(item, fresh: freshStream)
        }
        nowPlaying.update(item)
    }

    /// Where you left off (as saved now: `item` may be older); from the start when you'd (nearly) finished it.
    private func resumePosition(_ item: VideoItem) -> Double {
        (repository.item(item.id) ?? item).resumeSeconds
    }

    /// Looks the stream up (or takes the one looked up before, unless `fresh`), then
    /// plays it straight from YouTube.
    private func stream(_ item: VideoItem, from start: Double? = nil, fresh: Bool = false) {
        let id = item.id
        startedAt = .now
        isStreaming = true
        isResolving = true
        fileURL = nil
        hasFirstFrame = false
        clearItem()
        if !fresh, let info = repository.streams.cached(id), let ready = loadAhead.take(id, info: info),
           // Another player can't take over a picture that's floating or on a TV.
           !isPictureInPictureActive, !player.isExternalPlaybackActive {
            play(ready, info: info, from: start ?? resumePosition(item), video: item.video)
            return
        }
        // The connection is this video's now.
        loadAhead.clear()
        loadTask = Task { [weak self] in
            guard let self else { return }
            do {
                let info = try await repository.stream(item.video, fresh: fresh)
                guard !Task.isCancelled, currentId == id else { return }
                // Links YouTube holds back (ads before the video): waited out, rather than refused.
                if let wait = info.availableAt?.timeIntervalSinceNow, wait > 0 {
                    log.info("\(id, privacy: .public) can be loaded in \(wait, format: .fixed(precision: 1)) s")
                    try await Task.sleep(for: .seconds(wait + 0.25))
                    guard !Task.isCancelled, currentId == id else { return }
                }
                streamInfo = info
                canListen = info.listenURL != nil
                if !canListen {
                    isListening = false
                    listenLength = nil
                }
                let playerItem = try await makeItem(info)
                guard !Task.isCancelled, currentId == id else { return }
                found(info)
                load(playerItem, from: start ?? resumePosition(item))
                useDetails(of: info, for: item.video)
            } catch {
                guard !Task.isCancelled, currentId == id, !(error is CancellationError) else { return }
                isResolving = false
                let message = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
                self.error = tr("Couldn't stream this video. %@", message).trimmingCharacters(in: .whitespaces)
                log.warning("Stream \(id, privacy: .public) failed: \(message, privacy: .public)")
            }
        }
    }

    private func found(_ info: StreamInfo) {
        isResolving = false
        isAdaptive = StreamItem.isAdaptive(info)
        fixedHeight = isAdaptive ? nil : info.height
    }

    private func useDetails(of info: StreamInfo, for video: Video) {
        if let found = info.details, !found.isEmpty {
            detailsStore.remember(found, for: video.id)
            setDetails(found)
        } else {
            lookUpDetails(video)
        }
    }

    /// Plays a video whose start is loaded already. AVFoundation ties an item to its player for
    /// good, so the player that loaded it takes over from the one there was.
    private func play(_ ready: LoadAhead.Ready, info: StreamInfo, from start: Double, video: Video) {
        guard let item = ready.player.currentItem else { return }
        log.info("The start of \(video.id, privacy: .public) is loaded already")
        streamInfo = info
        canListen = info.listenURL != nil
        found(info)
        position = start > 1 ? start : 0
        pendingSeek = start > 1 && abs(start - ready.start) > 1 ? start : nil
        item.preferredMaximumResolution = quality.maximumResolution
        item.preferredForwardBufferDuration = 0
        observe(item)
        _ = pictureInPicture
        adopt(ready.player)
        if item.status == .readyToPlay { becameReady(item) }
        activateAudio()
        player.play()
        useDetails(of: info, for: video)
    }

    /// The sound alone while listening, else picture and sound.
    private func makeItem(_ info: StreamInfo) async throws -> AVPlayerItem {
        if isListening, let sound = StreamItem.listenOnly(info) { return sound }
        return try await StreamItem.make(info)
    }

    private func load(_ item: AVPlayerItem, from start: Double, playing: Bool = true) {
        // Auto still stops at 1080p: YouTube's HLS also lists 1440p and 4K (VP9), capped like downloads.
        if isStreaming { item.preferredMaximumResolution = quality.maximumResolution }
        item.audioTimePitchAlgorithm = .timeDomain
        pendingSeek = start > 1 ? start : nil
        position = start > 1 ? start : 0
        observe(item)
        // Made now, so leaving the app can float the video (Picture in Picture starts on its own).
        _ = pictureInPicture
        player.replaceCurrentItem(with: item)
        guard playing else { return }
        activateAudio()
        player.play()
    }

    private func clearItem() {
        itemObservations = []
        player.replaceCurrentItem(with: nil)
    }

    private func activateAudio() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .moviePlayback)
            try session.setActive(true)
        } catch {
            log.warning("Audio session: \(error.localizedDescription, privacy: .public)")
        }
    }

    // MARK: - Details

    /// Re-fetchable, so in Caches (a downloaded video's copy is kept there for reading offline).
    static var detailsDirectory: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appending(path: "video-details", directoryHint: .isDirectory)
    }

    /// Saved before, or found with a stream lookup kept from before.
    private func knownDetails(_ id: String) -> VideoDetails? {
        if let saved = detailsStore.cached(id) { return saved }
        guard let found = repository.streams.cached(id)?.details, !found.isEmpty else { return nil }
        detailsStore.remember(found, for: id)
        return found
    }

    private func setDetails(_ new: VideoDetails?) {
        if details != new { details = new }
        storyboardFrames.use(new?.storyboard)
    }

    /// Looks the details up beside playback when they aren't known (a downloaded video, or a
    /// stream whose lookup didn't bring them). A failure just leaves them out.
    private func lookUpDetails(_ video: Video) {
        guard details == nil else { return }
        detailsTask?.cancel()
        let id = video.id
        detailsTask = Task { [weak self] in
            guard let self else { return }
            // A stream's first picture goes first: yt-dlp would compete with it for the processor and
            // the network.
            let waited = ContinuousClock.now
            while isStreaming, !hasFirstFrame, error == nil, ContinuousClock.now - waited < Self.detailsPatience {
                try? await Task.sleep(for: .milliseconds(100))
                guard !Task.isCancelled, currentId == id else { return }
            }
            do {
                let found = try await detailsStore.details(video)
                guard !Task.isCancelled, currentId == id else { return }
                setDetails(found)
            } catch {
                if !(error is CancellationError) {
                    log.info("No details for \(id, privacy: .public): \(error.localizedDescription, privacy: .public)")
                }
            }
            if !prunedDetails {
                prunedDetails = true
                detailsStore.prune(keeping: Set(repository.downloadIds()))
            }
        }
    }

    // MARK: - Watching the player

    private func observe() {
        // KVO calls these on whatever thread changed the value: they hop to the main actor.
        observations.append(videoView.playerLayer.observe(\.isReadyForDisplay, options: [.new]) { @Sendable [weak self] layer, _ in
            let ready = layer.isReadyForDisplay
            Task { @MainActor in self?.readyForDisplayChanged(ready) }
        })
        let center = NotificationCenter.default
        center.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
            let item = note.object as? AVPlayerItem
            MainActor.assumeIsolated {
                guard let self, let item, item == self.player.currentItem else { return }
                self.reachedEnd()
            }
        }
        center.addObserver(forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: nil, queue: .main) { [weak self] note in
            let item = note.object as? AVPlayerItem
            let error = note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error
            MainActor.assumeIsolated {
                guard let self, let item, item == self.player.currentItem else { return }
                self.failed(error)
            }
        }
        tickTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(2))
                self?.tick()
            }
        }
    }

    /// Makes `new` the app's player: its settings, the picture, and what's watched of it.
    private func adopt(_ new: AVPlayer) {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        if player !== new {
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        player = new
        new.defaultRate = Float(repository.prefs.playbackSpeed)
        new.isMuted = false
        // A video keeps playing (as sound) with the app in the background or the phone locked.
        new.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
        new.preventsDisplaySleepDuringVideoPlayback = true
        videoView.playerLayer.player = new
        playerObservation = new.observe(\.timeControlStatus, options: [.initial, .new]) { @Sendable [weak self] player, _ in
            let status = player.timeControlStatus
            let waiting = player.reasonForWaitingToPlay
            Task { @MainActor in
                guard let self, player === self.player else { return }
                self.timeControlChanged(status, waiting: waiting)
            }
        }
        timeObserver = new.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main) { [weak self] time in
            MainActor.assumeIsolated { self?.timeChanged(time) }
        }
    }

    private func observe(_ item: AVPlayerItem) {
        itemObservations = [
            item.observe(\.status, options: [.new]) { @Sendable [weak self] item, _ in
                let status = item.status
                let error = item.error
                Task { @MainActor in
                    guard let self, item == self.player.currentItem else { return }
                    if status == .readyToPlay { self.becameReady(item) }
                    if status == .failed { self.failed(error) }
                }
            },
            // HLS steps up (or down) while playing: Auto shows what it's at.
            item.observe(\.presentationSize, options: [.initial, .new]) { @Sendable [weak self] item, _ in
                let size = item.presentationSize
                Task { @MainActor in
                    guard let self, item == self.player.currentItem else { return }
                    let height = StreamQuality.height(forPresentation: size)
                    if height != self.playingHeight { self.playingHeight = height }
                }
            },
        ]
    }

    private func becameReady(_ item: AVPlayerItem) {
        let seconds = item.duration.seconds
        if seconds.isFinite, seconds > 0 { duration = listenLength ?? seconds }
        if let pendingSeek {
            self.pendingSeek = nil
            seek(to: pendingSeek)
        }
        nowPlaying.updateTime()
        // This one's found and loading: now the next one may be looked up.
        lookAheadNext()
    }

    /// Looks up the next streamed video in the order while this one plays, so autoplay and Next
    /// start at once (through the stream cache, with its limits). Not while this one is still
    /// being looked up: that waits for `becameReady`.
    private func lookAheadNext() {
        guard currentId != nil, !isResolving else { return }
        let streams = repository.streams
        let next = order.nextToLookUp(current: currentId,
                                      downloaded: { [repository] in repository.item($0)?.isPlayable ?? true },
                                      lookedUp: { streams.cached($0) != nil || streams.isLookingUp($0) })
        let video = next.flatMap(repository.item).map(\.video).flatMap { $0.isLiveOrUpcoming ? nil : $0 }
        repository.lookAheadStream(video)
    }

    private func timeControlChanged(_ status: AVPlayer.TimeControlStatus, waiting: AVPlayer.WaitingReason?) {
        let playing = status != .paused
        isBuffering = status == .waitingToPlayAtSpecifiedRate && waiting != .noItemToPlay
        if playing != isPlaying {
            isPlaying = playing
            if !playing { savePosition() }
            nowPlaying.updateTime()
        }
    }

    /// The first picture of the item is drawn. It stays so until another item loads (`start`,
    /// `stream`), so the video moving to the mini player and back doesn't bring the thumbnail back.
    private func readyForDisplayChanged(_ ready: Bool) {
        // Listening there's no picture: the thumbnail stays.
        if ready, !hasFirstFrame, !isListening, player.currentItem != nil { hasFirstFrame = true }
    }

    private func timeChanged(_ time: CMTime) {
        // Should the layer's change go unseen, the picture playing still counts.
        if !hasFirstFrame, !isListening, isPlaying, !isBuffering, player.currentItem != nil, videoView.playerLayer.isReadyForDisplay {
            hasFirstFrame = true
        }
        guard currentId != nil, pendingSeek == nil else { return }
        let seconds = time.seconds
        if seconds.isFinite { position = max(seconds, 0) }
        if let item = player.currentItem {
            let itemDuration = item.duration.seconds
            if itemDuration.isFinite, itemDuration > 0 { duration = listenLength ?? itemDuration }
            if let range = item.loadedTimeRanges.last?.timeRangeValue {
                buffered = (range.start + range.duration).seconds
            }
        }
        // Listening, the sound's file runs on past the video's end in silence: the end is here.
        if let listenLength, !ended, isPlaying, position >= listenLength - 0.25 {
            player.pause()
            reachedEnd()
        }
    }

    /// The video's length as known before listening: the player's, else the listing's.
    private func knownLength(_ id: String) -> Double? {
        if duration > 0 { return duration }
        let listed = Double(repository.item(id)?.durationMs ?? 0) / 1000
        return listed > 0 ? listed : nil
    }

    private func reachedEnd() {
        guard let currentId else { return }
        position = duration
        markWatched(currentId)
        // What you queued plays on; the rest of the list only with autoplay.
        if let next = order.nextAtEnd(current: currentId, autoplay: repository.prefs.autoplay) {
            start(next)
        } else {
            ended = true
            savePosition()
            nowPlaying.updateTime()
        }
    }

    private func failed(_ error: Error?) {
        guard let currentId, let item = repository.item(currentId) else { return }
        let message = error?.localizedDescription ?? tr("Unknown error")
        log.warning("Playback of \(currentId, privacy: .public) failed: \(message, privacy: .public)")
        // YouTube's stream URLs stop working after a few hours: look it up again where it stopped
        // (not from the cache, whose copy is the one that stopped).
        if isStreaming, recoveredStream != currentId {
            recoveredStream = currentId
            stream(item, from: position, fresh: true)
            return
        }
        if isStreaming { repository.streams.forget(currentId) }
        clearItem()
        self.error = isStreaming ? tr("Couldn't stream this video. %@", message) : tr("Couldn't play this video. %@", message)
    }

    // MARK: - Every 2 seconds: position, time watched, watched at 90%

    private func tick() {
        let now = Date.now
        let elapsed = lastTick.map { min(now.timeIntervalSince($0), 5) } ?? 0
        lastTick = now
        guard let currentId, duration > 0 else { return }
        log.debug("\(currentId, privacy: .public) at \(self.position, format: .fixed(precision: 1)) of \(self.duration, format: .fixed(precision: 1)) s, playing \(self.isPlaying), streaming \(self.isStreaming)")
        if isPlaying, !isBuffering, elapsed > 0 { countWatchTime(currentId, seconds: elapsed) }
        if isPlaying { savePosition() }
        if position >= duration * 0.9 || ended { markWatched(currentId) }
    }

    /// Wall-clock time actually spent watching, per channel, for "Your week".
    private func countWatchTime(_ id: String, seconds: Double) {
        guard let channelId = repository.item(id)?.video.channelId, !channelId.isEmpty else { return }
        let total = (watchedSeconds[channelId] ?? 0) + seconds
        let whole = Int(total)
        watchedSeconds[channelId] = total - Double(whole)
        if whole > 0 { repository.stats.addSeconds(channelId, whole) }
    }

    private func markWatched(_ id: String) {
        guard !markedWatched.contains(id) else { return }
        markedWatched.insert(id)
        if repository.item(id)?.watched == false { repository.setWatched(id, true) }
    }

    private func savePosition() {
        guard let currentId, duration > 0 else { return }
        repository.savePosition(currentId, positionMs: Int(position * 1000), durationMs: Int(duration * 1000))
    }

    // MARK: - Picture in Picture

    func pictureInPictureChanged(_ active: Bool) {
        isPictureInPictureActive = active
    }

    func restoreFromPictureInPicture() {
        onExpand?()
    }
}
