import Foundation
import OpenCineCameraControls
import struct OpenCineCore.MonotonicInstant
import struct OpenCineCore.ObservedValue
import OpenCineMotion
import OpenInstaViewCore

/// The shared gimbal sheet, motion control panel and button, on this app's model and palette.
typealias LiveGimbalButton = OpenCineCameraControls.LiveGimbalButton<AppModel, LiveDesign>
typealias LiveGimbalOverlay = OpenCineCameraControls.LiveGimbalOverlay<AppModel, LiveDesign>
typealias LiveGimbalSheetHost = OpenCineCameraControls.LiveGimbalSheetHost<AppModel>

/// The shared gimbal sheet and motion control panel driving this app's camera session.
extension AppModel: GimbalPanelHost {
    var cameraLabelProfile: CameraLabelProfile { session.profile }
    var assistMirrorsHorizontally: Bool { assist.mirrorsHorizontally }
    var connectedCameraID: UUID? { session.connectedCamera?.id }
    var connectionPhaseLabel: String { session.phase.label }
    var gimbalProgram: GimbalProgram { session.gimbalProgram }
    var overlayGimbalWaypoint: GimbalWaypoint? { session.overlayGimbalWaypoint }
    var waypointOverlayHFovDeg: Double { GimbalWaypointOverlay.wideHFovDeg }
    var gimbalPoseInvertPan: Bool { session.gimbalPoseInvertPan }
    var programmedZoomUnavailableReason: String? { session.programmedZoomUnavailableReason }
    var canSetGimbalConfiguration: Bool { session.canSetGimbalConfiguration }
    var canRunProgrammedMove: Bool { session.canRunProgrammedMove }
    var gimbalMoveRunning: Bool { session.gimbalMoveRunning }
    var gimbalMovePaused: Bool { session.gimbalMovePaused }
    var gimbalMoveCanPause: Bool { session.gimbalMoveCanPause }
    var gimbalStartCountdown: Int? { session.gimbalStartCountdown }
    var gimbalMode: GimbalMode { session.gimbalMode }
    var gimbalSpeed: GimbalSpeed { session.gimbalSpeed }
    func setGimbalSpeed(_ speed: GimbalSpeed) { session.setGimbalSpeed(speed) }
    func setGimbalWaypoint(_ slot: GimbalWaypointSlot) { session.setGimbalWaypoint(slot) }
    func clearGimbalWaypoint(_ slot: GimbalWaypointSlot) { session.clearGimbalWaypoint(slot) }
    func setGimbalLegDuration(ab: TimeInterval?, bc: TimeInterval?) {
        session.setGimbalLegDuration(ab: ab, bc: bc)
    }
    func setGimbalSmoothness(_ value: Double) { session.setGimbalSmoothness(value) }
    func setGimbalLoop(_ enabled: Bool) { session.setGimbalLoop(enabled) }
    func runProgrammedMove() { session.runProgrammedMove() }
    func pauseOrResumeProgrammedMove() { session.pauseOrResumeProgrammedMove() }
    func restartProgrammedMove() { session.restartProgrammedMove() }
    func clearGimbalProgram() { session.clearGimbalProgram() }
}

extension AppModel: TeachRepeatHost {
    var teachController: TeachRepeatController? {
        session.hasGimbal && !session.multiviewMember ? session.teachRepeat : nil
    }
    var motionCapabilities: MotionCapabilities? { session.motion.capabilities }
    var teachSessionID: ObjectIdentifier? { session.teachStream.map(ObjectIdentifier.init) }
    var teachZoomLimit: Double? { nil }
    var motionSubjectTracking: Bool { session.isTrackingActive }
    func stopMotionSubjectTracking() { session.cancelSubjectTracking() }
    var teachFeedback: GimbalWaypoint? {
        guard gamepadCanDrive, !headTrackingEnabled, session.canSetGimbalConfiguration,
            !session.isFeedWarming, !session.isLiveVideoStale, !session.isTrackingActive,
            !session.gimbalStick.isHeld, !session.gimbalMoveRunning,
            session.gimbalAim == nil, !session.isSteeringHead
        else { return nil }
        return session.teachStream?.feedback
    }

    func beginTeachTargets(zoom: Bool) -> UInt64? {
        guard !zoom, teachFeedback != nil, let stream = session.teachStream else { return nil }
        session.gimbalAimGeneration &+= 1
        stream.begin(session.gimbalAimGeneration)
        return session.gimbalAimGeneration
    }

    func sendTeachTarget(_ target: GimbalWaypoint, zoom: Double?, token: UInt64) -> Bool {
        guard zoom == nil, teachFeedback != nil, let stream = session.teachStream else { return false }
        return stream.send(target, token: token) { [weak session] in session?.teachRepeat.cancel() }
    }

    func endTeachTargets(token: UInt64) {
        session.teachStream?.end(token)
    }
}

/// GET_ANGLE and SET_ANGLE share the captured connection and epoch. As with the A/B/C
/// player, each target replaces the previous one. Luna cannot take a duration or zoom.
@MainActor final class LunaTeachStream {
    let source: MotionProgramSession.Source
    private let now: () -> MonotonicInstant
    var pose: ObservedValue<GimbalWaypoint> = .unknown
    var feedback: GimbalWaypoint? {
        guard source.isCurrent() else { return nil }
        return source.motion.capabilities.feedback(pose, at: now())
    }
    var sending: Bool { token != nil }
    private var token: UInt64?
    private var sequence = 0
    private var accepted = 0
    private var pending: [Int: Task<Void, Never>] = [:]

    init(_ source: MotionProgramSession.Source, now: @escaping () -> MonotonicInstant = MonotonicInstant.now) {
        self.source = source
        self.now = now
    }

    func begin(_ token: UInt64) { self.token = token }

    func send(_ pose: GimbalWaypoint, token: UInt64, rejected: @escaping @MainActor () -> Void) -> Bool {
        guard self.token == token, feedback != nil, pose.zoom == 1,
            let target = source.motion.capabilities.target(pose) else { return false }
        sequence += 1
        let id = sequence
        // Do not block a moving target on a missing reply. Only a newer accepted SET
        // can supersede an earlier failure.
        pending[id] = Task { [weak self] in
            guard let self, self.token == token, !Task.isCancelled else { return }
            defer { pending[id] = nil }
            guard feedback != nil else { rejected(); return }
            let sent = await source.motion.move(to: target, over: nil)
            guard self.token == token, !Task.isCancelled else { return }
            if sent { accepted = max(accepted, id) }
            else if accepted < id { rejected() }
        }
        return true
    }

    func end(_ token: UInt64) {
        guard self.token == token else { return }
        self.token = nil
        for task in pending.values { task.cancel() }
        pending.removeAll()
    }
}
