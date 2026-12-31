import CryptoKit
import DSHarnessCore
import ImageIO
import SwiftUI
#if canImport(UIKit)
import UIKit

/// Single deep media cache module consolidating Base64 plugin artwork, spritesheets,
/// bundled pixel pet packs, local file/data thumbnails, remote Markdown images, and place thumbnails.
/// Owns off-main ImageIO downsampling, BGRA8888 baking, bounded pixel-byte budgets,
/// plugin invalidation, and unified memory-warning eviction.
@MainActor
final class MediaAssetCache {
    static let shared = MediaAssetCache()

    final class SpriteFrameAtlas: NSObject {
        let frames: [UIImage]
        let byteCost: Int
        init(frames: [UIImage], byteCost: Int) {
            self.frames = frames
            self.byteCost = byteCost
        }
    }

    final class PrebakedPetAnimation: NSObject, Sendable {
        let frames: [UIImage]
        let durations: [Int]
        let totalMs: Int
        let byteCost: Int
        nonisolated init(frames: [UIImage], durations: [Int], totalMs: Int, byteCost: Int) {
            self.frames = frames
            self.durations = durations
            self.totalMs = totalMs
            self.byteCost = byteCost
        }
    }

    private struct PetPackSpec: Decodable {
        struct AnimFrame: Decodable {
            let i: Int
            let ms: Int
        }
        struct AnimSpec: Decodable {
            let sheet: String
            let frameW: Int
            let frameH: Int
            let cols: Int
            let frames: [AnimFrame]
        }
        let animations: [String: AnimSpec]
    }

    private let imageCache = NSCache<NSString, UIImage>()
    private let spriteCache = NSCache<NSString, SpriteFrameAtlas>()
    private let petPackCache = NSCache<NSString, PrebakedPetAnimation>()

    private var latestImageKeyByLogicalKey: [String: String] = [:]
    private var latestSpriteKeyByLogicalKey: [String: String] = [:]
    private var inFlightImages: [String: Task<UIImage?, Never>] = [:]
    private var inFlightSprites: [String: Task<[UIImage], Never>] = [:]
    private var inFlightPetAnims: [String: Task<PrebakedPetAnimation?, Never>] = [:]
    nonisolated(unsafe) private var memoryWarningObserver: NSObjectProtocol?

