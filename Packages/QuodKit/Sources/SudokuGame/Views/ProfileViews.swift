#if os(iOS)
import PhotosUI
import QuodCore
import QuodOnline
import SudokuEngine
import SwiftUI
import UIKit

// MARK: - Remote avatar image cache

@MainActor
final class AvatarImageCache {
    static let shared = AvatarImageCache()
    private let cache = NSCache<NSString, UIImage>()
    private var inFlight: [URL: Task<UIImage?, Never>] = [:]

    func cached(for url: URL) -> UIImage? {
        cache.object(forKey: url.absoluteString as NSString)
    }

    func store(_ image: UIImage, for url: URL) {
        cache.setObject(image, forKey: url.absoluteString as NSString)
    }

    func load(from url: URL) async -> UIImage? {
        if let hit = cached(for: url) { return hit }
        if let running = inFlight[url] { return await running.value }
        let task = Task<UIImage?, Never> {
            var request = URLRequest(url: url, cachePolicy: .returnCacheDataElseLoad, timeoutInterval: 15)
            request.setValue("image/*", forHTTPHeaderField: "Accept")
            guard let (data, response) = try? await URLSession.shared.data(for: request),
                  let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  // Another player's upload: never decode it at full size (see SafeImage).
                  let cg = SafeImage.cgImage(from: data, maxPixelSize: 480, sourceLimit: 2048) else { return nil }
            return UIImage(cgImage: cg)
        }
        inFlight[url] = task
        let image = await task.value
        inFlight[url] = nil
        if let image { store(image, for: url) }
        return image
    }
}

/// Center-crops any UIImage to a square and compresses it to a JPEG under 220 KB for avatar upload.
enum AvatarCompressor {
    static func prepareJPEG(from data: Data, maxSide: CGFloat = 320, maxBytes: Int = 220_000) -> Data? {
        // A 48 MP photo is 8064 px wide; a thumbnail of it is all an avatar needs.
        guard let thumbnail = SafeImage.cgImage(from: data, maxPixelSize: 1024, sourceLimit: 16_384) else { return nil }
        let original = UIImage(cgImage: thumbnail)
        let normalized = normalizeOrientation(original)
        guard let cg = normalized.cgImage else { return nil }
        let side = min(cg.width, cg.height)
        let cropRect = CGRect(x: (cg.width - side) / 2, y: (cg.height - side) / 2, width: side, height: side)
        guard let cropped = cg.cropping(to: cropRect) else { return nil }
        let targetSide = min(CGFloat(side), maxSide)
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: targetSide, height: targetSide))
        let square = renderer.image { _ in
            UIImage(cgImage: cropped).draw(in: CGRect(origin: .zero, size: CGSize(width: targetSide, height: targetSide)))
        }
        for quality in [0.85, 0.72, 0.58, 0.45, 0.32] {
            if let jpeg = square.jpegData(compressionQuality: quality), jpeg.count <= maxBytes {
                return jpeg
            }
        }
        return square.jpegData(compressionQuality: 0.25)
    }

    private static func normalizeOrientation(_ image: UIImage) -> UIImage {
        guard image.imageOrientation != .up else { return image }
        let renderer = UIGraphicsImageRenderer(size: image.size)
        return renderer.image { _ in image.draw(in: CGRect(origin: .zero, size: image.size)) }
    }
}

// MARK: - Avatar & Frames

/// A photo or sticker on a colored disc, optionally framed: how a player appears everywhere.
struct AvatarView: View {
    let look: ProfileLook
    let size: CGFloat
    var username: String? = nil
    var localData: Data? = nil
    var account: Account = .shared

    @State private var remoteImage: UIImage?

    private var remoteURL: URL? {
        guard localData == nil, let username else { return nil }
        return account.avatarURL(username: username, version: look.avatarImageVersion)
    }

    private var photo: UIImage? {
        if let localData, let img = UIImage(data: localData) { return img }
        if let remoteImage { return remoteImage }
        if let remoteURL { return AvatarImageCache.shared.cached(for: remoteURL) }
        return nil
    }

