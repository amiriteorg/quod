#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// The 9×9 grid. Drag across it to move the selection, with a tick per cell.
struct BoardView: View {
    @Environment(\.theme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let session: GameSession
    let prefs: SudokuPreferences
    var hidden = false

    @State private var dragCell: Int?
    /// The cell under the pointer, on a Mac or an iPad with a trackpad.
    @State private var hoverCell: Int?

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let cell = side / 9
            ZStack(alignment: .topLeading) {
                cells(cell: cell)
                hover(cell: cell)
                selection(cell: cell)
                GridLines(theme: theme)
                    .allowsHitTesting(false)
                if let hint = session.hint, !hidden {
                    HintOverlay(hint: hint, cell: cell, digit: session.game.digit(at:))
                        .allowsHitTesting(false)
                }
                digits(cell: cell)
                    .opacity(hidden ? 0 : 1)
                    .blur(radius: hidden ? 8 : 0)
            }
            .frame(width: side, height: side)
            .clipShape(boardShape)
            .overlay(boardShape.strokeBorder(theme.palette.boxRule, lineWidth: theme.boxRuleWidth))
            .contentShape(Rectangle())
            .gesture(drag(cell: cell))
            .onContinuousHover { phase in
                if case let .active(point) = phase { hoverCell = cellIndex(at: point, cell: cell) } else { hoverCell = nil }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("Sudoku grid")
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private var boardShape: RoundedRectangle { theme.boardShape }

    // MARK: Layers

    private func cells(cell: CGFloat) -> some View {
        let game = session.game
        let selected = game.selected
        let focus = prefs.highlightSame ? session.focusDigit : nil
        let hint = session.hint
        return CellGrid { index in
            CellBackground(
                fill: background(index, game: game, selected: selected, focus: focus, hint: hint),
                pulseTrigger: session.cellPulse[index],
                pulseDelay: session.pulse.delays[index] ?? 0,
                pulseStrength: session.pulse.strength,
                reduceMotion: reduceMotion)
                .frame(width: cell, height: cell)
        }
        .allowsHitTesting(false)
    }

    private func background(_ index: Int, game: SavedGame, selected: Int?, focus: Int?, hint: Hint?) -> Color {
        let p = theme.palette
        let base = game.isGiven(index) ? p.givenFill : p.cellFill
        if hidden { return base }
        if let hint {
            if hint.mistakeCells.contains(index) { return base.overlayed(p.errorWash) }
            if hint.patternCells.contains(index) { return base.overlayed(p.sameWash) }
            if hint.affectedCells.contains(index) { return base.overlayed(p.errorWash) }
            if hint.unitCells.contains(index) { return base.overlayed(p.houseWash) }
        }
        if prefs.checkMistakes && game.isWrong(index) { return base.overlayed(p.errorWash) }
        if let focus, game.digit(at: index) == focus { return base.overlayed(p.sameWash) }
        if prefs.highlightHouse, let s = selected, Board.sees(s, index) { return base.overlayed(p.houseWash) }
        return base
    }

    /// The selection is one shape that glides between cells.
    @ViewBuilder
    private func selection(cell: CGFloat) -> some View {
        if let s = session.game.selected, !hidden {
            let inset: CGFloat = theme.isPixel ? 0 : 1.5
            let wrong = (prefs.checkMistakes && session.game.isWrong(s))
                || (session.hint?.mistakeCells.contains(s) ?? false)
            RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 5, style: .continuous)
                .fill(wrong ? theme.palette.error : theme.palette.accent)
                .animation(.easeOut(duration: 0.15), value: wrong)
                .frame(width: cell - inset * 2, height: cell - inset * 2)
                .offset(x: CGFloat(Board.col(s)) * cell + inset, y: CGFloat(Board.row(s)) * cell + inset)
                .animation(reduceMotion ? nil : .spring(response: 0.22, dampingFraction: 0.92), value: s)
                .allowsHitTesting(false)
        }
    }

    /// A soft ring on the cell a click would select.
    @ViewBuilder
    private func hover(cell: CGFloat) -> some View {
        if let h = hoverCell, h != session.game.selected, !hidden, !session.isSolved {
            let inset: CGFloat = theme.isPixel ? 0 : 1.5
            RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 5, style: .continuous)
                .strokeBorder(theme.palette.accent.opacity(0.5), lineWidth: 1.5)
                .frame(width: cell - inset * 2, height: cell - inset * 2)
                .offset(x: CGFloat(Board.col(h)) * cell + inset, y: CGFloat(Board.row(h)) * cell + inset)
                .allowsHitTesting(false)
        }
    }

