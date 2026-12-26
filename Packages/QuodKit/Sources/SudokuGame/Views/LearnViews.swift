#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

/// The way into Learn from Today: how far along, and what comes next.
struct LearnCard: View {
    @Environment(\.theme) private var theme
    let learn: LearnStore

    var body: some View {
        let next = learn.suggested
        HStack(spacing: 14) {
            PatternThumb(technique: next ?? .swordfish)
                .frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 3) {
                Text("Techniques")
                    .font(theme.uiFont(17, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text(detail(next))
                    .font(theme.uiFont(13))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            Spacer()
            Text("\(learn.totalFound)/\(LearnStore.total)")
                .font(theme.clockFont(13, weight: .medium))
                .foregroundStyle(theme.palette.inkSoft)
                .accessibilityLabel("\(learn.totalFound) of \(LearnStore.total) found")
            Image(systemName: "chevron.right")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(theme.palette.inkFaint)
        }
        .card(padding: 16)
    }

    private func detail(_ next: Technique?) -> String {
        guard let next else { return "All of them. Even the swordfish" }
        return learn.totalFound == 0 ? "Learn all eleven, up to the swordfish" : "Next up: \(next.title)"
    }
}

/// Every technique by level, with how many of its positions are found.
struct LearnView: View {
    @Environment(\.theme) private var theme
    let learn: LearnStore
    @State private var open: Technique?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Text("Each has six positions from real puzzles. Find the pattern, then see why it works. A house is any row, column or box.")
                    .font(theme.uiFont(15))
                    .foregroundStyle(theme.palette.inkSoft)
                ForEach(Difficulty.allCases) { level in
                    VStack(alignment: .leading, spacing: 12) {
                        SectionLabel("\(level.title) puzzles")
                        section(Technique.allCases.filter { $0.difficulty == level })
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 8)
            .padding(.bottom, 32)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .scrollIndicators(.hidden)
        .background(ThemedBackground())
        .navigationTitle("Techniques")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $open) { LessonView(technique: $0, learn: learn) }
    }

    private func section(_ techniques: [Technique]) -> some View {
        VStack(spacing: 0) {
            ForEach(techniques) { technique in
                Button { open = technique } label: { row(technique) }
                    .buttonStyle(.press(scale: 0.98))
                if technique != techniques.last {
                    Rectangle().fill(theme.palette.hairline).frame(height: 0.5).padding(.leading, 70)
                }
            }
        }
        .card(padding: 4)
    }

    private func row(_ technique: Technique) -> some View {
        let count = learn.foundCount(technique)
        return HStack(spacing: 14) {
            PatternThumb(technique: technique)
                .frame(width: 40, height: 40)
            VStack(alignment: .leading, spacing: 6) {
                Text(technique.title)
                    .font(theme.uiFont(16, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Pips(count: count, total: Lessons.perTechnique)
            }
            Spacer()
            if learn.isLearned(technique) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(theme.palette.accent)
            } else {
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(technique.title)
        .accessibilityValue("\(count) of \(Lessons.perTechnique) found")
        .accessibilityIdentifier("technique.\(technique.rawValue)")
    }
}

/// Small squares that fill in, like the wordmark's pixels.
struct Pips: View {
    @Environment(\.theme) private var theme
    let count: Int
    let total: Int

    var body: some View {
        HStack(spacing: 4) {
            ForEach(0..<total, id: \.self) { i in
                Rectangle()
                    .fill(i < count ? theme.palette.accent : theme.palette.ink.opacity(0.12))
                    .frame(width: 7, height: 7)
            }
        }
        .accessibilityHidden(true)
    }
}

/// A technique's shape in the pixel language of the daily previews: the pattern in the accent, the
/// cells it clears in soft ink, everything else barely there.
struct PatternThumb: View {
    @Environment(\.theme) private var theme
    let technique: Technique

    var body: some View {
        let lesson = Self.first[technique]
        Canvas { context, size in
            let p = theme.palette
            let gap = size.width * 0.04
            let cell = (size.width - 2 * gap) / 9
            let dot = cell * 0.78
            for index in 0..<81 {
                let row = index / 9, col = index % 9
                let rect = CGRect(x: CGFloat(col) * cell + CGFloat(col / 3) * gap, y: CGFloat(row) * cell + CGFloat(row / 3) * gap,
                                  width: dot, height: dot)
                let color: Color = if lesson?.answer.contains(index) == true {
                    p.accent
                } else if lesson?.step.affectedCells.contains(index) == true
                            || (lesson?.step.placement != nil && lesson?.step.patternCells.contains(index) == true) {
                    p.ink.opacity(0.55)
                } else {
                    p.ink.opacity(theme.isDark ? 0.1 : 0.08)
                }
                context.fill(Path(rect), with: .color(color))
            }
        }
        .accessibilityHidden(true)
    }

    private static let first: [Technique: Lesson] = Dictionary(uniqueKeysWithValues: Technique.allCases.compactMap { t in
        Lessons.lessons(t).first.map { (t, $0) }
    })
}

/// One technique: why it works, then its positions to find it in.
struct LessonView: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    @State private var session: LessonSession
    /// On a short phone the explanation folds away behind a button, so the board and its buttons fit.
    @State private var showsExplanation = false
    private let learn: LearnStore

    init(technique: Technique, learn: LearnStore = .shared) {
        self.learn = learn
        _session = State(initialValue: LessonSession(technique: technique, store: learn))
    }

    var body: some View {
        NavigationStack {
            ViewThatFits(in: .vertical) {
                content(folds: false)
                content(folds: true)
                ScrollView { content(folds: true) }.scrollIndicators(.hidden)
            }
            .frame(maxWidth: 560)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(ThemedBackground())
            .navigationTitle(session.technique.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }.keyboardShortcut(.cancelAction)
                }
            }
        }
        .presentationBackground(theme.palette.background)
        .animation(.easeOut(duration: 0.2), value: session.phase)
        .animation(.easeOut(duration: 0.2), value: session.remark)
    }

    private func content(folds: Bool) -> some View {
        VStack(spacing: folds ? 8 : 14) {
            if !folds || showsExplanation {
                Text(session.technique.explanation)
                    .font(theme.uiFont(14))
                    .foregroundStyle(theme.palette.inkSoft)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 10)
            }
            positions
                .frame(maxWidth: .infinity)
                .overlay(alignment: .trailing) { if folds { explain } }
            board
            footer
        }
        .padding(.horizontal, 10)
        .padding(.top, 4)
        .padding(.bottom, 12)
    }

