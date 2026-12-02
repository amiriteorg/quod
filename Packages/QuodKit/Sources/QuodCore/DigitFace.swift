import CoreText
import Foundation
import SwiftUI

/// Numeral typefaces, bundled under the SIL Open Font License.
///
/// - Clean: **Inter Display** by Rasmus Andersson. SemiBold for printed clues, Regular for the
///   player's pen, Inter Medium (text cut) for tiny pencil marks.
/// - Book: **Libre Baskerville** by Pablo Impallari, with true lining figures so the grid stays even.
/// - Pixel: drawn from `PixelFont`; these fonts are only its fallback.
public enum DigitFace {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var registered = false
    nonisolated(unsafe) private static var cache: [String: CTFont] = [:]

    private static let files = [
        "InterDisplay-Regular.otf", "InterDisplay-Medium.otf", "InterDisplay-SemiBold.otf",
        "Inter-Medium.otf", "LibreBaskerville.ttf",
    ]

    /// Make the bundled faces available to the process. Safe to call more than once.
    public static func register() {
        lock.lock()
        defer { lock.unlock() }
        guard !registered else { return }
        registered = true
        for file in files {
            let name = (file as NSString).deletingPathExtension
            let ext = (file as NSString).pathExtension
            guard let url = Bundle.module.url(forResource: name, withExtension: ext)
                ?? Bundle.module.url(forResource: name, withExtension: ext, subdirectory: "Fonts")
            else { continue }
            CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
        }
    }

    /// A CTFont by PostScript name, optionally at a variable weight and with tabular figures.
    static func font(_ name: String, size: CGFloat, weight: CGFloat? = nil, tabular: Bool = false) -> CTFont {
        register()
        let key = "\(name)|\(size)|\(weight ?? 0)|\(tabular)"
        lock.lock()
        if let hit = cache[key] { lock.unlock(); return hit }
        lock.unlock()

        var attributes: [CFString: Any] = [kCTFontNameAttribute: name]
        if let weight {
            // 'wght'
            attributes[kCTFontVariationAttribute] = [0x7767_6874: weight]
        }
        if tabular {
            attributes[kCTFontFeatureSettingsAttribute] = [[
                kCTFontOpenTypeFeatureTag: "tnum",
                kCTFontOpenTypeFeatureValue: 1,
            ]]
        }
        let descriptor = CTFontDescriptorCreateWithAttributes(attributes as CFDictionary)
        let font = CTFontCreateWithFontDescriptor(descriptor, size, nil)
        lock.lock()
        cache[key] = font
        lock.unlock()
        return font
    }

    /// A numeral in the grid or on the pad.
    public static func digit(for style: BoardStyle, size: CGFloat, given: Bool) -> Font {
        switch style {
        case .clean, .pixel:
            Font(font(given ? "InterDisplay-SemiBold" : "InterDisplay-Regular", size: size))
        case .book:
            Font(font("LibreBaskerville-Regular", size: size * 0.92, weight: given ? 700 : 400))
        }
    }

    /// A number on the keypad.
    public static func key(for style: BoardStyle, size: CGFloat) -> Font {
        switch style {
        case .clean, .pixel: Font(font("InterDisplay-Medium", size: size))
        case .book: Font(font("LibreBaskerville-Regular", size: size * 0.92, weight: 500))
        }
    }

    /// A pencil mark.
    public static func note(for style: BoardStyle, size: CGFloat) -> Font {
        switch style {
        case .clean, .pixel: Font(font("Inter-Medium", size: size, tabular: true))
        case .book: Font(font("LibreBaskerville-Regular", size: size * 0.95, weight: 400))
        }
    }

    /// Timers and best times, with tabular figures so they do not jitter as they count.
    public static func clock(for style: BoardStyle, size: CGFloat, weight: Font.Weight = .semibold) -> Font {
        switch style {
        case .book:
            Font(font("LibreBaskerville-Regular", size: size * 0.92, weight: weight == .regular ? 400 : 600, tabular: true))
        default:
            Font(font(weight == .regular ? "InterDisplay-Regular" : weight == .medium ? "InterDisplay-Medium" : "InterDisplay-SemiBold",
                      size: size, tabular: true))
        }
    }
}
