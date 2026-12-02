import Observation
#if canImport(CoreMotion)
import CoreMotion
#endif

/// Device tilt for holo stickers. Motion updates run only while something on screen needs them.
@MainActor
@Observable
public final class TiltSource {
    public static let shared = TiltSource()

    /// Roughly −1...1.
    public private(set) var roll: Double = 0
    public private(set) var pitch: Double = 0

    @ObservationIgnored private var users = 0
    #if canImport(CoreMotion) && os(iOS)
    @ObservationIgnored private let manager = CMMotionManager()
    #endif

    public var isAvailable: Bool {
        #if canImport(CoreMotion) && os(iOS)
        manager.isDeviceMotionAvailable
        #else
        false
        #endif
    }

    public func retain() {
        users += 1
        #if canImport(CoreMotion) && os(iOS)
        guard users == 1, manager.isDeviceMotionAvailable else { return }
        manager.deviceMotionUpdateInterval = 1 / 30
        manager.startDeviceMotionUpdates(to: .main) { [weak self] motion, _ in
            guard let self, let attitude = motion?.attitude else { return }
            MainActor.assumeIsolated {
                self.roll = max(-1, min(1, attitude.roll / 0.8))
                self.pitch = max(-1, min(1, (attitude.pitch - 0.6) / 0.8))
            }
        }
        #endif
    }

    public func release() {
        users = max(0, users - 1)
        #if canImport(CoreMotion) && os(iOS)
        if users == 0 { manager.stopDeviceMotionUpdates() }
        #endif
    }
}
