import Foundation
import SwiftUI
import Testing
@testable import QuodCore

@Suite struct ThemeTests {
    @Test func everyStyleToneAndTintBuilds() {
        let tones: [Theme.Tone] = [.light, .dark, .night]
        for style in BoardStyle.allCases {
            for tone in tones {
                for tint in Tint.allCases {
                    let theme = Theme(style: style, tone: tone, tint: tint)
                    #expect(theme.style == style && theme.tone == tone && theme.tint == tint)
                    #expect(theme.isDark == (tone != .light))
                    #expect(theme.colorScheme == (tone == .light ? .light : .dark))
                    #expect(theme.isPixel == (style == .pixel))
                    #expect(theme.boxRuleWidth > theme.ruleWidth)
                    _ = theme.titleFont(20)
                    _ = theme.uiFont(14)
                }
            }
        }
    }

    @Test func styleSetsTexture() {
        #expect(Theme(style: .clean, tone: .light, tint: .ocean).texture == .none)
        #expect(Theme(style: .book, tone: .dark, tint: .ocean).texture == .paper)
        #expect(Theme(style: .pixel, tone: .night, tint: .ocean).texture == .graph)
    }

    @MainActor
    @Test func settingsResolveTheToneAndPersist() throws {
        let suite = "quod-settings-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        let settings = QuodSettings(defaults: defaults)
        #expect(settings.style == .clean && settings.appearance == .system && settings.tint == .tangerine)
        #expect(settings.theme(system: .dark).tone == .dark)
        #expect(settings.theme(system: .light).tone == .light)
        #expect(settings.preferredScheme == nil)

        settings.appearance = .night
        settings.style = .book
        settings.tint = .mint
        #expect(settings.theme(system: .light).tone == .night)
        #expect(settings.preferredScheme == .dark)

        let reloaded = QuodSettings(defaults: defaults)
        #expect(reloaded.style == .book && reloaded.appearance == .night && reloaded.tint == .mint)
    }
}

@Suite struct StickerCatalogTests {
    @Test func idsAreUnique() {
        let ids = StickerCatalog.all.map(\.id)
        #expect(Set(ids).count == ids.count)
        let titles = TitleCatalog.all.map(\.id)
        #expect(Set(titles).count == titles.count)
    }

    @Test func everyReferencedStickerExists() {
        for id in StickerCatalog.starters { #expect(StickerCatalog.sticker(id) != nil, "starter \(id)") }
        for (trophy, id) in StickerCatalog.trophyStickers {
            #expect(StickerCatalog.sticker(id) != nil, "trophy \(trophy) gives unknown sticker \(id)")
        }
    }

    @Test func holoEditionsMatchTheirBase() {
        for sticker in StickerCatalog.all where sticker.id.hasSuffix("-holo") {
            #expect(sticker.rarity == .holo, "\(sticker.id)")
            let base = String(sticker.id.dropLast("-holo".count))
            if let original = StickerCatalog.sticker(base) {
                #expect(original.symbol == sticker.symbol, "\(sticker.id)")
                #expect(original.rarity != .holo)
            }
        }
        #expect(StickerCatalog.all.allSatisfy { $0.colors.count >= 2 && !$0.hint.isEmpty })
    }

    @Test func titleNames() {
        #expect(TitleCatalog.name("purist") == "Purist")
        #expect(TitleCatalog.name(nil) == nil)
        #expect(TitleCatalog.name("no-such-title") == nil)
    }
}

@Suite struct PixelFontTests {
    @Test func everyGlyphIsSevenEvenRows() {
        for (character, rows) in PixelFont.glyphs {
            #expect(rows.count == PixelFont.height, "'\(character)'")
            let width = rows[0].count
            #expect(width > 0)
            #expect(rows.allSatisfy { $0.count == width }, "'\(character)' has ragged rows")
            #expect(rows.allSatisfy { $0.allSatisfy { $0 == "#" || $0 == "." } }, "'\(character)'")
        }
    }

    @Test func digitsAndLettersAreFiveWide() {
        for character in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ" {
            let rows = PixelFont.glyphs[character]
            #expect(rows != nil, "missing '\(character)'")
            #expect(rows?[0].count == 5, "'\(character)'")
            #expect(rows?.contains { $0.contains("#") } == true, "'\(character)' is blank")
        }
    }

    @Test func widthCountsOneGapBetweenGlyphs() {
        #expect(PixelFont.width(of: "") == 0)
        #expect(PixelFont.width(of: "1") == 5)
        #expect(PixelFont.width(of: "12") == 11)
        #expect(PixelFont.width(of: "1:2") == 5 + 1 + 2 + 1 + 5)
        // Lowercase draws as uppercase; anything unknown falls back to "?".
        #expect(PixelFont.glyph("a") == PixelFont.glyph("A"))
        #expect(PixelFont.glyph("@") == PixelFont.glyph("?"))
    }
}
