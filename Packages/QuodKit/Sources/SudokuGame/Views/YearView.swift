#if os(iOS)
import QuodCore
import SwiftUI

/// The last year as pixels, a square a day: the more solved, the deeper the accent.
struct YearCard: View {
    @Environment(\.theme) private var theme
    let year: PlayYear
    let today: Day
    @State private var chosen: Day?

    private static let cell: CGFloat = 11
    private static let pitch: CGFloat = 14
    private static let top: CGFloat = 16

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    SectionLabel("The last year")
                    Spacer(minLength: 12)
                    caption
                }
                VStack(alignment: .leading, spacing: 6) {
                    SectionLabel("The last year")
                    caption
                }
            }
            ScrollView(.horizontal) { squares }
                .scrollIndicators(.hidden)
                .defaultScrollAnchor(.trailing)
        }
        .card()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("The last year")
        .accessibilityValue("\(plural(year.solved, "puzzle")) on \(plural(year.days.count, "day")), \(Clock.hours(year.seconds)) of play")
    }

    /// The year's totals, or the day tapped.
    private var caption: some View {
        let text = if let chosen {
            if let tally = year.days[chosen] {
                "\(chosen.shortTitle) · \(tally.solved) solved · \(Clock.format(tally.seconds))"
            } else {
                "\(chosen.shortTitle) · none solved"
            }
        } else {
            "\(plural(year.solved, "puzzle")) · \(Clock.hours(year.seconds))"
        }
        return Text(text)
            .font(theme.uiFont(13, weight: .medium))
            .foregroundStyle(chosen == nil ? theme.palette.inkSoft : theme.palette.ink)
            .lineLimit(1)
            .contentTransition(.opacity)
    }

    private var squares: some View {
        // Read here: a Canvas may draw off the main actor.
        let ink = theme.palette.ink, accent = theme.palette.accent, font = theme.uiFont(10, weight: .medium)
        let faint = theme.isDark ? 0.09 : 0.06
        let radius: CGFloat = theme.isPixel ? 0 : 2.5
        return Canvas { [year, today, chosen] context, _ in
            var labelled = -4
            for (column, week) in year.weeks.enumerated() {
                let x = CGFloat(column) * Self.pitch
                // A month is named over the week its first day falls in, when there is room.
                if let first = week.compactMap({ $0 }).first(where: { $0.day == 1 }), column - labelled >= 3, column < year.weeks.count - 1 {
                    labelled = column
                    context.draw(Text(first.monthTitle).font(font).foregroundStyle(ink.opacity(0.5)), at: CGPoint(x: x, y: 0), anchor: .topLeading)
                }
                for (row, day) in week.enumerated() {
                    guard let day else { continue }
                    let rect = CGRect(x: x, y: Self.top + CGFloat(row) * Self.pitch, width: Self.cell, height: Self.cell)
                    let shape = Path(roundedRect: rect, cornerRadius: radius)
                    let solved = year.days[day]?.solved ?? 0
                    context.fill(shape, with: .color(solved == 0 ? ink.opacity(faint) : accent.opacity(solved == 1 ? 0.4 : solved == 2 ? 0.7 : 1)))
                    if day == chosen || (day == today && solved == 0) {
                        context.stroke(Path(roundedRect: rect.insetBy(dx: 0.75, dy: 0.75), cornerRadius: radius),
                                       with: .color(day == chosen ? ink : accent), lineWidth: 1.5)
                    }
                }
            }
        }
        .frame(width: CGFloat(year.weeks.count) * Self.pitch - (Self.pitch - Self.cell),
               height: Self.top + 7 * Self.pitch - (Self.pitch - Self.cell))
        .contentShape(Rectangle())
        .onTapGesture { point in
            let column = Int(point.x / Self.pitch), row = Int((point.y - Self.top) / Self.pitch)
            guard point.y >= Self.top, year.weeks.indices.contains(column), (0..<7).contains(row),
                  let day = year.weeks[column][row] else { return }
            Haptics.shared.play(.tick)
            withAnimation(.easeOut(duration: 0.15)) { chosen = chosen == day ? nil : day }
        }
    }

    private func plural(_ count: Int, _ noun: String) -> String { "\(count) \(noun)\(count == 1 ? "" : "s")" }
}
#endif
