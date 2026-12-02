#if os(iOS)
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI

/// A sticker on a colored disc: how a player appears everywhere.
struct AvatarView: View {
    let look: ProfileLook
    let size: CGFloat

    var body: some View {
        let tint = Theme(style: .clean, tone: .light, tint: look.avatarColor).palette.accent
        ZStack {
            Circle().fill(LinearGradient(colors: [tint.mix(with: .white, by: 0.35), tint], startPoint: .top, endPoint: .bottom))
            if let sticker = StickerCatalog.sticker(look.avatarSticker) {
                StickerView(sticker, size: size * 0.78, tilted: false)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

extension RemoteProfile.Avatar {
    var look: ProfileLook {
        ProfileLook(avatarSticker: sticker, avatarColor: Tint(rawValue: color) ?? .tangerine, title: nil, showcase: [])
    }
}

/// Name, title and showcase, on a soft wash of the player's color.
struct ProfileHeader: View {
    @Environment(\.theme) private var theme
    let look: ProfileLook
    let name: String
    var subtitle: String?
    var onEdit: (() -> Void)?

    var body: some View {
        let tint = Theme(style: .clean, tone: theme.tone, tint: look.avatarColor).palette.accent
        VStack(spacing: 14) {
            AvatarView(look: look, size: 96)
            VStack(spacing: 4) {
                Text(name)
                    .font(theme.uiFont(24, weight: .bold))
                    .foregroundStyle(theme.palette.ink)
                if let title = TitleCatalog.name(look.title) {
                    Text(title.uppercased())
                        .font(theme.uiFont(11, weight: .bold))
                        .tracking(1.2)
                        .foregroundStyle(tint)
                }
                if let subtitle {
                    Text(subtitle)
                        .font(theme.uiFont(13))
                        .foregroundStyle(theme.palette.inkSoft)
                }
            }
            if !look.showcase.isEmpty {
                HStack(spacing: 14) {
                    ForEach(look.showcase, id: \.self) { id in
                        if let sticker = StickerCatalog.sticker(id) { StickerView(sticker, size: 52) }
                    }
                }
                .padding(.top, 2)
            }
            if let onEdit {
                Button(action: onEdit) {
                    Label("Edit profile", systemImage: "paintbrush.pointed")
                        .font(theme.uiFont(14, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(theme.palette.surfaceHigh))
                }
                .buttonStyle(.press(scale: 0.95))
            }
        }
        .padding(.vertical, 24)
        .frame(maxWidth: .infinity)
        .background(
            RoundedRectangle(cornerRadius: theme.isPixel ? 4 : 28, style: .continuous)
                .fill(LinearGradient(colors: [tint.opacity(theme.isDark ? 0.22 : 0.16), theme.palette.surface],
                                     startPoint: .top, endPoint: .bottom)))
        .overlay(RoundedRectangle(cornerRadius: theme.isPixel ? 4 : 28, style: .continuous)
            .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
    }
}

/// One accomplishment: three tier pips, progress to the next tier, and what it gives.
struct AccomplishmentRow: View {
    @Environment(\.theme) private var theme
    let accomplishment: Accomplishment
    let value: Int?

    var body: some View {
        let tier = accomplishment.tier(for: value)
        let next = tier < accomplishment.tiers.count ? accomplishment.tiers[tier] : nil
        HStack(spacing: 14) {
            ZStack {
                Circle().fill(tier > 0 ? theme.palette.accent.opacity(0.16) : theme.palette.background)
                Image(systemName: accomplishment.symbol)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(tier > 0 ? theme.palette.accent : theme.palette.inkFaint)
            }
            .frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text(accomplishment.name)
                        .font(theme.uiFont(15, weight: .semibold))
                        .foregroundStyle(theme.palette.ink)
                    Spacer()
                    HStack(spacing: 4) {
                        ForEach(0..<3, id: \.self) { i in
                            Capsule()
                                .fill(i < tier ? tierColor(i) : theme.palette.hairline)
                                .frame(width: 14, height: 5)
                        }
                    }
                }
                Text(next.map { accomplishment.detail($0) } ?? "Complete")
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkSoft)
                if let next {
                    ProgressBar(fraction: fraction(next: next, previous: tier > 0 ? accomplishment.tiers[tier - 1] : nil))
                        .frame(height: 4)
                }
            }
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
        .accessibilityValue("Tier \(tier) of 3")
    }

    private func tierColor(_ i: Int) -> Color {
        [Color(hex: 0xC98A4F), Color(hex: 0xA9B4C2), Color(hex: 0xF0C24F)][i]
    }

    private func fraction(next: Int, previous: Int?) -> Double {
        guard let value else { return 0 }
        switch accomplishment.measure {
        case .count:
            return min(1, Double(value) / Double(next))
        case .fastest:
            // Closer to the target time fills the bar; start counting from twice the target.
            let start = Double(previous ?? next * 2)
            return min(1, max(0, (start - Double(value)) / (start - Double(next))))
        }
    }
}

struct ProgressBar: View {
    @Environment(\.theme) private var theme
    let fraction: Double

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(theme.palette.hairline)
                Capsule().fill(theme.palette.accent).frame(width: max(4, proxy.size.width * fraction))
            }
        }
        .animation(.easeOut(duration: 0.5), value: fraction)
    }
}

/// Every sticker, earned ones in color.
struct StickerBookView: View {
    @Environment(\.theme) private var theme
    let profile: ProfileStore
    @State private var selected: Sticker?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("\(profile.stickers.count) of \(StickerCatalog.all.count) collected")
                    .font(theme.uiFont(14))
                    .foregroundStyle(theme.palette.inkSoft)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4), spacing: 18) {
                    ForEach(StickerCatalog.all) { sticker in
                        let owned = profile.hasSticker(sticker.id)
                        Button {
                            Haptics.shared.play(.tick)
                            selected = sticker
                        } label: {
                            VStack(spacing: 6) {
                                StickerView(sticker, size: 64, locked: !owned)
                                    .overlay(alignment: .topTrailing) {
                                        if profile.unseen.contains(sticker.id) {
                                            Circle().fill(theme.palette.accent).frame(width: 10, height: 10).offset(x: 2, y: -2)
                                        }
                                    }
                                Text(owned ? sticker.name : "?")
                                    .font(theme.uiFont(11, weight: .medium))
                                    .foregroundStyle(owned ? theme.palette.ink : theme.palette.inkFaint)
                                    .lineLimit(2, reservesSpace: true)
                                    .multilineTextAlignment(.center)
                            }
                        }
                        .buttonStyle(.press(scale: 0.94, haptic: nil))
                    }
                }
            }
            .padding(20)
        }
        .background(ThemedBackground())
        .navigationTitle("Stickers")
        .onDisappear { profile.markSeen() }
        .sheet(item: $selected) { sticker in
            let owned = profile.hasSticker(sticker.id)
            VStack(spacing: 16) {
                StickerView(sticker, size: 150, locked: !owned)
                    .padding(.top, 24)
                Text(owned ? sticker.name : "Locked")
                    .font(theme.uiFont(22, weight: .bold))
                    .foregroundStyle(theme.palette.ink)
                Text(sticker.hint)
                    .font(theme.uiFont(15))
                    .foregroundStyle(theme.palette.inkSoft)
                if sticker.rarity == .holo && owned {
                    Text("Tilt your phone").font(theme.uiFont(12)).foregroundStyle(theme.palette.inkFaint)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(ThemedBackground())
            .presentationDetents([.height(340)])
        }
    }
}

