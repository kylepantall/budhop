import Foundation

/// Decides when to pause this Mac because the phone took the buds, and when to
/// play it again once they are back.
struct PauseForPhone {
    enum Command: Equatable { case pause, play }

    /// Past this, starting the Mac again would be a surprise rather than a resume.
    static let resumeWindow: TimeInterval = 30 * 60

    private var pausedAt: Date?
    private var tookEffect = false

    var isWaiting: Bool { pausedAt != nil }

    mutating func budsLeft(macPlaying: Bool, now: Date) -> Command? {
        guard macPlaying else { return nil }
        pausedAt = now
        tookEffect = false
        return .pause
    }

    /// Something really stopped. Without this, "play" could start music that was
    /// never playing: pause goes to whichever app last played.
    mutating func pauseTookEffect() {
        tookEffect = pausedAt != nil
    }

    mutating func budsReturned(now: Date) -> Command? {
        defer { forget() }
        guard tookEffect, let pausedAt, now.timeIntervalSince(pausedAt) < Self.resumeWindow else { return nil }
        return .play
    }

    mutating func forget() {
        pausedAt = nil
        tookEffect = false
    }
}
