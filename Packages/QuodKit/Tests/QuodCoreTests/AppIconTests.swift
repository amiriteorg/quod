import Foundation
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
