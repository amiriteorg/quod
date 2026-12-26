#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// Tools above, then two rows of keys like a phone keypad: 1–5, then 6–9 and erase.
/// Every numeral stays centered in its key; in pencil mode it steps down to note scale.
struct PadView: View {
    @Environment(\.theme) private var theme
    let session: GameSession
    let prefs: SudokuPreferences
    /// Where a hint is shown: in the tools' place on a phone, so neither the board nor the keys move
    /// for it. False where the hint has room of its own (a wide window).
    var hintReplacesTools = false
    /// Opens the lesson on the technique a hint uses.
    var onExplain: (Technique) -> Void = { _ in }

    var body: some View {
        VStack(spacing: 12) {
            if hintReplacesTools {
                ZStack(alignment: .bottom) {
                    if let hint = session.hint {
                        HintBanner(hint: hint, session: session, onExplain: onExplain)
                            .padding(.horizontal, 4)
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    } else {
                        tools.transition(.opacity)
                    }
                }
            } else {
                tools
            }
            keys
        }
        // Paused, the board is hidden: the pad rests too, so neither a key nor a hint gives it away.
        .disabled(session.isPaused)
        .opacity(session.isPaused ? 0.35 : 1)
        .animation(.easeOut(duration: 0.2), value: session.isPaused)
    }

    // MARK: Tools

    private var tools: some View {
        HStack(spacing: 0) {
            ToolButton(symbol: "arrow.uturn.backward", title: "Undo", enabled: session.canUndo) { session.undo() }
            ToolButton(symbol: "arrow.uturn.forward", title: "Redo", enabled: session.canRedo) { session.redo() }
            ToolButton(symbol: session.mode == .pencil ? "pencil.circle.fill" : "pencil.circle",
                       title: session.mode == .pencil ? "Notes on" : "Notes", isOn: session.mode == .pencil) { session.toggleMode() }
            ToolButton(symbol: session.game.autoNotes ? "square.grid.3x3.fill" : "square.grid.3x3",
                       title: "Auto notes", isOn: session.game.autoNotes) {
                withAnimation(.easeOut(duration: 0.2)) { session.setAutoNotes(!session.game.autoNotes) }
            }
            .accessibilityValue(session.game.autoNotes ? "On" : "Off")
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
                placed: counts[digit],
                countMode: prefs.keyCount,
                isPencil: session.mode == .pencil,
                isFinished: finished.contains(digit),
                isFocus: !session.isPaused && session.focusDigit == digit,
                isArmed: session.armedDigit == digit,
                numberFirst: prefs.numberFirst,
                noteAction: { session.hold(digit) }
            ) {
                session.press(digit)
            }
        }
        return VStack(spacing: 8) {
            HStack(spacing: 8) { ForEach(1...5, id: \.self) { key($0) } }
            HStack(spacing: 8) {
                ForEach(6...9, id: \.self) { key($0) }
                EraseKey { session.erase() }
            }
        }
        // A short phone gives a little of the keys' height to a long hint before the board has to.
        .frame(minHeight: 104, maxHeight: 128)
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
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }
            .foregroundStyle(isOn ? theme.palette.accent : theme.palette.ink.opacity(enabled ? 0.9 : 0.35))
            .frame(maxWidth: .infinity, minHeight: 52)
            .contentShape(Rectangle())
            .hoverWash(RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous))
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
            .hoverWash(RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous))
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
        .accessibilityLabel("Erase")
    }
}

private struct NumberKey: View {
    @Environment(\.theme) private var theme
    let digit: Int
    let placed: Int
    let countMode: KeyCount
    let isPencil: Bool
    let isFinished: Bool
    let isFocus: Bool
    /// Picked up, waiting for the cells it goes in (number first).
    let isArmed: Bool
    let numberFirst: Bool
    /// A long press: toggle this digit's pencil mark without leaving pen mode.
    let noteAction: () -> Void
    let action: () -> Void

    /// Set when a long press has already written the note, so the same touch lifting writes nothing more.
    @State private var notedByLongPress = false

    private var remaining: Int { max(0, 9 - placed) }

    private var countText: String? {
        guard !isPencil else { return nil }
        switch countMode {
        case .remaining: return remaining == 0 ? nil : "\(remaining)"
        case .placed: return "\(placed)"
        case .off: return nil
        }
    }

    private var reservesCountSlot: Bool {
        !isPencil && countMode != .off
    }

