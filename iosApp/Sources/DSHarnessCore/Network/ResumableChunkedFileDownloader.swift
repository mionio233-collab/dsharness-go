import Foundation

public enum ResumableDownloadError: Error, LocalizedError, Sendable {
    case invalidHTTPStatus(Int)
    case invalidContentRange(String?)
    case rangeNotSatisfiable
    case fileWriteFailed(String)
    case integrityCheckFailed(String)

    public var errorDescription: String? {
        switch self {
        case let .invalidHTTPStatus(code):
            return "下载服务器返回异常状态码 HTTP \(code)"
        case let .invalidContentRange(header):
            return "断点续传区间校验失败（Content-Range: \(header ?? "缺失")）"
        case .rangeNotSatisfiable:
            return "服务器拒绝当前续传偏移量（HTTP 416）"
        case let .fileWriteFailed(msg):
            return "写入模型缓存失败：\(msg)"
        case let .integrityCheckFailed(msg):
            return "模型文件完整性校验失败：\(msg)"
        }
    }
}

/// High-throughput chunked resumable file downloader backed by `URLSessionDataDelegate`.
/// Writes incoming network buffers directly to `FileHandle` (eliminating per-byte `AsyncBytes` loops),
/// strictly validates HTTP 206 `Content-Range` offsets before appending, and supports instant Task cancellation.
public enum ResumableChunkedFileDownloader {
    public struct Result: Sendable {
        public let bytesReceived: Int64
        public let serverExpectedTotalBytes: Int64?
    }

    public static func download(
        from url: URL,
        to partURL: URL,
        expectedCatalogBytes: Int64 = 0,
        sessionConfiguration: URLSessionConfiguration = .default,
        onProgress: @escaping @Sendable (_ received: Int64, _ total: Int64) -> Void
    ) async throws -> Result {
        // Fast-fail if caller already cancelled the task before entering URLSession setup.
        try Task.checkCancellation()

        var existingSize: Int64 = 0
        if FileManager.default.fileExists(atPath: partURL.path),
           let attrs = try? FileManager.default.attributesOfItem(atPath: partURL.path),
           let sz = attrs[.size] as? NSNumber {
            existingSize = sz.int64Value
        }

        let delegate = Delegate(
            partURL: partURL,
            existingSize: existingSize,
            expectedCatalogBytes: expectedCatalogBytes,
            onProgress: onProgress
        )
        let queue = OperationQueue()
        queue.name = "top.dsharnessgo.resumable.downloader"
        queue.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: sessionConfiguration, delegate: delegate, delegateQueue: queue)

