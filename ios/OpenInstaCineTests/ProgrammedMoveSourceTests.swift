import Foundation
import Insta360Apple
import Insta360Protocol
import struct OpenCineCore.MonotonicInstant
import OpenCineMotion
import XCTest

@testable import OpenInstaCine

/// The actual app's source adapter, using live LunaCameraSession fixtures and exact wire requests.
@MainActor final class ProgrammedMoveSourceTests: XCTestCase {
    private final class Wire {
        var sent: [LunaRequest] = []
        var onSend: ((LunaRequest) -> Void)?
        @MainActor func session() -> LunaCameraSession {
            let session = LunaCameraSession(send: { [self] request in
                sent.append(request)
                onSend?(request)
                return Data()
            },
                functionMode: { LunaFunctionMode.normalVideo.rawValue }, readSettings: {}, readCapture: {})
            session.linkChanged(.streaming, serial: "LUNA-PROGRAM-TEST")
            return session
        }
    }

    func testLivePhoneTargetsSteerTheStickThroughAMissedReadingAndReleaseOnStop() async throws {
        let wire = Wire(); let facade = self.facade(wire.session())
        var time = MonotonicInstant(.seconds(1))
        let stream = try XCTUnwrap(LunaTeachStream(facade, now: { time }))
        let origin = GimbalWaypoint(yawDeg: 0, pitchDeg: 0, zoom: 1)
        stream.pose = .init(origin, origin: .cameraReported, at: time)
        stream.begin(1, live: true)
        let (signals, sender) = AsyncStream.makeStream(of: LunaRequest.self)
        wire.onSend = { sender.yield($0) }
        var sent = signals.makeAsyncIterator()
        let first = GimbalWaypoint(yawDeg: 3, pitchDeg: 4, zoom: 1)
        guard stream.send(first, token: 1, rejected: { XCTFail() }) else { return XCTFail("No MOVE") }
        let stick = await sent.next()
        XCTAssertEqual(stick, try LunaProtocol.gimbalMove(upDown: 25, leftRight: 16))

        // One missed GET_ANGLE. The last reading is still fresh, so keep following the pan.
        time = MonotonicInstant(.milliseconds(1200))
        let next = GimbalWaypoint(yawDeg: 5, pitchDeg: 4, zoom: 1)
        guard stream.send(next, token: 1, rejected: { XCTFail() }) else { return XCTFail("Stopped early") }
        let moving = await sent.next()
        XCTAssertEqual(moving, try LunaProtocol.gimbalMove(upDown: 25, leftRight: 40))
        time = MonotonicInstant(.milliseconds(1301))
        XCTAssertFalse(stream.send(next, token: 1) { XCTFail() })
        stream.end(1)
        let rest = await sent.next()
        XCTAssertEqual(rest, try LunaProtocol.gimbalReleaseRequest())
    }

    func testTeachUsesFreshHandleAnglesAndRetiresTheStreamOnStopOrReentry() async throws {
        let wire = Wire(); let session = wire.session(); let facade = self.facade(session)
        let now = MonotonicInstant(.seconds(1))
        let stream = try XCTUnwrap(LunaTeachStream(facade, now: { now }))
        let pose = GimbalWaypoint(yawDeg: 190, pitchDeg: 5, zoom: 1)
        stream.begin(1, live: false)
        stream.pose = .init(pose, origin: .cameraReported, at: .init(.milliseconds(699)))
        XCTAssertFalse(stream.send(pose, token: 1) { XCTFail() })
        stream.pose = .init(pose, origin: .cameraReported, at: now)
        XCTAssertFalse(stream.send(.init(yawDeg: 190, pitchDeg: 5, zoom: 2), token: 1) { XCTFail() })
        let (signals, sender) = AsyncStream.makeStream(of: LunaRequest.self)
        wire.onSend = { sender.yield($0) }
        guard stream.send(pose, token: 1, rejected: { XCTFail() }) else { return XCTFail("No target") }
        var sent = signals.makeAsyncIterator()
        let command = await sent.next()
        XCTAssertEqual(command, try LunaProtocol.gimbalSetAngle(pitch: 5, yaw: -170))
        stream.end(1)
        XCTAssertFalse(stream.send(pose, token: 1) { XCTFail() })
        stream.begin(2, live: false)
        session.linkChanged(.idle, serial: nil)
        session.linkChanged(.streaming, serial: "LUNA-PROGRAM-TEST")
        XCTAssertNil(stream.feedback)
        XCTAssertFalse(stream.send(pose, token: 2) { XCTFail() })
        XCTAssertEqual(wire.sent, [try LunaProtocol.gimbalSetAngle(pitch: 5, yaw: -170)])
    }

