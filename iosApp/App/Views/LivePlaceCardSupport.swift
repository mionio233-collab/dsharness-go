import CoreLocation
import DSHarnessCore
import Foundation
import MapKit
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

// MARK: - One-Shot GPS Location Helper (with Silent IP Fallback)

@MainActor
final class OneShotLocationFetcher: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var continuation: CheckedContinuation<CLLocation?, Never>?
    private var timeoutTask: Task<Void, Never>?

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
    }

    func fetchCurrentLocation(timeoutSeconds: Double = 4.2) async -> CLLocation? {
        let status = manager.authorizationStatus
        if status == .denied || status == .restricted {
            return nil
        }
        if let cached = manager.location,
           abs(cached.timestamp.timeIntervalSinceNow) < 180,
           cached.horizontalAccuracy >= 0 && cached.horizontalAccuracy < 1500 {
            return cached
        }
        return await withCheckedContinuation { cont in
            self.continuation = cont
            if status == .notDetermined {
                // Allow up to 20s while the iOS system Location Permission dialog is displayed on screen;
                // once user taps Allow, `locationManagerDidChangeAuthorization` resets timeout to 4.2s for the GPS fix!
                self.timeoutTask = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(20.0))
                    self?.finish(with: self?.manager.location)
                }
                manager.requestWhenInUseAuthorization()
            } else {
                self.timeoutTask = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(timeoutSeconds))
                    self?.finish(with: self?.manager.location)
                }
                manager.requestLocation()
            }
        }
    }

    private func finish(with location: CLLocation?) {
        timeoutTask?.cancel()
        timeoutTask = nil
        guard let cont = continuation else { return }
        continuation = nil
        cont.resume(returning: location)
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor [weak self] in
            guard let self, self.continuation != nil else { return }
            switch status {
            case .authorizedWhenInUse, .authorizedAlways:
                self.timeoutTask?.cancel()
                self.timeoutTask = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(4.2))
                    self?.finish(with: self?.manager.location)
                }
                self.manager.requestLocation()
            case .denied, .restricted:
                self.finish(with: nil)
            default:
                break
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let lastLoc = locations.last
        Task { @MainActor [weak self] in
            self?.finish(with: lastLoc)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor [weak self] in
            self?.finish(with: self?.manager.location)
        }
    }
}

// MARK: - Native MapKit POI Search + Photo Enrichment + Flash LLM Recommendation Engine

struct LivePlaceSearchResult: Sendable {
    let introText: String
    let spokenSummary: String
    let places: [PlaceCardItem]
}

@MainActor
final class LivePlaceSearchService {
    static let shared = LivePlaceSearchService()
    private let locationFetcher = OneShotLocationFetcher()

    private init() {}

    /// Resolves the phone's real GPS coordinate + reverse-geocoded city/region (immune to VPN/proxy IP location!).
    func resolveCurrentDeviceLocationHint(language: AppLanguagePreference) async -> LiveWeatherService.DeviceLocationHint? {
        guard let gps = await locationFetcher.fetchCurrentLocation(timeoutSeconds: 3.6) else {
            return nil
        }
        let coord = gps.coordinate
        let resolvedLang = L10n.resolve(language)
        let localeId: String = switch resolvedLang {
        case .zhHans: "zh-CN"
        case .zhHant: "zh-TW"
        case .ja: "ja-JP"
        case .ko: "ko-KR"
        case .es: "es-ES"
        case .fr: "fr-FR"
        default: "en-US"
        }
        let geocoder = CLGeocoder()
        let placemark = try? await geocoder.reverseGeocodeLocation(gps, preferredLocale: Locale(identifier: localeId)).first
        let city = placemark?.locality ?? placemark?.subAdministrativeArea ?? placemark?.administrativeArea ?? ""
        let region = [placemark?.country, placemark?.administrativeArea]
            .compactMap { $0 }
            .filter { !$0.isEmpty && $0 != city }
            .joined(separator: " ")
        return LiveWeatherService.DeviceLocationHint(
            latitude: coord.latitude,
            longitude: coord.longitude,
            city: city,
            region: region
        )
    }

    /// Searches real verified places via Apple MapKit (`AutoNavi/高德` in Mainland China, Apple Maps globally),
    /// enriches thumbnails (`og:image` / Wikipedia) concurrently, and optionally asks the user's fast Flash model
    /// to write natural ChatGPT-style per-venue recommendations + unified spoken intro mentioning the #1 closest venue.
    func searchAndEnrichPlaces(
        userPrompt: String,
        query: String,
        locationQuery: String?,
        categoryLabel: String,
        replyLanguage: LiveDetectedLanguage,
        flashRoute: LiveVoiceModelRouteCandidate?,
        flashApiKey: String?
    ) async -> LivePlaceSearchResult? {
        let rawPlaces = await searchMapKitPlaces(
            query: query,
            locationQuery: locationQuery,
            fallbackCategory: categoryLabel,
            maxCount: 4
        )
        guard !rawPlaces.isEmpty else { return nil }

        // Parallel: enrich web thumbnails (og:image / Wikipedia) + optional fast Flash AI recommendations
        async let photoMapTask = fetchWebThumbnails(for: rawPlaces)
        async let aiCopyTask: (intro: String, items: [Int: (summary: String, tip: String?)])? = {
            guard let route = flashRoute, let key = flashApiKey, !key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                return nil
            }
            return await enrichWithFlashModel(
                userPrompt: userPrompt,
                places: rawPlaces,
                replyLanguage: replyLanguage,
                route: route,
                apiKey: key
            )
        }()

        let photoMap = await photoMapTask
        let aiCopy = await aiCopyTask

        var enriched: [PlaceCardItem] = []
        for (idx, item) in rawPlaces.enumerated() {
            var copy = item
            if let imgURL = photoMap[item.id] {
                copy.thumbnailURLString = imgURL
            }
            if let aiItem = aiCopy?.items[idx] {
                if !aiItem.summary.isEmpty && LiveSpeechLanguageDetector.matchesExpectedLanguage(aiItem.summary, expected: replyLanguage) {
                    copy.summary = aiItem.summary
                }
                if let tip = aiItem.tip, !tip.isEmpty && LiveSpeechLanguageDetector.matchesExpectedLanguage(tip, expected: replyLanguage) {
                    copy.subtitleHint = tip
                }
            }
            // If summary is still raw Chinese address while user locked English/Japanese/Korean, replace with clean localized summary!
            if copy.summary.isEmpty || (replyLanguage != .zh && !LiveSpeechLanguageDetector.matchesExpectedLanguage(copy.summary, expected: replyLanguage)) {
                copy.summary = defaultSummary(for: copy, language: replyLanguage)
            }
            if let hint = copy.subtitleHint, replyLanguage != .zh && !LiveSpeechLanguageDetector.matchesExpectedLanguage(hint, expected: replyLanguage) {
                copy.subtitleHint = localizedSubtitleHint(for: copy, language: replyLanguage)
            }
            enriched.append(copy)
        }

