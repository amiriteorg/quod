#if canImport(UIKit) && !targetEnvironment(macCatalyst)
import UIKit
@preconcurrency import CoreHaptics
#endif

/// The feel of the app in one place. Each event has a distinct, quiet signature so the hand
/// learns them: a tick to move, a soft knock to write, a double pulse when a line closes, and a
/// rising swell when the grid is done. Silent on the Mac, which has no Taptic Engine to drive.
@MainActor
public final class Haptics {
    public static let shared = Haptics()

    public enum Event: Sendable {
        /// Moving the selection.
        case tick
        /// A key or button pressed down.
        case press
        /// Writing a digit.
        case place
        /// Writing or removing a pencil mark.
        case note
        case erase
        case undo
        /// The tap did nothing (a given cell, a finished digit).
        case deny
        /// A digit that breaks the solution.
        case mistake
        /// A row, column or box just closed correctly.
        case unitComplete
        /// The ninth copy of a digit just went in.
        case digitComplete
        /// The whole grid.
        case solved
        /// A switch or segmented control.
        case toggle
    }

    public var isEnabled = true

    #if canImport(UIKit) && !targetEnvironment(macCatalyst)
    private let selection = UISelectionFeedbackGenerator()
    private let light = UIImpactFeedbackGenerator(style: .light)
    private let soft = UIImpactFeedbackGenerator(style: .soft)
    private let rigid = UIImpactFeedbackGenerator(style: .rigid)
    private let medium = UIImpactFeedbackGenerator(style: .medium)
    private let notification = UINotificationFeedbackGenerator()
    private var engine: CHHapticEngine?
    private let supportsCore = CHHapticEngine.capabilitiesForHardware().supportsHaptics
    #endif

    private init() {}

    /// Wake the Taptic Engine ahead of a burst of input, so the first tap is not late.
    public func prepare() {
        #if canImport(UIKit) && !targetEnvironment(macCatalyst)
        guard isEnabled else { return }
        selection.prepare()
        soft.prepare()
        light.prepare()
        #endif
    }

    public func play(_ event: Event) {
        guard isEnabled else { return }
        #if canImport(UIKit) && !targetEnvironment(macCatalyst)
        switch event {
        case .tick:
            selection.selectionChanged()
            selection.prepare()
        case .press:
            light.impactOccurred(intensity: 0.45)
        case .place:
            soft.impactOccurred(intensity: 0.9)
            soft.prepare()
        case .note:
            light.impactOccurred(intensity: 0.35)
        case .erase:
            rigid.impactOccurred(intensity: 0.4)
        case .undo:
            soft.impactOccurred(intensity: 0.55)
        case .deny:
            rigid.impactOccurred(intensity: 0.25)
        case .mistake:
            notification.notificationOccurred(.error)
        case .toggle:
            selection.selectionChanged()
        case .unitComplete:
            if !playPattern(Haptics.unitPattern) {
                medium.impactOccurred(intensity: 0.8)
            }
        case .digitComplete:
            if !playPattern(Haptics.digitPattern) {
                rigid.impactOccurred(intensity: 0.7)
            }
        case .solved:
            if !playPattern(Haptics.solvedPattern) {
                notification.notificationOccurred(.success)
            }
        }
        #endif
    }

    #if canImport(UIKit) && !targetEnvironment(macCatalyst)
    private func playPattern(_ events: [CHHapticEvent]) -> Bool {
        guard supportsCore else { return false }
        do {
            if engine == nil {
                let created = try CHHapticEngine()
                created.isAutoShutdownEnabled = true
                created.playsHapticsOnly = true
                engine = created
            }
            guard let engine else { return false }
            try engine.start()
            let player = try engine.makePlayer(with: CHHapticPattern(events: events, parameters: []))
            try player.start(atTime: CHHapticTimeImmediate)
            return true
        } catch {
            engine = nil
            return false
        }
    }

    private static func tap(_ time: TimeInterval, _ intensity: Float, _ sharpness: Float) -> CHHapticEvent {
        CHHapticEvent(
            eventType: .hapticTransient,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: sharpness),
            ],
            relativeTime: time)
    }

    private static let unitPattern: [CHHapticEvent] = [tap(0, 0.55, 0.45), tap(0.085, 0.85, 0.6)]

    private static let digitPattern: [CHHapticEvent] = [tap(0, 0.5, 0.8), tap(0.06, 0.5, 0.8), tap(0.12, 0.75, 0.9)]

    /// Five rising taps, then a soft swell that fades out.
    private static let solvedPattern: [CHHapticEvent] = {
        var events = (0..<5).map { i in
            tap(Double(i) * 0.075, 0.35 + Float(i) * 0.15, 0.25 + Float(i) * 0.1)
        }
        events.append(CHHapticEvent(
            eventType: .hapticContinuous,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: 0.55),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.15),
                CHHapticEventParameter(parameterID: .attackTime, value: 0.05),
                CHHapticEventParameter(parameterID: .decayTime, value: 0.5),
                CHHapticEventParameter(parameterID: .sustained, value: 0),
            ],
            relativeTime: 0.42,
            duration: 0.6))
        events.append(tap(0.42, 1.0, 0.5))
        return events
    }()
    #endif
}
