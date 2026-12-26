import AppKit
import Foundation
import IOKit.pwr_mgt

/// Pauses and plays whatever this Mac is playing.
enum MacMedia {
    private typealias SendCommand = @convention(c) (Int32, CFDictionary?) -> Bool

    /// MediaRemote is a private framework, so it is looked up at run time. It
    /// takes separate play and pause commands, unlike the media key, which
    /// toggles, and needs no permission.
    private static let sendCommand: SendCommand? = {
        let path = "/System/Library/PrivateFrameworks/MediaRemote.framework/MediaRemote"
        guard let handle = dlopen(path, RTLD_LAZY),
              let symbol = dlsym(handle, "MRMediaRemoteSendCommand")
        else { return nil }
        return unsafeBitCast(symbol, to: SendCommand.self)
    }()

    static func send(_ command: PauseForPhone.Command) {
        _ = sendCommand?(command == .play ? 0 : 1, nil)
    }

    /// The requests now keeping this Mac awake. Players hold one while they
    /// play and drop it when they pause.
    static func keepAwakeHolds() -> Set<Int> {
        Set(holdsByProcess().values.joined())
    }

    /// The keep-awake requests of these playing apps. A browser plays through a
    /// helper process but asks in its own name, so a helper's app counts too.
    static func holds(of apps: [String]) -> Set<Int> {
        guard !apps.isEmpty else { return [] }
        let players = holdsByProcess().filter { process, _ in
            guard let owner = NSRunningApplication(processIdentifier: process)?.bundleIdentifier
            else { return false }
            return apps.contains { $0 == owner || $0.hasPrefix(owner + ".") }
        }
        return Set(players.values.joined())
    }

    private static func holdsByProcess() -> [pid_t: [Int]] {
        var byProcess: Unmanaged<CFDictionary>?
        guard IOPMCopyAssertionsByProcess(&byProcess) == kIOReturnSuccess,
              let processes = byProcess?.takeRetainedValue() as? [NSNumber: [[String: Any]]]
        else { return [:] }
        return Dictionary(uniqueKeysWithValues: processes.map { process, holds in
            (process.int32Value, holds.compactMap { $0["AssertionId"] as? Int })
        })
    }
}
