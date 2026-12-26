import Foundation
import IOBluetooth

/// The buds' auto switch channel.
///
/// Galaxy Buds only move between two hosts on their own when both carry an
/// "auto switch" flag, which Samsung sets for its own devices only. Setting it
/// for this Mac lets a Samsung phone's Auto switch take the audio from the Mac
/// without anything extra on the phone. The buds forget the flag when they
/// power down in the case, so it is written on every connection.
///
/// The message layout was worked out by the BudsSwitch project
/// (github.com/furkanisikay/BudsSwitch); this is a separate implementation.
final class AutoSwitchChannel: NSObject, @unchecked Sendable {
    /// How far auto switch is set up on this connection.
    enum State: Sendable {
        /// No channel: not connected, or buds without auto switch.
        case unavailable
        /// Waiting to see the phone's account, which needs it connected once.
        case needsPhone
        case ready
    }

    /// True once this Mac has copied a phone's account, on any connection.
    static var hasBeenSetUp: Bool { UserDefaults.standard.integer(forKey: accountKey) != 0 }

    var onStateChange: (@MainActor @Sendable (State) -> Void)?

    private func report(_ state: State) {
        let handler = onStateChange
        Task { @MainActor in handler?(state) }
    }

    static let serviceUUID = "f8620674-a1ed-41ab-a8b9-de9ad655729d"

    /// The account number last seen on a host, kept so this Mac can carry it
    /// while the phone is not connected.
    private static let accountKey = "autoSwitchAccount"

    private var buffer: [UInt8] = []
    private var writtenAccount: UInt16?
    private var deviceAddress = ""
    private var ownsAudio: Bool?
    private var debounce = PlaybackDebounce()
    private var timer: Timer?
    private static let sampleInterval: TimeInterval = 0.3
    /// A Samsung phone leaves a short gap between asking for the audio and
    /// saying it is playing.
    private static let claimGap: TimeInterval = 0.15

    private var channel: IOBluetoothRFCOMMChannel?
    private var pauseForPhone = PauseForPhone()
    private var inCall = false
    private var holdsBeforePause: Set<Int> = []
    /// Long enough for a paused player to let go of its keep-awake request.
    private static let pauseCheckDelay: TimeInterval = 8
    private var device: IOBluetoothDevice?
    private var openAttempts = 0
    private static let openTimeout: TimeInterval = 10
    private static let maxOpenAttempts = 3

    /// Opens the channel next to the control connection. Uses the service
    /// records the control connection has just looked up; buds without this
    /// service are left alone.
    func open(on device: IOBluetoothDevice) {
        if let channel, channel.isOpen() { return }
        openAttempts = 0
        self.device = device
        attemptOpen()
    }

    /// An open that is never answered would otherwise leave auto switch off for
    /// the rest of the connection.
    private func attemptOpen() {
        close()
        guard let device else { return }
        openAttempts += 1
        let bytes = Self.serviceUUID.replacingOccurrences(of: "-", with: "")
        var data = Data()
        var index = bytes.startIndex
        while index < bytes.endIndex {
            let next = bytes.index(index, offsetBy: 2)
            data.append(UInt8(bytes[index..<next], radix: 16) ?? 0)
            index = next
        }
        let uuid = data.withUnsafeBytes { IOBluetoothSDPUUID(bytes: $0.baseAddress, length: data.count) }
        var channelID: BluetoothRFCOMMChannelID = 0
        guard let record = device.getServiceRecord(for: uuid),
              record.getRFCOMMChannelID(&channelID) == kIOReturnSuccess else {
            DiagnosticsLog.shared.log("auto switch: service not offered")
            return
        }
        var opened: IOBluetoothRFCOMMChannel?
        let status = device.openRFCOMMChannelAsync(&opened, withChannelID: channelID, delegate: self)
        guard status == kIOReturnSuccess else {
            DiagnosticsLog.shared.log("auto switch: open failed, status \(status)")
            return
        }
        channel = opened
        DiagnosticsLog.shared.log("auto switch: opening")
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.openTimeout) { [weak self, weak opened] in
            guard let self, let opened, self.channel === opened, !opened.isOpen() else { return }
            DiagnosticsLog.shared.log("auto switch: no answer to the open")
            if self.openAttempts < Self.maxOpenAttempts {
                self.attemptOpen()
            } else {
                self.close()
            }
        }
        buffer = []
        writtenAccount = nil
        deviceAddress = device.addressString ?? ""
        ownsAudio = nil
        debounce = PlaybackDebounce()
    }

    /// Announces this Mac's playback to the buds, which is how they decide to
    /// move to it from the phone.
    private func watchPlayback() {
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: Self.sampleInterval, repeats: true) { [weak self] _ in
            self?.samplePlayback()
        }
    }

    private func samplePlayback() {
        guard let channel, channel.isOpen(),
              let playing = debounce.update(
                playing: MacPlayback.isPlaying(toDeviceWithAddress: deviceAddress),
                holds: MacMedia.holds(of: MacPlayback.playingApps()))
        else { return }
        // Whoever started it again did not need us to.
        if playing { pauseForPhone.forget() }
        // Unknown counts as not owning: the buds may not have reported yet
        // when this Mac has only just connected to play something.
        if playing, ownsAudio != true {
            send(AutoSwitchMessage.takeAudio, on: channel)
            DiagnosticsLog.shared.log("auto switch: asked for the audio")
            DispatchQueue.main.asyncAfter(deadline: .now() + Self.claimGap) { [weak self] in
                self?.announce(playing: true)
            }
        } else {
            announce(playing: playing)
        }
    }

    private func announce(playing: Bool) {
        guard let channel, channel.isOpen() else { return }
        send(AutoSwitchMessage.playback(playing: playing), on: channel)
        DiagnosticsLog.shared.log(playing ? "auto switch: Mac started playing" : "auto switch: Mac stopped playing")
    }

    /// The last two bytes of this Mac's Bluetooth address, which is how the
    /// buds' report names each host.
    private static var hostTail: UInt16? {
        guard let address = IOBluetoothHostController.default()?.addressAsString() else { return nil }
        return UInt16(address.filter(\.isHexDigit).suffix(4), radix: 16)
    }

    func close() {
        report(.unavailable)
        pauseForPhone.forget()
        inCall = false
        timer?.invalidate()
        timer = nil
        channel?.setDelegate(nil)
        channel?.close()
        channel = nil
    }

    private func send(_ frame: [UInt8], on channel: IOBluetoothRFCOMMChannel) {
        var bytes = frame
        let status = channel.writeSync(&bytes, length: UInt16(bytes.count))
        if status != kIOReturnSuccess {
            DiagnosticsLog.shared.log("auto switch: write failed, status \(status)")
        }
    }
}

