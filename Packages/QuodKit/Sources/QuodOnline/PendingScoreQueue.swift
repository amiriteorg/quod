import Foundation
import QuodCore

/// Persists daily score submissions that couldn't be sent yet (offline, transient error, or solved as guest)
/// and retries them once signed in and online.
@MainActor
public final class PendingScoreQueue {
    public private(set) var items: [ScoreSubmission]
    private let file: JSONStore<[ScoreSubmission]>

    private static let permanentErrors: Set<String> = [
        "invalid_solution",
        "implausible_time",
        "bad_request",
        "future_date",
    ]

    public init(root: URL? = nil) {
        file = JSONStore(namespace: "online", name: "pending-scores", root: root)
        items = file.load() ?? []
    }

    /// Add or replace a pending score for `(date, difficulty)`, keeping the better attempt.
    public func enqueue(_ score: ScoreSubmission) {
        if let idx = items.firstIndex(where: { $0.date == score.date && $0.difficulty == score.difficulty }) {
            let existing = items[idx]
            if isBetter(score, than: existing) {
                items[idx] = score
                save()
            }
            return
        }
        items.append(score)
        save()
    }

    public func remove(date: String, difficulty: String) {
        let before = items.count
        items.removeAll { $0.date == date && $0.difficulty == difficulty }
        if items.count != before { save() }
    }

    /// Drop entries older than `maxAgeDays` before `today` so old unranked scores don't linger forever.
    public func prune(today: Day, maxAgeDays: Int = 2) {
        let cutoff = today.adding(days: -maxAgeDays)
        let before = items.count
        items.removeAll { entry in
            guard let day = Day(entry.date) else { return true }
            return day < cutoff
        }
        if items.count != before { save() }
    }

    /// Attempt to upload all queued scores. Returns how many succeeded.
    @discardableResult
    public func flush(using account: Account, today: Day) async -> Int {
        prune(today: today)
        guard account.isSignedIn, !items.isEmpty else { return 0 }
        var settled: [ScoreSubmission] = []
        var submitted = 0
        let snapshot = items
        for entry in snapshot {
            do {
                _ = try await account.submit(entry)
                submitted += 1
                settled.append(entry)
            } catch let error as APIError where Self.permanentErrors.contains(error.code) {
                // Server permanently rejected this submission; don't retry forever.
                settled.append(entry)
            } catch {
                // Offline, unauthorized, rate-limited, or server 5xx: keep for retry.
            }
        }
        // Remove only what this flush settled. A score queued or improved while it was awaiting the
        // network stays; replacing the list wholesale used to lose it.
        items.removeAll { settled.contains($0) }
        save()
        return submitted
    }

    private func isBetter(_ candidate: ScoreSubmission, than existing: ScoreSubmission) -> Bool {
        if candidate.hints != existing.hints { return candidate.hints < existing.hints }
        if candidate.seconds != existing.seconds { return candidate.seconds < existing.seconds }
        return candidate.mistakes < existing.mistakes
    }

    private func save() {
        file.save(items)
    }
}