    var body: some View {
        let tint = Theme(style: .clean, tone: .light, tint: look.avatarColor).palette.accent
        let isPixel = look.avatarFrame == .pixel
        let innerSize = look.avatarFrame == .none ? size : size * 0.88
        ZStack {
            frameBackdrop(tint: tint)
            Group {
                if let photo {
                    Image(uiImage: photo)
                        .resizable()
                        .scaledToFill()
                        .frame(width: innerSize, height: innerSize)
                        .clipShape(avatarClip(isPixel: isPixel))
                } else {
                    ZStack {
                        avatarClip(isPixel: isPixel)
                            .fill(LinearGradient(colors: [tint.mix(with: .white, by: 0.35), tint], startPoint: .top, endPoint: .bottom))
                        if let sticker = StickerCatalog.sticker(look.avatarSticker) {
                            StickerView(sticker, size: innerSize * 0.78, tilted: false)
                        }
                    }
                    .frame(width: innerSize, height: innerSize)
                }
            }
            frameOverlay(tint: tint)
        }
        .frame(width: size, height: size)
        .task(id: remoteURL) {
            guard let url = remoteURL else { remoteImage = nil; return }
            remoteImage = await AvatarImageCache.shared.load(from: url)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityHidden(true)
    }

    private func avatarClip(isPixel: Bool) -> AnyShape {
        isPixel ? AnyShape(RoundedRectangle(cornerRadius: max(3, size * 0.12), style: .continuous)) : AnyShape(Circle())
    }

    @ViewBuilder
    private func frameBackdrop(tint: Color) -> some View {
        let line = max(2, size * 0.055)
        switch look.avatarFrame {
        case .none:
            EmptyView()
        case .ring:
            Circle().strokeBorder(tint, lineWidth: line)
        case .double:
            ZStack {
                Circle().strokeBorder(tint.opacity(0.45), lineWidth: max(1.5, line * 0.6))
                Circle().strokeBorder(tint, lineWidth: max(1.5, line * 0.7)).padding(max(2.5, size * 0.045))
            }
        case .gold:
            Circle().strokeBorder(
                LinearGradient(colors: [Color(hex: 0xFFE699), Color(hex: 0xD99400), Color(hex: 0xFFF2C2), Color(hex: 0xB87300)],
                               startPoint: .topLeading, endPoint: .bottomTrailing),
                lineWidth: line * 1.15)
        case .holo:
            Circle().strokeBorder(
                AngularGradient(colors: [.pink, .orange, .yellow, .mint, .cyan, .indigo, .pink], center: .center),
                lineWidth: line * 1.15)
        case .pixel:
            RoundedRectangle(cornerRadius: max(4, size * 0.14), style: .continuous)
                .strokeBorder(tint, lineWidth: max(2, line))
        }
    }

    @ViewBuilder
    private func frameOverlay(tint: Color) -> some View {
        if look.avatarFrame == .none {
            Circle().strokeBorder(Color.white.opacity(0.18), lineWidth: 1)
        }
    }
}

extension RemoteProfile.Avatar {
    var look: ProfileLook {
        ProfileLook(
            avatarSticker: StickerCatalog.sticker(sticker) != nil ? sticker : "pencil",
            avatarColor: Tint(rawValue: color) ?? .tangerine,
            avatarFrame: frame.flatMap(AvatarFrame.init) ?? .none,
            avatarImageVersion: imageVersion,
            title: nil,
            showcase: []
        )
    }
}

// MARK: - Banners & Profile Header

struct ProfileBannerBackdrop: View {
    @Environment(\.theme) private var theme
    let banner: ProfileBanner
    let color: Tint

    var body: some View {
        let tint = Theme(style: .clean, tone: theme.tone, tint: color).palette.accent
        let base = theme.palette.surface
        ZStack {
            switch banner {
            case .wash:
                LinearGradient(colors: [tint.opacity(theme.isDark ? 0.24 : 0.17), base], startPoint: .top, endPoint: .bottom)
            case .grid:
                LinearGradient(colors: [tint.opacity(theme.isDark ? 0.18 : 0.12), base], startPoint: .top, endPoint: .bottom)
                Canvas { ctx, size in
                    let step: CGFloat = 24
                    var thin = Path(), bold = Path()
                    var i = 0
                    var x: CGFloat = 0
                    while x <= size.width {
                        var p = Path(); p.move(to: CGPoint(x: x, y: 0)); p.addLine(to: CGPoint(x: x, y: size.height))
                        if i % 3 == 0 { bold.addPath(p) } else { thin.addPath(p) }
                        x += step; i += 1
                    }
                    i = 0
                    var y: CGFloat = 0
                    while y <= size.height {
                        var p = Path(); p.move(to: CGPoint(x: 0, y: y)); p.addLine(to: CGPoint(x: size.width, y: y))
                        if i % 3 == 0 { bold.addPath(p) } else { thin.addPath(p) }
                        y += step; i += 1
                    }
                    ctx.stroke(thin, with: .color(tint.opacity(theme.isDark ? 0.12 : 0.09)), lineWidth: 0.5)
                    ctx.stroke(bold, with: .color(tint.opacity(theme.isDark ? 0.24 : 0.18)), lineWidth: 1.2)
                }
            case .dots:
                LinearGradient(colors: [tint.opacity(theme.isDark ? 0.2 : 0.14), base], startPoint: .topLeading, endPoint: .bottomTrailing)
                Canvas { ctx, size in
                    let step: CGFloat = 18
                    var y: CGFloat = 10
                    while y < size.height * 0.72 {
                        let fade = max(0, 1 - y / (size.height * 0.75))
                        var x: CGFloat = 10
                        while x < size.width {
                            ctx.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 3, height: 3)),
                                     with: .color(tint.opacity((theme.isDark ? 0.28 : 0.22) * fade)))
                            x += step
                        }
                        y += step
                    }
                }
            case .stripes:
                LinearGradient(colors: [tint.opacity(theme.isDark ? 0.2 : 0.13), base], startPoint: .top, endPoint: .bottom)
                Canvas { ctx, size in
                    let spacing: CGFloat = 20
                    var path = Path()
                    var x: CGFloat = -size.height
                    while x < size.width + size.height {
                        path.move(to: CGPoint(x: x, y: 0))
                        path.addLine(to: CGPoint(x: x + size.height, y: size.height))
                        x += spacing
                    }
                    ctx.stroke(path, with: .color(tint.opacity(theme.isDark ? 0.14 : 0.1)), lineWidth: 5)
                }
            case .sunset:
                LinearGradient(
                    colors: [
                        Color(hex: 0xFF8B3D).opacity(theme.isDark ? 0.34 : 0.24),
                        Color(hex: 0xE0457B).opacity(theme.isDark ? 0.24 : 0.16),
                        base,
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing)
            case .aurora:
                LinearGradient(
                    colors: [
                        Color(hex: 0x6A55D6).opacity(theme.isDark ? 0.36 : 0.22),
                        Color(hex: 0x0E9C78).opacity(theme.isDark ? 0.26 : 0.16),
                        base,
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing)
            }
        }
    }
}