        var req = URLRequest(url: url)
        req.timeoutInterval = 120
        if existingSize > 0 {
            req.setValue("bytes=\(existingSize)-", forHTTPHeaderField: "Range")
        }

        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                delegate.start(continuation: continuation, session: session, request: req)
            }
        } onCancel: {
            delegate.cancel()
        }
    }

    private final class Delegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        private let partURL: URL
        private let initialExistingSize: Int64
        private let expectedCatalogBytes: Int64
        private let onProgress: @Sendable (Int64, Int64) -> Void

        private let lock = NSLock()
        private var continuation: CheckedContinuation<Result, Error>?
        private var session: URLSession?
        private var dataTask: URLSessionDataTask?
        private var fileHandle: FileHandle?
        private var receivedBytes: Int64 = 0
        private var serverExpectedTotal: Int64?
        private var lastProgressAt: Date = .distantPast
        private var terminalError: Error?
        private var cancelled = false
        private var finished = false

        init(
            partURL: URL,
            existingSize: Int64,
            expectedCatalogBytes: Int64,
            onProgress: @escaping @Sendable (Int64, Int64) -> Void
        ) {
            self.partURL = partURL
            self.initialExistingSize = existingSize
            self.expectedCatalogBytes = expectedCatalogBytes
            self.onProgress = onProgress
        }

        /// Coordinates continuation registration, task startup, and pre-start cancellation under the same lock
        /// so `onCancel` firing BEFORE `withCheckedThrowingContinuation` can NEVER leave the continuation stranded!
        func start(continuation: CheckedContinuation<Result, Error>, session: URLSession, request: URLRequest) {
            lock.lock()
            if finished || cancelled || Task.isCancelled {
                finished = true
                cancelled = true
                let err = terminalError ?? CancellationError()
                let existingSession = self.session
                self.session = nil
                lock.unlock()
                existingSession?.invalidateAndCancel()
                session.invalidateAndCancel()
                continuation.resume(throwing: err)
                return
            }
            self.continuation = continuation
            self.session = session
            let task = session.dataTask(with: request)
            self.dataTask = task
            lock.unlock()
            task.resume()
        }

        func cancel() {
            lock.lock()
            cancelled = true
            if terminalError == nil {
                terminalError = CancellationError()
            }
            let task = dataTask
            let sess = session
            session = nil
            dataTask = nil
            let cont = finishLocked()
            lock.unlock()

            task?.cancel()
            sess?.invalidateAndCancel()
            cont?.resume(throwing: CancellationError())
        }

        private func finishLocked() -> CheckedContinuation<Result, Error>? {
            guard !finished else { return nil }
            finished = true
            try? fileHandle?.synchronize()
            try? fileHandle?.close()
            fileHandle = nil
            let cont = continuation
            continuation = nil
            return cont
        }

        func urlSession(
            _ session: URLSession,
            dataTask: URLSessionDataTask,
            didReceive response: URLResponse,
            completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
        ) {
            guard let http = response as? HTTPURLResponse else {
                failEarly(URLError(.badServerResponse), disposition: completionHandler)
                return
            }
            if http.statusCode == 416 {
                failEarly(ResumableDownloadError.rangeNotSatisfiable, disposition: completionHandler)
                return
            }
            guard http.statusCode == 200 || http.statusCode == 206 else {
                failEarly(ResumableDownloadError.invalidHTTPStatus(http.statusCode), disposition: completionHandler)
                return
            }

            let fm = FileManager.default
            do {
                try fm.createDirectory(at: partURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            } catch {
                failEarly(ResumableDownloadError.fileWriteFailed(error.localizedDescription), disposition: completionHandler)
                return
            }

            let isResume = (http.statusCode == 206 && initialExistingSize > 0)
            var startOffset: Int64 = 0
            var expectedTotal: Int64?

            if isResume {
                let crHeader = http.value(forHTTPHeaderField: "Content-Range")
                guard let validated = GGUFIntegrityValidator.validateContentRange(
                    header: crHeader,
                    expectedStart: initialExistingSize
                ), validated.isResumableMatch else {
                    failEarly(ResumableDownloadError.invalidContentRange(crHeader), disposition: completionHandler)
                    return
                }
                startOffset = initialExistingSize
                if let total = validated.totalBytes, total > 0 {
                    expectedTotal = total
                } else if response.expectedContentLength > 0 {
                    expectedTotal = initialExistingSize + response.expectedContentLength
                }
            } else {
                if !fm.createFile(atPath: partURL.path, contents: nil) {
                    failEarly(ResumableDownloadError.fileWriteFailed("无法创建临时文件"), disposition: completionHandler)
                    return
                }
                startOffset = 0
                if response.expectedContentLength > 0 {
                    expectedTotal = response.expectedContentLength
                }
            }

            do {
                let handle = try FileHandle(forWritingTo: partURL)
                if startOffset > 0 {
                    try handle.seek(toOffset: UInt64(startOffset))
                }
                lock.lock()
                if finished {
                    lock.unlock()
                    try? handle.synchronize()
                    try? handle.close()
                    completionHandler(.cancel)
                    return
                }
                self.fileHandle = handle
                self.receivedBytes = startOffset
                self.serverExpectedTotal = expectedTotal
                lock.unlock()
                onProgress(startOffset, max(expectedTotal ?? 0, expectedCatalogBytes))
                completionHandler(.allow)
            } catch {
                failEarly(ResumableDownloadError.fileWriteFailed(error.localizedDescription), disposition: completionHandler)
            }
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            lock.lock()
            guard !finished, let handle = fileHandle else {
                lock.unlock()
                return
            }
            do {
                try handle.write(contentsOf: data)
                receivedBytes += Int64(data.count)
                let now = Date()
                let shouldEmit = now.timeIntervalSince(lastProgressAt) >= 0.20
                if shouldEmit { lastProgressAt = now }
                let recv = receivedBytes
                let total = max(serverExpectedTotal ?? 0, expectedCatalogBytes)
                lock.unlock()
                if shouldEmit {
                    onProgress(recv, total)
                }
            } catch {
                terminalError = ResumableDownloadError.fileWriteFailed(error.localizedDescription)
                lock.unlock()
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            lock.lock()
            let explicitErr = terminalError
            let recv = receivedBytes
            let expected = serverExpectedTotal
            let cont = finishLocked()
            let sess = self.session
            self.session = nil
            lock.unlock()

            sess?.finishTasksAndInvalidate()
            guard let cont else { return }

            if let explicitErr {
                cont.resume(throwing: explicitErr)
            } else if let error {
                if (error as NSError).code == NSURLErrorCancelled {
                    cont.resume(throwing: CancellationError())
                } else {
                    cont.resume(throwing: error)
                }
            } else {
                onProgress(recv, max(expected ?? recv, expectedCatalogBytes))
                cont.resume(returning: Result(bytesReceived: recv, serverExpectedTotalBytes: expected))
            }
        }

        private func failEarly(_ err: Error, disposition: (URLSession.ResponseDisposition) -> Void) {
            lock.lock()
            terminalError = err
            lock.unlock()
            disposition(.cancel)
        }
    }
}
