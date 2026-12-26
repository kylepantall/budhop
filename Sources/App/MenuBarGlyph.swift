import AppKit

/// Which earbud glyph the menu bar shows.
enum MenuBarGlyph: String, CaseIterable {
    case connected = "EarbudsConnected"
    case connecting = "EarbudsConnecting"
    case disconnected = "EarbudsDisconnected"

    /// Connected wins, so the icon does not flicker if a connect attempt
    /// is still winding down when the link comes up.
    static func showing(connected: Bool, connecting: Bool) -> MenuBarGlyph {
        if connected { return .connected }
        return connecting ? .connecting : .disconnected
    }

    /// The glyph as a template image sized for the menu bar, or nil if its
    /// file is not in the app bundle.
    func image() -> NSImage? {
        guard let url = Bundle.main.url(forResource: rawValue, withExtension: "svg"),
              let image = NSImage(contentsOf: url) else { return nil }
        image.size = NSSize(width: 18, height: 18)
        image.isTemplate = true
        image.accessibilityDescription = "BudHop"
        return image
    }
}