/// Name, title, bio and showcase, on the player's chosen banner.
struct ProfileHeader: View {
    @Environment(\.theme) private var theme
    let look: ProfileLook
    let name: String
    var username: String? = nil
    var localAvatarData: Data? = nil
    var subtitle: String?
    var copyableHandle: String? = nil
    var onEdit: (() -> Void)?
    var onSelectSticker: ((Sticker) -> Void)?

    @State private var copied = false

    var body: some View {
        let tint = Theme(style: .clean, tone: theme.tone, tint: look.avatarColor).palette.accent
        let corner: CGFloat = theme.isPixel ? 4 : 28
        VStack(spacing: 13) {
            AvatarView(look: look, size: 96, username: username, localData: localAvatarData)

            VStack(spacing: 5) {
                Text(name)
                    .font(theme.uiFont(24, weight: .bold))
                    .foregroundStyle(theme.palette.ink)
                if let title = TitleCatalog.name(look.title) {
                    Text(title.uppercased())
                        .font(theme.uiFont(11, weight: .bold))
                        .tracking(1.2)
                        .foregroundStyle(tint)
                }
                if let bio = ProfileLook.cleanBio(look.bio) {
                    Text(bio)
                        .font(theme.uiFont(14))
                        .foregroundStyle(theme.palette.inkSoft)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 18)
                        .padding(.top, 2)
                }
                if let subtitle {
                    Text(subtitle)
                        .font(theme.uiFont(13))
                        .foregroundStyle(theme.palette.inkSoft)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 16)
                }
            }

            if !look.showcase.isEmpty {
                HStack(spacing: 14) {
                    ForEach(look.showcase, id: \.self) { id in
                        if let sticker = StickerCatalog.sticker(id) {
                            StickerView(sticker, size: 52)
                                .onTapGesture {
                                    guard let onSelectSticker else { return }
                                    Haptics.shared.play(.tick)
                                    onSelectSticker(sticker)
                                }
                        }
                    }
                }
                .padding(.top, 2)
            }

            if onEdit != nil || copyableHandle != nil {
                HStack(spacing: 10) {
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
                    if let handle = copyableHandle {
                        Button {
                            UIPasteboard.general.string = handle
                            Haptics.shared.play(.tick)
                            withAnimation(.easeOut(duration: 0.2)) { copied = true }
                            Task {
                                try? await Task.sleep(for: .seconds(1.6))
                                withAnimation(.easeOut(duration: 0.2)) { copied = false }
                            }
                        } label: {
                            Label(copied ? "Copied" : "@\(handle)", systemImage: copied ? "checkmark" : "doc.on.doc")
                                .font(theme.uiFont(13, weight: .semibold))
                                .foregroundStyle(copied ? theme.palette.accent : theme.palette.inkSoft)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 9)
                                .background(Capsule().fill(theme.palette.surfaceHigh))
                        }
                        .buttonStyle(.press(scale: 0.95, haptic: nil))
                        .accessibilityLabel("Copy username \(handle)")
                    }
                }
                .padding(.top, 2)
            }
        }
        .padding(.vertical, 24)
        .frame(maxWidth: .infinity)
        .background(
            ProfileBannerBackdrop(banner: look.banner, color: look.avatarColor)
                .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        )
        .overlay(RoundedRectangle(cornerRadius: corner, style: .continuous)
            .strokeBorder(theme.palette.hairline, lineWidth: theme.isPixel ? 2 : 0.5))
    }
}