    private func facade(_ source: LunaCameraSession) -> CameraSession {
        let session = CameraSession(backend: AppModel.makeBackend(), borrowing: HevcDecoder())
        session.lunaSessionOverride = source
        session.phase = .live
        return session
    }

    func testCapturedSourceNeverLooksUpAReplacementCamera() async throws {
        let firstWire = Wire(); let first = firstWire.session(); let facade = self.facade(first)
        let source = try XCTUnwrap(facade.programmedMoveSource())
        XCTAssertTrue(source.isCurrent())
        let secondWire = Wire(); let second = secondWire.session()
        facade.lunaSessionOverride = second
        XCTAssertFalse(source.isCurrent())
        let target = try XCTUnwrap(source.motion.capabilities.target(.init(yawDeg: 190, pitchDeg: 5, zoom: 1)))
        // Even a direct call cannot bypass the captured source's identity/epoch admission.
        let accepted = await source.motion.move(to: target, over: nil)
        XCTAssertFalse(accepted)
        XCTAssertTrue(firstWire.sent.isEmpty)
        XCTAssertTrue(secondWire.sent.isEmpty)
        let next = try XCTUnwrap(facade.programmedMoveSource())
        let nextAccepted = await next.motion.move(to: target, over: nil)
        XCTAssertTrue(nextAccepted)
        XCTAssertEqual(secondWire.sent, [try LunaProtocol.gimbalSetAngle(pitch: 5, yaw: -170)])
        facade.cancelProgrammedMove()
    }

    func testSameSessionReentryRetiresTheCapturedEpoch() async throws {
        let wire = Wire(); let session = wire.session(); let facade = self.facade(session)
        let source = try XCTUnwrap(facade.programmedMoveSource())
        let target = try XCTUnwrap(source.motion.capabilities.target(.init(yawDeg: 10, pitchDeg: 5, zoom: 1)))
        session.linkChanged(.idle, serial: nil)
        session.linkChanged(.streaming, serial: "LUNA-PROGRAM-TEST")
        XCTAssertFalse(source.isCurrent())
        let oldAccepted = await source.motion.move(to: target, over: nil)
        XCTAssertFalse(oldAccepted)
        XCTAssertTrue(wire.sent.isEmpty)
        let next = try XCTUnwrap(facade.programmedMoveSource())
        XCTAssertTrue(next.isCurrent())
        let nextAccepted = await next.motion.move(to: target, over: nil)
        XCTAssertTrue(nextAccepted)
        XCTAssertEqual(wire.sent, [try LunaProtocol.gimbalSetAngle(pitch: 5, yaw: 10)])
        facade.cancelProgrammedMove()
    }

    func testGenerationAndBackgroundRetireWithoutAutomaticallyStarting() throws {
        let wire = Wire(); let session = wire.session(); let facade = self.facade(session)
        let source = try XCTUnwrap(facade.programmedMoveSource())
        facade.connectGeneration += 1
        XCTAssertFalse(source.isCurrent())
        let next = try XCTUnwrap(facade.programmedMoveSource())
        facade.noteSceneBecameInactive()
        XCTAssertFalse(next.isCurrent())
        facade.phase = .idle
        facade.noteSceneBecameActive()
        XCTAssertFalse(facade.gimbalMoveRunning)
        XCTAssertTrue(wire.sent.isEmpty)
    }
}