    private init() {
        imageCache.totalCostLimit = 48 * 1024 * 1024 // 48 MiB
        imageCache.countLimit = 128
        spriteCache.totalCostLimit = 48 * 1024 * 1024 // 48 MiB
        spriteCache.countLimit = 24
        petPackCache.totalCostLimit = 16 * 1024 * 1024 // 16 MiB
        petPackCache.countLimit = 16

        memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.evictAll()
            }
        }
    }

    deinit {
        if let obs = memoryWarningObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    func evictAll() {
        imageCache.removeAllObjects()
        spriteCache.removeAllObjects()
        petPackCache.removeAllObjects()
        latestImageKeyByLogicalKey.removeAll()
        latestSpriteKeyByLogicalKey.removeAll()
    }

    /// Evicts cached artwork associated with a replaced or uninstalled plugin ID.
    func invalidatePlugin(id pluginId: String) {
        let token = "|\(pluginId)|"
        let imgKeys = latestImageKeyByLogicalKey.keys.filter { $0.contains(token) }
        for k in imgKeys {
            if let resolved = latestImageKeyByLogicalKey.removeValue(forKey: k) {
                imageCache.removeObject(forKey: resolved as NSString)
            }
        }
        let sprKeys = latestSpriteKeyByLogicalKey.keys.filter { $0.contains(token) }
        for k in sprKeys {
            if let resolved = latestSpriteKeyByLogicalKey.removeValue(forKey: k) {
                spriteCache.removeObject(forKey: resolved as NSString)
            }
        }
    }

    // MARK: - O(1) RAM-Only Lookups & Storage

    func cachedImage(forKey key: String) -> UIImage? {
        if let resolved = latestImageKeyByLogicalKey[key],
           let hit = imageCache.object(forKey: resolved as NSString) {
            return hit
        }
        return imageCache.object(forKey: key as NSString)
    }

    func storeImage(_ image: UIImage, forKey key: String) {
        imageCache.setObject(image, forKey: key as NSString, cost: Self.pixelByteCost(of: image))
    }

    func cachedSpriteFrames(forKey key: String) -> [UIImage]? {
        if let resolved = latestSpriteKeyByLogicalKey[key],
           let hit = spriteCache.object(forKey: resolved as NSString) {
            return hit.frames
        }
        return spriteCache.object(forKey: key as NSString)?.frames
    }

    func cachedPetAnimation(packAsset: String, spriteName: String) -> PrebakedPetAnimation? {
        petPackCache.object(forKey: "\(packAsset)/\(spriteName)" as NSString)
    }

    nonisolated static func stableDataKey(prefix: String, data: Data) -> String {
        var hasher = SHA256()
        hasher.update(data: data.prefix(4096))
        if data.count > 4096 {
            hasher.update(data: data.suffix(4096))
        }
        var countLE = UInt64(data.count).littleEndian
        withUnsafeBytes(of: &countLE) { hasher.update(bufferPointer: $0) }
        let hex = hasher.finalize().prefix(12).map { String(format: "%02x", $0) }.joined()
        return "\(prefix)-\(hex)"
    }

    nonisolated static func contentDigestKey(for base64: String, namespace: String) -> String {
        let digest = SHA256.hash(data: Data(base64.utf8))
        let hex = digest.prefix(16).map { String(format: "%02x", $0) }.joined()
        return "\(namespace)|\(hex)"
    }

    // MARK: - Async Loaders (In-Flight Coalesced, Off-Main Decode)

    func loadBase64ImageAsync(assetKey: String?, base64: String, maxPixelEdge: Int = 960) async -> UIImage? {
        let logicalKey = assetKey.map { "\($0)|p\(maxPixelEdge)" }
        let contentKey = await Task.detached(priority: .userInitiated) {
            Self.contentDigestKey(for: base64, namespace: logicalKey ?? "img-\(maxPixelEdge)")
        }.value

        if let hit = imageCache.object(forKey: contentKey as NSString) {
            if let logicalKey { latestImageKeyByLogicalKey[logicalKey] = contentKey }
            return hit
        }
        if let inFlight = inFlightImages[contentKey] {
            return await inFlight.value
        }
        let task = Task.detached(priority: .userInitiated) { () -> UIImage? in
            Self.decodeConcreteBitmap(base64: base64, maxPixelEdge: maxPixelEdge)
        }
        inFlightImages[contentKey] = task
        let img = await task.value
        inFlightImages.removeValue(forKey: contentKey)
        if let img {
            imageCache.setObject(img, forKey: contentKey as NSString, cost: Self.pixelByteCost(of: img))
            if let logicalKey { latestImageKeyByLogicalKey[logicalKey] = contentKey }
        }
        return img
    }

    func loadSpriteFramesAsync(
        assetKey: String?,
        base64: String,
        columns: Int,
        rows: Int,
        fixedRow: Int?,
        frameCount: Int,
        targetPixelSize: Int,
        interpolation: CGInterpolationQuality = .medium
    ) async -> [UIImage] {
        let safeCols = max(1, columns)
        let safeRows = max(1, rows)
        let safePx = max(32, min(512, targetPixelSize))
        let logicalKey = assetKey.map { "\($0)|\(safeCols)x\(safeRows)|r\(fixedRow ?? -1)|n\(frameCount)|px\(safePx)" }
        let contentKey = await Task.detached(priority: .userInitiated) {
            Self.contentDigestKey(
                for: base64,
                namespace: logicalKey ?? "spr-\(safeCols)x\(safeRows)-r\(fixedRow ?? -1)-n\(frameCount)-px\(safePx)"
            )
        }.value

        if let hit = spriteCache.object(forKey: contentKey as NSString) {
            if let logicalKey { latestSpriteKeyByLogicalKey[logicalKey] = contentKey }
            return hit.frames
        }
        if let inFlight = inFlightSprites[contentKey] {
            return await inFlight.value
        }
        let task = Task.detached(priority: .userInitiated) { () -> [UIImage] in
            Self.bakeConcreteSpriteFrames(
                base64: base64,
                columns: safeCols,
                rows: safeRows,
                fixedRow: fixedRow,
                frameCount: frameCount,
                targetPixelSize: safePx,
                interpolation: interpolation
            )
        }
        inFlightSprites[contentKey] = task
        let frames = await task.value
        inFlightSprites.removeValue(forKey: contentKey)
        if !frames.isEmpty {
            let totalCost = frames.reduce(0) { $0 + Self.pixelByteCost(of: $1) }
            spriteCache.setObject(SpriteFrameAtlas(frames: frames, byteCost: totalCost), forKey: contentKey as NSString, cost: totalCost)
            if let logicalKey { latestSpriteKeyByLogicalKey[logicalKey] = contentKey }
        }
        return frames
    }

    func loadPetAnimationAsync(packAsset: String, spriteName: String) async -> PrebakedPetAnimation? {
        let key = "\(packAsset)/\(spriteName)"
        if let hit = petPackCache.object(forKey: key as NSString) { return hit }
        if let existing = inFlightPetAnims[key] { return await existing.value }

        let task = Task.detached(priority: .userInitiated) { () -> PrebakedPetAnimation? in
            Self.bakePetPackSyncOffMain(packAsset: packAsset, spriteName: spriteName)
        }
        inFlightPetAnims[key] = task
        let result = await task.value
        inFlightPetAnims.removeValue(forKey: key)
        if let result {
            petPackCache.setObject(result, forKey: key as NSString, cost: result.byteCost)
        }
        return result
    }

    func loadThumbnailAsync(forPath path: String, maxPixelSize: CGFloat = 320) async -> UIImage? {
        guard !path.isEmpty else { return nil }
        let fullKey = "thumb:\(path)#\(Int(maxPixelSize))"
        if let hit = imageCache.object(forKey: fullKey as NSString) { return hit }
        if let inFlight = inFlightImages[fullKey] { return await inFlight.value }
        let px = max(32, Int(maxPixelSize))
        let task = Task.detached(priority: .utility) { () -> UIImage? in
            Self.decodeConcreteBitmap(url: URL(fileURLWithPath: path), maxPixelEdge: px)
        }
        inFlightImages[fullKey] = task
        let img = await task.value
        inFlightImages.removeValue(forKey: fullKey)
        if let img {
            imageCache.setObject(img, forKey: fullKey as NSString, cost: Self.pixelByteCost(of: img))
        }
        return img
    }

    func loadThumbnailAsync(
        forURL url: URL,
        scopeRoot: URL? = nil,
        isSecurityScoped: Bool = false,
        cacheKey: String,
        maxPixelSize: CGFloat = 144
    ) async -> UIImage? {
        let fullKey = "thumb:\(cacheKey)#\(Int(maxPixelSize))"
        if let hit = imageCache.object(forKey: fullKey as NSString) { return hit }
        if let inFlight = inFlightImages[fullKey] { return await inFlight.value }
        let px = max(32, Int(maxPixelSize))
        let task = Task.detached(priority: .utility) { () -> UIImage? in
            let scopeTarget = scopeRoot ?? url
            let started = isSecurityScoped ? scopeTarget.startAccessingSecurityScopedResource() : false
            defer { if started { scopeTarget.stopAccessingSecurityScopedResource() } }
            return Self.decodeConcreteBitmap(url: url, maxPixelEdge: px)
        }
        inFlightImages[fullKey] = task
        let img = await task.value
        inFlightImages.removeValue(forKey: fullKey)
        if let img {
            imageCache.setObject(img, forKey: fullKey as NSString, cost: Self.pixelByteCost(of: img))
        }
        return img
    }

    func loadThumbnailAsync(forData data: Data, cacheKey: String, maxPixelSize: CGFloat = 144) async -> UIImage? {
        guard !data.isEmpty else { return nil }
        let fullKey = "thumb:\(cacheKey)#\(Int(maxPixelSize))"
        if let hit = imageCache.object(forKey: fullKey as NSString) { return hit }
        if let inFlight = inFlightImages[fullKey] { return await inFlight.value }
        let px = max(32, Int(maxPixelSize))
        let task = Task.detached(priority: .utility) { () -> UIImage? in
            Self.decodeConcreteBitmap(data: data, maxPixelEdge: px)
        }
        inFlightImages[fullKey] = task
        let img = await task.value
        inFlightImages.removeValue(forKey: fullKey)
        if let img {
            imageCache.setObject(img, forKey: fullKey as NSString, cost: Self.pixelByteCost(of: img))
        }
        return img
    }

    func cachedThumbnail(forKey cacheKey: String, maxPixelSize: CGFloat = 144) -> UIImage? {
        imageCache.object(forKey: "thumb:\(cacheKey)#\(Int(maxPixelSize))" as NSString)
    }

    func cachedRemoteImage(for urlString: String) -> UIImage? {
        imageCache.object(forKey: "remote:\(urlString)" as NSString)
    }

    private func remoteCacheFileURL(for urlString: String) -> URL {
        let dir: URL = AppStore.sharedLiveInstance?.generatedImageCacheDirectoryURL()
            ?? URL.applicationSupportDirectory.appending(path: "DSHarnessGo/.generated-cache")
        return dir.appendingPathComponent(LocalDeliveryExtractor.imageCacheFileName(for: urlString))
    }

    func loadRemoteImage(for urlString: String) async throws -> (image: UIImage, data: Data, fileURL: URL) {
        let memKey = "remote:\(urlString)" as NSString
        let local = URL(string: urlString).flatMap { $0.isFileURL ? URL(fileURLWithPath: SandboxPathResolver.resolvePath($0.path)) : nil }
        let diskURL = remoteCacheFileURL(for: urlString)
        let source = local ?? diskURL

        let diskData = try await Task.detached(priority: .utility) {
            guard FileManager.default.fileExists(atPath: source.path) else { return Data?.none }
            return try Data(contentsOf: source)
        }.value

        if let hit = imageCache.object(forKey: memKey), let diskData {
            return (hit, diskData, source)
        }
        if let diskData {
            let decoded = await Task.detached(priority: .utility) {
                Self.decodeConcreteBitmap(data: diskData, maxPixelEdge: 1600)
            }.value
            if let img = decoded {
                imageCache.setObject(img, forKey: memKey, cost: Self.pixelByteCost(of: img))
                return (img, diskData, source)
            }
        }
        if local != nil { throw URLError(.cannotOpenFile) }

        let data: Data
        if urlString.hasPrefix("data:image/"), let comma = urlString.firstIndex(of: ",") {
            let payload = String(urlString[urlString.index(after: comma)...])
            guard let decoded = Data(base64Encoded: payload, options: .ignoreUnknownCharacters), !decoded.isEmpty else {
                throw URLError(.cannotDecodeContentData)
            }
            data = decoded
        } else if let remoteURL = URL(string: urlString), (remoteURL.scheme == "https" || remoteURL.scheme == "http") {
            var req = URLRequest(url: remoteURL)
            req.timeoutInterval = 35
            let (fetched, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode), !fetched.isEmpty else {
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                throw NSError(domain: "DSHImage", code: code, userInfo: [NSLocalizedDescriptionKey: String(format: L10n.t("图片加载失败 (HTTP %@)", lang: AppStore.savedLanguage), "\(code)")])
            }
            data = fetched
        } else {
            throw URLError(.badURL)
        }

        let decodedImg = await Task.detached(priority: .utility) {
            Self.decodeConcreteBitmap(data: data, maxPixelEdge: 1600)
        }.value
        guard let img = decodedImg else {
            throw URLError(.cannotDecodeContentData)
        }
        await Task.detached(priority: .utility) {
            try? FileManager.default.createDirectory(at: diskURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? data.write(to: diskURL, options: .atomic)
        }.value
        imageCache.setObject(img, forKey: memKey, cost: Self.pixelByteCost(of: img))
        return (img, data, diskURL)
    }

    // MARK: - Shared Off-Main ImageIO & BGRA8888 Helpers

    nonisolated static func stripDataURLPrefix(_ base64: String) -> String {
        let prefixSlice = base64.utf8.prefix(64)
        if let commaOffset = prefixSlice.firstIndex(of: UInt8(ascii: ",")) {
            let nextIdx = base64.utf8.index(after: commaOffset)
            return String(base64[nextIdx...])
        }
        return base64
    }

    nonisolated private static func decodeRawImageData(base64: String) -> Data? {
        Data(base64Encoded: stripDataURLPrefix(base64), options: .ignoreUnknownCharacters)
    }

    nonisolated static func decodeConcreteBitmap(base64: String, maxPixelEdge: Int) -> UIImage? {
        guard let data = decodeRawImageData(base64: base64) else { return nil }
        return decodeConcreteBitmap(data: data, maxPixelEdge: maxPixelEdge)
    }

    nonisolated static func decodeConcreteBitmap(url: URL, maxPixelEdge: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        return decodeConcreteBitmap(source: source, maxPixelEdge: maxPixelEdge)
    }

    nonisolated static func decodeConcreteBitmap(data: Data, maxPixelEdge: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return decodeConcreteBitmap(source: source, maxPixelEdge: maxPixelEdge)
    }

    nonisolated private static func decodeConcreteBitmap(source: CGImageSource, maxPixelEdge: Int) -> UIImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: max(32, maxPixelEdge),
            kCGImageSourceShouldCacheImmediately: true,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
                ?? CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary) else {
            return nil
        }
        guard let baked = renderConcreteBGRA(cg, targetWidth: cg.width, targetHeight: cg.height, interpolation: .high) else {
            return UIImage(cgImage: cg)
        }
        return UIImage(cgImage: baked)
    }

    nonisolated private static func bakeConcreteSpriteFrames(
        base64: String,
        columns: Int,
        rows: Int,
        fixedRow: Int?,
        frameCount: Int,
        targetPixelSize: Int,
        interpolation: CGInterpolationQuality
    ) -> [UIImage] {
        guard let data = decodeRawImageData(base64: base64),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let fullCG = CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary) else {
            return []
        }
        let decodedAtlas = renderConcreteBGRA(fullCG, targetWidth: fullCG.width, targetHeight: fullCG.height, interpolation: .none) ?? fullCG
        let cellW = decodedAtlas.width / columns
        let cellH = decodedAtlas.height / rows
        guard cellW > 0, cellH > 0 else { return [] }

        let totalSlots: Int
        if fixedRow != nil {
            totalSlots = max(1, min(columns, frameCount > 0 ? frameCount : columns))
        } else {
            let maxCells = columns * rows
            totalSlots = max(1, min(maxCells, frameCount > 0 ? frameCount : maxCells))
        }

        let scaleFactor = min(1.0, Double(targetPixelSize) / Double(max(cellW, cellH)))
        let outW = max(1, Int((Double(cellW) * scaleFactor).rounded()))
        let outH = max(1, Int((Double(cellH) * scaleFactor).rounded()))

        var bakedFrames: [UIImage] = []
        bakedFrames.reserveCapacity(totalSlots)

        for idx in 0..<totalSlots {
            let col = idx % columns
            let row = fixedRow.map { min($0, rows - 1) } ?? (idx / columns)
            let cropRect = CGRect(x: col * cellW, y: row * cellH, width: cellW, height: cellH)
            guard let sub = decodedAtlas.cropping(to: cropRect),
                  let concrete = renderConcreteBGRA(sub, targetWidth: outW, targetHeight: outH, interpolation: interpolation) else {
                continue
            }
            bakedFrames.append(UIImage(cgImage: concrete))
        }
        return bakedFrames
    }

    nonisolated private static func bakePetPackSyncOffMain(packAsset: String, spriteName: String) -> PrebakedPetAnimation? {
        guard let url = Bundle.main.url(forResource: "pack", withExtension: "json", subdirectory: "Pets/\(packAsset)"),
              let data = try? Data(contentsOf: url),
              let pack = try? JSONDecoder().decode(PetPackSpec.self, from: data),
              let anim = pack.animations[spriteName] ?? pack.animations["idle"],
              !anim.frames.isEmpty, anim.cols > 0, anim.frameW > 0, anim.frameH > 0 else {
            return nil
        }
        let baseName = (anim.sheet as NSString).deletingPathExtension
        let ext = (anim.sheet as NSString).pathExtension.isEmpty ? "png" : (anim.sheet as NSString).pathExtension
        guard let sheetURL = Bundle.main.url(forResource: baseName, withExtension: ext, subdirectory: "Pets/\(packAsset)"),
              let img = UIImage(contentsOfFile: sheetURL.path),
              let rawCG = img.cgImage else {
            return nil
        }
        let cg = renderConcreteBGRA(rawCG, targetWidth: rawCG.width, targetHeight: rawCG.height, interpolation: .none) ?? rawCG

        var baked: [UIImage] = []
        var durations: [Int] = []
        baked.reserveCapacity(anim.frames.count)
        durations.reserveCapacity(anim.frames.count)

        for f in anim.frames {
            let col = f.i % anim.cols
            let row = f.i / anim.cols
            let rect = CGRect(x: col * anim.frameW, y: row * anim.frameH, width: anim.frameW, height: anim.frameH)
            if let sub = cg.cropping(to: rect),
               let concrete = renderConcreteBGRA(sub, targetWidth: anim.frameW, targetHeight: anim.frameH, interpolation: .none) {
                baked.append(UIImage(cgImage: concrete))
                durations.append(max(16, f.ms))
            }
        }
        guard !baked.isEmpty else { return nil }
        let total = max(1, durations.reduce(0, +))
        let totalCost = baked.reduce(0) { $0 + pixelByteCost(of: $1) }
        return PrebakedPetAnimation(frames: baked, durations: durations, totalMs: total, byteCost: totalCost)
    }

    nonisolated static func renderConcreteBGRA(
        _ image: CGImage,
        targetWidth: Int,
        targetHeight: Int,
        interpolation: CGInterpolationQuality
    ) -> CGImage? {
        guard targetWidth > 0, targetHeight > 0 else { return nil }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: targetWidth,
            height: targetHeight,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }
        ctx.interpolationQuality = interpolation
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight))
        return ctx.makeImage()
    }

    nonisolated static func pixelByteCost(of image: UIImage) -> Int {
        guard let cg = image.cgImage else { return 64 * 1024 }
        return max(4096, cg.bytesPerRow * cg.height)
    }
}