    private var accessibilityHintText: String {
        if numberFirst { return isArmed ? "Picked up. Tap the cells it goes in" : "Picks up the number" }
        if isPencil { return "Toggles a pencil mark" }
        switch countMode {
        case .remaining: return "\(remaining) left. Hold for a pencil mark"
        case .placed: return "\(placed) placed. Hold for a pencil mark"
        case .off: return "Hold for a pencil mark"
        }
    }

    var body: some View {
        Button {
            if notedByLongPress {
                notedByLongPress = false
                return
            }
            action()
        } label: {
            ZStack {
                keyShape.fill(isArmed ? theme.palette.accent : theme.palette.surface)
                keyShape.strokeBorder(isFocus ? theme.palette.accent : theme.palette.hairline,
                                      lineWidth: isFocus ? 1.5 : (theme.isPixel ? 2 : 0.5))
                label
            }
            .hoverWash(keyShape)
            .opacity(isFinished ? 0.28 : 1)
            .animation(.easeOut(duration: 0.25), value: isFinished)
            .animation(.easeOut(duration: 0.12), value: isArmed)
        }
        .buttonStyle(.press(scale: 0.94, haptic: nil))
        .simultaneousGesture(
            LongPressGesture(minimumDuration: 0.4)
                // Each new touch starts clean, even if the last one slid off the key after its note.
                .onChanged { _ in notedByLongPress = false }
                .onEnded { _ in
                    notedByLongPress = true
                    noteAction()
                }
        )
        .accessibilityLabel("\(digit)")
        .accessibilityAddTraits(isArmed ? .isSelected : [])
        .accessibilityHint(accessibilityHintText)
        .accessibilityAction(named: "Pencil mark \(digit)") { noteAction() }
    }

    private var numeralInk: Color {
        if isArmed { return theme.palette.accentInk }
        return isPencil ? theme.palette.noteInk : theme.palette.ink
    }

    private var keyShape: RoundedRectangle {
        RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 12, style: .continuous)
    }

    /// Numerals stay centered in every key; in pencil mode they step down to note scale and soften.
    private var label: some View {
        ZStack {
            Group {
                if theme.isPixel {
                    PixelText("\(digit)", pixel: isPencil ? 2 : 3, color: numeralInk)
                } else {
                    Text("\(digit)")
                        .font(DigitFace.key(for: theme.style, size: 27))
                        .foregroundStyle(numeralInk)
                        .scaleEffect(isPencil ? 0.68 : 1)
                }
            }
            .offset(y: reservesCountSlot ? -5 : 0)

            VStack {
                Spacer(minLength: 0)
                Text(countText ?? " ")
                    .font(theme.clockFont(10, weight: .medium))
                    .foregroundStyle(isArmed ? theme.palette.accentInk.opacity(0.85) : theme.palette.inkSoft)
                    .opacity(countText == nil ? 0 : 1)
                    .padding(.bottom, 5)
            }
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.84), value: isPencil)
        .animation(.easeOut(duration: 0.2), value: countMode)
    }
}

/// A faint wash under the pointer, so a mouse can see what it is over. Touch never hovers.
private struct HoverWash<S: Shape>: ViewModifier {
    @Environment(\.theme) private var theme
    @Environment(\.isEnabled) private var isEnabled
    let shape: S
    @State private var hovering = false

    func body(content: Content) -> some View {
        content
            .overlay {
                shape.fill(theme.palette.ink.opacity(hovering && isEnabled ? 0.06 : 0))
                    .allowsHitTesting(false)
            }
            .animation(.easeOut(duration: 0.12), value: hovering)
            .onHover { hovering = $0 }
    }
}

private extension View {
    func hoverWash(_ shape: some Shape) -> some View {
        modifier(HoverWash(shape: shape))
    }
}

/// Explains the next step in plain words, one tap at a time.
struct HintBanner: View {
    @Environment(\.theme) private var theme
    let hint: Hint
    let session: GameSession
    var onExplain: (Technique) -> Void = { _ in }

