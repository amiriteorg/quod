#if os(iOS)
import QuodCore
import QuodOnline
import SwiftUI

/// Settings → Your data: take a copy of everything, or start over on this device.
struct DataSettingsSection: View {
    @Environment(\.theme) private var theme
    @State private var confirmReset = false
    @State private var exportFailed = false
    private let store: SudokuStore = .shared
    private let account: Account = .shared

    var body: some View {
        let solves = store.records.count
        Section {
            Button(action: export) {
                row("Export my data", symbol: "square.and.arrow.up", tint: theme.palette.ink)
            }
            .accessibilityIdentifier("data.export")
            Button { confirmReset = true } label: {
                row("Reset local progress", symbol: "arrow.counterclockwise", tint: theme.palette.error)
            }
            .accessibilityIdentifier("data.reset")
        } header: {
            Text("Your data")
        } footer: {
            Text(exportFailed
                ? "The export couldn’t be written. Try again in a moment."
                : "The export is a plain JSON file of your solves, trophies, look and settings: \(solves) \(solves == 1 ? "solve" : "solves") so far.")
        }
        .listRowBackground(theme.palette.surface)
        .confirmationDialog("Reset local progress?", isPresented: $confirmReset, titleVisibility: .visible) {
            Button("Reset progress", role: .destructive) {
                store.resetProgress()
                Haptics.shared.play(.erase)
            }
        } message: {
            Text(resetMessage)
        }
    }

    private var resetMessage: String {
        let synced = account.isSignedIn
            ? "\n\nYour account keeps its copy: its puzzles and solves come back here on the next sync."
            : ""
        return "Deletes from this iPhone: games in progress, every solve and its time, your streak, bests, accomplishments and trophies.\n\nKeeps your settings, look, stickers, titles and account, and times already on the leaderboard."
            + synced + "\n\nThis can’t be undone. Export first if you might want them."
    }

    /// Build the file now, from what is on the device this moment, and offer it to the share sheet.
    private func export() {
        do {
            let url = try store.makeExport().writeTemporaryFile()
            exportFailed = false
            ShareSheet.present([url])
        } catch {
            exportFailed = true
            Haptics.shared.play(.deny)
        }
    }

    private func row(_ title: String, symbol: String, tint: Color) -> some View {
        HStack(spacing: 12) {
            Image(systemName: symbol)
                .font(theme.uiFont(15, weight: .medium))
                .frame(width: 22)
            Text(title)
                .font(theme.uiFont(16, weight: .regular))
            Spacer()
        }
        .foregroundStyle(tint)
        .contentShape(Rectangle())
    }
}
#endif
