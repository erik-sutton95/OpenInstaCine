import OpenCineCameraVocabulary
import OpenCineMedia

/// Applied Auto telemetry can be present even when the typed setting just says Auto.
public enum LunaMonitorReadout {
    public static func appliedISO(_ raw: UInt64) -> Int? {
        guard raw > 0, let iso = Int32(exactly: raw) else { return nil }
        return Int(iso)
    }

    public static func shutterDenominator(seconds: Double) -> Int? {
        guard let duration = HostShutterAngle.readback(seconds: seconds) else { return nil }
        let speed = (1 / duration.doubleValue).rounded()
        guard speed.isFinite, speed > 0, let denominator = Int32(exactly: speed) else { return nil }
        return Int(denominator)
    }

    /// Option 73 describes the phone feed. Older bodies omit it, so only then use the preference.
    public static func previewColor(
        recording: ColorMode?, colorRecovery: Bool?, fallbackFlat: Bool, photo: Bool = false
    ) -> ColorMode {
        guard !photo, recording == .iLog else { return .normal }
        return (colorRecovery.map { !$0 } ?? fallbackFlat) ? .iLog : .normal
    }
}