/// Avatar, color, title and showcase.
struct ProfileEditor: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let profile: ProfileStore
    let account: Account
    @State private var look: ProfileLook = .default
    @State private var saving = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    AvatarView(look: look, size: 110)
                        .frame(maxWidth: .infinity)
                        .animation(.spring(response: 0.3, dampingFraction: 0.85), value: look)

                    section("Avatar") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 5), spacing: 12) {
                            ForEach(profile.unlockedStickers) { sticker in
                                pick(isOn: look.avatarSticker == sticker.id) {
                                    look.avatarSticker = sticker.id
                                } label: {
                                    StickerView(sticker, size: 50, tilted: false)
                                }
                            }
                        }
                    }

                    section("Color") {
                        HStack(spacing: 12) {
                            ForEach(Tint.selectable) { tint in
                                let color = Theme(style: .clean, tone: theme.tone, tint: tint).palette.accent
                                pick(isOn: look.avatarColor == tint) { look.avatarColor = tint } label: {
                                    Circle().fill(color).frame(width: 34, height: 34)
                                }
                            }
                        }
                    }

                    section("Title") {
                        let titles = profile.unlockedTitles
                        if titles.isEmpty {
                            Text("Earn titles by reaching the second tier of an accomplishment.")
                                .font(theme.uiFont(13)).foregroundStyle(theme.palette.inkSoft)
                        } else {
                            FlowChips(items: [("none", "None")] + titles.map { ($0.id, $0.name) },
                                      selected: look.title ?? "none") { id in look.title = id == "none" ? nil : id }
                        }
                    }

                    section("Showcase · up to 3") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 5), spacing: 12) {
                            ForEach(profile.unlockedStickers) { sticker in
                                let index = look.showcase.firstIndex(of: sticker.id)
                                pick(isOn: index != nil) {
                                    if let index { look.showcase.remove(at: index) }
                                    else if look.showcase.count < 3 { look.showcase.append(sticker.id) }
                                    else { Haptics.shared.play(.deny) }
                                } label: {
                                    StickerView(sticker, size: 50, tilted: false)
                                        .overlay(alignment: .topTrailing) {
                                            if let index {
                                                Text("\(index + 1)")
                                                    .font(.system(size: 11, weight: .bold))
                                                    .foregroundStyle(theme.palette.accentInk)
                                                    .frame(width: 18, height: 18)
                                                    .background(Circle().fill(theme.palette.accent))
                                                    .offset(x: 4, y: -4)
                                            }
                                        }
                                }
                            }
                        }
                    }
                }
                .padding(20)
            }
            .background(ThemedBackground())
            .navigationTitle("Edit profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }.disabled(saving)
                }
            }
            .onAppear { look = profile.look }
        }
    }

    private func save() {
        saving = true
        profile.update { $0 = look }
        Haptics.shared.play(.place)
        let saved = profile.look
        Task {
            try? await account.updateLook(saved)
            dismiss()
        }
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel(title)
            content()
        }
    }

    private func pick<Label: View>(isOn: Bool, action: @escaping () -> Void, @ViewBuilder label: () -> Label) -> some View {
        Button {
            Haptics.shared.play(.tick)
            withAnimation(.spring(response: 0.25, dampingFraction: 0.9)) { action() }
        } label: {
            label()
                .padding(5)
                .background(Circle().strokeBorder(isOn ? theme.palette.accent : .clear, lineWidth: 2.5))
        }
        .buttonStyle(.press(scale: 0.92, haptic: nil))
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

/// Wrapping capsule choices.
struct FlowChips: View {
    @Environment(\.theme) private var theme
    let items: [(id: String, name: String)]
    let selected: String
    let choose: (String) -> Void

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { chips }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], spacing: 8) { chips }
        }
    }

    @ViewBuilder private var chips: some View {
        ForEach(items, id: \.id) { item in
            let isOn = item.id == selected
            Button {
                Haptics.shared.play(.tick)
                choose(item.id)
            } label: {
                Text(item.name)
                    .font(theme.uiFont(14, weight: .semibold))
                    .foregroundStyle(isOn ? theme.palette.accentInk : theme.palette.ink)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(isOn ? theme.palette.accent : theme.palette.surfaceHigh))
            }
            .buttonStyle(.press(scale: 0.95, haptic: nil))
        }
    }
}

#endif
