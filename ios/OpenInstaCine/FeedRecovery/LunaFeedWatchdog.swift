import Foundation
import Insta360Apple
import Insta360Protocol

/// The monitor's one stall ladder. A foreground return changes what counts as a
/// missing picture, never the ladder's recording protection or restart budget.
@MainActor
final class LunaFeedWatchdog {
    struct Input {
        let generation: Int
        let session: LunaCameraSession
        let videoSilence: TimeInterval?
        let recording: Bool
        let recordPending: Bool

        var pictureSilence: TimeInterval?
        var protectingTake: Bool { recording || recordPending }
        var silence: TimeInterval? {
            // A display-only stall never interrupts a take while packets are flowing.
            if protectingTake, let videoSilence { return videoSilence }
            return [videoSilence, pictureSilence].compactMap { $0 }.max()
        }
    }

    private var stall = LunaFeedStall()
    private var waitingSince: TimeInterval?
    private var foreground: (date: Date, uptime: TimeInterval)?
    private var restartID: UUID?
    private(set) var restart: Task<Void, Never>?
    var onRestartChange: ((Bool) -> Void)?
    var restarts: Int { stall.restarts }

    func reset() {
        cancelRestart()
        stall = LunaFeedStall()
        foreground = nil
        waitingSince = nil
    }

    func resume(at date: Date, now: TimeInterval) {
        reset()
        foreground = (date, now)
    }

    /// The host returns nil whenever it no longer owns an expected live presentation.
    func tick(
        now: TimeInterval, hasFreshPicture: @escaping @MainActor (Date) -> Bool,
        observe: @escaping @MainActor () -> Input?
    ) -> LunaFeedStall.Action {
        guard let input = observe() else {
            reset()
            return .none
        }
        let silence: TimeInterval
        if let foreground {
            if hasFreshPicture(foreground.date) {
                self.foreground = nil
                silence = 0
            } else {
                // Suspended time is not evidence of a lost feed. During a take, arriving
                // video also rules out a disruptive repair for a display-only stall.
                let elapsed = now - foreground.uptime
                silence = input.protectingTake ? min(elapsed, input.videoSilence ?? elapsed) : elapsed
            }
        } else if let age = input.silence {
            waitingSince = nil
            silence = age
        } else {
            let start = waitingSince ?? now
            waitingSince = start
            silence = now - start
        }

        // A fresh unit can reset LunaFeedStall while a stop is still awaiting its reply.
        // Keep the flight until it finishes or the shared hard ceiling retires it.
        let ceiling = input.protectingTake ? LunaFeedStall.recordingEscalateAfter : LunaFeedStall.escalateAfter
        guard restart == nil || silence > ceiling else { return .none }
        let action = stall.tick(silence: silence, now: now, recording: input.protectingTake)
        switch action {
        case .restartLive:
            startRestart(input, silence: silence, hasFreshPicture: hasFreshPicture, observe: observe)
        case .escalate:
            cancelRestart()
        case .none, .requestKeyframe:
            break
        }
        return action
    }

    private func cancelRestart() {
        guard let restart else { return }
        restartID = nil
        self.restart = nil
        restart.cancel()
        onRestartChange?(false)
    }

    private func startRestart(
        _ input: Input, silence: TimeInterval, hasFreshPicture: @escaping @MainActor (Date) -> Bool,
        observe: @escaping @MainActor () -> Input?
    ) {
        let id = UUID()
        restartID = id
        let source = input.session
        // Luna checks this at each native dispatch on the main actor. A bare backend
        // restart would look up the current socket again after each suspension.
        let admission = LunaCommandAdmission(owner: source.commandOwner) { [weak self] in
            MainActor.assumeIsolated {
                guard self?.restartID == id, let current = observe(),
                    current.generation == input.generation, current.session === source
                else { return false }
                return !current.protectingTake
                    || min(silence, current.videoSilence ?? silence) > LunaFeedStall.recordingRestartAfter
            }
        }
        restart = Task { [weak self] in
            defer {
                if let self, self.restartID == id {
                    self.stall.restartFinished()
                    self.restartID = nil
                    self.restart = nil
                    self.onRestartChange?(false)
                }
            }
            // A picture can arrive between the tick and the queued stop. Once stopped,
            // finish the sequence unless this flight loses its authority.
            guard admission.isCurrent else { return }
            if let probe = self?.foreground {
                guard !hasFreshPicture(probe.date) else { return }
            } else {
                guard let current = observe(),
                    (current.silence ?? silence) > LunaFeedStall.restartAfter else { return }
            }
            guard let shooting = try? LunaProtocol.setAccessCameraFileState(LunaProtocol.shootingViewAccessState)
            else { return }
            for request in [LunaProtocol.stopLiveRequest, shooting, LunaProtocol.startLiveRequest] {
                do {
                    _ = try await source.control(request, admission: admission)
                } catch is LunaCommandAdmissionError {
                    return
                } catch is CancellationError {
                    return
                } catch {
                    // Stop and shooting-view access are best effort, as in LunaCameraBackend.
                    continue
                }
            }
        }
        onRestartChange?(true)
    }
}