    var body: some View {
        let corner: CGFloat = theme.isPixel ? 3 : 18
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 7) {
                Image(systemName: isMistake ? "exclamationmark.circle.fill" : "lightbulb.fill")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(isMistake ? theme.palette.error : theme.palette.accent)
                Text(title)
                    .font(theme.uiFont(14, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                if let technique = hint.step?.technique {
                    Button { onExplain(technique) } label: {
                        Image(systemName: "questionmark.circle")
                            .font(.system(size: 14, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                            .frame(width: 28, height: 24)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.press(haptic: nil))
                    .accessibilityLabel("\(technique.title), how it works")
                }
                if let progress {
                    stepDots(current: progress.current, total: progress.total)
                }
                Spacer(minLength: 4)
                Button { withAnimation { session.dismissHint() } } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(theme.palette.inkSoft)
                        .frame(width: 24, height: 24)
                        .background(Circle().fill(theme.palette.surfaceHigh))
                }
                .buttonStyle(.press(haptic: nil))
                .accessibilityLabel("Close hint")
            }

            HStack(alignment: .bottom, spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(message)
                        .font(theme.uiFont(14, weight: .regular))
                        .foregroundStyle(theme.palette.inkSoft)
                        .fixedSize(horizontal: false, vertical: true)
                    if let caption = detailCaption {
                        Text(caption)
                            .font(theme.uiFont(12, weight: .medium))
                            .foregroundStyle(theme.palette.error)
                    }
                }
                Spacer(minLength: 4)
                HStack(spacing: 6) {
                    if hint.canGoBack {
                        Button {
                            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.retreatHint() }
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(theme.palette.ink)
                                .frame(width: 34, height: 34)
                                .background(Circle().fill(theme.palette.surfaceHigh))
                        }
                        .buttonStyle(.press(scale: 0.92, haptic: nil))
                        .accessibilityLabel("Previous hint step")
                    }
                    Button(actionTitle) {
                        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) { session.advanceHint() }
                    }
                    .font(theme.uiFont(14, weight: .semibold))
                    .foregroundStyle(isMistake ? theme.palette.errorInk : theme.palette.accentInk)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(isMistake ? theme.palette.error : theme.palette.accent))
                    .buttonStyle(.press(scale: 0.94, haptic: nil))
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(RoundedRectangle(cornerRadius: corner, style: .continuous).fill(theme.palette.surface))
        .overlay(RoundedRectangle(cornerRadius: corner, style: .continuous)
            .strokeBorder(isMistake ? theme.palette.error.opacity(0.35) : theme.palette.hairline, lineWidth: isMistake ? 1 : 0.5))
    }

    @ViewBuilder
    private func stepDots(current: Int, total: Int) -> some View {
        HStack(spacing: 4) {
            if total <= 5 {
                ForEach(0..<total, id: \.self) { i in
                    Circle()
                        .fill(i == current ? theme.palette.accent : theme.palette.inkFaint.opacity(0.35))
                        .frame(width: i == current ? 6 : 4.5, height: i == current ? 6 : 4.5)
                }
            }
            Text("\(current + 1)/\(total)")
                .font(theme.clockFont(11, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
        }
    }

    private var isMistake: Bool {
        if case .mistake = hint.kind { return true }
        return false
    }

    private var title: String {
        switch hint.kind {
        case .mistake: "Something’s off"
        case .reveal: "A nudge"
        case .steps: hint.step?.technique.title ?? "Hint"
        }
    }

    private var progress: (current: Int, total: Int)? {
        if case let .steps(steps, index, _) = hint.kind, steps.count > 1 { return (index, steps.count) }
        return nil
    }

    private var message: String {
        switch hint.kind {
        case let .mistake(cells):
            guard let first = cells.first else { return "One or more digits don’t belong." }
            let place = "row \(Board.row(first) + 1), column \(Board.col(first) + 1)"
            if cells.count == 1 {
                return "The digit in \(place) doesn’t belong."
            }
            return "\(cells.count) digits don’t belong, starting with \(place)."
        case let .reveal(cell, digit, stage):
            let place = "Row \(Board.row(cell) + 1), column \(Board.col(cell) + 1)"
            return stage == .nudge ? "\(place) can be filled in." : "\(place) is \(digit)."
        case let .steps(steps, index, stage):
            let step = steps[index]
            return stage == .nudge ? step.nudge : step.text
        }
    }

    private var detailCaption: String? {
        guard case let .steps(steps, index, _) = hint.kind else { return nil }
        let step = steps[index]
        return step.placement == nil ? step.eliminationSummary : nil
    }

    private var actionTitle: String {
        switch hint.kind {
        case let .mistake(cells):
            return cells.count == 1 ? "Clear it" : "Clear \(cells.count)"
        case let .reveal(_, digit, stage):
            return stage == .nudge ? "Reveal" : "Place \(digit)"
        case let .steps(steps, index, stage):
            let step = steps[index]
            if step.placement == nil {
                if index + 1 < steps.count {
                    return session.hintAffectsNotes(step) ? "Apply & next" : "Next"
                }
                return "Done"
            } else if stage == .nudge {
                return step.technique == .hiddenSingle ? "Show cell" : "Reveal"
            } else if let p = step.placement {
                return "Place \(p.digit)"
            }
            return "Done"
        }
    }
}
#endif