        // Validate AI intro matches target language strictly (eliminates Chin-Japanese Frankenstein!)
        let validAIIntro: String? = {
            guard let rawIntro = aiCopy?.intro.trimmingCharacters(in: .whitespacesAndNewlines),
                  !rawIntro.isEmpty,
                  LiveSpeechLanguageDetector.matchesExpectedLanguage(rawIntro, expected: replyLanguage) else {
                return nil
            }
            return rawIntro
        }()

        // Build ONE unified intro+top-1 spoken message so on-screen text and spoken text match 100% (ZERO snap/jump!)
        let topPlace = enriched[0]
        let cleanTopName = Self.cleanVenueNameForSpeech(topPlace.name, language: replyLanguage)
        let unifiedText = buildUnifiedIntroMentioningTopPlace(
            aiIntro: validAIIntro,
            topPlace: topPlace,
            spokenTopName: cleanTopName,
            locationQuery: locationQuery,
            categoryLabel: categoryLabel,
            count: enriched.count,
            language: replyLanguage
        )

        return LivePlaceSearchResult(introText: unifiedText, spokenSummary: unifiedText, places: enriched)
    }

    private nonisolated static func cleanVenueNameForSpeech(_ raw: String, language: LiveDetectedLanguage) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if language == .zh { return trimmed }
        // In EN/JA/KO mode, strip noisy Chinese branch parentheses like "(软件园三期C区店)" for smoother TTS flow
        var s = trimmed.replacingOccurrences(of: #"[（\(][^）\)]{2,18}[）\)]"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { s = trimmed }
        return s
    }

    private func buildUnifiedIntroMentioningTopPlace(
        aiIntro: String?,
        topPlace: PlaceCardItem,
        spokenTopName: String,
        locationQuery: String?,
        categoryLabel: String,
        count: Int,
        language: LiveDetectedLanguage
    ) -> String {
        let distText = topPlace.formattedDistance
        if let ai = aiIntro {
            // If the AI intro already naturally mentions the closest venue, use it verbatim!
            let baseName = Self.cleanVenueNameForSpeech(topPlace.name, language: .en)
            if ai.localizedCaseInsensitiveContains(spokenTopName) || ai.localizedCaseInsensitiveContains(baseName) {
                return ai
            }
            switch language {
            case .en:
                let distClause = distText.map { " (about \($0) away)" } ?? ""
                return "\(ai) The closest spot is \(spokenTopName)\(distClause) — tap any card below to navigate."
            case .ja:
                let distClause = distText.map { "（約\($0)）" } ?? ""
                return "\(ai) 一番近いのは\(spokenTopName)\(distClause)です。下のカードから地図で開けます。"
            case .ko:
                let distClause = distText.map { " (약 \($0))" } ?? ""
                return "\(ai) 가장 가까운 곳은 \(spokenTopName)\(distClause)입니다. 아래 카드를 눌러 지도로 이동하세요."
            default:
                let distClause = distText.map { "（约\($0)）" } ?? ""
                return "\(ai) 最近的是\(topPlace.name)\(distClause)，点击下方卡片即可直接导航。"
            }
        }
        let loc = locationQuery?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch language {
        case .en:
            let area = loc.isEmpty ? "nearby" : "around \(loc)"
            let distClause = distText.map { " (about \($0) away)" } ?? ""
            return "Found \(count) great spots \(area). The closest one is \(spokenTopName)\(distClause) — tap any card below to open in maps."
        case .ja:
            let area = loc.isEmpty ? "近く" : "\(loc)周辺"
            let distClause = distText.map { "（約\($0)）" } ?? ""
            return "\(area)でおすすめを\(count)件見つけました。一番近いのは\(spokenTopName)\(distClause)です。下のカードをタップして地図で開けます。"
        case .ko:
            let area = loc.isEmpty ? "근처" : "\(loc) 주변"
            let distClause = distText.map { " (약 \($0))" } ?? ""
            return "\(area)에서 \(count)곳을 찾았어요. 가장 가까운 곳은 \(spokenTopName)\(distClause)입니다."
        default:
            let area = loc.isEmpty ? "你附近" : "\(loc)一带"
            let cat = categoryLabel.isEmpty ? "地点" : categoryLabel
            let distClause = distText.map { "（距你约\($0)）" } ?? ""
            return "为你找到\(area)\(count)个不错的\(cat)，最近的是\(topPlace.name)\(distClause)，点击下方卡片即可跳转高德或系统地图。"
        }
    }

    private func localizedSubtitleHint(for place: PlaceCardItem, language: LiveDetectedLanguage) -> String? {
        guard let dist = place.formattedDistance else { return nil }
        switch language {
        case .en: return "\(dist) away"
        case .ja: return "距離 \(dist)"
        case .ko: return "거리 \(dist)"
        default: return "距你 \(dist)"
        }
    }

    /// Lightweight MapKit search used directly by the `search_places` Chat/Task agent tool (zero extra LLM round-trip).
    func searchMapKitPlaces(
        query: String,
        locationQuery: String?,
        fallbackCategory: String = "",
        maxCount: Int = 5
    ) async -> [PlaceCardItem] {
        // 1. Determine search center (explicit district/city vs live GPS)
        var userGPS: CLLocation?
        var userComparisonLocation: CLLocation?
        var targetRegion: MKCoordinateRegion?

        var trimmedLoc = locationQuery?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let isExplicitKnownArea = LivePlaceQueryDetector.isKnownAreaName(trimmedLoc)

        // Always grab live GPS when no known distant city was named (enables geo-sanity check against bogus location matches!)
        if trimmedLoc.isEmpty || trimmedLoc == "附近" || trimmedLoc.lowercased() == "nearby" || trimmedLoc.lowercased() == "near me" || !isExplicitKnownArea {
            if let gps = await locationFetcher.fetchCurrentLocation() {
                userGPS = gps
                let aligned = MapNavigationURLBuilder.wgs84ToGCJ02(latitude: gps.coordinate.latitude, longitude: gps.coordinate.longitude)
                userComparisonLocation = CLLocation(latitude: aligned.lat, longitude: aligned.lon)
            }
        }

        if !trimmedLoc.isEmpty && trimmedLoc != "附近" && trimmedLoc.lowercased() != "nearby" && trimmedLoc.lowercased() != "near me" {
            if let resolved = await resolveAreaRegion(query: trimmedLoc) {
                // Geo-sanity guard: if an unknown/ambiguous location string resolved >150km away from the user's real GPS
                // (e.g. ASR filler accidentally matching Taipei), discard it and stick to the user's real GPS neighborhood!
                if !isExplicitKnownArea, let ref = userComparisonLocation {
                    let dist = ref.distance(from: CLLocation(latitude: resolved.center.latitude, longitude: resolved.center.longitude))
                    if dist > 150_000 {
                        trimmedLoc = ""
                    } else {
                        targetRegion = resolved
                    }
                } else {
                    targetRegion = resolved
                }
            }
        }

        if targetRegion == nil {
            if let ref = userComparisonLocation {
                targetRegion = MKCoordinateRegion(
                    center: ref.coordinate,
                    span: MKCoordinateSpan(latitudeDelta: 0.045, longitudeDelta: 0.045)
                )
            } else if let gps = await locationFetcher.fetchCurrentLocation() {
                userGPS = gps
                let aligned = MapNavigationURLBuilder.wgs84ToGCJ02(latitude: gps.coordinate.latitude, longitude: gps.coordinate.longitude)
                userComparisonLocation = CLLocation(latitude: aligned.lat, longitude: aligned.lon)
                targetRegion = MKCoordinateRegion(
                    center: CLLocationCoordinate2D(latitude: aligned.lat, longitude: aligned.lon),
                    span: MKCoordinateSpan(latitudeDelta: 0.045, longitudeDelta: 0.045)
                )
            } else {
                return []
            }
        }

        // 2. Build ordered query candidates (including popular brand CN/EN aliases) so queries like "肯德基"/"KFC" NEVER miss!
        var queries: [String] = []
        let cleanQuery = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedLoc.isEmpty && !cleanQuery.lowercased().contains(trimmedLoc.lowercased()) {
            queries.append("\(trimmedLoc) \(cleanQuery)")
        }
        if !cleanQuery.isEmpty {
            queries.append(cleanQuery)
        }
        let brandAliases: [String: String] = [
            "肯德基": "KFC", "kfc": "肯德基",
            "麦当劳": "McDonald's", "mcdonald's": "麦当劳",
            "星巴克": "Starbucks", "starbucks": "星巴克",
            "瑞幸": "瑞幸咖啡", "瑞幸咖啡": "Luckin Coffee",
            "711": "7-Eleven", "7-11": "7-Eleven",
        ]
        if let alias = brandAliases[cleanQuery.lowercased()] {
            queries.append(alias)
        }
        if fallbackCategory == "美食" && queries.count <= 1 {
            queries.append("餐厅")
        } else if (fallbackCategory == "游玩" || fallbackCategory == "景点") && queries.count <= 1 {
            queries.append("景点")
        }

        var collected: [MKMapItem] = []
        var seenKeys = Set<String>()

        // Search tight 4.5km neighborhood first; if fewer than 2 hits (e.g. suburban area), auto-expand to 16km!
        var regionsToTry: [MKCoordinateRegion?] = [targetRegion]
        if let reg = targetRegion {
            regionsToTry.append(MKCoordinateRegion(
                center: reg.center,
                span: MKCoordinateSpan(latitudeDelta: max(reg.span.latitudeDelta * 3.5, 0.16), longitudeDelta: max(reg.span.longitudeDelta * 3.5, 0.16))
            ))
        }

        for reg in regionsToTry {
            for q in queries {
                let items = await runMKLocalSearch(query: q, region: reg)
                for item in items {
                    guard let rawName = item.name?.trimmingCharacters(in: .whitespacesAndNewlines),
                          !rawName.isEmpty else { continue }
                    let coord = item.placemark.coordinate
                    guard CLLocationCoordinate2DIsValid(coord),
                          !(abs(coord.latitude) < 0.001 && abs(coord.longitude) < 0.001) else { continue }
                    let key = "\(rawName.lowercased())::\(Int(coord.latitude * 1000))::\(Int(coord.longitude * 1000))"
                    if seenKeys.insert(key).inserted {
                        collected.append(item)
                    }
                    if collected.count >= maxCount * 3 { break }
                }
                if collected.count >= maxCount { break }
            }
            if collected.count >= 2 { break }
        }

        // For nearby GPS queries, sort strictly by real distance ascending so the closest KFC/Starbucks is ALWAYS #1!
        let refLocation = userComparisonLocation ?? userGPS
        var mapped: [PlaceCardItem] = collected.map { item in
            let coord = item.placemark.coordinate
            let name = item.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? L10n.t("推荐地点", lang: AppStore.savedLanguage)
            let address = formatAddress(item.placemark)
            let cat = localizedCategory(item.pointOfInterestCategory, fallback: fallbackCategory)
            let distance: Double? = refLocation.map { ref in
                ref.distance(from: CLLocation(latitude: coord.latitude, longitude: coord.longitude))
            }
            let isChina = item.placemark.isoCountryCode.map { $0 == "CN" }
                ?? MapNavigationURLBuilder.isLikelyMainlandChina(latitude: coord.latitude, longitude: coord.longitude)
            let domain = item.url?.host.map { $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 }

            var hintParts: [String] = []
            if !cat.isEmpty { hintParts.append(cat) }
            if let dist = distance {
                hintParts.append(dist < 1000 ? String(format: L10n.t("距你 %@m", lang: AppStore.savedLanguage), "\(max(10, Int(round(dist / 10.0) * 10)))") : String(format: L10n.t("距你 %.1fkm", lang: AppStore.savedLanguage), dist / 1000.0))
            } else if let sub = item.placemark.subLocality ?? item.placemark.locality, !sub.isEmpty {
                hintParts.append(sub)
            }

            return PlaceCardItem(
                name: name,
                address: address,
                latitude: coord.latitude,
                longitude: coord.longitude,
                category: cat,
                summary: address.isEmpty ? cat : address,
                subtitleHint: hintParts.isEmpty ? nil : hintParts.joined(separator: " · "),
                sourceName: domain,
                sourceURLString: item.url?.absoluteString,
                thumbnailURLString: nil,
                phoneNumber: item.phoneNumber,
                distanceMeters: distance,
                isGCJ02: isChina
            )
        }

        if refLocation != nil {
            mapped.sort { ($0.distanceMeters ?? .greatestFiniteMagnitude) < ($1.distanceMeters ?? .greatestFiniteMagnitude) }
        }
        return Array(mapped.prefix(maxCount))
    }

    private func resolveAreaRegion(query: String) async -> MKCoordinateRegion? {
        let req = MKLocalSearch.Request()
        req.naturalLanguageQuery = query
        let search = MKLocalSearch(request: req)
        guard let resp = try? await search.start(), let first = resp.mapItems.first else {
            return nil
        }
        return MKCoordinateRegion(
            center: first.placemark.coordinate,
            span: MKCoordinateSpan(latitudeDelta: 0.04, longitudeDelta: 0.04)
        )
    }

    private func runMKLocalSearch(query: String, region: MKCoordinateRegion?) async -> [MKMapItem] {
        let req = MKLocalSearch.Request()
        req.naturalLanguageQuery = query
        req.resultTypes = [.pointOfInterest, .address]
        if let region {
            req.region = region
        }
        let search = MKLocalSearch(request: req)
        return (try? await search.start())?.mapItems ?? []
    }

    private func formatAddress(_ placemark: MKPlacemark) -> String {
        var parts: [String] = []
        let candidates = [
            placemark.administrativeArea,
            placemark.locality,
            placemark.subLocality,
            placemark.thoroughfare,
            placemark.subThoroughfare,
        ]
        for c in candidates {
            guard let s = c?.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty else { continue }
            if parts.last != s {
                parts.append(s)
            }
        }
        if parts.isEmpty {
            return placemark.title ?? ""
        }
        // Compact CJK address without extra spaces vs Latin space-separated address
        let joined = parts.joined(separator: "")
        let hasCJK = joined.unicodeScalars.contains { (0x4E00...0x9FFF).contains($0.value) || (0x3040...0x30FF).contains($0.value) }
        return hasCJK ? joined : parts.joined(separator: ", ")
    }

    private func localizedCategory(_ category: MKPointOfInterestCategory?, fallback: String) -> String {
        guard let category else { return fallback.isEmpty ? L10n.t("地点", lang: AppStore.savedLanguage) : fallback }
        switch category {
        case .restaurant: return L10n.t("餐厅美食", lang: AppStore.savedLanguage)
        case .cafe: return L10n.t("咖啡馆", lang: AppStore.savedLanguage)
        case .bakery: return L10n.t("烘焙甜品", lang: AppStore.savedLanguage)
        case .nightlife: return L10n.t("夜生活", lang: AppStore.savedLanguage)
        case .brewery, .winery: return L10n.t("酒馆", lang: AppStore.savedLanguage)
        case .amusementPark: return L10n.t("游乐场", lang: AppStore.savedLanguage)
        case .museum: return L10n.t("博物馆", lang: AppStore.savedLanguage)
        case .park, .nationalPark: return L10n.t("公园景点", lang: AppStore.savedLanguage)
        case .beach: return L10n.t("海滨沙滩", lang: AppStore.savedLanguage)
        case .theater, .movieTheater: return L10n.t("剧场影院", lang: AppStore.savedLanguage)
        case .hotel: return L10n.t("酒店住宿", lang: AppStore.savedLanguage)
        case .store: return L10n.t("逛街购物", lang: AppStore.savedLanguage)
        case .zoo, .aquarium: return L10n.t("动植物园", lang: AppStore.savedLanguage)
        default: return fallback.isEmpty ? L10n.t("热门地点", lang: AppStore.savedLanguage) : fallback
        }
    }

    // MARK: - Concurrent Web Photo Enrichment (og:image / Wikipedia Thumbnail)

    private func fetchWebThumbnails(for places: [PlaceCardItem]) async -> [String: String] {
        await withTaskGroup(of: (String, String?).self) { group in
            for place in places {
                group.addTask {
                    if !place.isGCJ02, let wiki = await Self.fetchWikipediaThumbnailURL(title: place.name) {
                        return (place.id, wiki)
                    }
                    return (place.id, nil)
                }
            }
            var map: [String: String] = [:]
            for await (id, img) in group {
                if let img { map[id] = img }
            }
            return map
        }
    }

    private nonisolated static func fetchWikipediaThumbnailURL(title: String) async -> String? {
        struct WikiSummary: Decodable {
            struct Thumb: Decodable { let source: String? }
            let thumbnail: Thumb?
        }
        // Strip parenthetical branch suffixes like "(软件园三期C区店)" or "-台北杭州南店" so famous chains/landmarks match cleanly!
        var cleanTitle = title
            .replacingOccurrences(of: #"[（\(][^）\)]{1,24}[）\)]"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"[\-·]\s*[^\s]{2,12}店$"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if cleanTitle.isEmpty { cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard cleanTitle.count >= 2, cleanTitle.count <= 32 else { return nil }
        guard let enc = cleanTitle.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) else { return nil }
        let hasKana = cleanTitle.unicodeScalars.contains { (0x3040...0x30FF).contains($0.value) }
        let hasHan = cleanTitle.unicodeScalars.contains { (0x4E00...0x9FFF).contains($0.value) }
        let hosts = hasKana ? ["ja.wikipedia.org", "en.wikipedia.org"] : (hasHan ? ["zh.wikipedia.org", "en.wikipedia.org"] : ["en.wikipedia.org"])
        for host in hosts {
            guard let url = URL(string: "https://\(host)/api/rest_v1/page/summary/\(enc)") else { continue }
            var req = URLRequest(url: url)
            req.setValue("DSHarnessGo/1.3.2 (https://dsharnessgo.top)", forHTTPHeaderField: "User-Agent")
            req.timeoutInterval = 1.6
            if let (data, resp) = try? await URLSession.shared.data(for: req),
               let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               let decoded = try? JSONDecoder().decode(WikiSummary.self, from: data),
               let src = decoded.thumbnail?.source, src.hasPrefix("https://") {
                return src
            }
        }
        return nil
    }

    // MARK: - Optional Fast Flash Model Enrichment (Natural ChatGPT-Style Place Highlights)

    private nonisolated func enrichWithFlashModel(
        userPrompt: String,
        places: [PlaceCardItem],
        replyLanguage: LiveDetectedLanguage,
        route: LiveVoiceModelRouteCandidate,
        apiKey: String
    ) async -> (intro: String, items: [Int: (summary: String, tip: String?)])? {
        struct EnrichPayload: Decodable {
            struct Item: Decodable {
                let index: Int
                let summary: String?
                let tip: String?
            }
            let intro: String?
            let items: [Item]?
        }

        let listLines = places.enumerated().map { idx, p in
            "[\(idx)] \(p.name) | cat=\(p.category) | addr=\(p.address)" + (p.formattedDistance.map { " | dist=\($0)" } ?? "")
        }.joined(separator: "\n")

        let langRule = replyLanguage.llmReplyDirective(isUserLocked: true)
        let localizedSchemaPrompt: String = {
            switch replyLanguage {
            case .ja:
                return """
                \(langRule)
                すべての JSON の値（intro, summary, tip）は必ず自然な日本語のみで書いてください（中国語は一切使わないこと）。
                Return ONLY valid compact JSON (no Markdown fences, no extra prose):
                {"intro":"一番近いおすすめスポット名に自然に触れた1〜2文の日本語紹介","items":[{"index":0,"summary":"その場所の魅力を1文の日本語で紹介（20〜45文字）","tip":"短い補足（例: 家族向け・約1.2km）"}]}
                """
            case .en:
                return """
                \(langRule)
                ALL JSON values (intro, summary, tip) MUST be written strictly in natural English ONLY (never Chinese).
                Return ONLY valid compact JSON (no Markdown fences, no extra prose):
                {"intro":"one crisp conversational English intro naturally mentioning the #1 closest spot","items":[{"index":0,"summary":"one vivid 12-28 word English highlight describing why this spot fits the request","tip":"short English badge like 'Family-friendly' or '2.0km away'"}]}
                """
            case .ko:
                return """
                \(langRule)
                모든 JSON 값(intro, summary, tip)은 반드시 자연스러운 한국어로만 작성하세요.
                Return ONLY valid compact JSON (no Markdown fences, no extra prose):
                {"intro":"가장 가까운 추천 장소를 자연스럽게 언급한 한 문장 한국어 안내","items":[{"index":0,"summary":"장소의 매력을 한 문장 한국어로 설명","tip":"짧은 태그 (예: 가족 추천 · 약 1.2km)"}]}
                """
            default:
                return """
                \(langRule)
                所有 JSON 字段（intro、summary、tip）请使用自然中文口语。
                Return ONLY valid compact JSON (no Markdown fences, no extra prose):
                {"intro":"一句话自然口语开场推荐，自然提到最近的第1家店名","items":[{"index":0,"summary":"一句话亮点描述（18-40字，含特色或出行建议）","tip":"短标签，如'适合亲子'或'距你 320m'"}]}
                """
            }
        }()
        let sys = """
        \(localizedSchemaPrompt)
        Never invent fake addresses or phone numbers; only enrich the exact indexed places provided.
        """
        let userMsg = "User asked: \(userPrompt)\nVerified real places:\n\(listLines)"

        var mutableProfile = route.provider
        mutableProfile.selectedModel = route.modelId
        let profile = mutableProfile
        let client = OpenAIChatClient()
        let collected = await withTaskGroup(of: String?.self) { group -> String? in
            group.addTask {
                var acc = ""
                do {
                    let stream = await client.streamCompletion(
                        provider: profile,
                        apiKey: apiKey,
                        messages: [ChatMessage(role: .user, content: userMsg)],
                        extraToolTurns: [],
                        toolsJSONData: nil,
                        systemPrompt: sys,
                        effort: .off,
                        fastBoost: true,
                        maxTokensOverride: 440
                    )
                    for try await delta in stream {
                        if !delta.contentDelta.isEmpty {
                            acc += delta.contentDelta
                        }
                    }
                    return acc
                } catch {
                    return nil
                }
            }
            group.addTask {
                try? await Task.sleep(for: .seconds(4.2))
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }

        guard var raw = collected?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        if let start = raw.firstIndex(of: "{"), let end = raw.lastIndex(of: "}") {
            raw = String(raw[start...end])
        }
        guard let data = raw.data(using: .utf8),
              let decoded = try? JSONDecoder().decode(EnrichPayload.self, from: data) else {
            return nil
        }
        var dict: [Int: (summary: String, tip: String?)] = [:]
        for item in decoded.items ?? [] {
            dict[item.index] = (
                summary: item.summary?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "",
                tip: item.tip?.trimmingCharacters(in: .whitespacesAndNewlines)
            )
        }
        return (intro: decoded.intro ?? "", items: dict)
    }

    private func defaultIntro(
        locationQuery: String?,
        categoryLabel: String,
        count: Int,
        language: LiveDetectedLanguage
    ) -> String {
        let loc = locationQuery?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch language {
        case .en:
            let area = loc.isEmpty ? "nearby" : "around \(loc)"
            return "Here are \(count) great spots \(area) worth checking out:"
        case .ja:
            let area = loc.isEmpty ? "近く" : "\(loc)周辺"
            return "\(area)でおすすめのスポットを\(count)件ピックアップしました。"
        case .ko:
            let area = loc.isEmpty ? "근처" : "\(loc) 주변"
            return "\(area)에서 가볼 만한 곳 \(count)곳을 찾았어요."
        default:
            let area = loc.isEmpty ? "你附近" : "\(loc)一带"
            let cat = categoryLabel.isEmpty ? "热门地点" : categoryLabel
            return "为你找到\(area)这 \(count) 个不错的\(cat)去处，点击地点即可直接跳转地图导航："
        }
    }

    private func defaultSummary(for place: PlaceCardItem, language: LiveDetectedLanguage) -> String {
        switch language {
        case .en:
            let dist = place.formattedDistance.map { " · \($0) away" } ?? ""
            return "Verified nearby spot\(dist). Tap to open directions in your map app."
        case .ja:
            let dist = place.formattedDistance.map { "（約\($0)）" } ?? ""
            return "周辺のスポット\(dist)。タップすると地図アプリでルートを確認できます。"
        case .ko:
            let dist = place.formattedDistance.map { " (약 \($0))" } ?? ""
            return "주변 추천 장소\(dist). 탭하면 지도 앱으로 바로 이동합니다."
        default:
            if !place.address.isEmpty {
                return place.address
            }
            return place.category.isEmpty ? "点击查看地图位置与导航路线" : "\(place.category) · 点击跳转地图导航"
        }
    }
}

