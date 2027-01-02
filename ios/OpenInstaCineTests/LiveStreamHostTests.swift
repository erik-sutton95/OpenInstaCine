import OpenCineCore
import OpenCineHostedTestSupport
import OpenCineStreaming
import XCTest

@testable import OpenInstaCine

/// Live streaming's host values: no route without this phone's own live picture, the preview
/// feed's shape, and only the app's root model streams. SIMULATED session (no camera).
@MainActor
final class LiveStreamHostTests: XCTestCase {
    func testNoLivePictureMeansNoRouteAndNoSource() {
        let session = CameraSession(backend: AppModel.makeBackend(), borrowing: HevcDecoder())
        let model = AppModel(session: session)
        XCTAssertNil(model.liveStreamRoute, "Go live says to connect a camera")
        XCTAssertNil(model.liveStreamSource)
        session.phase = .live
        XCTAssertNil(model.liveStreamSource, "A control handshake alone cannot start a live stream")
        XCTAssertNil(model.liveStreamRoute, "A live phase without a connected camera has no route")
    }

    func testOnlyANewDecodedAndPresentedPictureEnablesTheSource() async {
        let decoder = HevcDecoder()
        let session = CameraSession(backend: AppModel.makeBackend(), borrowing: decoder)
        let model = AppModel(session: session)
        session.phase = .live
        let image = ScopeTestBuffers.makeEdgeBuffer()
        XCTAssertTrue(decoder.enqueueDecodedFrame(image, isNewSourceFrame: false))
        session.watchFeed()
        XCTAssertNil(model.liveStreamSource)
        decoder.handleDecodedFrame(image)
        let decoded = await HostedCondition.wait { decoder.lastSourceFrameAt != nil }
        XCTAssertTrue(decoded)
        XCTAssertTrue(decoder.enqueueDecodedFrame(image))
        session.watchFeed()
        XCTAssertEqual(model.liveStreamSource?.width, 1280)
        session.phase = .openingDatalink
        session.phase = .live
        session.watchFeed()
        XCTAssertNil(model.liveStreamSource, "A retained picture belongs to the previous connection")
    }

    func testATilesBorrowedModelNeverStreams() {
        let session = CameraSession(backend: AppModel.makeBackend(), borrowing: HevcDecoder())
        XCTAssertNil(AppModel(session: session).liveStream)
    }
}
