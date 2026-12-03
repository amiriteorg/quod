import Foundation

public extension GameSession {
    /// Toggle the pencil mark for `digit` in the selected cell, whatever the input mode: a long press
    /// on a number key, so one note never costs two trips to the Notes switch. The mode is left alone.
    func toggleNote(_ digit: Int) {
        guard !isPaused, !isSolved, let cell = selected, (1...9).contains(digit) else { return }
        toggleNote(digit, at: cell)
    }
}