// MARK: - 5-Tier Visual Place Thumbnail Loader (Web Photo -> Look Around -> Serialized MapKit -> Direct Map Tile -> Styled Grid)

@MainActor
final class PlaceThumbnailStore {
    static let shared = PlaceThumbnailStore()
    #if canImport(UIKit)
    private var snapshotBusy = false
    private var snapshotWaiters: [CheckedContinuation<Void, Never>] = []
    #endif
    private init() {}

    #if canImport(UIKit)
    private func acquireSnapshotSlot() async {
        if !snapshotBusy {
            snapshotBusy = true
            return
        }
        await withCheckedContinuation { cont in
            snapshotWaiters.append(cont)
        }
    }

    private func releaseSnapshotSlot() {
        if let next = snapshotWaiters.first {
            snapshotWaiters.removeFirst()
            next.resume()
        } else {
            snapshotBusy = false
        }
    }

    func cachedImage(key: String) -> UIImage? {
        MediaAssetCache.shared.cachedImage(forKey: "place:\(key)")
    }

    func loadThumbnail(for place: PlaceCardItem, dark: Bool) async -> (image: UIImage?, isPhoto: Bool) {
        let cacheKey = "place:\(place.id)::\(dark ? "d" : "l")::\(place.thumbnailURLString ?? "")"
        if let existing = MediaAssetCache.shared.cachedImage(forKey: cacheKey) {
            return (existing, place.thumbnailURLString != nil)
        }

        // Tier 1: Real website / Wikipedia photo URL
        if let urlStr = place.thumbnailURLString, let url = URL(string: urlStr) {
            var req = URLRequest(url: url)
            req.timeoutInterval = 3.5
            if let (data, resp) = try? await URLSession.shared.data(for: req),
               let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               let img = await Task.detached(priority: .utility, operation: {
                   MediaAssetCache.decodeConcreteBitmap(data: data, maxPixelEdge: 448)
               }).value,
               img.size.width >= 48, img.size.height >= 48 {
                MediaAssetCache.shared.storeImage(img, forKey: cacheKey)
                return (img, true)
            }
        }

        let coord = CLLocationCoordinate2D(latitude: place.latitude, longitude: place.longitude)

        // Tier 2: Real Street-Level Storefront Photo via Apple Maps Look Around (Japan / US / Europe / HK / TW)
        if !place.isGCJ02 {
            let sceneReq = MKLookAroundSceneRequest(coordinate: coord)
            if let scene = try? await sceneReq.scene {
                let opts = MKLookAroundSnapshotter.Options()
                opts.size = CGSize(width: 224, height: 184)
                opts.traitCollection = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
                let snap = MKLookAroundSnapshotter(scene: scene, options: opts)
                if let img = try? await snap.snapshot.image {
                    MediaAssetCache.shared.storeImage(img, forKey: cacheKey)
                    return (img, true)
                }
            }
        }

        // Tier 3: Serialized Apple Maps Snapshotter (3.0s timeout so VPN/tile stalls never hang or leave gray boxes!)
        await acquireSnapshotSlot()
        let mapKitImg: UIImage? = await {
            defer { releaseSnapshotSlot() }
            let mapOpts = MKMapSnapshotter.Options()
            mapOpts.region = MKCoordinateRegion(
                center: coord,
                span: MKCoordinateSpan(latitudeDelta: 0.0045, longitudeDelta: 0.0045)
            )
            mapOpts.size = CGSize(width: 112, height: 92)
            mapOpts.scale = UIScreen.main.scale
            let stdCfg = MKStandardMapConfiguration(elevationStyle: .flat, emphasisStyle: .default)
            stdCfg.pointOfInterestFilter = .includingAll
            mapOpts.preferredConfiguration = stdCfg
            mapOpts.traitCollection = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)

            let snapshotter = MKMapSnapshotter(options: mapOpts)
            return await withCheckedContinuation { cont in
                var resumed = false
                let timer = Task { @MainActor in
                    try? await Task.sleep(for: .seconds(5.0))
                    guard !resumed else { return }
                    resumed = true
                    snapshotter.cancel()
                    cont.resume(returning: nil)
                }
                snapshotter.start { snap, _ in
                    Task { @MainActor in
                        guard !resumed else { return }
                        resumed = true
                        timer.cancel()
                        if let snap {
                            cont.resume(returning: self.drawPin(on: snap, coordinate: coord))
                        } else {
                            cont.resume(returning: nil)
                        }
                    }
                }
            }
        }()
        if let mapKitImg {
            MediaAssetCache.shared.storeImage(mapKitImg, forKey: cacheKey)
            return (mapKitImg, false)
        }