    private func digits(cell: CGFloat) -> some View {
        let game = session.game
        let selected = game.selected
        let focus = prefs.highlightSame ? session.focusDigit : nil
        let hint = session.hint
        let preview = hint?.previewDigit
        let conflicts = prefs.highlightConflicts ? game.conflictingCells : []
        return CellGrid { index in
            CellContent(
                index: index,
                digit: game.digit(at: index),
                notes: game.displayedNotes(at: index),
                isGiven: game.isGiven(index),
                isSelected: index == selected,
                isWrong: (prefs.checkMistakes && game.isWrong(index)) || (hint?.mistakeCells.contains(index) ?? false),
                isConflict: conflicts.contains(index),
                focusDigit: focus,
                hintPreviewDigit: preview?.cell == index ? preview?.digit : nil,
                hintPatternMask: hint?.patternMask(at: index) ?? 0,
                hintEliminatedMask: hint?.eliminatedMask(at: index) ?? 0,
                size: cell,
                entryTrigger: session.cellEntry[index],
                pulseTrigger: session.cellPulse[index],
                pulseDelay: session.pulse.delays[index] ?? 0,
                shakeTrigger: session.cellShake[index],
                reduceMotion: reduceMotion)
                .frame(width: cell, height: cell)
                .accessibilityAction { session.tap(index) }
        }
        .allowsHitTesting(false)
    }

    // MARK: Touch

    private func drag(cell: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                let index = cellIndex(at: value.location, cell: cell)
                guard let index, index != dragCell else { return }
                dragCell = index
                session.select(index)
            }
            .onEnded { _ in
                // A picked-up digit goes in where the finger lifts, so a slide can still aim it.
                if let dragCell, session.armedDigit != nil { session.tap(dragCell) }
                dragCell = nil
            }
    }

    private func cellIndex(at point: CGPoint, cell: CGFloat) -> Int? {
        let col = Int(point.x / cell), row = Int(point.y / cell)
        guard (0..<9).contains(col), (0..<9).contains(row) else { return nil }
        return row * 9 + col
    }
}

/// What a hint points at, drawn over the board: its house, the pattern, the cells it clears, the target.
struct HintOverlay: View {
    @Environment(\.theme) private var theme
    let hint: Hint
    let cell: CGFloat
    /// The digit a cell holds, 0 when open.
    let digit: (Int) -> Int