// MARK: - Accomplishments

/// One accomplishment: three tier pips, live progress to the next tier, and tap for tier rewards.
struct AccomplishmentRow: View {
    @Environment(\.theme) private var theme
    let accomplishment: Accomplishment
    let value: Int?
    var onTap: (() -> Void)? = nil

    var body: some View {
        let tier = accomplishment.tier(for: value)
        let next = tier < accomplishment.tiers.count ? accomplishment.tiers[tier] : nil
        let content = HStack(spacing: 14) {
            ZStack {
                Circle().fill(tier > 0 ? theme.palette.accent.opacity(0.16) : theme.palette.background)
                Image(systemName: accomplishment.symbol)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(tier > 0 ? theme.palette.accent : theme.palette.inkFaint)
            }
            .frame(width: 44, height: 44)
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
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
                HStack(spacing: 6) {
                    Text(next.map { accomplishment.detail($0) } ?? "All 3 tiers complete")
                        .font(theme.uiFont(12))
                        .foregroundStyle(next == nil ? theme.palette.accent : theme.palette.inkSoft)
                        // Two lines, so larger text sizes wrap instead of cutting the goal short.
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 4)
                    if let progressLabel = progressText(next: next) {
                        Text(progressLabel)
                            .font(theme.clockFont(12, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                }
                if let next {
                    ProgressBar(fraction: fraction(next: next, previous: tier > 0 ? accomplishment.tiers[tier - 1] : nil))
                        .frame(height: 4)
                }
            }
            if onTap != nil {
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(theme.palette.inkFaint)
            }
        }
        .padding(.vertical, 7)
        .contentShape(Rectangle())

        if let onTap {
            Button(action: onTap) { content }
                .buttonStyle(.press(scale: 0.98, haptic: .tick))
                .accessibilityElement(children: .combine)
                .accessibilityValue("Tier \(tier) of 3")
        } else {
            content
                .accessibilityElement(children: .combine)
                .accessibilityValue("Tier \(tier) of 3")
        }
    }

    private func progressText(next: Int?) -> String? {
        guard let next else { return nil }
        switch accomplishment.measure {
        case .count:
            return "\(value ?? 0)/\(next)"
        case .fastest:
            guard let value else { return nil }
            return "Best \(Clock.format(TimeInterval(value)))"
        }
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
            let start = Double(previous ?? next * 2)
            return min(1, max(0, (start - Double(value)) / (start - Double(next))))
        }
    }
}

/// Full breakdown of all 3 tiers and their rewards (sticker, title, holo sticker).
struct AccomplishmentDetailSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let accomplishment: Accomplishment
    let value: Int?

    var body: some View {
        let reached = accomplishment.tier(for: value)
        NavigationStack {
            ScrollView {
                VStack(spacing: 18) {
                    ZStack {
                        Circle().fill(theme.palette.accent.opacity(0.14)).frame(width: 68, height: 68)
                        Image(systemName: accomplishment.symbol)
                            .font(.system(size: 28, weight: .semibold))
                            .foregroundStyle(theme.palette.accent)
                    }
                    .padding(.top, 8)
                    VStack(spacing: 4) {
                        Text(accomplishment.name)
                            .font(theme.uiFont(22, weight: .bold))
                            .foregroundStyle(theme.palette.ink)
                        Text(statusSummary(reached: reached))
                            .font(theme.uiFont(14))
                            .foregroundStyle(theme.palette.inkSoft)
                    }

                    VStack(spacing: 10) {
                        ForEach(Array(accomplishment.tiers.enumerated()), id: \.offset) { idx, goal in
                            let tierNumber = idx + 1
                            let done = reached >= tierNumber
                            tierCard(tier: tierNumber, goal: goal, done: done)
                        }
                    }
                }
                .padding(20)
            }
            .background(ThemedBackground())
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.keyboardShortcut(.cancelAction) } }
        }
        .presentationDetents([.medium, .large])
    }

    private func statusSummary(reached: Int) -> String {
        switch accomplishment.measure {
        case .count:
            return "Current: \(value ?? 0) · Tier \(reached) of 3"
        case .fastest:
            if let value { return "Best Easy: \(Clock.format(TimeInterval(value))) · Tier \(reached) of 3" }
            return "No unassisted Easy solve yet"
        }
    }

    private func tierCard(tier: Int, goal: Int, done: Bool) -> some View {
        let tierNames = ["Tier 1 · Bronze", "Tier 2 · Silver", "Tier 3 · Gold"]
        let tierColors = [Color(hex: 0xC98A4F), Color(hex: 0xA9B4C2), Color(hex: 0xF0C24F)]
        let rewards = accomplishment.rewards(tier: tier)
        return HStack(spacing: 14) {
            if let stickerID = rewards.stickers.first, let sticker = StickerCatalog.sticker(stickerID) {
                StickerView(sticker, size: 52, locked: !done)
            } else if let titleID = rewards.titles.first, let titleName = TitleCatalog.name(titleID) {
                VStack(spacing: 2) {
                    Image(systemName: done ? "text.badge.star" : "lock.fill")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(done ? theme.palette.accent : theme.palette.inkFaint)
                    Text("TITLE")
                        .font(theme.uiFont(9, weight: .bold))
                        .foregroundStyle(done ? theme.palette.accent : theme.palette.inkFaint)
                }
                .frame(width: 52, height: 52)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(done ? theme.palette.accent.opacity(0.14) : theme.palette.background))
                .accessibilityLabel("Title \(titleName)")
            }

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(tierNames[tier - 1])
                        .font(theme.uiFont(12, weight: .bold))
                        .foregroundStyle(tierColors[tier - 1])
                    if done {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 13))
                            .foregroundStyle(theme.palette.accent)
                    }
                }
                Text(accomplishment.detail(goal))
                    .font(theme.uiFont(15, weight: .semibold))
                    .foregroundStyle(theme.palette.ink)
                Text(rewardCaption(rewards))
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkSoft)
            }
            Spacer()
        }
        .card(padding: 14)
    }

    private func rewardCaption(_ rewards: (stickers: [String], titles: [String])) -> String {
        if let id = rewards.stickers.first, let s = StickerCatalog.sticker(id) {
            return "Unlocks “\(s.name)” sticker"
        }
        if let id = rewards.titles.first, let name = TitleCatalog.name(id) {
            return "Unlocks “\(name)” profile title"
        }
        return ""
    }
}