        // Tier 5: Guaranteed Polished Styled Mini-Map Vector Card (even in Airplane Mode — NEVER an empty gray box!)
        let styled = Self.renderStyledFallbackMapCard(category: place.category, dark: dark)
        MediaAssetCache.shared.storeImage(styled, forKey: cacheKey)
        return (styled, false)
    }

    private nonisolated static func renderStyledFallbackMapCard(category: String, dark: Bool) -> UIImage {
        let size = CGSize(width: 212, height: 176)
        let renderer = UIGraphicsImageRenderer(size: size)
        return renderer.image { ctx in
            let cg = ctx.cgContext
            let bgTop: UIColor = dark ? UIColor(red: 0.10, green: 0.15, blue: 0.25, alpha: 1) : UIColor(red: 0.91, green: 0.95, blue: 0.99, alpha: 1)
            let bgBot: UIColor = dark ? UIColor(red: 0.07, green: 0.11, blue: 0.19, alpha: 1) : UIColor(red: 0.85, green: 0.91, blue: 0.97, alpha: 1)
            let colors = [bgTop.cgColor, bgBot.cgColor] as CFArray
            if let grad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) {
                cg.drawLinearGradient(grad, start: .zero, end: CGPoint(x: size.width, y: size.height), options: [])
            }

            // Crisp stylized street grid
            cg.setStrokeColor((dark ? UIColor.white.withAlphaComponent(0.11) : UIColor.white.withAlphaComponent(0.85)).cgColor)
            cg.setLineWidth(5)
            cg.move(to: CGPoint(x: -10, y: 58)); cg.addLine(to: CGPoint(x: 222, y: 112))
            cg.move(to: CGPoint(x: 68, y: -10)); cg.addLine(to: CGPoint(x: 124, y: 186))
            cg.strokePath()
            cg.setLineWidth(2.5)
            cg.move(to: CGPoint(x: -10, y: 132)); cg.addLine(to: CGPoint(x: 222, y: 78))
            cg.move(to: CGPoint(x: 158, y: -10)); cg.addLine(to: CGPoint(x: 142, y: 186))
            cg.strokePath()

            // Center glowing pin
            let cx = size.width * 0.5
            let cy = size.height * 0.5
            let isFood = category.contains("美食") || category.contains("餐") || category.contains("咖啡") || category.contains("甜品")
            let pinColor = isFood
                ? UIColor(red: 0.95, green: 0.36, blue: 0.22, alpha: 1)
                : UIColor(red: 0.18, green: 0.45, blue: 0.95, alpha: 1)
            cg.setFillColor(pinColor.withAlphaComponent(0.24).cgColor)
            cg.fillEllipse(in: CGRect(x: cx - 26, y: cy - 26, width: 52, height: 52))
            cg.setFillColor(UIColor.white.cgColor)
            cg.fillEllipse(in: CGRect(x: cx - 14, y: cy - 14, width: 28, height: 28))
            cg.setFillColor(pinColor.cgColor)
            cg.fillEllipse(in: CGRect(x: cx - 9.5, y: cy - 9.5, width: 19, height: 19))
        }
    }

    private func drawPin(on snapshot: MKMapSnapshotter.Snapshot, coordinate: CLLocationCoordinate2D) -> UIImage {
        let base = snapshot.image
        let pt = snapshot.point(for: coordinate)
        let renderer = UIGraphicsImageRenderer(size: base.size)
        return renderer.image { ctx in
            base.draw(at: .zero)
            let cg = ctx.cgContext

            // Soft halo
            cg.setFillColor(UIColor(red: 0.15, green: 0.39, blue: 0.92, alpha: 0.24).cgColor)
            cg.fillEllipse(in: CGRect(x: pt.x - 14, y: pt.y - 14, width: 28, height: 28))

            // White ring
            cg.setFillColor(UIColor.white.cgColor)
            cg.fillEllipse(in: CGRect(x: pt.x - 8, y: pt.y - 8, width: 16, height: 16))

            // Crisp cobalt/red pin dot
            cg.setFillColor(UIColor(red: 0.92, green: 0.24, blue: 0.20, alpha: 1.0).cgColor)
            cg.fillEllipse(in: CGRect(x: pt.x - 5.5, y: pt.y - 5.5, width: 11, height: 11))
        }
    }
    #endif
}

