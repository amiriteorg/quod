import SwiftUI

/// One thing a player can do to the board from a keyboard or a menu. The Mac menu bar and every
/// hardware keyboard (Mac, iPad, iPhone) go through `GameSession.perform`, so they always agree.
public enum PlayAction: Equatable, Sendable {
    /// A digit: written in pen, or toggled as a note in notes mode.
    case enter(Int)
    /// A note, whatever the mode.
    case note(Int)
    case move(rows: Int, cols: Int)
    /// The next or previous cell without a digit, in reading order.
    case nextEmpty
    case previousEmpty
    case erase
    case undo
    case redo
    case togglePause
    case toggleNotesMode
    case hint
    case advanceHint
    case dismissHint
}

/// The keyboard map for play.
///
/// | Keys | Action |
/// |---|---|
/// | 1–9, main row or keypad | digit (a note in notes mode) |
/// | Shift or Option + 1–9 | note, without switching modes |
/// | Arrows | move, wrapping at the edges |
/// | Tab, Shift-Tab | next, previous empty cell |
/// | Delete, Forward Delete | erase |
/// | ⌘Z, ⇧⌘Z (and U or Z) | undo, redo |
/// | N | notes mode |
/// | H | hint |
/// | Space | pause or resume |
/// | Return or Enter, Escape | next hint step, close hint |
public enum PlayKeys {
    /// The action for a key press, or nil to leave the key to the system.
    public static func action(key: KeyEquivalent, characters: String, modifiers: EventModifiers) -> PlayAction? {
        if modifiers.contains(.control) { return nil }
        let letter = characters.lowercased()
        if modifiers.contains(.command) {
            // Every other ⌘ combination belongs to the menus and the system.
            guard letter == "z" else { return nil }
            return modifiers.contains(.shift) ? .redo : .undo
        }
        let keyDigit = digit(String(key.character)), typedDigit = digit(characters)
        if let digit = keyDigit ?? typedDigit {
            // The key carries the digit before Shift or Option, so a held modifier means a note. On
            // a layout whose top row needs Shift for digits (AZERTY), the key is "&" and only the
            // typed characters hold the digit: that Shift is how a digit is typed, not a note.
            let modified = modifiers.contains(.shift) || modifiers.contains(.option)
            return modified && keyDigit != nil ? .note(digit) : .enter(digit)
        }
        switch key {
        case .upArrow: return .move(rows: -1, cols: 0)
        case .downArrow: return .move(rows: 1, cols: 0)
        case .leftArrow: return .move(rows: 0, cols: -1)
        case .rightArrow: return .move(rows: 0, cols: 1)
        case .delete, .deleteForward, forwardDelete: return .erase
        case .tab: return modifiers.contains(.shift) ? .previousEmpty : .nextEmpty
        case .space: return .togglePause
        case .return, keypadEnter: return .advanceHint
        case .escape: return .dismissHint
        case backTab: return .previousEmpty
        default: break
        }
        switch letter {
        case "n": return .toggleNotesMode
        case "u", "z": return .undo
        case "h": return .hint
        default: return nil
        }
    }

    /// 1–9, or nil.
    private static func digit(_ text: String) -> Int? {
        guard let digit = Int(text), (1...9).contains(digit) else { return nil }
        return digit
    }

    /// Forward Delete as UIKit delivers it. SwiftUI's `.deleteForward` is AppKit's U+F728.
    private static let forwardDelete = KeyEquivalent("\u{7F}")
    private static let keypadEnter = KeyEquivalent("\u{3}")
    private static let backTab = KeyEquivalent("\u{19}")
}
