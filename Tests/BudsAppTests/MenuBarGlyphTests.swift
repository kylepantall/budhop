import Foundation
import Testing

@testable import BudsApp

@Suite struct MenuBarGlyphTests {
    @Test func connectedShowsThePlainGlyph() {
        #expect(MenuBarGlyph.showing(connected: true, connecting: false) == .connected)
    }

    @Test func connectedWinsOverAConnectStillInProgress() {
        #expect(MenuBarGlyph.showing(connected: true, connecting: true) == .connected)
    }

    @Test func connectingShowsTheDottedGlyph() {
        #expect(MenuBarGlyph.showing(connected: false, connecting: true) == .connecting)
    }

    @Test func otherwiseItShowsTheSlashedGlyph() {
        #expect(MenuBarGlyph.showing(connected: false, connecting: false) == .disconnected)
    }

    @Test func everyGlyphHasItsFileInTheRepository() {
        let resources = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Sources/Resources")
        for glyph in MenuBarGlyph.allCases {
            let file = resources.appendingPathComponent("\(glyph.rawValue).svg")
            #expect(FileManager.default.fileExists(atPath: file.path), "\(glyph.rawValue)")
        }
    }
}
