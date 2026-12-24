import CoreAudio
import Foundation

/// Tells whether macOS already holds a link to a pair of buds, without
/// touching the radio.
///
/// `IOBluetoothDevice.isConnected()` reads false for these buds even while
/// they play audio, so the manager used to find out by dialling them. Dialling
/// pages the buds, and buds that are on the phone answer the page: the Mac
/// pulled them back every time the phone took them. CoreAudio lists a
/// Bluetooth audio device only while the link is up, so its device list
/// answers the same question passively.
enum AudioLinkProbe {
    /// A Bluetooth audio device CoreAudio currently lists.
    struct Device: Equatable {
        let uid: String
        let name: String
    }

    /// True when CoreAudio lists a Bluetooth audio device for these buds.
    static func isLinked(address: String, name: String) -> Bool {
        bluetoothDevices().contains { matches($0, address: address, name: name) }
    }

    /// CoreAudio builds a Bluetooth device's UID from its address
    /// ("AA-BB-CC-DD-EE-FF:output"), so the address is the match; the name
    /// covers a UID in a shape this hasn't seen.
    static func matches(_ device: Device, address: String, name: String) -> Bool {
        let wanted = normalized(address)
        if !wanted.isEmpty, normalized(device.uid).contains(wanted) { return true }
        return !name.isEmpty && device.name == name
    }

    static func bluetoothDevices() -> [Device] {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain)
        let system = AudioObjectID(kAudioObjectSystemObject)
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(system, &address, 0, nil, &size) == noErr, size > 0
        else { return [] }
        var ids = [AudioObjectID](
            repeating: 0, count: Int(size) / MemoryLayout<AudioObjectID>.size)
        guard AudioObjectGetPropertyData(system, &address, 0, nil, &size, &ids) == noErr
        else { return [] }
        // The list can shrink between the two calls; `size` is what was written.
        return ids.prefix(Int(size) / MemoryLayout<AudioObjectID>.size).compactMap { id in
            guard isBluetooth(id), let uid = string(id, kAudioDevicePropertyDeviceUID)
            else { return nil }
            return Device(uid: uid, name: string(id, kAudioObjectPropertyName) ?? "")
        }
    }

    private static func normalized(_ text: String) -> String {
        text.lowercased().replacingOccurrences(of: ":", with: "-")
    }

    private static func isBluetooth(_ id: AudioObjectID) -> Bool {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyTransportType,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain)
        var transport: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, &transport) == noErr
        else { return false }
        return transport == kAudioDeviceTransportTypeBluetooth
            || transport == kAudioDeviceTransportTypeBluetoothLE
    }

    private static func string(
        _ id: AudioObjectID, _ selector: AudioObjectPropertySelector
    ) -> String? {
        var address = AudioObjectPropertyAddress(
            mSelector: selector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain)
        var value: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, &value) == noErr
        else { return nil }
        return value?.takeRetainedValue() as String?
    }
}
