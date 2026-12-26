#if os(iOS)
import QuodCore
import SudokuEngine
import SwiftUI

struct SudokuSettingsView: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    @Bindable private var settings = QuodSettings.shared
    @Bindable private var prefs = SudokuPreferences.shared

    private var lookFooter: String {
        #if targetEnvironment(macCatalyst)
        "The color sets the accent. Night is a low-glow dark for playing late."
        #else
        "The color sets the accent and the app icon. Night is a low-glow dark for playing in bed."
        #endif
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    styles
                        .listRowInsets(EdgeInsets(top: 14, leading: 14, bottom: 14, trailing: 14))
                    Picker("Appearance", selection: $settings.appearance) {
                        ForEach(Appearance.allCases) { appearance in
                            Text(appearance.name).tag(appearance)
                        }
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: settings.appearance) { Haptics.shared.play(.toggle) }
                    tints
                } header: {
                    Text("Look")
                } footer: {
                    Text(lookFooter)
                }
                .listRowBackground(theme.palette.surface)

                Section("Play") {
                    SettingToggle("Show timer", isOn: $prefs.showTimer)
                    SettingToggle("Number first", detail: "Pick a number, then tap every cell it goes in", isOn: $prefs.numberFirst)
                    SettingToggle("Mark mistakes", detail: "Show a wrong digit the moment it’s written", isOn: $prefs.checkMistakes)
                    SettingToggle("Highlight conflicts", detail: "Underline a digit that repeats in its row, column or box. It never checks the answer", isOn: $prefs.highlightConflicts)
                    SettingToggle("Highlight row, column and box", isOn: $prefs.highlightHouse)
                    SettingToggle("Highlight matching numbers", detail: "Including pencil marks", isOn: $prefs.highlightSame)
                    SettingToggle("Tidy notes", detail: "Writing a digit removes it from notes it can see", isOn: $prefs.autoCleanNotes)
                    SettingToggle("Fade finished numbers", isOn: $prefs.dimFinishedDigits)
                    Picker(selection: $prefs.keyCount) {
                        ForEach(KeyCount.allCases) { mode in
                            Text(mode.name).tag(mode)
                        }
                    } label: {
                        Text("Number count")
                            .font(theme.uiFont(16, weight: .regular))
                            .foregroundStyle(theme.palette.ink)
                    }
                    .onChange(of: prefs.keyCount) { Haptics.shared.play(.toggle) }
                }
                .listRowBackground(theme.palette.surface)

                #if !targetEnvironment(macCatalyst)
                // The Mac has no Taptic Engine to drive.
                Section("Feel") {
                    SettingToggle("Haptics", detail: "Taps, ticks and a swell when you finish", isOn: $settings.haptics)
                }
                .listRowBackground(theme.palette.surface)
                #endif

                ReminderSettingsSection()

                DataSettingsSection()

                Section {
                    HStack(spacing: 14) {
                        VoxelQ(size: 36, onDark: theme.isDark)
                        VStack(alignment: .leading, spacing: 2) {
                            QuodWordmark(height: 14)
                            Text("Logic puzzles, made properly.")
                                .font(theme.uiFont(13))
                                .foregroundStyle(theme.palette.inkSoft)
                        }
                    }
                    .padding(.vertical, 4)
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Quod is free. No ads and no tracking. An account is optional, just a username and a password, for friends, leaderboards and keeping your puzzles in step across your devices. Without one, your puzzles and progress stay on this device. More at quod.app.")
                        Text("Numerals are set in Inter Display by Rasmus Andersson and Libre Baskerville by Pablo Impallari, both under the SIL Open Font License.")
                    }
                    .font(theme.uiFont(13, weight: .regular))
                    .foregroundStyle(theme.palette.inkSoft)
                    .padding(.vertical, 4)
                    RateQuodRow()
                    ShareQuodRow()
                    HStack {
                        Text("Version")
                        Spacer()
                        Text(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0")
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                } header: {
                    Text("About")
                }
                .listRowBackground(theme.palette.surface)
            }
            .scrollContentBackground(.hidden)
            .background(ThemedBackground())
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }.keyboardShortcut(.cancelAction)
                }
            }
        }
        .presentationBackground(theme.palette.background)
    }

    private var styles: some View {
        HStack(spacing: 10) {
            ForEach(BoardStyle.allCases) { style in
                let isOn = settings.style == style
                Button {
                    Haptics.shared.play(.tick)
                    settings.style = style
                } label: {
                    VStack(spacing: 8) {
                        StyleSwatch(style: style, tone: theme.tone, tint: settings.tint)
                            .frame(height: 92)
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .strokeBorder(isOn ? theme.palette.accent : theme.palette.hairline, lineWidth: isOn ? 2.5 : 0.5))
                        Text(style.name)
                            .font(theme.uiFont(13, weight: isOn ? .semibold : .medium))
                            .foregroundStyle(isOn ? theme.palette.ink : theme.palette.inkSoft)
                    }
                }
                .buttonStyle(.press(scale: 0.95, haptic: nil))
                .accessibilityAddTraits(isOn ? .isSelected : [])
                .accessibilityIdentifier("style.\(style.rawValue)")
            }
        }
    }

    /// One color for everything: the accent, the voxel accents and the home-screen icon.
    private var tints: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Color")
                Spacer()
                Text(settings.tint.name)
                    .foregroundStyle(theme.palette.inkSoft)
                    .contentTransition(.opacity)
            }
            HStack(spacing: 0) {
                ForEach(Tint.selectable) { tint in
                    let selected = settings.tint == tint
                    Button {
                        Haptics.shared.play(.tick)
                        settings.tint = tint
                    } label: {
                        AppIconTile(tint: tint, size: 50)
                            .padding(3)
                            .overlay(
                                RoundedRectangle(cornerRadius: 50 * 0.225 + 3, style: .continuous)
                                    .strokeBorder(selected ? theme.palette.accent : .clear, lineWidth: 2)
                            )
                            .scaleEffect(selected ? 1 : 0.94)
                            .animation(.spring(response: 0.3, dampingFraction: 0.8), value: selected)
                    }
                    .buttonStyle(.press(scale: 0.9, haptic: nil))
                    .frame(maxWidth: .infinity)
                    .accessibilityLabel("\(tint.name) icon and color")
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
        }
        .padding(.vertical, 4)
    }
}

