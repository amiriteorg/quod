#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// Tools above, then two rows of keys like a phone keypad: 1–5, then 6–9 and erase.
/// In pencil mode each number slides to its pencil-mark corner.
struct PadView: View {
    @Environment(\.theme) private var theme
    let session: GameSession
    let prefs: SudokuPreferences

    var body: some View {
        VStack(spacing: 12) {
            tools
            keys
            autoNotes
        }
    }

    // MARK: Tools

    private var tools: some View {
        HStack(spacing: 0) {
            ToolButton(symbol: "arrow.uturn.backward", title: "Undo", enabled: session.canUndo) { session.undo() }
            ToolButton(symbol: session.mode == .pencil ? "pencil.circle.fill" : "pencil.circle",
                       title: session.mode == .pencil ? "Notes on" : "Notes", isOn: session.mode == .pencil) { session.toggleMode() }
            ToolButton(symbol: session.hint == nil ? "lightbulb" : "lightbulb.fill", title: "Hint", isOn: session.hint != nil) {
                withAnimation(.spring(response: 0.32, dampingFraction: 0.9)) { session.requestHint() }
            }
        }
    }

    // MARK: Keys

    private var keys: some View {
        let counts = session.game.digitCounts
        let finished = prefs.dimFinishedDigits ? session.finishedDigits : []
        func key(_ digit: Int) -> some View {
            NumberKey(
                digit: digit,
                remaining: max(0, 9 - counts[digit]),
                isPencil: session.mode == .pencil,
                isFinished: finished.contains(digit),
                isFocus: session.focusDigit == digit
            ) {
                session.enter(digit)
            }
        }
        return VStack(spacing: 8) {
            HStack(spacing: 8) { ForEach(1...5, id: \.self) { key($0) } }
            HStack(spacing: 8) {
                ForEach(6...9, id: \.self) { key($0) }
                EraseKey { session.erase() }
            }
        }
        .frame(height: 124)
    }

    private var autoNotes: some View {
        Button {
            withAnimation(.easeOut(duration: 0.2)) { session.setAutoNotes(!session.game.autoNotes) }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: session.game.autoNotes ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(session.game.autoNotes ? theme.palette.accent : theme.palette.inkFaint)
                    .contentTransition(.symbolEffect(.replace))
                Text("Auto notes")
                    .font(theme.uiFont(14))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .contentShape(Capsule())
        }
        .buttonStyle(.press(scale: 0.96, haptic: nil))
        .accessibilityValue(session.game.autoNotes ? "On" : "Off")
    }
}

private struct ToolButton: View {
    @Environment(\.theme) private var theme
    let symbol: String
    let title: String
    var isOn = false
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.system(size: 22, weight: .regular))
                    .symbolRenderingMode(.hierarchical)
                    .contentTransition(.symbolEffect(.replace.downUp))
                    .frame(height: 26)
                Text(title)
                    .font(theme.uiFont(12, weight: .medium))
            }
            .foregroundStyle(isOn ? theme.palette.accent : theme.palette.ink.opacity(enabled ? 0.9 : 0.35))
            .frame(maxWidth: .infinity, minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.press(scale: 0.9, haptic: nil))
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

private struct EraseKey: View {
    @Environment(\.theme) private var theme
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous).fill(theme.palette.surface)
                RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous)
                    .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5)
                Image(systemName: "delete.left")
                    .font(.system(size: 22, weight: .regular))
                    .foregroundStyle(theme.palette.ink)
            }
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
        .accessibilityLabel("Erase")
    }
}

