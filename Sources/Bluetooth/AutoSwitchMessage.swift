import Foundation

/// Messages on the buds' auto switch channel:
/// `FC | length (2, LE) | 01 | type | payload | CRC16 (2, LE) | CC`.
enum AutoSwitchMessage {
    static let start: UInt8 = 0xFC
    static let end: UInt8 = 0xCC

    private static let channelID: UInt8 = 0x01
    private static let typeSet: UInt8 = 0x43
    private static let typeRead: UInt8 = 0x44
    private static let typeNotify: UInt8 = 0x45
    private static let autoSwitchKey: UInt8 = 0x0B
    private static let enabledVersion: UInt8 = 2
    /// A state report holds one fixed-size record per host, from this offset.
    private static let firstRecord = 19
    private static let recordLength = 30
    private static let accountOffset = 19
    private static let playbackKey: UInt8 = 0x0C
    private static let typeTakeAudio: UInt8 = 0x71

    /// "This host takes part in auto switch."
    static let enable = frame(type: typeSet, payload: [0x04, 0x03, 0x04, 0x00, 0x00, autoSwitchKey, enabledVersion])

    /// Asks the buds for their current values. Changes nothing.
    static let readStates = frame(type: typeRead, payload: [0x00, 0x02])

    /// The enable message carrying an account number. A Samsung phone only
    /// switches between hosts that hold the same one.
    static func enable(account: UInt16) -> [UInt8] {
        frame(type: typeSet, payload: [
            0x04, 0x03, 0x07, 0x00, 0x00, autoSwitchKey, enabledVersion, 0x01,
            UInt8(account >> 8), UInt8(account & 0xFF),
        ])
    }

    /// "Let me have the audio", sent when another host has it.
    static let takeAudio = frame(type: typeTakeAudio, payload: [])

    /// "This host started (or stopped) playing", as a Samsung phone announces it.
    static func playback(playing: Bool) -> [UInt8] {
        frame(type: typeSet, payload: [0x04, 0x03, 0x04, 0x00, 0x00, playbackKey, playing ? 1 : 2])
    }

    static func frame(type: UInt8, payload: [UInt8]) -> [UInt8] {
        let body = [channelID, type] + payload
        let length = body.count + 2
        let crc = CRC16.ccitt(Data(body))
        return [start, UInt8(length & 0xFF), UInt8(length >> 8)]
            + body + [UInt8(crc & 0xFF), UInt8(crc >> 8), end]
    }

    /// Removes and returns every complete frame at the front of the buffer.
    static func take(from buffer: inout [UInt8]) -> [[UInt8]] {
        var frames: [[UInt8]] = []
        while true {
            guard let first = buffer.firstIndex(of: start) else {
                buffer.removeAll()
                return frames
            }
            buffer.removeFirst(first)
            guard buffer.count >= 3 else { return frames }
            let length = (Int(buffer[1]) | (Int(buffer[2]) << 8)) & 0x3FF
            let total = length + 4
            guard buffer.count >= total else { return frames }
            if buffer[total - 1] == end {
                frames.append(Array(buffer[0..<total]))
                buffer.removeFirst(total)
            } else {
                buffer.removeFirst()
            }
        }
    }

    /// Where each host's record starts, or nothing if the frame is not a
    /// state report.
    private static func records(in frame: [UInt8]) -> [Int] {
        guard frame.count > firstRecord, frame[4] == typeNotify,
              Array(frame[5...8]) == [0x02, 0x05, 0x4C, autoSwitchKey] else { return [] }
        var starts: [Int] = []
        var record = firstRecord
        while record + accountOffset + 1 < frame.count,
              frame[record] == 0xFF, frame[record + 3] == 0xFF {
            starts.append(record)
            record += recordLength
        }
        return starts
    }

    private static func tail(of frame: [UInt8], at record: Int) -> UInt16 {
        (UInt16(frame[record + 4]) << 8) | UInt16(frame[record + 5])
    }

    /// The first account number held by a host other than the one ending in
    /// `hostTail`, or nil if none has one. This host's own entry is skipped:
    /// it only holds what was copied to it, which may be out of date.
    static func account(in frame: [UInt8], excluding hostTail: UInt16) -> UInt16? {
        records(in: frame).lazy
            .filter { tail(of: frame, at: $0) != hostTail }
            .map { UInt16(frame[$0 + accountOffset]) | (UInt16(frame[$0 + accountOffset + 1]) << 8) }
            .first { $0 != 0 }
    }

    /// Whether the buds are playing the host whose Bluetooth address ends in
    /// `hostTail`, or nil if the frame does not say.
    /// Whether the report says a phone call is using the buds, or nil for a
    /// frame that does not say. On Buds4 Pro byte 15 read 2 for a call, 0 idle
    /// and 1 for media; other values, seen in passing, are ignored.
    static func isCall(in frame: [UInt8]) -> Bool? {
        guard !records(in: frame).isEmpty else { return nil }
        switch frame[15] {
        case 2: return true
        case 0, 1: return false
        default: return nil
        }
    }

    static func ownsAudio(in frame: [UInt8], hostTail: UInt16) -> Bool? {
        records(in: frame)
            .first { tail(of: frame, at: $0) == hostTail }
            .map { frame[12] == frame[$0 + 6] }
    }
}
