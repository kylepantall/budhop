import Foundation
import Testing

@testable import BudsApp

@Suite("Pause while the phone has the buds")
struct PauseForPhoneTests {
    private let start = Date(timeIntervalSince1970: 0)

    private func paused(tookEffect: Bool = true) -> PauseForPhone {
        var pause = PauseForPhone()
        _ = pause.budsLeft(macPlaying: true, now: start)
        if tookEffect { pause.pauseTookEffect() }
        return pause
    }

    @Test("pauses a playing Mac and plays it again when the buds return")
    func pausesAndResumes() {
        var pause = PauseForPhone()
        #expect(pause.budsLeft(macPlaying: true, now: start) == .pause)
        pause.pauseTookEffect()
        #expect(pause.budsReturned(now: start + 60) == .play)
        #expect(pause.budsReturned(now: start + 61) == nil)
    }

    @Test("leaves a Mac that was not playing alone")
    func ignoresSilentMac() {
        var pause = PauseForPhone()
        #expect(pause.budsLeft(macPlaying: false, now: start) == nil)
        pause.pauseTookEffect()
        #expect(pause.budsReturned(now: start + 60) == nil)
    }

    @Test("never plays when the pause stopped nothing")
    func needsAnEffect() {
        var pause = paused(tookEffect: false)
        #expect(pause.budsReturned(now: start + 60) == nil)
    }

    @Test("does not play after the window has passed")
    func expires() {
        var pause = paused()
        #expect(pause.budsReturned(now: start + PauseForPhone.resumeWindow) == nil)
    }

    @Test("forgets the pause once something else starts or the buds go")
    func forgets() {
        var pause = paused()
        pause.forget()
        #expect(!pause.isWaiting)
        #expect(pause.budsReturned(now: start + 60) == nil)
    }
}
