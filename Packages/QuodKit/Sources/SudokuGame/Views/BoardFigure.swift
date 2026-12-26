#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// A board to look at rather than play on, drawn from the same layers as `BoardView`: a lesson
/// position, or a solve being replayed. Its owner says what stands out.
struct BoardFigure: View {
    @Environment(\.theme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Every digit on the board, and which of them were given.
    let digits: [Int]
    var isGiven: (Int) -> Bool = { _ in true }
    var notes: [UInt16] = []
    /// Cells filled with the accent: the player's picks, or the cell a replay is on.
    var picks: Set<Int> = []
    var wrong: Set<Int> = []
    var lens: Int?
    var hint: Hint?
    /// Per-cell counters: bumping one pops or shakes its cell.
    var entries: [Int: Int] = [:]
    var shakes: [Int: Int] = [:]
    var onTap: ((Int) -> Void)?

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let cell = side / 9
            ZStack(alignment: .topLeading) {
                CellGrid { index in
                    CellBackground(fill: fill(index), pulseTrigger: 0, pulseDelay: 0, pulseStrength: 0, reduceMotion: reduceMotion)
                        .frame(width: cell, height: cell)
                }
                pickedCells(cell)
                GridLines(theme: theme)
                if let hint { HintOverlay(hint: hint, cell: cell, digit: { digits[$0] }) }
                CellGrid { index in content(index, cell) }
            }
            .frame(width: side, height: side)
            .clipShape(theme.boardShape)
            .overlay(theme.boardShape.strokeBorder(theme.palette.boxRule, lineWidth: theme.boxRuleWidth))
            .contentShape(Rectangle())
            .onTapGesture { point in
                let row = Int(point.y / cell), col = Int(point.x / cell)
                if (0..<9).contains(row), (0..<9).contains(col) { onTap?(row * 9 + col) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("Sudoku grid")
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private func fill(_ index: Int) -> Color {
        let p = theme.palette
        let base = digits[index] != 0 && isGiven(index) ? p.givenFill : p.cellFill
        if wrong.contains(index) { return base.overlayed(p.errorWash) }
        if let hint {
            if hint.patternCells.contains(index) { return base.overlayed(p.sameWash) }
            if hint.affectedCells.contains(index) { return base.overlayed(p.errorWash) }
            if hint.unitCells.contains(index) { return base.overlayed(p.houseWash) }
        }
        if let lens, digits[index] == lens { return base.overlayed(p.sameWash) }
        return base
    }

    private func pickedCells(_ cell: CGFloat) -> some View {
        let inset: CGFloat = theme.isPixel ? 0 : 1.5
        return ForEach(picks.sorted(), id: \.self) { index in
            RoundedRectangle(cornerRadius: theme.isPixel ? 0 : 5, style: .continuous)
                .fill(wrong.contains(index) ? theme.palette.error : theme.palette.accent)
                .frame(width: cell - inset * 2, height: cell - inset * 2)
                .offset(x: CGFloat(Board.col(index)) * cell + inset, y: CGFloat(Board.row(index)) * cell + inset)
                .transition(reduceMotion ? .identity : .opacity.animation(.easeOut(duration: 0.1)))
        }
    }

    private func content(_ index: Int, _ cell: CGFloat) -> some View {
        let preview = hint?.previewDigit
        return CellContent(
            index: index,
            digit: digits[index],
            notes: digits[index] == 0 && !notes.isEmpty ? notes[index] : 0,
            isGiven: isGiven(index),
            isSelected: picks.contains(index),
            isWrong: wrong.contains(index),
            focusDigit: lens,
            hintPreviewDigit: preview?.cell == index ? preview?.digit : nil,
            hintPatternMask: hint?.patternMask(at: index) ?? 0,
            hintEliminatedMask: hint?.eliminatedMask(at: index) ?? 0,
            size: cell,
            entryTrigger: entries[index] ?? 0,
            pulseTrigger: 0,
            pulseDelay: 0,
            shakeTrigger: shakes[index] ?? 0,
            reduceMotion: reduceMotion)
            .frame(width: cell, height: cell)
            .accessibilityAction { onTap?(index) }
    }
}
#endif
