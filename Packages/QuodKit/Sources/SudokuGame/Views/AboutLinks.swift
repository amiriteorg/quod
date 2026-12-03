#if os(iOS)
import QuodCore
import SwiftUI

/// Quod on the App Store.
enum AppStoreLinks {
    static let appID = "6841768134"
    static let listing = URL(string: "https://apps.apple.com/app/id6841768134")!
    static let writeReview = URL(string: "https://apps.apple.com/app/id6841768134?action=write-review")!
}

/// Settings → About: open the App Store's review page.
struct RateQuodRow: View {
    var body: some View {
        Link(destination: AppStoreLinks.writeReview) {
            AboutLinkLabel(title: "Rate Quod", symbol: "star", external: true)
        }
        .accessibilityHint("Opens the App Store")
    }
}

/// Settings → About: pass Quod on.
struct ShareQuodRow: View {
    static let message = "Quod: three daily Sudoku, graded by the techniques they actually need. Free, with no ads and no tracking."

    var body: some View {
        Button {
            ShareSheet.present([Self.message, AppStoreLinks.listing])
        } label: {
            AboutLinkLabel(title: "Share Quod", symbol: "square.and.arrow.up", external: false)
        }
    }
}

private struct AboutLinkLabel: View {
    @Environment(\.theme) private var theme
    let title: String
    let symbol: String
    let external: Bool

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbol)
                .font(theme.uiFont(15, weight: .medium))
                .foregroundStyle(theme.palette.accent)
                .frame(width: 22)
            Text(title)
                .font(theme.uiFont(16, weight: .regular))
                .foregroundStyle(theme.palette.ink)
            Spacer()
            if external {
                Image(systemName: "arrow.up.right")
                    .font(theme.uiFont(12, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
        }
        .contentShape(Rectangle())
    }
}
#endif
