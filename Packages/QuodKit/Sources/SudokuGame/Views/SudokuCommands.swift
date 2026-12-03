#if os(iOS)
import QuodCore
import SwiftUI

/// What the menu bar shows for the puzzle on screen: enough to title and enable every item.
struct PlayMenuState: Equatable {
    var isPaused = false
    var isSolved = false
    var notesMode = false
    var autoNotes = false
    var canUndo = false
    var canRedo = false
    var isPractice = false

    @MainActor
    init(_ session: GameSession) {
        isPaused = session.isPaused
        isSolved = session.isSolved
        notesMode = session.mode == .pencil
        autoNotes = session.game.autoNotes
        canUndo = session.canUndo
        canRedo = session.canRedo
        isPractice = !session.game.kind.isDaily
    }

    var isPlayable: Bool { !isPaused && !isSolved }
}

/// What the menu bar can do to the puzzle on screen. A `PlayView` publishes one while it is open.
/// It compares by puzzle and state, so the menu bar updates (and its shortcuts re-enable) when
/// either does, and never keeps the actions of a puzzle that has gone.
struct PlayMenuTarget: Equatable {
    let session: ObjectIdentifier
    let state: PlayMenuState
    let perform: (PlayAction) -> Void
    let setAutoNotes: (Bool) -> Void
    let restart: () -> Void
    let newPuzzle: () -> Void
    let showSettings: () -> Void

    static func == (a: Self, b: Self) -> Bool { a.session == b.session && a.state == b.state }
}

/// Opens Settings from wherever the window is.
struct SettingsMenuTarget {
    let show: () -> Void
}

private struct PlayMenuTargetKey: FocusedValueKey {
    typealias Value = PlayMenuTarget
}

private struct SettingsMenuTargetKey: FocusedValueKey {
    typealias Value = SettingsMenuTarget
}

extension FocusedValues {
    var sudokuPlay: PlayMenuTarget? {
        get { self[PlayMenuTargetKey.self] }
        set { self[PlayMenuTargetKey.self] = newValue }
    }

    var sudokuSettings: SettingsMenuTarget? {
        get { self[SettingsMenuTargetKey.self] }
        set { self[SettingsMenuTargetKey.self] = newValue }
    }
}

extension View {
    /// Lets ⌘, open Settings from any tab of the Mac app. Nothing on iPhone, which has no menu bar.
    func settingsCommand(_ isPresented: Binding<Bool>) -> some View {
        #if targetEnvironment(macCatalyst)
        focusedSceneValue(\.sudokuSettings, SettingsMenuTarget { isPresented.wrappedValue = true })
            .sheet(isPresented: isPresented) { SudokuSettingsView() }
        #else
        self
        #endif
    }
}

/// The main play keys, quietly, in a Mac window with room beside the board. The menu bar lists
/// the rest.
struct KeyLegend: View {
    @Environment(\.theme) private var theme

    private static let rows: [(key: String, action: String)] = [
        ("1–9", "Digit"),
        ("⇧ 1–9", "Note"),
        ("Tab", "Next empty cell"),
        ("N", "Notes mode"),
        ("H", "Hint"),
        ("⌘Z", "Undo"),
        ("Space", "Pause"),
    ]

    var body: some View {
        Grid(alignment: .leading, horizontalSpacing: 12, verticalSpacing: 8) {
            ForEach(Self.rows, id: \.key) { row in
                GridRow {
                    Text(row.key)
                        .font(theme.uiFont(11, weight: .semibold))
                        .foregroundStyle(theme.palette.inkSoft)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .frame(minWidth: 24)
                        .background(RoundedRectangle(cornerRadius: theme.isPixel ? 1 : 5, style: .continuous)
                            .strokeBorder(theme.palette.hairline, lineWidth: 1))
                    Text(row.action)
                        .font(theme.uiFont(12))
                        .foregroundStyle(theme.palette.inkFaint)
                }
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Keyboard shortcuts")
    }
}

/// The Mac menu bar: a Game menu with the play shortcuts, and Settings on ⌘,. The app's
/// `MacAppDelegate` finishes it (Undo and Redo into Game, File's document items out). There is
/// no New Window: the Mac app has one scene, since two windows on one puzzle would fight over its save.
public struct SudokuCommands: Commands {
    @FocusedValue(\.sudokuPlay) private var play
    @FocusedValue(\.sudokuSettings) private var settings

    public init() {}

    public var body: some Commands {
        CommandGroup(replacing: .appSettings) {
            Button("Settings…") { (play?.showSettings ?? settings?.show)?() }
                .keyboardShortcut(",", modifiers: .command)
                .disabled(play == nil && settings == nil)
        }
        // There is no help book; the support page is the help.
        CommandGroup(replacing: .help) {
            Link("Quod Support", destination: URL(string: "https://quod.app/support")!)
        }
        // Undo and Redo act on the board. On the Mac the app moves this group into the Game menu
        // (see MacAppDelegate); a second ⌘Z item there would make UIKit drop the whole Game menu.
        CommandGroup(replacing: .undoRedo) {
            let state = play?.state
            Button("Undo") { play?.perform(.undo) }
                .keyboardShortcut("z", modifiers: .command)
                .disabled(!(state.map { $0.isPlayable && $0.canUndo } ?? false))
            Button("Redo") { play?.perform(.redo) }
                .keyboardShortcut("z", modifiers: [.command, .shift])
                .disabled(!(state.map { $0.isPlayable && $0.canRedo } ?? false))
        }

        CommandMenu("Game") {
            let state = play?.state
            let playable = state?.isPlayable ?? false

            Button(state?.isPaused == true ? "Resume" : "Pause") { play?.perform(.togglePause) }
                .keyboardShortcut(.space, modifiers: [])
                .disabled(state.map(\.isSolved) ?? true)

            Divider()

            Toggle("Notes Mode", isOn: Binding(
                get: { state?.notesMode ?? false },
                set: { _ in play?.perform(.toggleNotesMode) }))
                .keyboardShortcut("n", modifiers: [])
                .disabled(state == nil)
            Toggle("Auto Notes", isOn: Binding(
                get: { state?.autoNotes ?? false },
                set: { play?.setAutoNotes($0) }))
                .disabled(!playable)
            Button("Hint") { play?.perform(.hint) }
                .keyboardShortcut("h", modifiers: [])
                .disabled(!playable)

            Divider()

            Button("Restart…") { play?.restart() }
                .disabled(state.map(\.isSolved) ?? true)
            Button("New Puzzle") { play?.newPuzzle() }
                .keyboardShortcut("n", modifiers: .command)
                .disabled(!(state?.isPractice ?? false))
        }
    }
}
#endif
