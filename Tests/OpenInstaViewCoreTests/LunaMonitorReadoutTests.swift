import OpenInstaViewCore
import Testing

struct LunaMonitorReadoutTests {
    @Test func appliedTelemetryMustFitTheTypedCameraDomain() {
        #expect(LunaMonitorReadout.appliedISO(800) == 800)
        for value in [UInt64(0), UInt64(Int32.max) + 1, UInt64.max] {
            #expect(LunaMonitorReadout.appliedISO(value) == nil)
        }
        #expect(LunaMonitorReadout.shutterDenominator(seconds: 1 / 120) == 120)
        #expect(LunaMonitorReadout.shutterDenominator(seconds: 0.01667) == 60)
        for seconds in [Double.nan, .infinity, -.infinity, .leastNonzeroMagnitude, 1e-20, -1, 0, .greatestFiniteMagnitude] {
            #expect(LunaMonitorReadout.shutterDenominator(seconds: seconds) == nil)
        }
    }

    @Test(arguments: [true, false])
    func cameraEvidenceWinsOverTheFallback(flat: Bool) {
        for recovery in [true, false, nil] as [Bool?] {
            let mode = LunaMonitorReadout.previewColor(recording: .iLog, colorRecovery: recovery, fallbackFlat: flat)
            #expect(mode == ((recovery ?? !flat) ? .normal : .iLog))
            #expect(LunaMonitorReadout.previewColor(recording: .normal, colorRecovery: recovery, fallbackFlat: flat) == .normal)
            #expect(LunaMonitorReadout.previewColor(recording: .iLog, colorRecovery: recovery, fallbackFlat: flat, photo: true) == .normal)
        }
    }
}