struct ProgressBar: View {
    @Environment(\.theme) private var theme
    let fraction: Double

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(theme.palette.hairline)
                if fraction > 0 {
                    Capsule().fill(theme.palette.accent)
                        .frame(width: min(proxy.size.width, max(6, proxy.size.width * fraction)))
                }
            }
        }
        .animation(.easeOut(duration: 0.45), value: fraction)
    }
}

// MARK: - Sticker Book & Detail Sheet

enum StickerFilter: String, CaseIterable, Identifiable {
    case all = "All"
    case unlocked = "Unlocked"
    case locked = "Locked"
    case holo = "Holo"
    var id: String { rawValue }
}

/// Every sticker, earned ones in color, with filtering and quick equip.
struct StickerBookView: View {
    @Environment(\.theme) private var theme
    let profile: ProfileStore
    var account: Account = .shared
    @State private var selected: Sticker?
    @State private var filter: StickerFilter = .all

    private var filtered: [Sticker] {
        StickerCatalog.all.filter { sticker in
            let owned = profile.hasSticker(sticker.id)
            switch filter {
            case .all: return true
            case .unlocked: return owned
            case .locked: return !owned
            case .holo: return sticker.rarity == .holo
            }
        }
    }

    var body: some View {
        let total = StickerCatalog.all.count
        let ownedCount = profile.stickers.count
        let holoCount = StickerCatalog.all.filter { $0.rarity == .holo && profile.hasSticker($0.id) }.count
        let holoTotal = StickerCatalog.all.filter { $0.rarity == .holo }.count

        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .firstTextBaseline) {
                        Text("\(ownedCount) of \(total) collected")
                            .font(theme.uiFont(16, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                        Spacer()
                        Text("\(holoCount)/\(holoTotal) holo")
                            .font(theme.clockFont(13, weight: .medium))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                    ProgressBar(fraction: total > 0 ? Double(ownedCount) / Double(total) : 0)
                        .frame(height: 6)
                }
                .card(padding: 16)

                Picker("Filter", selection: $filter) {
                    ForEach(StickerFilter.allCases) { f in Text(f.rawValue).tag(f) }
                }
                .pickerStyle(.segmented)
                .onChange(of: filter) { Haptics.shared.play(.tick) }

                if filtered.isEmpty {
                    VStack(spacing: 8) {
                        Image(systemName: "sparkles")
                            .font(.system(size: 26))
                            .foregroundStyle(theme.palette.inkFaint)
                        Text(filter == .locked ? "You’ve collected every sticker!" : "None here yet.")
                            .font(theme.uiFont(14))
                            .foregroundStyle(theme.palette.inkSoft)
                    }
                    .frame(maxWidth: .infinity, minHeight: 160)
                } else {
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4), spacing: 18) {
                        ForEach(filtered) { sticker in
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
            }
            .padding(20)
        }
        .background(ThemedBackground())
        .navigationTitle("Stickers")
        .onDisappear { profile.markSeen() }
        .sheet(item: $selected) { sticker in
            StickerDetailSheet(sticker: sticker, profile: profile, account: account, allowEquip: true)
        }
    }
}

