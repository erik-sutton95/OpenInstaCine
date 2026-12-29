import Foundation
import Insta360Apple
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
        stream.begin(session.gimbalAimGeneration, live: session.teachRepeat.steering || session.teachRepeat.teaching)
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

/// Live phone targets steer the stick like head tracking. Only replay streams SET_ANGLE.
@MainActor final class LunaTeachStream {
    private weak var camera: CameraSession?
    private let connection: @MainActor () -> LunaCameraSession?
    private let motion: LunaMotionService
    private let now: () -> MonotonicInstant
    var isCurrent: Bool { camera?.gimbalControlSceneActive == true && connection() != nil }
    var pose: ObservedValue<GimbalWaypoint> = .unknown
    var receivedAt: MonotonicInstant?
    var feedback: GimbalWaypoint? {
        guard isCurrent else { return nil }
        return motion.capabilities.feedback(pose, at: now())
    }
    var sending: Bool { token != nil }
    private var token: UInt64?
    private var steering: LunaHeadTrackSteering?
    private var previous: (target: GimbalWaypoint, time: TimeInterval)?
    private var sequence = 0
    private var accepted = 0
    private var pending: [Int: Task<Void, Never>] = [:]

    init?(_ camera: CameraSession, now: @escaping () -> MonotonicInstant = MonotonicInstant.now) {
        guard let connection = camera.gimbalConnection() else { return nil }
        self.camera = camera
        self.connection = connection
        motion = LunaMotionService(session: connection)
        self.now = now
    }

    func begin(_ token: UInt64, live: Bool) {
        self.token = token
        previous = nil
        steering = live ? LunaHeadTrackSteering(now: now().sinceReference / .seconds(1)) : nil
    }

    private func apply(_ target: MotionTarget) async -> Bool {
        guard let measured = feedback, let readAt = pose.observedAt else { return false }
        guard var steering else { return await motion.move(to: target, over: nil) }

        let time = now().sinceReference / .seconds(1)
        let goal = target.pose
        var reference = OpenInstaViewCore.HeadTrack.Reference(yaw: goal.yawDeg, pitch: goal.pitchDeg)
        // Feed forward the rate of the shared, slew-limited target, never raw phone motion.
        if let previous, time > previous.time {
            reference.yawRate = (goal.yawDeg - previous.target.yawDeg) / (time - previous.time)
            reference.pitchRate = (goal.pitchDeg - previous.target.pitchDeg) / (time - previous.time)
        }
        previous = (goal, time)
        let tuning = LunaHeadTrackSteering.Tuning()
        let step = steering.step(
            yaw: measured.yawDeg, pitch: measured.pitchDeg,
            readAt: (receivedAt ?? readAt).sinceReference / .seconds(1),
            toward: reference, now: time, tuning: tuning)
        // The correction must also stay within the phone controller's 45 degrees/s.
        let rate = hypot(Double(step.pan) * tuning.panDegPerSec, Double(step.tilt) * tuning.tiltDegPerSec)
        let scale = 45 / max(45, rate)
        let pan = Int32(Double(step.pan) * scale), tilt = Int32(Double(step.tilt) * scale)
        steering.sent(pan: pan, tilt: tilt, now: time, tuning: tuning)
        self.steering = steering
        return await motion.steer(pan: pan, tilt: tilt)
    }

    func send(_ pose: GimbalWaypoint, token: UInt64, rejected: @escaping @MainActor () -> Void) -> Bool {
        guard self.token == token, feedback != nil, pose.zoom == 1,
            let target = motion.capabilities.target(pose) else { return false }
        sequence += 1
        let id = sequence
        // Do not block a moving target on a missing reply. Only a newer accepted command
        // can supersede an earlier failure.
        pending[id] = Task { [weak self] in
            guard let self, self.token == token, !Task.isCancelled else { return }
            defer { pending[id] = nil }
            let sent = await apply(target)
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
        guard steering != nil else { return }
        steering = nil
        // Cancellation must still send rest, even on backgrounding. A later owner wins.
        Task { @MainActor [weak self] in
            guard let self, self.token == nil, let camera, !camera.gimbalStick.isHeld,
                camera.gimbalAim == nil, !camera.gimbalMoveRunning else { return }
            await motion.release()
        }
    }
}