extension AutoSwitchChannel: IOBluetoothRFCOMMChannelDelegate {
    func rfcommChannelOpenComplete(_ rfcommChannel: IOBluetoothRFCOMMChannel!, status error: IOReturn) {
        guard let rfcommChannel, error == kIOReturnSuccess || rfcommChannel.isOpen() else {
            DiagnosticsLog.shared.log("auto switch: channel did not open, status \(error)")
            channel = nil
            return
        }
        let stored = UInt16(exactly: UserDefaults.standard.integer(forKey: Self.accountKey)) ?? 0
        if stored != 0 {
            writtenAccount = stored
            send(AutoSwitchMessage.enable(account: stored), on: rfcommChannel)
        } else {
            send(AutoSwitchMessage.enable, on: rfcommChannel)
        }
        send(AutoSwitchMessage.readStates, on: rfcommChannel)
        DiagnosticsLog.shared.log("auto switch: enabled for this Mac")
        report(stored != 0 ? .ready : .needsPhone)
        watchPlayback()
    }

    private func pauseWhilePhoneHasBuds() {
        guard pauseForPhone.budsLeft(macPlaying: debounce.isPlaying, inCall: inCall, now: Date()) == .pause
        else { return }
        holdsBeforePause = MacMedia.keepAwakeHolds()
        MacMedia.send(.pause)
        DiagnosticsLog.shared.log("auto switch: paused this Mac while the phone has the buds")
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.pauseCheckDelay) { [weak self] in
            self?.checkPause()
        }
    }

    private func checkPause() {
        guard pauseForPhone.isWaiting, !holdsBeforePause.isSubset(of: MacMedia.keepAwakeHolds()) else { return }
        pauseForPhone.pauseTookEffect()
    }

    private func resumeAfterPhone() {
        guard !inCall else { return }
        // A call shorter than the check has not been checked yet.
        checkPause()
        play(pauseForPhone.budsReturned(now: Date()))
    }

    private func resumeAfterCall() {
        checkPause()
        play(pauseForPhone.callEnded(now: Date()))
    }

    /// Playing is what brings the buds back: the playback sampling sees it
    /// start and claims them.
    private func play(_ command: PauseForPhone.Command?) {
        guard command == .play else { return }
        MacMedia.send(.play)
        DiagnosticsLog.shared.log("auto switch: resumed this Mac")
    }

    func rfcommChannelData(
        _ rfcommChannel: IOBluetoothRFCOMMChannel!,
        data dataPointer: UnsafeMutableRawPointer!,
        length dataLength: Int
    ) {
        buffer.append(contentsOf: Data(bytes: dataPointer, count: dataLength))
        for frame in AutoSwitchMessage.take(from: &buffer) {
            if let call = AutoSwitchMessage.isCall(in: frame), call != inCall {
                inCall = call
                DiagnosticsLog.shared.log(call ? "auto switch: phone call on the buds" : "auto switch: phone call over")
                if call {
                    pauseForPhone.callStarted(now: Date())
                } else {
                    resumeAfterCall()
                }
            }
            if let hostTail = Self.hostTail,
               let owns = AutoSwitchMessage.ownsAudio(in: frame, hostTail: hostTail), owns != ownsAudio {
                let hadAudio = ownsAudio == true
                ownsAudio = owns
                DiagnosticsLog.shared.log(owns ? "auto switch: buds are playing this Mac" : "auto switch: buds are not playing this Mac")
                if owns {
                    resumeAfterPhone()
                } else if hadAudio {
                    pauseWhilePhoneHasBuds()
                }
            }
            guard let hostTail = Self.hostTail,
                  let account = AutoSwitchMessage.account(in: frame, excluding: hostTail),
                  account != writtenAccount,
                  let rfcommChannel else { continue }
            writtenAccount = account
            UserDefaults.standard.set(Int(account), forKey: Self.accountKey)
            send(AutoSwitchMessage.enable(account: account), on: rfcommChannel)
            DiagnosticsLog.shared.log("auto switch: copied the account number to this Mac")
            report(.ready)
        }
    }

    func rfcommChannelClosed(_ rfcommChannel: IOBluetoothRFCOMMChannel!) {
        DiagnosticsLog.shared.log("auto switch: channel closed")
        report(.unavailable)
        pauseForPhone.forget()
        inCall = false
        timer?.invalidate()
        timer = nil
        channel = nil
    }
}
