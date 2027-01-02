import Foundation
import Insta360Apple
import Insta360Protocol
import Testing

@testable import InstaFeedRecovery

@MainActor
struct LunaFeedWatchdogTests {
    /// Real Luna session and admission with a simulated camera at the wire boundary.
    @MainActor private final class Monitor {
        let watchdog = LunaFeedWatchdog()
        let start = Date(timeIntervalSinceReferenceDate: 100)
        var generation = 1
        var expected = true
        var recording = false
        var pending = false
        var silence: TimeInterval? = 600
        var pictureSilence: TimeInterval?
        var fresh = false
        var sent: [LunaRequest] = []
        var beforeSend: (() -> Void)?
        var afterSend: (() -> Void)?
        lazy var session: LunaCameraSession = {
            let session = LunaCameraSession(
                send: { _ in Issue.record("Unadmitted restart"); return Data() },
                functionMode: { LunaFunctionMode.normalVideo.rawValue },
                readSettings: {}, readCapture: {},
                sendAdmitted: { [unowned self] build, admission, dispatched in
                    beforeSend?()
                    try admission.requireCurrent()
                    sent.append(try build())
                    dispatched()
                    afterSend?()
                    return Data()
                })
            session.linkChanged(.streaming, serial: "SIMULATED")
            return session
        }()

        func tick(_ seconds: TimeInterval) -> LunaFeedStall.Action {
            watchdog.tick(now: seconds, hasFreshPicture: { [unowned self] in $0 == start && fresh }) { [unowned self] in
                guard expected else { return nil }
                return .init(generation: generation, session: session, videoSilence: silence,
                    recording: recording, recordPending: pending, pictureSilence: pictureSilence)
            }
        }
    }

    @Test func startupWithoutAnyUnitIsBoundedAndAnUncoveredMonitorStartsOver() async {
        let monitor = Monitor()
        monitor.silence = nil
        #expect(monitor.tick(100) == .none)
        #expect(monitor.tick(103) == .requestKeyframe)
        #expect(monitor.tick(107) == .restartLive)
        await monitor.watchdog.restart?.value
        #expect(monitor.sent.last == LunaProtocol.startLiveRequest)
        #expect(monitor.tick(131) == .escalate)
        monitor.expected = false
        #expect(monitor.tick(132) == .none)
        monitor.expected = true
        #expect(monitor.tick(300) == .none)
    }

    @Test func flowingPacketsCannotHideAFrozenMonitorOrInterruptATake() async {
        let monitor = Monitor()
        monitor.silence = 0.1
        monitor.pictureSilence = 7
        monitor.pending = true
        #expect(monitor.tick(7) == .none)
        monitor.pending = false
        #expect(monitor.tick(8) == .restartLive)
        monitor.pictureSilence = 0
        await monitor.watchdog.restart?.value
        #expect(monitor.sent.isEmpty)
        monitor.pictureSilence = 31
        #expect(monitor.tick(39) == .escalate)
    }

    @Test func pictureProofRequiresBothClocksToAdvanceInTheCurrentGeneration() {
        var probe = LunaPictureProbe()
        let old = Date(timeIntervalSinceReferenceDate: 3)
        let next = old.addingTimeInterval(1)
        #expect(probe.state == .controlReady)
        probe.start(generation: 2, now: 100, source: old, presentation: old)
        probe.observe(generation: 1, now: 101, source: next, presentation: next)
        probe.observe(generation: 2, now: 102, source: old, presentation: next)
        probe.observe(generation: 2, now: 103, source: next, presentation: old)
        #expect(probe.state == .startingVideo)
        #expect(probe.silence(at: 104) == 4)
        probe.observe(generation: 2, now: 105, source: next, presentation: next)
        #expect(probe.state == .pictureReady)
        probe.observe(generation: 2, now: 110, source: next, presentation: old)
        #expect(probe.silence(at: 111) == 6)
        probe.start(generation: 3, now: 115, source: next, presentation: next)
        #expect(probe.state == .startingVideo)
        #expect(probe.silence(at: 116) == 1)
    }

    @Test(arguments: [false, true])
    func foregroundProtectsRecordingAndPendingOperations(pending: Bool) async {
        let monitor = Monitor()
        monitor.pending = pending
        monitor.recording = !pending
        monitor.watchdog.resume(at: monitor.start, now: 0)
        for seconds in [3.0, 6, 7, 29, 30] {
            #expect(monitor.tick(seconds) == .requestKeyframe)
        }
        #expect(monitor.sent.isEmpty)
        #expect(monitor.tick(31) == .restartLive)
        await monitor.watchdog.restart?.value
        #expect(monitor.sent.count == 3)
    }

