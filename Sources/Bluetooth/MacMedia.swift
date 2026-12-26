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
        var byProcess: Unmanaged<CFDictionary>?
        guard IOPMCopyAssertionsByProcess(&byProcess) == kIOReturnSuccess,
              let processes = byProcess?.takeRetainedValue() as? [NSNumber: [[String: Any]]]
        else { return [] }
        return Set(processes.values.joined().compactMap { $0["AssertionId"] as? Int })
    }
}