struct StickerDetailSheet: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let sticker: Sticker
    let profile: ProfileStore
    var account: Account = .shared
    var allowEquip = false

    var body: some View {
        let owned = allowEquip ? profile.hasSticker(sticker.id) : true
        let unlockedDate = profile.stickers[sticker.id]
        let inShowcase = profile.look.showcase.contains(sticker.id)
        let isAvatar = profile.look.avatarSticker == sticker.id && profile.localAvatarData == nil && profile.look.avatarImageVersion == nil

        VStack(spacing: 14) {
            StickerView(sticker, size: 142, locked: !owned)
                .padding(.top, 24)
            HStack(spacing: 8) {
                Text(owned ? sticker.name : "Locked")
                    .font(theme.uiFont(22, weight: .bold))
                    .foregroundStyle(theme.palette.ink)
                rarityPill
            }
            Text(sticker.hint)
                .font(theme.uiFont(15))
                .foregroundStyle(theme.palette.inkSoft)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 24)
            if let unlockedDate, owned, unlockedDate > Date(timeIntervalSince1970: 1) {
                Text("Unlocked \(unlockedDate.formatted(date: .abbreviated, time: .omitted))")
                    .font(theme.uiFont(12, weight: .medium))
                    .foregroundStyle(theme.palette.accent)
            } else if sticker.rarity == .holo && owned {
                Text("Tilt your phone to catch the foil")
                    .font(theme.uiFont(12))
                    .foregroundStyle(theme.palette.inkFaint)
            }

            if allowEquip && owned {
                HStack(spacing: 10) {
                    Button {
                        profile.saveLocalAvatar(nil)
                        profile.update {
                            $0.avatarSticker = sticker.id
                            $0.avatarImageVersion = nil
                        }
                        Haptics.shared.play(.place)
                        let updated = profile.look
                        Task {
                            if account.isSignedIn {
                                if account.profile?.avatar.imageVersion != nil {
                                    _ = try? await account.deleteAvatar()
                                }
                                try? await account.updateLook(updated)
                            }
                        }
                    } label: {
                        Label(isAvatar ? "Avatar" : "Use as avatar", systemImage: isAvatar ? "checkmark" : "person.crop.circle")
                            .font(theme.uiFont(14, weight: .semibold))
                            .foregroundStyle(isAvatar ? theme.palette.inkSoft : theme.palette.accentInk)
                            .frame(maxWidth: .infinity, minHeight: 42)
                            .background(Capsule().fill(isAvatar ? theme.palette.surfaceHigh : theme.palette.accent))
                    }
                    .buttonStyle(.press(scale: 0.96, haptic: nil))
                    .disabled(isAvatar)

                    Button {
                        profile.update { look in
                            if let idx = look.showcase.firstIndex(of: sticker.id) {
                                look.showcase.remove(at: idx)
                            } else {
                                if look.showcase.count >= 3 { look.showcase.removeFirst() }
                                look.showcase.append(sticker.id)
                            }
                        }
                        Haptics.shared.play(.place)
                        let updated = profile.look
                        Task { try? await account.updateLook(updated) }
                    } label: {
                        Label(inShowcase ? "In showcase" : "Showcase", systemImage: inShowcase ? "star.fill" : "star")
                            .font(theme.uiFont(14, weight: .semibold))
                            .foregroundStyle(theme.palette.ink)
                            .frame(maxWidth: .infinity, minHeight: 42)
                            .background(Capsule().fill(theme.palette.surfaceHigh))
                    }
                    .buttonStyle(.press(scale: 0.96, haptic: nil))
                }
                .padding(.horizontal, 20)
                .padding(.top, 6)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(ThemedBackground())
        .frame(maxWidth: .infinity)
        .sheetCloseButton()
        .presentationDetents([allowEquip && owned ? .height(390) : .height(320)])
    }

    private var rarityPill: some View {
        let (label, color): (String, Color) = switch sticker.rarity {
        case .common: ("Common", theme.palette.inkSoft)
        case .rare: ("Rare", theme.palette.accent)
        case .holo: ("Holo", Color(hex: 0xB86BFF))
        }
        return Text(label.uppercased())
            .font(theme.uiFont(10, weight: .bold))
            .tracking(0.8)
            .foregroundStyle(color)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(Capsule().fill(color.opacity(0.14)))
    }
}

// MARK: - Profile Editor

/// Photo/sticker avatar, frame, banner, color, bio, title and showcase.
struct ProfileEditor: View {
    @Environment(\.theme) private var theme
    @Environment(\.dismiss) private var dismiss
    let profile: ProfileStore
    let account: Account