    @Test func freshVideoDuringRecordingCannotTurnAHiddenPictureIntoAStall() {
        let monitor = Monitor()
        monitor.recording = true
        monitor.silence = 0.1
        monitor.watchdog.resume(at: monitor.start, now: 0)
        #expect(monitor.tick(61) == .none)
        #expect(monitor.sent.isEmpty)
    }

    @Test func foregroundProofEndsTheProbeAndMissingVideoStillRecovers() async throws {
        let monitor = Monitor()
        monitor.watchdog.resume(at: monitor.start, now: 0)
        monitor.fresh = true
        monitor.silence = 0.1
        #expect(monitor.tick(1) == .none)
        monitor.fresh = false
        #expect(monitor.tick(35) == .none)

        monitor.silence = nil
        monitor.watchdog.resume(at: monitor.start, now: 40)
        #expect(monitor.tick(43) == .requestKeyframe)
        #expect(monitor.tick(47) == .restartLive)
        #expect(monitor.tick(56) == .none)
        await monitor.watchdog.restart?.value
        let shooting = try LunaProtocol.setAccessCameraFileState(LunaProtocol.shootingViewAccessState)
        #expect(monitor.sent == [LunaProtocol.stopLiveRequest, shooting, LunaProtocol.startLiveRequest])
        #expect(monitor.tick(57) == .restartLive)
        await monitor.watchdog.restart?.value
        #expect(monitor.tick(65) == .escalate)
        #expect(monitor.tick(66) == .none)
    }

    @Test func unavailablePresentationRetiresTheProbeAndQueuedRestart() async throws {
        let monitor = Monitor()
        monitor.watchdog.resume(at: monitor.start, now: 0)
        #expect(monitor.tick(7) == .restartLive)
        let task = try #require(monitor.watchdog.restart)
        monitor.expected = false
        #expect(monitor.tick(60) == .none)
        monitor.expected = true
        await task.value
        #expect(monitor.sent.isEmpty)
        monitor.silence = 0
        #expect(monitor.tick(70) == .none)
    }

    @Test func recordingAtDispatchPreventsTheQueuedStop() async {
        let monitor = Monitor()
        monitor.silence = 7
        monitor.beforeSend = { [unowned monitor] in monitor.pending = true }
        #expect(monitor.tick(7) == .restartLive)
        await monitor.watchdog.restart?.value
        #expect(monitor.sent.isEmpty)
        #expect(monitor.tick(9) == .requestKeyframe)
    }

    @Test func aPictureReturningBeforeTheStopCancelsTheRepair() async {
        let monitor = Monitor()
        monitor.watchdog.resume(at: monitor.start, now: 0)
        #expect(monitor.tick(7) == .restartLive)
        monitor.fresh = true
        monitor.silence = 0.1
        await monitor.watchdog.restart?.value
        #expect(monitor.sent.isEmpty)
    }

    @Test func aRetiredRestartCannotFinishItsReplacement() async throws {
        let monitor = Monitor()
        monitor.silence = 7
        var changes: [Bool] = []
        monitor.watchdog.onRestartChange = { changes.append($0) }
        #expect(monitor.tick(7) == .restartLive)
        let retired = try #require(monitor.watchdog.restart)
        monitor.generation += 1
        monitor.watchdog.reset()
        #expect(monitor.tick(8) == .restartLive)
        let replacement = try #require(monitor.watchdog.restart)
        await retired.value
        await replacement.value
        #expect(monitor.sent.count == 3)
        #expect(changes == [true, false, true, false])
    }

    @Test func theRecordingCeilingRetiresAStuckRestartBeforeRecovery() async throws {
        let monitor = Monitor()
        monitor.recording = true
        monitor.watchdog.resume(at: monitor.start, now: 0)
        #expect(monitor.tick(31) == .restartLive)
        let flight = try #require(monitor.watchdog.restart)
        #expect(monitor.tick(60) == .none)
        #expect(monitor.tick(61) == .escalate)
        #expect(flight.isCancelled)
        await flight.value
        #expect(monitor.sent.isEmpty)
    }

    @Test func replacementOrCoverAfterStopCannotReceiveLaterCommands() async {
        for change in 0...2 {
            let monitor = Monitor()
            monitor.silence = 7
            monitor.afterSend = { [unowned monitor] in
                switch change {
                case 0: monitor.generation += 1
                case 1: monitor.expected = false
                default: monitor.session.linkChanged(.streaming, serial: "SIMULATED")
                }
            }
            #expect(monitor.tick(7) == .restartLive)
            await monitor.watchdog.restart?.value
            #expect(monitor.sent == [LunaProtocol.stopLiveRequest])
        }
    }
}
