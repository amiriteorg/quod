import Foundation

/// Switches read from launch arguments, so UI tests can run against a clean, fixed world.
///
/// - `-QuodStorageRoot <path>`: keep all saved data under this folder.
/// - `-QuodToday YYYY-MM-DD`: pretend it is this day.
/// - `-QuodAPIBase <url>`: talk to this server instead of api.quod.app.
/// - `-QuodUITest`: skip motion and anything slow or flaky under automation.
public enum LaunchOptions {
    private static var defaults: UserDefaults { .standard }

    public static var storageRoot: URL? {
        defaults.string(forKey: "QuodStorageRoot").map { URL(fileURLWithPath: $0, isDirectory: true) }
    }

    public static var today: Day? {
        defaults.string(forKey: "QuodToday").flatMap(Day.init)
    }

    public static var apiBase: URL? {
        defaults.string(forKey: "QuodAPIBase").flatMap(URL.init(string:))
    }

    public static var isUITest: Bool {
        defaults.bool(forKey: "QuodUITest")
    }
}
