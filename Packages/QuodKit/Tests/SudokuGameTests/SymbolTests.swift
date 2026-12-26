#if canImport(AppKit)
import AppKit
import Testing
import QuodCore
@testable import SudokuGame

/// A symbol name with a typo draws nothing at all, so every reward's symbol is looked up here.
@Suite struct SymbolTests {
    private func isDrawable(_ name: String) -> Bool {
        Trophy.numeral(name) != nil || NSImage(systemSymbolName: name, accessibilityDescription: nil) != nil
    }

    @Test func everyTrophyHasAPicture() {
        for trophy in Trophies.all { #expect(isDrawable(trophy.symbol), "\(trophy.id): \(trophy.symbol)") }
    }

    @Test func everyAccomplishmentAndStickerHasAPicture() {
        for a in Accomplishments.all { #expect(isDrawable(a.symbol), "\(a.id): \(a.symbol)") }
        for sticker in StickerCatalog.all { #expect(isDrawable(sticker.symbol), "\(sticker.id): \(sticker.symbol)") }
    }

    @Test func numeralsAreReadFromTheSymbolName() {
        #expect(Trophy.numeral("100.circle") == "100")
        #expect(Trophy.numeral("checkmark.circle") == nil)
        #expect(Trophy.numeral("flame") == nil)
    }
}
#endif
