import Foundation

public enum SafeFileImportPolicy: Sendable, Equatable {
    /// Default policy: if a regular file with the same name already exists, save under a unique
    /// non-colliding sibling name (`name (2).ext`) so existing files are never overwritten.
    case saveAsUniqueCopy
    /// Atomically replace an existing regular file via staging on the destination volume + `replaceItemAt`.
    /// Existing directories are NEVER replaced under any policy.
    case atomicOverwrite
}

public enum SafeFileImportError: Error, LocalizedError, Sendable, Equatable {
    case sourceMissing(String)
    case sourceIsDirectory(String)
    case invalidFileName(String)
    case cannotReplaceDirectory(String)
    case validationFailed(String)
    case copyFailed(String)

    public var errorDescription: String? {
        switch self {
        case let .sourceMissing(name):
            return "源文件不存在或无法读取：\(name)"
        case let .sourceIsDirectory(name):
            return "不支持直接作为普通文件导入目录：\(name)"
        case let .invalidFileName(name):
            return "无效的文件名：\(name)"
        case let .cannotReplaceDirectory(name):
            return "目标位置已存在同名目录「\(name)」，已取消导入以防目录数据丢失"
        case let .validationFailed(reason):
            return reason
        case let .copyFailed(reason):
            return "复制文件失败：\(reason)"
        }
    }
}

public struct SafeFileImportResult: Sendable, Equatable {
    public let destinationURL: URL
    public let finalFileName: String
    public let wasSameFile: Bool
    public let renamedFromCollision: Bool

    public init(
        destinationURL: URL,
        finalFileName: String,
        wasSameFile: Bool,
        renamedFromCollision: Bool
    ) {
        self.destinationURL = destinationURL
        self.finalFileName = finalFileName
        self.wasSameFile = wasSameFile
        self.renamedFromCollision = renamedFromCollision
    }
}

/// Safe, atomic, non-destructive file import helper.
/// Guarantees:
/// 1. Importing a file onto itself (matching file resource identifier or canonical path) is a safe no-op.
/// 2. Existing directories are NEVER deleted or replaced by a file.
/// 3. Same-name regular files default to a unique sibling copy (`name (2).ext`); explicit overwrites
///    stage to a temp file on the destination volume, verify byte count + optional validator, then swap
///    atomically with `replaceItemAt` so failures (disk full, permission denied, cancellation) leave
///    existing files untouched.
public enum SafeFileImporter {
    public static func areSamePhysicalFile(_ a: URL, _ b: URL) -> Bool {
        let fm = FileManager.default
        let aCanon = a.standardizedFileURL.resolvingSymlinksInPath().path
        let bCanon = b.standardizedFileURL.resolvingSymlinksInPath().path
        if aCanon == bCanon {
            return true
        }
        guard fm.fileExists(atPath: a.path), fm.fileExists(atPath: b.path) else {
            return false
        }
        if let aId = try? a.resourceValues(forKeys: [.fileResourceIdentifierKey]).fileResourceIdentifier,
           let bId = try? b.resourceValues(forKeys: [.fileResourceIdentifierKey]).fileResourceIdentifier {
            return aId.isEqual(bId)
        }
        return false
    }

