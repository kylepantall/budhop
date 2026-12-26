import CoreAudio
import Foundation

/// Turns samples of "is this Mac playing" into the moments it starts and stops.
/// A start has to last, so a notification sound never pulls the buds away from
/// the phone; a stop has to last longer, so the gap between two tracks does not
/// count.
struct PlaybackDebounce {
    private(set) var isPlaying = false
    private var disagreeing = 0
    static let samplesToStart = 2
    static let samplesToStop = 4
    private var holds: Set<Int>?

    /// Feeds one sample. Returns the new state when it changes, otherwise nil.
    ///
    /// `holds` are the players' keep-awake requests. A player can leave its
    /// audio open through a short pause, so that resuming never looks like a
    /// stop and a start, but it asks to be kept awake afresh: a new request
    /// while playing is reported as a start too.
    mutating func update(playing: Bool, holds: Set<Int> = []) -> Bool? {
        let resumed = playing && isPlaying && self.holds.map { !holds.isSubset(of: $0) } == true
        self.holds = holds
        guard playing != isPlaying else {
            disagreeing = 0
            return resumed ? true : nil
        }
        disagreeing += 1
        guard disagreeing >= (playing ? Self.samplesToStart : Self.samplesToStop) else { return nil }
        isPlaying = playing
        disagreeing = 0
        return playing
    }
}

/// Reads from Core Audio whether an app is playing through the buds.
enum MacPlayback {
    /// Plays alert and notification sounds, which must not move the buds.
    /// Command line tools, which have no bundle identifier, are ignored too.
    private static let systemSounds: Set<String> = ["systemsoundserverd", "com.apple.systemsoundserverd"]

    /// True when the default output is the buds with this Bluetooth address
    /// and something other than a system sound is playing to it.
    static func isPlaying(toDeviceWithAddress address: String) -> Bool {
        guard let output = value(
            of: kAudioHardwarePropertyDefaultOutputDevice,
            on: AudioObjectID(kAudioObjectSystemObject), initial: AudioObjectID(0)),
            let uid = string(of: kAudioDevicePropertyDeviceUID, on: output),
            uid.uppercased().hasPrefix(address.uppercased().replacingOccurrences(of: ":", with: "-"))
        else { return false }
        return isAnyMediaPlaying(on: output)
    }

    /// True when something other than a system sound is playing on this Mac,
    /// whichever output it goes to.
    static func isPlayingAnything() -> Bool {
        guard let output = value(
            of: kAudioHardwarePropertyDefaultOutputDevice,
            on: AudioObjectID(kAudioObjectSystemObject), initial: AudioObjectID(0))
        else { return false }
        return isAnyMediaPlaying(on: output)
    }

    /// Bundle identifiers of the apps playing sound, system sounds aside.
    /// Empty before macOS 14.2, which cannot say which process is playing.
    static func playingApps() -> [String] {
        guard #available(macOS 14.2, *) else { return [] }
        return processes().compactMap { process in
            guard value(of: kAudioProcessPropertyIsRunningOutput, on: process, initial: UInt32(0)) == 1
            else { return nil }
            let bundleID = string(of: kAudioProcessPropertyBundleID, on: process)
            return isMediaApp(bundleID: bundleID) ? bundleID : nil
        }
    }

    private static func isAnyMediaPlaying(on output: AudioObjectID) -> Bool {
        // Which process is playing is only readable from macOS 14.2.
        if #available(macOS 14.2, *) { return !playingApps().isEmpty }
        return value(of: kAudioDevicePropertyDeviceIsRunningSomewhere, on: output, initial: UInt32(0)) == 1
    }

    static func isMediaApp(bundleID: String?) -> Bool {
        guard let bundleID, !bundleID.isEmpty else { return false }
        return !systemSounds.contains(bundleID)
    }

    private static func address(_ selector: AudioObjectPropertySelector) -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(
            mSelector: selector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain)
    }

    private static func value<T>(of selector: AudioObjectPropertySelector, on object: AudioObjectID, initial: T) -> T? {
        var property = address(selector)
        var result = initial
        var size = UInt32(MemoryLayout<T>.size)
        let status = withUnsafeMutablePointer(to: &result) {
            AudioObjectGetPropertyData(object, &property, 0, nil, &size, $0)
        }
        return status == noErr ? result : nil
    }

    private static func string(of selector: AudioObjectPropertySelector, on object: AudioObjectID) -> String? {
        var property = address(selector)
        var result: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        let status = AudioObjectGetPropertyData(object, &property, 0, nil, &size, &result)
        guard status == noErr, let result else { return nil }
        return result.takeRetainedValue() as String
    }

    @available(macOS 14.2, *)
    private static func processes() -> [AudioObjectID] {
        var property = address(kAudioHardwarePropertyProcessObjectList)
        let system = AudioObjectID(kAudioObjectSystemObject)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(system, &property, 0, nil, &size) == noErr else { return [] }
        var list = [AudioObjectID](repeating: 0, count: Int(size) / MemoryLayout<AudioObjectID>.size)
        let status = list.withUnsafeMutableBytes {
            AudioObjectGetPropertyData(system, &property, 0, nil, &size, $0.baseAddress!)
        }
        return status == noErr ? list : []
    }
}