/// Sync RAM-hit + async off-main thumbnail view eliminating synchronous disk/ImageIO decoding inside SwiftUI `body`.
struct DshCachedThumbnail<Content: View, Placeholder: View>: View {
    enum Source {
        case path(String)
        case data(Data, cacheKey: String)

        var lookupKey: String {
            switch self {
            case let .path(p): return p
            case let .data(_, key): return key
            }
        }
    }

    let source: Source
    let maxPixelSize: CGFloat
    @ViewBuilder let content: (UIImage) -> Content
    @ViewBuilder let placeholder: () -> Placeholder

    @State private var loaded: UIImage?
    @State private var loadedKey: String?

    var body: some View {
        let key = source.lookupKey
        let taskId = "\(key)#\(Int(maxPixelSize))"
        let effective = (loadedKey == taskId ? loaded : nil)
            ?? MediaAssetCache.shared.cachedThumbnail(forKey: key, maxPixelSize: maxPixelSize)
        Group {
            if let effective {
                content(effective)
            } else {
                placeholder()
            }
        }
        .task(id: taskId) {
            if let hit = MediaAssetCache.shared.cachedThumbnail(forKey: key, maxPixelSize: maxPixelSize) {
                loaded = hit
                loadedKey = taskId
                return
            }
            let decoded: UIImage?
            switch source {
            case let .path(path):
                decoded = await MediaAssetCache.shared.loadThumbnailAsync(forPath: path, maxPixelSize: maxPixelSize)
            case let .data(data, cacheKey):
                decoded = await MediaAssetCache.shared.loadThumbnailAsync(forData: data, cacheKey: cacheKey, maxPixelSize: maxPixelSize)
            }
            if !Task.isCancelled {
                loaded = decoded
                loadedKey = taskId
            }
        }
    }
}
#endif