    public static func importFile(
        from sourceURL: URL,
        into directoryURL: URL,
        preferredFileName: String? = nil,
        policy: SafeFileImportPolicy = .saveAsUniqueCopy,
        validateSource: ((URL) throws -> Void)? = nil,
        validateStaged: ((URL) throws -> Void)? = nil
    ) throws -> SafeFileImportResult {
        let fm = FileManager.default

        var srcIsDir: ObjCBool = false
        guard fm.fileExists(atPath: sourceURL.path, isDirectory: &srcIsDir) else {
            throw SafeFileImportError.sourceMissing(sourceURL.lastPathComponent)
        }
        if srcIsDir.boolValue {
            throw SafeFileImportError.sourceIsDirectory(sourceURL.lastPathComponent)
        }

        let rawName = (preferredFileName ?? sourceURL.lastPathComponent)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rawName.isEmpty,
              rawName != ".",
              rawName != "..",
              !rawName.contains("/"),
              !rawName.contains("\0") else {
            throw SafeFileImportError.invalidFileName(rawName)
        }

        try fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        let initialDest = directoryURL.appendingPathComponent(rawName)

        // 1. Same physical file check BEFORE any validation mutations or removals.
        if areSamePhysicalFile(sourceURL, initialDest) {
            if let validateSource {
                try validateSource(sourceURL)
            }
            return SafeFileImportResult(
                destinationURL: initialDest,
                finalFileName: rawName,
                wasSameFile: true,
                renamedFromCollision: false
            )
        }

        // 2. Validate source before touching destination directory.
        if let validateSource {
            try validateSource(sourceURL)
        }

        // 3. Refuse to replace or overwrite an existing directory of the same name.
        var destIsDir: ObjCBool = false
        let initialExists = fm.fileExists(atPath: initialDest.path, isDirectory: &destIsDir)
        if initialExists && destIsDir.boolValue {
            throw SafeFileImportError.cannotReplaceDirectory(rawName)
        }

        // 4. Resolve target URL according to policy.
        let targetURL: URL
        let renamedFromCollision: Bool
        if initialExists && policy == .saveAsUniqueCopy {
            targetURL = uniqueNonCollidingURL(in: directoryURL, preferredFileName: rawName)
            renamedFromCollision = true
        } else {
            targetURL = initialDest
            renamedFromCollision = false
        }

        // 5. Stage streaming copy onto destination volume so failures NEVER harm existing targets.
        let stagedURL = directoryURL.appendingPathComponent(".dsh-import-\(UUID().uuidString).tmp")
        var committed = false
        defer {
            if !committed {
                try? fm.removeItem(at: stagedURL)
            }
        }

        try streamCopyFile(from: sourceURL, to: stagedURL)

        if let validateStaged {
            try validateStaged(stagedURL)
        }

        // 6. Commit atomically.
        var targetIsDirNow: ObjCBool = false
        let targetExistsNow = fm.fileExists(atPath: targetURL.path, isDirectory: &targetIsDirNow)
        if targetExistsNow && targetIsDirNow.boolValue {
            throw SafeFileImportError.cannotReplaceDirectory(targetURL.lastPathComponent)
        }

        if targetExistsNow && policy == .atomicOverwrite {
            _ = try fm.replaceItemAt(
                targetURL,
                withItemAt: stagedURL,
                backupItemName: nil,
                options: .usingNewMetadataOnly
            )
            committed = true
            return SafeFileImportResult(
                destinationURL: targetURL,
                finalFileName: targetURL.lastPathComponent,
                wasSameFile: false,
                renamedFromCollision: false
            )
        }

        let finalURL = targetExistsNow
            ? uniqueNonCollidingURL(in: directoryURL, preferredFileName: rawName)
            : targetURL
        try fm.moveItem(at: stagedURL, to: finalURL)
        committed = true
        return SafeFileImportResult(
            destinationURL: finalURL,
            finalFileName: finalURL.lastPathComponent,
            wasSameFile: false,
            renamedFromCollision: renamedFromCollision || finalURL.lastPathComponent != rawName
        )
    }

    private static func uniqueNonCollidingURL(in directoryURL: URL, preferredFileName: String) -> URL {
        let fm = FileManager.default
        let ns = preferredFileName as NSString
        let ext = ns.pathExtension
        let stem = ext.isEmpty ? preferredFileName : ns.deletingPathExtension

        for index in 2...10_000 {
            let candidateName = ext.isEmpty ? "\(stem) (\(index))" : "\(stem) (\(index)).\(ext)"
            let candidateURL = directoryURL.appendingPathComponent(candidateName)
            if !fm.fileExists(atPath: candidateURL.path) {
                return candidateURL
            }
        }
        let fallbackName = ext.isEmpty
            ? "\(stem)-\(UUID().uuidString.prefix(8))"
            : "\(stem)-\(UUID().uuidString.prefix(8)).\(ext)"
        return directoryURL.appendingPathComponent(fallbackName)
    }

    private static func streamCopyFile(from sourceURL: URL, to stagedURL: URL) throws {
        let fm = FileManager.default
        let expectedSize: Int64? = (try? fm.attributesOfItem(atPath: sourceURL.resolvingSymlinksInPath().path)[.size] as? NSNumber)?.int64Value

        let reader: FileHandle
        do {
            reader = try FileHandle(forReadingFrom: sourceURL)
        } catch {
            throw SafeFileImportError.copyFailed(error.localizedDescription)
        }
        defer { try? reader.close() }

        guard fm.createFile(atPath: stagedURL.path, contents: nil) else {
            throw SafeFileImportError.copyFailed("无法在目标目录创建暂存文件")
        }

        let writer: FileHandle
        do {
            writer = try FileHandle(forWritingTo: stagedURL)
        } catch {
            throw SafeFileImportError.copyFailed(error.localizedDescription)
        }
        defer { try? writer.close() }

        var copiedBytes: Int64 = 0
        let chunkSize = 1_048_576 // 1 MiB streaming buffer
        do {
            while true {
                if Task.isCancelled {
                    throw CancellationError()
                }
                guard let chunk = try reader.read(upToCount: chunkSize), !chunk.isEmpty else {
                    break
                }
                try writer.write(contentsOf: chunk)
                copiedBytes += Int64(chunk.count)
            }
            try writer.synchronize()
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw SafeFileImportError.copyFailed(error.localizedDescription)
        }

        if let expectedSize, expectedSize >= 0, copiedBytes != expectedSize {
            throw SafeFileImportError.copyFailed("复制字节数校验不一致（预期 \(expectedSize)，实际 \(copiedBytes)）")
        }
    }
}
