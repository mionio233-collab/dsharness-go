import Foundation

/// Frame-paced coalescer shared by local streaming and desktop WebSocket deltas.
/// Delivers 0 ms first-token latency, batches intermediate bursts to `minInterval`,
/// and guarantees a trailing timer flush so buffered text never stalls mid-turn.
@MainActor
public final class StreamingDeltaCoalescer {
    private let minInterval: TimeInterval
    private let onFlush: @MainActor () -> Void
    private var lastFlushAt: Date?
    private var pendingTask: Task<Void, Never>?

    public init(
        minInterval: TimeInterval = 0.055,
        onFlush: @escaping @MainActor () -> Void
    ) {
        self.minInterval = minInterval
        self.onFlush = onFlush
    }

    public func request(immediate: Bool = false) {
        let now = Date()
        if immediate || minInterval <= 0 || lastFlushAt == nil {
            pendingTask?.cancel()
            pendingTask = nil
            lastFlushAt = now
            onFlush()
            return
        }
        let elapsed = now.timeIntervalSince(lastFlushAt ?? .distantPast)
        if elapsed >= minInterval {
            pendingTask?.cancel()
            pendingTask = nil
            lastFlushAt = now
            onFlush()
            return
        }
        guard pendingTask == nil else { return }
        let delayMs = max(8, Int(((minInterval - elapsed) * 1000.0).rounded(.up)))
        pendingTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(delayMs))
            guard let self, !Task.isCancelled else { return }
            self.pendingTask = nil
            self.lastFlushAt = Date()
            self.onFlush()
        }
    }

    public func flushNow() {
        pendingTask?.cancel()
        pendingTask = nil
        lastFlushAt = Date()
        onFlush()
    }

    public func cancel() {
        pendingTask?.cancel()
        pendingTask = nil
        lastFlushAt = nil
    }
}
