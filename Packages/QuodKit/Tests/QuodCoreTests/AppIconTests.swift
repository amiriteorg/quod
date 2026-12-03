import Foundation
import SwiftUI
import Testing
@testable import QuodCore

/// The icon follows the accent, so every color a player can pick needs an icon set in the app's
/// asset catalog, listed as an alternate icon in project.yml.
@Suite struct AppIconTests {
    private static let repo = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent()

    @Test func tangerineIsThePrimaryIcon() {
        #expect(Tint.tangerine.appIconName == nil)
        #expect(Tint.mint.appIconName == nil)
    }

    @Test func everySelectableColorHasItsOwnIcon() {
        let names = Tint.selectable.compactMap(\.appIconName)
        #expect(names.count == Tint.selectable.count - 1)
        #expect(Set(names).count == names.count)
    }

    @Test(arguments: Tint.selectable)
    func iconSetIsInTheCatalogAndTheProject(_ tint: Tint) throws {
        let set = tint.appIconName ?? "AppIcon"
        let folder = Self.repo.appendingPathComponent("App/Quod/Assets.xcassets/\(set).appiconset")
        for file in ["Contents.json", "\(set).png", "\(set)-Dark.png", "\(set)-Tinted.png"] {
            #expect(FileManager.default.fileExists(atPath: folder.appendingPathComponent(file).path), "\(set)/\(file)")
        }
        guard let alternate = tint.appIconName else { return }
        let project = try String(contentsOf: Self.repo.appendingPathComponent("project.yml"), encoding: .utf8)
        let line = try #require(project.split(separator: "\n").first { $0.contains("ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES") })
        #expect(line.split(whereSeparator: { $0 == " " || $0 == "\"" }).contains(Substring(alternate)))
    }
}

/// Interface text follows the reader's Dynamic Type size, within limits the layouts can hold.
@Suite struct TextScaleTests {
    @Test func defaultSizeIsUnscaled() {
        #expect(Theme.textScale(for: .large) == 1)
        #expect(Theme(style: .clean, tone: .dark, tint: .tangerine).textScale == 1)
    }

    @Test func scaleGrowsWithTheSizeAndIsCapped() {
        let sizes: [DynamicTypeSize] = [.xSmall, .small, .medium, .large, .xLarge, .xxLarge, .xxxLarge,
                                        .accessibility1, .accessibility2, .accessibility3, .accessibility4, .accessibility5]
        let scales = sizes.map(Theme.textScale(for:))
        #expect(scales == scales.sorted())
        #expect(scales.max() == 1.4)
        #expect(scales.min()! >= 0.85)
    }

    @Test func scaledKeepsTheLookAndOnlyChangesText() {
        let base = Theme(style: .book, tone: .night, tint: .iris)
        let big = base.scaled(for: .accessibility3)
        #expect(big.textScale == 1.4)
        #expect(big.style == base.style && big.tone == base.tone && big.tint == base.tint)
        #expect(big.cornerRadius == base.cornerRadius)
    }
}