    @State private var look: ProfileLook = .default
    @State private var bioText = ""
    @State private var photoSelection: PhotosPickerItem?
    @State private var pendingPhotoData: Data?
    @State private var removedPhoto = false
    @State private var saving = false
    @State private var saveError: String?

    private var previewLocalData: Data? {
        if removedPhoto { return nil }
        return pendingPhotoData ?? profile.localAvatarData
    }

    private var hasCustomPhoto: Bool {
        if removedPhoto { return false }
        return pendingPhotoData != nil || profile.localAvatarData != nil || look.avatarImageVersion != nil
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    ProfileHeader(
                        look: previewLook,
                        name: account.username ?? "Guest",
                        username: removedPhoto ? nil : account.username,
                        localAvatarData: previewLocalData
                    )
                    .animation(.spring(response: 0.3, dampingFraction: 0.86), value: previewLook)

                    if let saveError {
                        Label(saveError, systemImage: "exclamationmark.triangle")
                            .font(theme.uiFont(13, weight: .medium))
                            .foregroundStyle(theme.palette.error)
                    }

                    section("Avatar photo") {
                        // PhotosPicker builds its label off the main actor: hand it values, not view state.
                        let photoTitle = hasCustomPhoto ? "Change photo" : "Upload photo"
                        let theme = theme
                        HStack(spacing: 10) {
                            PhotosPicker(selection: $photoSelection, matching: .images, photoLibrary: .shared()) {
                                Label(photoTitle, systemImage: "photo.on.rectangle.angled")
                                    .font(theme.uiFont(14, weight: .semibold))
                                    .foregroundStyle(theme.palette.accentInk)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 10)
                                    .background(Capsule().fill(theme.palette.accent))
                            }
                            .buttonStyle(.press(scale: 0.96, haptic: .tick))

                            if hasCustomPhoto {
                                Button(role: .destructive) {
                                    Haptics.shared.play(.erase)
                                    pendingPhotoData = nil
                                    removedPhoto = true
                                    look.avatarImageVersion = nil
                                } label: {
                                    Label("Use sticker", systemImage: "xmark")
                                        .font(theme.uiFont(14, weight: .semibold))
                                        .foregroundStyle(theme.palette.ink)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 10)
                                        .background(Capsule().fill(theme.palette.surfaceHigh))
                                }
                                .buttonStyle(.press(scale: 0.96, haptic: nil))
                            }
                        }
                        Text(account.isSignedIn
                             ? "Cropped square and shown to friends and on leaderboards."
                             : "Saved on this device; uploads automatically when you sign in.")
                            .font(theme.uiFont(12))
                            .foregroundStyle(theme.palette.inkFaint)
                    }
                    .onChange(of: photoSelection) { _, item in
                        guard let item else { return }
                        Task {
                            if let raw = try? await item.loadTransferable(type: Data.self),
                               let compressed = AvatarCompressor.prepareJPEG(from: raw) {
                                pendingPhotoData = compressed
                                removedPhoto = false
                                saveError = nil
                                Haptics.shared.play(.place)
                            } else {
                                saveError = "Couldn’t read that photo. Try another image."
                            }
                        }
                    }

                    section("Avatar sticker") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 5), spacing: 12) {
                            ForEach(profile.unlockedStickers) { sticker in
                                pick(isOn: !hasCustomPhoto && look.avatarSticker == sticker.id) {
                                    look.avatarSticker = sticker.id
                                    if hasCustomPhoto {
                                        pendingPhotoData = nil
                                        removedPhoto = true
                                        look.avatarImageVersion = nil
                                    }
                                } label: {
                                    StickerView(sticker, size: 50, tilted: false)
                                }
                            }
                        }
                    }

                    section("Avatar frame") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                            ForEach(AvatarFrame.allCases) { frame in
                                let selected = look.avatarFrame == frame
                                Button {
                                    Haptics.shared.play(.tick)
                                    withAnimation(.spring(response: 0.25, dampingFraction: 0.9)) { look.avatarFrame = frame }
                                } label: {
                                    VStack(spacing: 6) {
                                        AvatarView(
                                            look: ProfileLook(
                                                avatarSticker: look.avatarSticker,
                                                avatarColor: look.avatarColor,
                                                avatarFrame: frame,
                                                avatarImageVersion: look.avatarImageVersion,
                                                title: nil,
                                                showcase: []
                                            ),
                                            size: 42,
                                            username: removedPhoto ? nil : account.username,
                                            localData: previewLocalData
                                        )
                                        Text(frame.name)
                                            .font(theme.uiFont(12, weight: selected ? .semibold : .medium))
                                            .foregroundStyle(selected ? theme.palette.ink : theme.palette.inkSoft)
                                    }
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .strokeBorder(selected ? theme.palette.accent : theme.palette.hairline, lineWidth: selected ? 2 : 0.5))
                                }
                                .buttonStyle(.press(scale: 0.95, haptic: nil))
                                .accessibilityAddTraits(selected ? .isSelected : [])
                            }
                        }
                    }

                    section("Card banner") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                            ForEach(ProfileBanner.allCases) { banner in
                                let selected = look.banner == banner
                                Button {
                                    Haptics.shared.play(.tick)
                                    withAnimation(.spring(response: 0.25, dampingFraction: 0.9)) { look.banner = banner }
                                } label: {
                                    VStack(spacing: 6) {
                                        ProfileBannerBackdrop(banner: banner, color: look.avatarColor)
                                            .frame(height: 36)
                                            .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                                            .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous)
                                                .strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                                        Text(banner.name)
                                            .font(theme.uiFont(12, weight: selected ? .semibold : .medium))
                                            .foregroundStyle(selected ? theme.palette.ink : theme.palette.inkSoft)
                                    }
                                    .padding(6)
                                    .frame(maxWidth: .infinity)
                                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .strokeBorder(selected ? theme.palette.accent : theme.palette.hairline, lineWidth: selected ? 2 : 0.5))
                                }
                                .buttonStyle(.press(scale: 0.95, haptic: nil))
                                .accessibilityAddTraits(selected ? .isSelected : [])
                            }
                        }
                    }

                    section("Color") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 4), spacing: 10) {
                            ForEach(Tint.profileColors) { tint in
                                let color = Theme(style: .clean, tone: theme.tone, tint: tint).palette.accent
                                pick(isOn: look.avatarColor == tint) { look.avatarColor = tint } label: {
                                    Circle().fill(color).frame(width: 34, height: 34)
                                }
                                .accessibilityLabel(tint.name)
                            }
                        }
                    }

                    section("Bio") {
                        VStack(alignment: .trailing, spacing: 6) {
                            TextField("A short motto (e.g. No hints, ever.)", text: $bioText)
                                .font(theme.uiFont(15, weight: .regular))
                                .foregroundStyle(theme.palette.ink)
                                .padding(13)
                                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.palette.surface))
                                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .strokeBorder(theme.palette.hairline, lineWidth: 0.5))
                                .onChange(of: bioText) { _, newValue in
                                    if newValue.count > 80 { bioText = String(newValue.prefix(80)) }
                                }
                            Text("\(bioText.count)/80")
                                .font(theme.clockFont(11, weight: .medium))
                                .foregroundStyle(theme.palette.inkFaint)
                        }
                    }

                    section("Title") {
                        let titles = profile.unlockedTitles
                        if titles.isEmpty {
                            Text("Reach Tier 2 of any accomplishment to unlock a profile title.")
                                .font(theme.uiFont(13))
                                .foregroundStyle(theme.palette.inkSoft)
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
                                .accessibilityIdentifier("showcase.\(sticker.id)")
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
                    if saving {
                        ProgressView()
                    } else {
                        Button("Save") { save() }
                    }
                }
            }
            .onAppear {
                look = profile.look
                bioText = profile.look.bio ?? ""
            }
        }
    }

    private var previewLook: ProfileLook {
        var copy = look
        copy.bio = ProfileLook.cleanBio(bioText)
        return copy
    }

    private func save() {
        saving = true
        saveError = nil
        var nextLook = previewLook
        if let pendingPhotoData {
            profile.saveLocalAvatar(pendingPhotoData)
        } else if removedPhoto {
            profile.saveLocalAvatar(nil)
            nextLook.avatarImageVersion = nil
        }
        profile.update { $0 = nextLook }
        Haptics.shared.play(.place)

        guard account.isSignedIn else {
            saving = false
            dismiss()
            return
        }

        let photoToUpload = pendingPhotoData
        let shouldDeletePhoto = removedPhoto && account.profile?.avatar.imageVersion != nil
        let saved = profile.look
        Task {
            do {
                if let photoToUpload {
                    let remote = try await account.uploadAvatar(photoToUpload)
                    if let version = remote.avatar.imageVersion {
                        profile.update { $0.avatarImageVersion = version }
                        if let url = account.avatarURL(username: remote.username, version: version),
                           let img = UIImage(data: photoToUpload) {
                            AvatarImageCache.shared.store(img, for: url)
                        }
                    }
                } else if shouldDeletePhoto {
                    _ = try await account.deleteAvatar()
                    profile.update { $0.avatarImageVersion = nil }
                }
                try await account.updateLook(saved)
                saving = false
                dismiss()
            } catch let failure as APIError {
                saveError = "Saved on this device, but couldn’t sync: \(failure.friendlyMessage)"
                saving = false
            } catch {
                saveError = "Saved on this device, but couldn’t sync."
                saving = false
            }
        }
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionLabel(title)
            content()
        }
    }

    private func pick<Label: View>(isOn: Bool, action: @escaping () -> Void, @ViewBuilder label: @escaping () -> Label) -> some View {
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
