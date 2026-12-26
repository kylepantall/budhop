@testable import BudsApp
import Testing

@Suite("Auto switch messages")
struct AutoSwitchMessageTests {
    /// The two fixed messages, as published for the channel, pin the framing and checksum.
    @Test("fixed messages are framed as the buds expect")
    func fixedMessages() {
        #expect(AutoSwitchMessage.enable == [
            0xFC, 0x0B, 0x00, 0x01, 0x43, 0x04, 0x03, 0x04, 0x00, 0x00, 0x0B, 0x02, 0x1E, 0xAF, 0xCC,
        ])
        #expect(AutoSwitchMessage.readStates == [
            0xFC, 0x06, 0x00, 0x01, 0x44, 0x00, 0x02, 0x9B, 0x97, 0xCC,
        ])
    }

    private func stateReport(accounts: [UInt16]) -> [UInt8] {
        var payload: [UInt8] = [0x02, 0x05, 0x4C, 0x0B] + [UInt8](repeating: 0, count: 10)
        for (index, account) in accounts.enumerated() {
            var record = [UInt8](repeating: 0, count: 30)
            record[0] = 0xFF
            record[3] = 0xFF
            record[5] = UInt8(index)
            record[19] = UInt8(account & 0xFF)
            record[20] = UInt8(account >> 8)
            payload += record
        }
        return AutoSwitchMessage.frame(type: 0x45, payload: payload)
    }

    @Test("reads the account number another host holds")
    func readsAccount() {
        #expect(AutoSwitchMessage.account(in: stateReport(accounts: [0, 0x1234]), excluding: 0) == 0x1234)
    }

    @Test("skips this host's own entry, which may hold an older account")
    func prefersOtherHosts() {
        let report = stateReport(accounts: [0x1111, 0x2222])
        #expect(AutoSwitchMessage.account(in: report, excluding: 0) == 0x2222)
        #expect(AutoSwitchMessage.ownsAudio(in: report, hostTail: 0) == true)
        #expect(AutoSwitchMessage.ownsAudio(in: report, hostTail: 9) == nil)
    }

    @Test("reports none when no host has one, or the frame is something else")
    func noAccount() {
        #expect(AutoSwitchMessage.account(in: stateReport(accounts: [0, 0]), excluding: 0) == nil)
        #expect(AutoSwitchMessage.account(in: AutoSwitchMessage.readStates, excluding: 0) == nil)
        #expect(AutoSwitchMessage.account(in: Array(stateReport(accounts: [0x1234]).prefix(30)), excluding: 9) == nil)
    }

    @Test("announces playback and asks for the audio with the published bytes")
    func playbackMessages() {
        #expect(AutoSwitchMessage.playback(playing: true) == [
            0xFC, 0x0B, 0x00, 0x01, 0x43, 0x04, 0x03, 0x04, 0x00, 0x00, 0x0C, 0x01, 0xEA, 0x06, 0xCC,
        ])
        #expect(AutoSwitchMessage.playback(playing: false) == [
            0xFC, 0x0B, 0x00, 0x01, 0x43, 0x04, 0x03, 0x04, 0x00, 0x00, 0x0C, 0x02, 0x89, 0x36, 0xCC,
        ])
        #expect(AutoSwitchMessage.takeAudio == [0xFC, 0x04, 0x00, 0x01, 0x71, 0x87, 0x5D, 0xCC])
    }

    @Test("a short sound does not count as playing, and a short gap does not count as stopping")
    func debounce() {
        var debounce = PlaybackDebounce()
        #expect(debounce.update(playing: true) == nil)
        #expect(debounce.update(playing: false) == nil)
        #expect(debounce.update(playing: true) == nil)
        #expect(debounce.update(playing: true) == true)
        for _ in 1..<PlaybackDebounce.samplesToStop {
            #expect(debounce.update(playing: false) == nil)
        }
        #expect(debounce.update(playing: false) == false)
    }

    @Test("a new keep-awake request while playing counts as starting again")
    func noticesResumeOnAnOpenStream() {
        var playback = PlaybackDebounce()
        _ = playback.update(playing: true, holds: [1, 2])
        #expect(playback.update(playing: true, holds: [1, 2]) == true)
        #expect(playback.update(playing: true, holds: [1, 2]) == nil)
        #expect(playback.update(playing: true, holds: []) == nil)
        #expect(playback.update(playing: true, holds: [3]) == true)
    }

    @Test("reads a phone call from the state report")
    func readsCalls() {
        var report = stateReport(accounts: [0x1234])
        for (value, expected) in [(UInt8(2), Bool?.some(true)), (1, false), (0, false), (128, nil)] {
            report[15] = value
            #expect(AutoSwitchMessage.isCall(in: report) == expected)
        }
        #expect(AutoSwitchMessage.isCall(in: AutoSwitchMessage.readStates) == nil)
    }

    @Test("only an app counts as playing, not alert sounds or command line tools")
    func mediaApps() {
        #expect(MacPlayback.isMediaApp(bundleID: "com.spotify.client"))
        #expect(!MacPlayback.isMediaApp(bundleID: "systemsoundserverd"))
        #expect(!MacPlayback.isMediaApp(bundleID: ""))
        #expect(!MacPlayback.isMediaApp(bundleID: nil))
    }

    @Test("splits a stream into whole frames, keeping the unfinished tail")
    func splitting() {
        var buffer = [0x00] + AutoSwitchMessage.enable + AutoSwitchMessage.readStates + [0xFC, 0x06]
        #expect(AutoSwitchMessage.take(from: &buffer) == [AutoSwitchMessage.enable, AutoSwitchMessage.readStates])
        #expect(buffer == [0xFC, 0x06])
    }
}