    private var explain: some View {
        Button { withAnimation(.easeOut(duration: 0.2)) { showsExplanation.toggle() } } label: {
            Image(systemName: showsExplanation ? "questionmark.circle.fill" : "questionmark.circle")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(theme.palette.accent)
                .frame(width: 40, height: 30)
                .contentShape(Rectangle())
        }
        .buttonStyle(.press(haptic: .tick))
        .accessibilityLabel("Why it works")
        .accessibilityValue(showsExplanation ? "Shown" : "Hidden")
    }

    /// The six positions: a filled square is found, the ringed one is on the board.
    private var positions: some View {
        HStack(spacing: 2) {
            ForEach(session.lessons) { lesson in
                let isCurrent = lesson.index == session.index
                Button { session.go(to: lesson.index) } label: {
                    Rectangle()
                        .fill(learn.isFound(lesson) ? theme.palette.accent : theme.palette.ink.opacity(0.12))
                        .frame(width: 12, height: 12)
                        .padding(4)
                        .overlay(Rectangle().strokeBorder(isCurrent ? theme.palette.ink.opacity(0.7) : .clear, lineWidth: 1.5))
                        .frame(width: 34, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.press(scale: 0.9, haptic: nil))
                .accessibilityLabel("Position \(lesson.index + 1)")
                .accessibilityValue(learn.isFound(lesson) ? "Found" : "Not found")
                .accessibilityAddTraits(isCurrent ? .isSelected : [])
            }
        }
    }

    private var board: some View {
        let lesson = session.lesson
        let revealed = session.phase != .looking
        return BoardFigure(
            digits: lesson.board,
            notes: session.showsNotes ? lesson.candidates : [],
            picks: revealed ? [] : session.picks,
            lens: session.lens,
            hint: revealed ? Hint(kind: .steps([lesson.step], index: 0, stage: .detail)) : nil,
            shakes: session.misses,
            onTap: { cell in withAnimation(.easeOut(duration: 0.12)) { session.tap(cell) } })
            .id(lesson.id)
    }

    // MARK: Under the board

    private var footer: some View {
        VStack(spacing: 12) {
            switch session.phase {
            case .looking:
                Text(session.remark ?? session.technique.task(cells: session.lesson.answer.count))
                    .font(theme.uiFont(15, weight: .medium))
                    .foregroundStyle(theme.palette.ink)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity, minHeight: 40)
                if session.showsNotes { lens }
                HStack(spacing: 10) {
                    pill("Nudge", filled: false) { session.nudge() }
                    pill("Show me", filled: false) { session.show() }
                }
            case .found, .shown:
                VStack(spacing: 4) {
                    Text(session.phase == .found ? found : "Here it is")
                        .font(theme.uiFont(17, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Text(session.lesson.step.text)
                        .font(theme.uiFont(14))
                        .foregroundStyle(theme.palette.inkSoft)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                    if let caption = session.lesson.step.eliminationSummary {
                        Text(caption)
                            .font(theme.uiFont(13, weight: .medium))
                            .foregroundStyle(theme.palette.error)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 64)
                HStack(spacing: 10) {
                    if session.phase == .shown { pill("Try again", filled: false) { session.retry() } }
                    if let next = session.nextIndex {
                        pill("Next position", filled: true) { session.go(to: next) }
                    } else {
                        pill("Done", filled: true) { dismiss() }
                    }
                }
            }
        }
        .padding(.horizontal, 10)
        .transition(.opacity)
    }

    private var found: String {
        session.nextIndex == nil && learn.isLearned(session.technique) ? "\(session.technique.title), learned" : "That’s it"
    }

    /// Nine digits; one held up lights its notes everywhere, which is how these are found on paper.
    private var lens: some View {
        HStack(spacing: 4) {
            ForEach(1...9, id: \.self) { digit in
                let isOn = session.lens == digit
                Button { session.toggleLens(digit) } label: {
                    Text("\(digit)")
                        .font(DigitFace.key(for: theme.style, size: 17))
                        .foregroundStyle(isOn ? theme.palette.accentInk : theme.palette.ink)
                        .frame(maxWidth: .infinity, minHeight: 38)
                        .background(RoundedRectangle(cornerRadius: theme.isPixel ? 2 : 9, style: .continuous)
                            .fill(isOn ? theme.palette.accent : theme.palette.surface))
                }
                .buttonStyle(.press(scale: 0.92, haptic: nil))
                .accessibilityLabel("Highlight \(digit)")
                .accessibilityAddTraits(isOn ? .isSelected : [])
            }
        }
    }

    private func pill(_ title: String, filled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(theme.uiFont(16, weight: .semibold))
                .foregroundStyle(filled ? theme.palette.accentInk : theme.palette.ink)
                .frame(maxWidth: .infinity, minHeight: 46)
                .background(Capsule().fill(filled ? theme.palette.accent : theme.palette.surface))
        }
        .buttonStyle(.press(scale: 0.96, haptic: nil))
    }
}
#endif
