import Foundation

/// The control connection mounts the renderer. Only a new source and a new presentation
/// from this connection can establish a picture. Wall dates identify events, never deadlines.
struct LunaPictureProbe {
    enum State { case controlReady, startingVideo, pictureReady }
    private(set) var state = State.controlReady
    private var generation: Int?
    private var source: Date?
    private var presentation: Date?
    private var lastPicture: TimeInterval?

    mutating func start(generation: Int, now: TimeInterval, source: Date?, presentation: Date?) {
        self.generation = generation
        self.source = source
        self.presentation = presentation
        lastPicture = now
        state = .startingVideo
    }

    mutating func observe(generation: Int, now: TimeInterval, source: Date?, presentation: Date?) {
        guard generation == self.generation, let source, let presentation,
            source != self.source, presentation != self.presentation else { return }
        self.source = source
        self.presentation = presentation
        lastPicture = now
        state = .pictureReady
    }

    func silence(at now: TimeInterval) -> TimeInterval? {
        lastPicture.map { max(0, now - $0) }
    }
}