// MARK: - Multi-Map App Launcher (高德地图 / 百度地图 / 腾讯地图 / Google Maps / Apple 地图)

@MainActor
enum MapAppLauncher {
    static func installedApps() -> [MapAppKind] {
        #if canImport(UIKit)
        var list: [MapAppKind] = []
        for kind in MapAppKind.allCases {
            if kind == .apple {
                list.append(.apple)
            } else if let probe = URL(string: kind.probeURLScheme),
                      UIApplication.shared.canOpenURL(probe) {
                list.append(kind)
            }
        }
        return list
        #else
        return [.apple]
        #endif
    }

    static func primaryMapBadgeLabel(_ apps: [MapAppKind]) -> String {
        if apps.contains(.amap) { return L10n.t("高德地图", lang: AppStore.savedLanguage) }
        if apps.contains(.baidu) { return L10n.t("百度地图", lang: AppStore.savedLanguage) }
        if apps.contains(.google) { return L10n.t("Google 地图", lang: AppStore.savedLanguage) }
        return L10n.t("地图导航", lang: AppStore.savedLanguage)
    }

    static func open(place: PlaceCardItem, in app: MapAppKind) {
        #if canImport(UIKit)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if app == .apple {
            let placemark = MKPlacemark(coordinate: CLLocationCoordinate2D(latitude: place.latitude, longitude: place.longitude))
            let mapItem = MKMapItem(placemark: placemark)
            mapItem.name = place.name
            mapItem.openInMaps(launchOptions: [
                MKLaunchOptionsDirectionsModeKey: MKLaunchOptionsDirectionsModeDefault,
            ])
            return
        }
        if let url = MapNavigationURLBuilder.navigationURL(for: place, app: app) {
            UIApplication.shared.open(url)
        }
        #endif
    }
}