    var body: some View {
        let corner: CGFloat = theme.isPixel ? 0 : 6

        // Framing house outline (row, column, or 3×3 box) as one crisp rectangle.
        if !hint.unitCells.isEmpty {
            let rows = hint.unitCells.map(Board.row)
            let cols = hint.unitCells.map(Board.col)
            if let minR = rows.min(), let maxR = rows.max(), let minC = cols.min(), let maxC = cols.max() {
                let inset: CGFloat = 1
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .strokeBorder(theme.palette.accent.opacity(0.55), lineWidth: 2)
                    .frame(
                        width: CGFloat(maxC - minC + 1) * cell - inset * 2,
                        height: CGFloat(maxR - minR + 1) * cell - inset * 2
                    )
                    .offset(x: CGFloat(minC) * cell + inset, y: CGFloat(minR) * cell + inset)
                    .transition(.opacity)
            }
        }

        // Wrong cells flagged by a mistake hint.
        ForEach(Array(hint.mistakeCells).sorted(), id: \.self) { index in
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(theme.palette.error, lineWidth: 2.2)
                .frame(width: cell - 3, height: cell - 3)
                .offset(x: CGFloat(Board.col(index)) * cell + 1.5, y: CGFloat(Board.row(index)) * cell + 1.5)
                .transition(.opacity)
        }

        // Pattern cells (solid accent) and blocking proof digits (soft accent).
        ForEach(Array(hint.patternCells).sorted(), id: \.self) { index in
            let isFilledProof = digit(index) != 0
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(
                    theme.palette.accent.opacity(isFilledProof ? 0.65 : 1.0),
                    lineWidth: isFilledProof ? 1.5 : 2
                )
                .frame(width: cell - 3, height: cell - 3)
                .offset(x: CGFloat(Board.col(index)) * cell + 1.5, y: CGFloat(Board.row(index)) * cell + 1.5)
                .transition(.opacity)
        }

        // Affected elimination cells outside the pattern (dashed error border).
        let pureAffected = hint.affectedCells.subtracting(hint.patternCells)
        ForEach(Array(pureAffected).sorted(), id: \.self) { index in
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(theme.palette.error.opacity(0.75), style: StrokeStyle(lineWidth: 1.75, dash: [4, 3]))
                .frame(width: cell - 3, height: cell - 3)
                .offset(x: CGFloat(Board.col(index)) * cell + 1.5, y: CGFloat(Board.row(index)) * cell + 1.5)
                .transition(.opacity)
        }

        // Primary placement / reveal target cell.
        if let target = hint.targetCell {
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(theme.palette.accent, lineWidth: 2.5)
                .frame(width: cell - 2.5, height: cell - 2.5)
                .offset(x: CGFloat(Board.col(target)) * cell + 1.25, y: CGFloat(Board.row(target)) * cell + 1.25)
                .transition(.opacity)
        }
    }
}

extension Theme {
    var boardShape: RoundedRectangle {
        RoundedRectangle(cornerRadius: style == .clean ? 10 : isPixel ? 0 : 2, style: .continuous)
    }
}

// MARK: - Cell layers

/// Nine rows of nine, laid out for real so each cell's frame (and VoiceOver focus) is where it is drawn.
struct CellGrid<Cell: View>: View {
    @ViewBuilder let cell: (Int) -> Cell

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<9, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<9, id: \.self) { col in
                        cell(row * 9 + col)
                    }
                }
            }
        }
    }
}

struct CellBackground: View {
    @Environment(\.theme) private var theme
    let fill: Color
    let pulseTrigger: Int
    let pulseDelay: Double
    let pulseStrength: Double
    let reduceMotion: Bool

    var body: some View {
        let accent = theme.palette.accent
        Rectangle()
            .fill(fill)
            .animation(.easeOut(duration: 0.12), value: fill)
            .keyframeAnimator(initialValue: 0.0, trigger: pulseTrigger) { content, glow in
                content.overlay(accent.opacity(glow))
            } keyframes: { _ in
                KeyframeTrack {
                    if pulseTrigger > 0 && !reduceMotion && pulseStrength > 0 {
                        if pulseDelay > 0 {
                            LinearKeyframe(0, duration: pulseDelay)
                        } else {
                            MoveKeyframe(0)
                        }
                        CubicKeyframe(pulseStrength, duration: 0.14)
                        CubicKeyframe(0, duration: 0.5)
                    } else {
                        MoveKeyframe(0)
                    }
                }
            }
    }
}

struct CellContent: View {
    @Environment(\.theme) private var theme
    let index: Int
    let digit: Int
    let notes: UInt16
    let isGiven: Bool
    let isSelected: Bool
    let isWrong: Bool
    /// The digit repeats in its row, column or box: shown in the error ink with an underline, never by color alone.
    var isConflict = false
    let focusDigit: Int?
    let hintPreviewDigit: Int?
    let hintPatternMask: UInt16
    let hintEliminatedMask: UInt16
    let size: CGFloat
    let entryTrigger: Int
    let pulseTrigger: Int
    let pulseDelay: Double
    let shakeTrigger: Int
    let reduceMotion: Bool