private struct NumberKey: View {
    @Environment(\.theme) private var theme
    let digit: Int
    let remaining: Int
    let isPencil: Bool
    let isFinished: Bool
    let isFocus: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            GeometryReader { proxy in
                let w = proxy.size.width, h = proxy.size.height
                ZStack {
                    keyShape.fill(theme.palette.surface)
                    keyShape.strokeBorder(isFocus ? theme.palette.accent : theme.palette.hairline,
                                          lineWidth: isFocus ? 1.5 : (theme.isPixel ? 2 : 0.5))
                    label(width: w, height: h)
                }
            }
            .opacity(isFinished ? 0.28 : 1)
            .animation(.easeOut(duration: 0.25), value: isFinished)
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
        .accessibilityLabel("\(digit)")
        .accessibilityHint(isPencil ? "Toggles a pencil mark" : "\(remaining) left")
    }

    private var keyShape: RoundedRectangle {
        RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous)
    }

    /// In pencil mode the numeral shrinks into its corner, like the mark it will make.
    @ViewBuilder
    private func label(width: CGFloat, height: CGFloat) -> some View {
        let col = CGFloat((digit - 1) % 3), row = CGFloat((digit - 1) / 3)
        let pencilOffset = CGSize(width: (col - 1) * width * 0.28, height: (row - 1) * height * 0.26 - 2)
        VStack(spacing: 2) {
            Group {
                if theme.isPixel {
                    PixelText("\(digit)", pixel: isPencil ? 1.5 : 3, color: theme.palette.ink)
                } else {
                    Text("\(digit)")
                        .font(DigitFace.key(for: theme.style, size: 27))
                        .foregroundStyle(theme.palette.ink)
                        .scaleEffect(isPencil ? 0.52 : 1)
                }
            }
            .offset(isPencil ? pencilOffset : .zero)
            Text(remaining == 0 ? " " : "\(remaining)")
                .font(theme.clockFont(10, weight: .medium))
                .foregroundStyle(theme.palette.inkFaint)
                .opacity(isPencil ? 0 : 1)
        }
        .animation(.spring(response: 0.34, dampingFraction: 0.72), value: isPencil)
    }
}

/// Explains the next step in plain words, one tap at a time.
struct HintBanner: View {
    @Environment(\.theme) private var theme
    let hint: Hint
    let session: GameSession

    var body: some View {
        HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(title)
                        .font(theme.uiFont(15, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    if let progress {
                        Text(progress)
                            .font(theme.clockFont(12, weight: .medium))
                            .foregroundStyle(theme.palette.inkFaint)
                    }
                }
                Text(message)
                    .font(theme.uiFont(14, weight: .regular))
                    .foregroundStyle(theme.palette.inkSoft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
            Button(actionTitle) {
                withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.advanceHint() }
            }
            .font(theme.uiFont(15, weight: .semibold))
            .foregroundStyle(theme.palette.accentInk)
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(Capsule().fill(theme.palette.accent))
            .buttonStyle(.press(scale: 0.94))
        }
        .padding(.leading, 16)
        .padding(.trailing, 10)
        .padding(.vertical, 12)
        .background(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous).fill(theme.palette.surface))
        .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 3 : 18, style: .continuous)
            .strokeBorder(theme.palette.hairline, lineWidth: 0.5))
        .overlay(alignment: .topTrailing) {
            Button { withAnimation { session.dismissHint() } } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(theme.palette.inkSoft)
                    .frame(width: 22, height: 22)
                    .background(Circle().fill(theme.palette.surfaceHigh))
            }
            .buttonStyle(.press(haptic: nil))
            .offset(x: 6, y: -8)
            .accessibilityLabel("Close hint")
        }
    }

    private var title: String {
        switch hint.kind {
        case .mistake: "Something’s off"
        case .reveal: "A nudge"
        case .steps: hint.step?.technique.title ?? "Hint"
        }
    }

    private var progress: String? {
        if case let .steps(steps, index) = hint.kind, steps.count > 1 { return "\(index + 1)/\(steps.count)" }
        return nil
    }

    private var message: String {
        switch hint.kind {
        case let .mistake(cell): "The digit in row \(Board.row(cell) + 1), column \(Board.col(cell) + 1) doesn’t belong."
        case let .reveal(cell, _): "Row \(Board.row(cell) + 1), column \(Board.col(cell) + 1) can be filled in."
        case .steps: hint.step?.text ?? ""
        }
    }

    private var actionTitle: String {
        switch hint.kind {
        case .mistake: "Clear it"
        case let .reveal(_, digit): "Place \(digit)"
        case let .steps(steps, index):
            if index + 1 < steps.count { "Next" } else if let p = steps[index].placement { "Place \(p.digit)" } else { "Done" }
        }
    }
}
#endif