// MARK: - ChatGPT-Parity Editorial Place Cards Section UI

struct LivePlaceCardsSection: View {
    @Environment(AppStore.self) private var store
    let places: [PlaceCardItem]
    let dark: Bool
    var onOpenWebsite: ((URL) -> Void)? = nil
    var onCopyToast: ((String) -> Void)? = nil

    @State private var selectedPlaceForMap: PlaceCardItem?
    @State private var installedMapApps: [MapAppKind] = [.apple]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(places.enumerated()), id: \.element.id) { idx, place in
                placeRow(place)
                if idx < places.count - 1 {
                    Divider()
                        .overlay(dark ? Color.white.opacity(0.11) : Color.black.opacity(0.08))
                        .padding(.vertical, 12)
                }
            }
        }
        .padding(.top, 6)
        .onAppear {
            installedMapApps = MapAppLauncher.installedApps()
        }
        .confirmationDialog(
            selectedPlaceForMap?.name ?? store.t("选择地图应用导航"),
            isPresented: Binding(
                get: { selectedPlaceForMap != nil },
                set: { if !$0 { selectedPlaceForMap = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let place = selectedPlaceForMap {
                ForEach(installedMapApps) { app in
                    Button(app == .amap ? store.t("使用高德地图打开") : String(format: store.t("使用%@打开"), "\(app.displayNameZh)")) {
                        MapAppLauncher.open(place: place, in: app)
                        selectedPlaceForMap = nil
                    }
                }
                if let urlStr = place.sourceURLString, let url = URL(string: urlStr) {
                    Button(store.t("打开地点主页")) {
                        if let onOpenWebsite {
                            onOpenWebsite(url)
                        } else {
                            #if canImport(UIKit)
                            UIApplication.shared.open(url)
                            #endif
                        }
                        selectedPlaceForMap = nil
                    }
                }
                Button(store.t("复制地址")) {
                    #if canImport(UIKit)
                    let full = place.address.isEmpty ? place.name : "\(place.name) \(place.address)"
                    UIPasteboard.general.string = full
                    UINotificationFeedbackGenerator().notificationOccurred(.success)
                    #endif
                    onCopyToast?(String(format: store.t("已复制地址：%@"), "\(place.name)"))
                    selectedPlaceForMap = nil
                }
                Button(store.t("取消"), role: .cancel) {
                    selectedPlaceForMap = nil
                }
            }
        } message: {
            if let place = selectedPlaceForMap, !place.address.isEmpty {
                Text(place.address)
            }
        }
    }

    private func placeRow(_ place: PlaceCardItem) -> some View {
        Button {
            installedMapApps = MapAppLauncher.installedApps()
            selectedPlaceForMap = place
        } label: {
            HStack(alignment: .top, spacing: 14) {
                PlaceCardThumbnailView(place: place, dark: dark)
                    .frame(width: 106, height: 88)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(dark ? Color.white.opacity(0.12) : Color.black.opacity(0.08), lineWidth: 0.6)
                    )

                VStack(alignment: .leading, spacing: 5) {
                    // Dotted-underlined venue title (exact ChatGPT Live Voice style)
                    Text(place.name)
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(dark ? Color.white.opacity(0.95) : Color(hex: 0x0F172A))
                        .underline(true, pattern: .dot, color: dark ? Color.white.opacity(0.55) : Color(hex: 0x0F172A).opacity(0.55))
                        .multilineTextAlignment(.leading)
                        .lineLimit(2)

                    // Rating row (★ 4.7 (142)) OR compact category + distance row
                    if let rating = place.rating, rating > 0 {
                        HStack(spacing: 4) {
                            Image(systemName: "star.fill")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(dark ? Color.white.opacity(0.9) : Color(hex: 0x111827))
                            Text(String(format: "%.1f", rating))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(dark ? Color.white.opacity(0.9) : Color(hex: 0x111827))
                            if let count = place.reviewCount, count > 0 {
                                Text("(\(count))")
                                    .font(.subheadline)
                                    .foregroundStyle(dark ? Color.white.opacity(0.56) : Color(hex: 0x64748B))
                            }
                        }
                    } else if let hint = place.subtitleHint, !hint.isEmpty {
                        Text(hint)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(dark ? Color.white.opacity(0.62) : Color(hex: 0x64748B))
                            .lineLimit(1)
                    }

                    // Crisp 2–3 line description
                    if !place.summary.isEmpty {
                        Text(place.summary)
                            .font(.system(size: 14))
                            .lineSpacing(3)
                            .foregroundStyle(dark ? Color.white.opacity(0.84) : Color(hex: 0x1E293B))
                            .multilineTextAlignment(.leading)
                            .lineLimit(3)
                    }

                    // Bottom chips: optional source pill + map navigation pill
                    HStack(spacing: 6) {
                        HStack(spacing: 4) {
                            Image(systemName: "location.north.fill")
                                .font(.system(size: 9.5, weight: .bold))
                                .foregroundStyle(Color(hex: 0x2563EB))
                            Text(MapAppLauncher.primaryMapBadgeLabel(installedMapApps))
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(dark ? Color.white.opacity(0.82) : Color(hex: 0x334155))
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3.5)
                        .background(Capsule().fill(dark ? Color.white.opacity(0.10) : Color.black.opacity(0.055)))

                        if let domain = place.sourceDomainLabel, !domain.isEmpty {
                            HStack(spacing: 4) {
                                Image(systemName: "globe")
                                    .font(.system(size: 9.5, weight: .medium))
                                    .foregroundStyle(dark ? Color.white.opacity(0.65) : Color(hex: 0x64748B))
                                Text(domain)
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(dark ? Color.white.opacity(0.72) : Color(hex: 0x475569))
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3.5)
                            .background(Capsule().fill(dark ? Color.white.opacity(0.08) : Color.black.opacity(0.045)))
                        }
                    }
                    .padding(.top, 2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct PlaceCardThumbnailView: View {
    let place: PlaceCardItem
    let dark: Bool

    #if canImport(UIKit)
    @State private var image: UIImage?
    #endif
    @State private var isPhoto = false

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            #if canImport(UIKit)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 106, height: 88)
                    .clipped()
                    .transition(.opacity)
            } else {
                LinearGradient(
                    colors: dark
                        ? [Color(hex: 0x1E293B), Color(hex: 0x0F172A)]
                        : [Color(hex: 0xE2E8F0), Color(hex: 0xF1F5F9)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .overlay {
                    Image(systemName: "mappin.and.ellipse")
                        .font(.system(size: 20, weight: .medium))
                        .foregroundStyle(dark ? Color.white.opacity(0.35) : Color(hex: 0x94A3B8))
                }
            }
            #endif

            if isPhoto {
                Image(systemName: "mappin.circle.fill")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.white)
                    .shadow(color: .black.opacity(0.45), radius: 3, y: 1)
                    .padding(6)
            }
        }
        .task(id: "\(place.id)::\(dark)::\(place.thumbnailURLString ?? "")") {
            #if canImport(UIKit)
            let loaded = await PlaceThumbnailStore.shared.loadThumbnail(for: place, dark: dark)
            withAnimation(.easeInOut(duration: 0.2)) {
                self.image = loaded.image
                self.isPhoto = loaded.isPhoto
            }
            #endif
        }
    }
}

/// Unobtrusive, collapsed-by-default compact location disclosure bar for normal text chat messages.
/// Prevents giant Live-Voice-style stacked map walls from hijacking text conversations while keeping
/// one-tap 高德 / 百度 / Apple Maps navigation available on demand.
struct ChatCompactPlacesBar: View {
    @Environment(AppStore.self) private var store
    let places: [PlaceCardItem]
    let dark: Bool
    var onOpenWebsite: ((URL) -> Void)? = nil
    var onCopyToast: ((String) -> Void)? = nil

    @State private var isExpanded = false
    @State private var selectedPlaceForMap: PlaceCardItem?
    @State private var installedMapApps: [MapAppKind] = [.apple]

    var body: some View {
        let previewNames = places.prefix(2).map(\.name).joined(separator: "、")
        let suffix = places.count > 2 ? " 等 \(places.count) 处" : ""
        VStack(alignment: .leading, spacing: 8) {
            Button {
                withAnimation(.snappy(duration: 0.22)) {
                    isExpanded.toggle()
                }
            } label: {
                HStack(spacing: 7) {
                    Image(systemName: "mappin.and.ellipse")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Color(hex: 0x2563EB))
                    Text("\(previewNames)\(suffix)")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(dark ? Color.white.opacity(0.86) : Color(hex: 0x334155))
                        .lineLimit(1)
                    Spacer(minLength: 6)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(isExpanded ? 90 : 0))
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(dark ? Color.white.opacity(0.07) : Color(hex: 0xF1F5F9))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06), lineWidth: 0.6)
                )
            }
            .buttonStyle(.plain)

            if isExpanded {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(places) { place in
                        Button {
                            installedMapApps = MapAppLauncher.installedApps()
                            selectedPlaceForMap = place
                        } label: {
                            HStack(spacing: 10) {
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(place.name)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(dark ? Color.white.opacity(0.94) : Color(hex: 0x0F172A))
                                            .lineLimit(1)
                                        if let dist = place.formattedDistance {
                                            Text(dist)
                                                .font(.caption2.weight(.medium))
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                    if !place.address.isEmpty {
                                        Text(place.address)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }
                                Spacer(minLength: 8)
                                HStack(spacing: 4) {
                                    Image(systemName: "location.north.fill")
                                        .font(.system(size: 9.5, weight: .bold))
                                        .foregroundStyle(Color(hex: 0x2563EB))
                                    Text(MapAppLauncher.primaryMapBadgeLabel(installedMapApps))
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(dark ? Color.white.opacity(0.84) : Color(hex: 0x334155))
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(dark ? Color.white.opacity(0.10) : Color.black.opacity(0.05)))
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 8)
                            .background(
                                RoundedRectangle(cornerRadius: 11, style: .continuous)
                                    .fill(dark ? Color.white.opacity(0.05) : Color.white.opacity(0.90))
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 11, style: .continuous)
                                    .strokeBorder(dark ? Color.white.opacity(0.09) : Color.black.opacity(0.06), lineWidth: 0.6)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .onAppear {
            installedMapApps = MapAppLauncher.installedApps()
        }
        .confirmationDialog(
            selectedPlaceForMap?.name ?? store.t("选择地图应用导航"),
            isPresented: Binding(
                get: { selectedPlaceForMap != nil },
                set: { if !$0 { selectedPlaceForMap = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let place = selectedPlaceForMap {
                ForEach(installedMapApps) { app in
                    Button(app == .amap ? store.t("使用高德地图打开") : String(format: store.t("使用%@打开"), "\(app.displayNameZh)")) {
                        MapAppLauncher.open(place: place, in: app)
                        selectedPlaceForMap = nil
                    }
                }
                if let urlStr = place.sourceURLString, let url = URL(string: urlStr) {
                    Button(store.t("打开地点主页")) {
                        if let onOpenWebsite {
                            onOpenWebsite(url)
                        } else {
                            #if canImport(UIKit)
                            UIApplication.shared.open(url)
                            #endif
                        }
                        selectedPlaceForMap = nil
                    }
                }
                Button(store.t("复制地址")) {
                    #if canImport(UIKit)
                    let full = place.address.isEmpty ? place.name : "\(place.name) \(place.address)"
                    UIPasteboard.general.string = full
                    UINotificationFeedbackGenerator().notificationOccurred(.success)
                    #endif
                    onCopyToast?(String(format: store.t("已复制地址：%@"), "\(place.name)"))
                    selectedPlaceForMap = nil
                }
                Button(store.t("取消"), role: .cancel) {
                    selectedPlaceForMap = nil
                }
            }
        } message: {
            if let place = selectedPlaceForMap, !place.address.isEmpty {
                Text(place.address)
            }
        }
    }
}