/// A corner of a board drawn in a given style, for the picker.
private struct StyleSwatch: View {
    let style: BoardStyle
    let tone: Theme.Tone
    let tint: Tint

    var body: some View {
        let theme = Theme(style: style, tone: tone, tint: tint)
        let digits = [5, 0, 3, 0, 7, 0, 9, 0, 1]
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { col in
                        let i = row * 3 + col
                        let isSelected = i == 4
                        Rectangle()
                            .fill(isSelected ? theme.palette.accent : digits[i] != 0 ? theme.palette.givenFill : theme.palette.cellFill)
                            .overlay(Rectangle().strokeBorder(theme.palette.rule, lineWidth: 0.5))
                            .overlay {
                                if digits[i] != 0 {
                                    GeometryReader { proxy in
                                        DigitGlyph(digit: digits[i], size: proxy.size.width, isGiven: i != 4,
                                                   color: isSelected ? theme.palette.accentInk : theme.palette.givenInk)
                                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    }
                                }
                            }
                            .aspectRatio(1, contentMode: .fit)
                    }
                }
            }
        }
        .overlay(Rectangle().strokeBorder(theme.palette.boxRule, lineWidth: theme.boxRuleWidth))
        .aspectRatio(1, contentMode: .fit)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(8)
        .background(theme.palette.background)
        .environment(\.theme, theme)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}
#endif