    var body: some View {
        let displayedNotes = notes | hintPatternMask | hintEliminatedMask
        ZStack {
            if digit != 0 {
                DigitGlyph(digit: digit, size: size, isGiven: isGiven, color: ink)
                    .animation(.easeOut(duration: 0.12), value: isSelected)
                    .animation(.easeOut(duration: 0.12), value: isWrong)
                if isConflict { conflictMark }
            } else if let preview = hintPreviewDigit {
                DigitGlyph(
                    digit: preview,
                    size: size,
                    isGiven: false,
                    color: (isSelected ? theme.palette.accentInk : theme.palette.accent).opacity(0.72)
                )
                .transition(.scale(scale: 0.85).combined(with: .opacity))
            } else if displayedNotes != 0 {
                NotesGrid(
                    notes: displayedNotes,
                    size: size,
                    focusDigit: focusDigit,
                    isSelected: isSelected,
                    hintPatternMask: hintPatternMask,
                    hintEliminatedMask: hintEliminatedMask
                )
            }
        }
        // Pop in when a digit is written. MoveKeyframe starts directly at 0.84 on frame 0 so the
        // numeral never flashes at full size before shrinking, and the per-cell trigger only fires
        // on writes that do not already pulse this cell.
        .keyframeAnimator(initialValue: 1.0, trigger: entryTrigger) { content, scale in
            content.scaleEffect(scale)
        } keyframes: { _ in
            KeyframeTrack {
                if entryTrigger > 0 && digit != 0 && !reduceMotion {
                    MoveKeyframe(0.84)
                    SpringKeyframe(1, duration: 0.22, spring: .init(response: 0.2, dampingRatio: 0.86))
                } else {
                    MoveKeyframe(1)
                }
            }
        }
        .keyframeAnimator(initialValue: 1.0, trigger: pulseTrigger) { content, scale in
            content.scaleEffect(scale)
        } keyframes: { _ in
            KeyframeTrack {
                if pulseTrigger > 0 && !reduceMotion && digit != 0 {
                    if pulseDelay > 0 {
                        LinearKeyframe(1, duration: pulseDelay)
                    } else {
                        MoveKeyframe(0.88)
                    }
                    CubicKeyframe(1.06, duration: 0.16)
                    SpringKeyframe(1, duration: 0.34, spring: .init(response: 0.3, dampingRatio: 0.9))
                } else {
                    MoveKeyframe(1)
                }
            }
        }
        .keyframeAnimator(initialValue: 0.0, trigger: shakeTrigger) { content, x in
            content.offset(x: x)
        } keyframes: { _ in
            KeyframeTrack {
                if shakeTrigger > 0 && !reduceMotion {
                    LinearKeyframe(-2.5, duration: 0.05)
                    LinearKeyframe(2.5, duration: 0.07)
                    LinearKeyframe(-1.2, duration: 0.06)
                    SpringKeyframe(0, duration: 0.18)
                } else {
                    MoveKeyframe(0)
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private var ink: Color {
        let p = theme.palette
        if isSelected { return p.accentInk }
        if isWrong || isConflict { return p.error }
        return isGiven ? p.givenInk : p.userInk
    }

    /// A short rule under a clashing digit, so the conflict reads without color.
    @ViewBuilder
    private var conflictMark: some View {
        if isConflict {
            RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 1, style: .continuous)
                .fill(isSelected ? theme.palette.accentInk : theme.palette.error)
                .frame(width: size * 0.36, height: max(1.5, size * 0.05))
                .padding(.bottom, size * 0.1)
                .frame(width: size, height: size, alignment: .bottom)
                .transition(.opacity)
        }
    }

    private var label: String {
        let place = "Row \(Board.row(index) + 1), column \(Board.col(index) + 1)"
        if digit != 0 {
            return "\(place), \(digit)\(isGiven ? ", given" : "")\(isWrong ? ", wrong" : "")\(isConflict ? ", repeats in its row, column or box" : "")"
        }
        if notes != 0 { return "\(place), notes \(Board.digits(in: notes).map(String.init).joined(separator: " "))" }
        return "\(place), empty"
    }
}

/// A numeral in the board's face: Inter Display, Libre Baskerville, or the pixel bitmap.
struct DigitGlyph: View {
    @Environment(\.theme) private var theme
    let digit: Int
    let size: CGFloat
    let isGiven: Bool
    let color: Color

    var body: some View {
        if theme.isPixel {
            let pixel = max(1, (size * 0.62 / 7).rounded(.down))
            PixelText("\(digit)", pixel: pixel, color: color)
        } else {
            Text("\(digit)")
                .font(DigitFace.digit(for: theme.style, size: size * (theme.style == .book ? 0.6 : 0.62), given: isGiven))
                .foregroundStyle(color)
                .offset(y: theme.style == .book ? size * 0.02 : 0)
        }
    }
}

/// Pencil marks parked in their keypad positions, 1 top-left to 9 bottom-right.
private struct NotesGrid: View {
    @Environment(\.theme) private var theme
    let notes: UInt16
    let size: CGFloat
    let focusDigit: Int?
    let isSelected: Bool
    var hintPatternMask: UInt16 = 0
    var hintEliminatedMask: UInt16 = 0

    var body: some View {
        let third = size / 3
        let font = DigitFace.note(for: theme.style, size: size * 0.24)
        ZStack(alignment: .topLeading) {
            ForEach(Board.digits(in: notes), id: \.self) { digit in
                let bit = Board.bit(digit)
                let isEliminated = hintEliminatedMask & bit != 0
                let isPattern = !isEliminated && (hintPatternMask & bit != 0)
                let isFocus = !isEliminated && !isPattern && digit == focusDigit
                Text("\(digit)")
                    .font(font)
                    .foregroundStyle(noteColor(isEliminated: isEliminated, isPattern: isPattern, isFocus: isFocus))
                    .frame(width: third * 0.82, height: third * 0.82)
                    .background {
                        if isEliminated {
                            Circle()
                                .fill(theme.palette.error.opacity(isSelected ? 0.28 : 0.18))
                        } else if isPattern {
                            Circle()
                                .fill(isSelected ? theme.palette.accentInk.opacity(0.22) : theme.palette.accent)
                        } else if isFocus && !isSelected {
                            Circle()
                                .fill(theme.palette.accent)
                        }
                    }
                    .overlay {
                        if isEliminated {
                            Capsule()
                                .fill(theme.palette.error)
                                .frame(width: third * 0.72, height: max(1.1, size * 0.032))
                                .rotationEffect(.degrees(-45))
                        }
                    }
                    .frame(width: third, height: third)
                    .offset(x: CGFloat((digit - 1) % 3) * third, y: CGFloat((digit - 1) / 3) * third)
            }
        }
        .frame(width: size, height: size, alignment: .topLeading)
        .padding(1)
    }

    private func noteColor(isEliminated: Bool, isPattern: Bool, isFocus: Bool) -> Color {
        if isEliminated { return isSelected ? theme.palette.accentInk : theme.palette.error }
        if isPattern { return theme.palette.accentInk }
        if isSelected || isFocus { return theme.palette.accentInk }
        return theme.palette.noteInk
    }
}

/// Thin rules between cells, heavy rules between boxes.
struct GridLines: View {
    let theme: Theme

    var body: some View {
        Canvas { context, size in
            let cell = size.width / 9
            var thin = Path()
            var thick = Path()
            for i in 1..<9 {
                let p = CGFloat(i) * cell
                var line = Path()
                line.move(to: CGPoint(x: p, y: 0)); line.addLine(to: CGPoint(x: p, y: size.height))
                line.move(to: CGPoint(x: 0, y: p)); line.addLine(to: CGPoint(x: size.width, y: p))
                if i % 3 == 0 { thick.addPath(line) } else { thin.addPath(line) }
            }
            context.stroke(thin, with: .color(theme.palette.rule), lineWidth: theme.ruleWidth)
            context.stroke(thick, with: .color(theme.palette.boxRule), lineWidth: theme.boxRuleWidth)
        }
    }
}

extension Color {
    /// `self` with a translucent wash composited on top, as one opaque color so fills animate cleanly.
    func overlayed(_ wash: Color) -> Color {
        let env = EnvironmentValues()
        let base = resolve(in: env)
        let top = wash.resolve(in: env)
        let a = top.opacity
        return Color(.sRGB,
                     red: Double(base.red * (1 - a) + top.red * a),
                     green: Double(base.green * (1 - a) + top.green * a),
                     blue: Double(base.blue * (1 - a) + top.blue * a),
                     opacity: 1)
    }
}
#endif
