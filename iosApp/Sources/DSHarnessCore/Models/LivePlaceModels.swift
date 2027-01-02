import Foundation

// MARK: - ChatGPT-Parity Interactive Place Recommendation Cards & Multi-Map Deep Links

/// Structured place recommendation item rendered as a photo/map thumbnail + dotted-underline title card
/// in both Real-Time Live Voice and normal Chat messages, supporting one-tap jump to 高德/百度/腾讯/Google/Apple Maps.
public struct PlaceCardItem: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public var name: String
    public var address: String
    public var latitude: Double
    public var longitude: Double
    public var category: String
    public var summary: String
    public var subtitleHint: String?
    public var rating: Double?
    public var reviewCount: Int?
    public var sourceName: String?
    public var sourceURLString: String?
    public var thumbnailURLString: String?
    public var phoneNumber: String?
    public var distanceMeters: Double?
    /// True when `(latitude, longitude)` originates from Mainland China AutoNavi/GCJ-02 (Apple MapKit inside China).
    public var isGCJ02: Bool

    public init(
        id: String = UUID().uuidString,
        name: String,
        address: String,
        latitude: Double,
        longitude: Double,
        category: String = "",
        summary: String = "",
        subtitleHint: String? = nil,
        rating: Double? = nil,
        reviewCount: Int? = nil,
        sourceName: String? = nil,
        sourceURLString: String? = nil,
        thumbnailURLString: String? = nil,
        phoneNumber: String? = nil,
        distanceMeters: Double? = nil,
        isGCJ02: Bool = false
    ) {
        self.id = id
        self.name = name
        self.address = address
        self.latitude = latitude
        self.longitude = longitude
        self.category = category
        self.summary = summary
        self.subtitleHint = subtitleHint
        self.rating = rating
        self.reviewCount = reviewCount
        self.sourceName = sourceName
        self.sourceURLString = sourceURLString
        self.thumbnailURLString = thumbnailURLString
        self.phoneNumber = phoneNumber
        self.distanceMeters = distanceMeters
        self.isGCJ02 = isGCJ02
    }

    public var formattedDistance: String? {
        guard let d = distanceMeters, d >= 0, d < 500_000 else { return nil }
        if d < 1000 {
            return "\(max(10, Int(round(d / 10.0) * 10)))m"
        }
        return String(format: "%.1fkm", d / 1000.0)
    }

    public var sourceDomainLabel: String? {
        if let src = sourceName?.trimmingCharacters(in: .whitespacesAndNewlines), !src.isEmpty {
            return src
        }
        guard let raw = sourceURLString, let url = URL(string: raw), let host = url.host?.lowercased() else {
            return nil
        }
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }
}

/// Supported map applications for one-tap navigation jump on iOS.
public enum MapAppKind: String, CaseIterable, Identifiable, Sendable {
    case amap       // 高德地图
    case baidu      // 百度地图
    case tencent    // 腾讯地图
    case google     // Google Maps
    case apple      // Apple 地图

    public var id: String { rawValue }

    public var displayNameZh: String {
        switch self {
        case .amap: return "高德地图"
        case .baidu: return "百度地图"
        case .tencent: return "腾讯地图"
        case .google: return "Google 地图"
        case .apple: return "Apple 地图"
        }
    }

    public var probeURLScheme: String {
        switch self {
        case .amap: return "iosamap://"
        case .baidu: return "baidumap://"
        case .tencent: return "qqmap://"
        case .google: return "comgooglemaps://"
        case .apple: return "maps://"
        }
    }

    public var sfSymbol: String {
        switch self {
        case .amap: return "location.north.circle.fill"
        case .baidu: return "map.circle.fill"
        case .tencent: return "safari.fill"
        case .google: return "globe.asia.australia.fill"
        case .apple: return "map.fill"
        }
    }
}

/// Pure, zero-offset deep-link URL builder & WGS-84 / GCJ-02 coordinate converter for Chinese and global map apps.
public enum MapNavigationURLBuilder {
    private static let earthA = 6378245.0
    private static let earthEE = 0.00669342162296594323

    /// Approximate bounding check for Mainland China (where GCJ-02 applies, excluding Taiwan/Japan/Korea/Europe/US).
    public static func isLikelyMainlandChina(latitude: Double, longitude: Double) -> Bool {
        guard latitude >= 18.15 && latitude <= 53.55 && longitude >= 73.50 && longitude <= 135.10 else {
            return false
        }
        if (22.15...22.56).contains(latitude), (113.82...114.45).contains(longitude) { return false }
        if (22.10...22.23).contains(latitude), (113.52...113.61).contains(longitude) { return false }
        if longitude >= 124, latitude < 39 { return false }
        if longitude >= 122, latitude < 30 { return false }
        // Exclude Taiwan island rough box
        if latitude >= 21.8 && latitude <= 25.4 && longitude >= 119.9 && longitude <= 122.1 {
            return false
        }
        return true
    }

    public static func wgs84ToGCJ02(latitude: Double, longitude: Double) -> (lat: Double, lon: Double) {
        guard isLikelyMainlandChina(latitude: latitude, longitude: longitude) else {
            return (latitude, longitude)
        }
        let d = delta(lat: latitude, lon: longitude)
        return (latitude + d.lat, longitude + d.lon)
    }

    public static func gcj02ToWGS84(latitude: Double, longitude: Double) -> (lat: Double, lon: Double) {
        guard isLikelyMainlandChina(latitude: latitude, longitude: longitude) else {
            return (latitude, longitude)
        }
        let d = delta(lat: latitude, lon: longitude)
        return (latitude - d.lat, longitude - d.lon)
    }

    private static func delta(lat: Double, lon: Double) -> (lat: Double, lon: Double) {
        var dLat = transformLat(x: lon - 105.0, y: lat - 35.0)
        var dLon = transformLon(x: lon - 105.0, y: lat - 35.0)
        let radLat = lat / 180.0 * .pi
        var magic = sin(radLat)
        magic = 1.0 - earthEE * magic * magic
        let sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((earthA * (1.0 - earthEE)) / (magic * sqrtMagic) * .pi)
        dLon = (dLon * 180.0) / (earthA / sqrtMagic * cos(radLat) * .pi)
        return (dLat, dLon)
    }

    private static func transformLat(x: Double, y: Double) -> Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        ret += (20.0 * sin(y * .pi) + 40.0 * sin(y / 3.0 * .pi)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * .pi) + 320.0 * sin(y * .pi / 30.0)) * 2.0 / 3.0
        return ret
    }

    private static func transformLon(x: Double, y: Double) -> Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * .pi) + 20.0 * sin(2.0 * x * .pi)) * 2.0 / 3.0
        ret += (20.0 * sin(x * .pi) + 40.0 * sin(x / 3.0 * .pi)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * .pi) + 300.0 * sin(x / 30.0 * .pi)) * 2.0 / 3.0
        return ret
    }

    /// Builds a direct deep-link URL to open `place` pinned inside the selected map app with accurate coordinates.
    public static func navigationURL(for place: PlaceCardItem, app: MapAppKind) -> URL? {
        func link(_ base: String, _ items: [(String, String)]) -> URL? {
            var parts = URLComponents(string: base)
            parts?.queryItems = items.map { URLQueryItem(name: $0.0, value: $0.1) }
            return parts?.url
        }
        let gcj: (lat: Double, lon: Double) = place.isGCJ02
            ? (place.latitude, place.longitude)
            : wgs84ToGCJ02(latitude: place.latitude, longitude: place.longitude)
        let wgs: (lat: Double, lon: Double) = place.isGCJ02
            ? gcj02ToWGS84(latitude: place.latitude, longitude: place.longitude)
            : (place.latitude, place.longitude)

        let lat = String(format: "%.6f", gcj.lat)
        let lon = String(format: "%.6f", gcj.lon)
        let coord = "\(lat),\(lon)"
        switch app {
        case .amap:
            return link("iosamap://viewMap", [("sourceApplication", "DSHarnessGo"), ("poiname", place.name), ("lat", lat), ("lon", lon), ("dev", "0")])
        case .baidu:
            return link("baidumap://map/marker", [("location", coord), ("title", place.name), ("content", place.address),
                                                  ("coord_type", place.isGCJ02 ? "gcj02" : "wgs84"), ("src", "top.dsharnessgo.ios")])
        case .tencent:
            let marker = "coord:\(coord);title:\(place.name);addr:\(place.address)"
            var parts = URLComponents(string: "qqmap://map/marker")
            parts?.queryItems = [URLQueryItem(name: "marker", value: marker), URLQueryItem(name: "referer", value: "DSHarnessGo")]
            let encoded = parts?.percentEncodedQuery?.replacingOccurrences(of: ";", with: "%3B")
            parts?.percentEncodedQuery = encoded
            return parts?.url
        case .google:
            let query = place.address.isEmpty ? place.name : "\(place.name) \(place.address)"
            return link("comgooglemaps://", [("q", query), ("center", String(format: "%.6f,%.6f", wgs.lat, wgs.lon)), ("zoom", "16")])
        case .apple:
            return link("https://maps.apple.com/", [("q", place.name), ("ll", String(format: "%.6f,%.6f", place.latitude, place.longitude))])
        }
    }
}

/// Strips leading conversational barge-in / interrupt preambles ("好了不要说了", "等一下", "别说了", "stop talking")
/// so a user who interrupts AI and immediately asks a new question ("好了不要说了附近的奶茶店在哪")
/// is routed cleanly to "附近的奶茶店在哪" instead of treating "好了不要说了" as a city or store name!
public enum LiveUtteranceSanitizer {
    private static let leadingPreambles: [String] = [
        "好了不要说了", "好了别说了", "好了不用说了", "好了停一下", "好了等一下", "好了打住", "好了停",
        "行了不要说了", "行了别说了", "行了不用说了", "算了不要说了", "算了别说了", "算了不用说了",
        "够了不要说了", "够了别说了", "先不要说了", "先别说了", "先停一下", "先等一下", "先等等",
        "不要再说了", "别再说了", "不要说了", "不用说了", "别说了", "停一下", "停下来", "等一下", "等等", "打住", "闭嘴",
        "好了", "行了", "算了", "够了", "停", "喂",
        "okay stop talking", "ok stop talking", "stop talking", "never mind", "nevermind", "hold on", "wait a second", "wait a minute", "wait", "stop", "be quiet", "quiet",
        "もういいから", "もういいよ", "もういい", "ちょっと待って", "待って", "止めて", "やめて",
    ]

    public static func recognizedInput(_ raw: String, interrupted: Bool) -> (text: String, replacesTurn: Bool) {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let spoken = interrupted ? stripInterruptPreamble(text) : text
        return (spoken, spoken != text || (interrupted && LiveVoiceBargeInFilter.isInterruptCommand(text)))
    }

    public static func stripInterruptPreamble(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return "" }
        let sorted = leadingPreambles.sorted { $0.count > $1.count }
        var changed = true
        while changed {
            changed = false
            let lower = s.lowercased()
            for pre in sorted {
                if lower.hasPrefix(pre), s.count > pre.count {
                    let remainder = s.dropFirst(pre.count)
                    if let first = remainder.first {
                        if pre == "wait" || pre == "stop" {
                            // 英文短词后的空格也可能属于 wait for、stop by 等正常短语。
                            guard remainder.first(where: { !$0.isWhitespace })?.isPunctuation == true else { continue }
                        } else if pre.last?.isASCII == true || ["喂", "停", "好了", "行了", "算了", "够了"].contains(pre) {
                            guard first.isPunctuation || first.isWhitespace else { continue }
                        }
                    }
                    let next = String(remainder.drop(while: { $0.isPunctuation || $0.isWhitespace }))
                    if !next.isEmpty {
                        s = next
                        changed = true
                        break
                    }
                }
            }
        }
        return s
    }
}

/// Detects natural-language food, nightlife, attraction, café, and "fun places nearby / in <city>" queries
/// across Chinese, English, Japanese, and Korean so Live Voice can surface interactive place cards instantly.
public enum LivePlaceQueryDetector {
    /// 附近的别名与省略地区共用定位审批，指定地区不回退到 GPS。
    public static func explicitArea(_ location: String?) -> String? {
        guard let area = location?.trimmingCharacters(in: .whitespacesAndNewlines),
              !["", "附近", "nearby", "near me"].contains(area.lowercased()) else { return nil }
        return area
    }

    public struct Detection: Sendable, Equatable {
        /// Optional explicit city/district/landmark (e.g. `"新宿"`, `"厦门中山路"`, `"成都太古里"`). `nil` means user's current GPS location.
        public let locationQuery: String?
        /// Clean search query sent to MapKit (e.g. `"美食 餐厅"`, `"好玩 景点"`, `"咖啡"`, `"火锅"`, `"ramen"`).
        public let searchKeyword: String
        /// Friendly category tag (e.g. `"美食"`, `"游玩"`, `"咖啡"`, `"夜生活"`).
        public let categoryLabel: String
        public let isNearbyQuery: Bool

        public init(
            locationQuery: String?,
            searchKeyword: String,
            categoryLabel: String,
            isNearbyQuery: Bool
        ) {
            self.locationQuery = locationQuery
            self.searchKeyword = searchKeyword
            self.categoryLabel = categoryLabel
            self.isNearbyQuery = isNearbyQuery
        }
    }

    private struct IntentRule {
        let keywords: [String]
        let searchQuery: String
        let categoryLabel: String
    }

    private static let intentRules: [IntentRule] = [
        IntentRule(keywords: ["肯德基", "kfc"], searchQuery: "肯德基", categoryLabel: "美食"),
        IntentRule(keywords: ["麦当劳", "金拱门", "mcdonald"], searchQuery: "麦当劳", categoryLabel: "美食"),
        IntentRule(keywords: ["星巴克", "starbucks"], searchQuery: "星巴克", categoryLabel: "咖啡"),
        IntentRule(keywords: ["瑞幸", "luckin"], searchQuery: "瑞幸咖啡", categoryLabel: "咖啡"),
        IntentRule(keywords: ["霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "茶颜悦色", "一点点", "古茗", "沪上阿姨"], searchQuery: "奶茶", categoryLabel: "甜品"),
        IntentRule(keywords: ["海底捞", "汉堡王", "必胜客", "萨莉亚", "塔斯汀", "华莱士", "吉野家", "味千"], searchQuery: "餐厅", categoryLabel: "美食"),
        IntentRule(keywords: ["加油站", "充电桩", "gas station", "charging"], searchQuery: "加油站", categoryLabel: "出行"),
        IntentRule(keywords: ["药店", "药房", "医院", "诊所", "pharmacy", "hospital"], searchQuery: "药店 医院", categoryLabel: "生活"),
        IntentRule(keywords: ["便利店", "超市", "711", "7-11", "全家", "罗森", "沃尔玛", "山姆", "盒马", "convenience store", "supermarket"], searchQuery: "便利店 超市", categoryLabel: "购物"),
        IntentRule(keywords: ["地铁站", "公交站", "高铁站", "火车站", "停车场", "subway", "parking"], searchQuery: "交通 设施", categoryLabel: "出行"),
        IntentRule(keywords: ["银行", "atm", "bank"], searchQuery: "银行", categoryLabel: "生活"),
        IntentRule(keywords: ["火锅", "麻辣烫", "串串", "hotpot", "hot pot"], searchQuery: "火锅", categoryLabel: "美食"),
        IntentRule(keywords: ["烧烤", "烤肉", "烤串", "bbq", "yakiniku", "焼肉"], searchQuery: "烧烤 烤肉", categoryLabel: "美食"),
        IntentRule(keywords: ["日料", "寿司", "刺身", "居酒屋", "sushi", "izakaya", "寿司", "居酒屋"], searchQuery: "日料 寿司", categoryLabel: "美食"),
        IntentRule(keywords: ["拉面", "面馆", "ramen", "ラーメン"], searchQuery: "拉面", categoryLabel: "美食"),
        IntentRule(keywords: ["咖啡", "咖啡馆", "咖啡厅", "cafe", "coffee", "カフェ", "카페"], searchQuery: "咖啡馆", categoryLabel: "咖啡"),
        IntentRule(keywords: ["奶茶", "甜品", "蛋糕", "面包", "dessert", "bakery", "スイーツ"], searchQuery: "甜品 奶茶", categoryLabel: "甜品"),
        IntentRule(keywords: ["海鲜", "沙茶面", "小吃", "夜市", "宵夜", "夜宵", "大排档"], searchQuery: "美食 小吃", categoryLabel: "美食"),
        IntentRule(keywords: ["酒吧", "清吧", "夜生活", "喝酒", "bar", "pub", "nightlife", "バー"], searchQuery: "酒吧 夜生活", categoryLabel: "夜生活"),
        IntentRule(keywords: ["ktv", "唱k", "卡拉ok", "karaoke", "カラオケ", "电玩", "游戏厅", "arcade"], searchQuery: "娱乐 游乐", categoryLabel: "娱乐"),
        IntentRule(keywords: ["博物馆", "美术馆", "展览", "museum", "gallery", "美術館"], searchQuery: "博物馆 美术馆", categoryLabel: "景点"),
        IntentRule(keywords: ["公园", "海边", "沙滩", "爬山", "park", "beach"], searchQuery: "公园 景点", categoryLabel: "景点"),
        IntentRule(keywords: ["酒店", "民宿", "住宿", "hotel", "ホテル"], searchQuery: "酒店", categoryLabel: "住宿"),
        IntentRule(keywords: ["商场", "逛街", "购物", "shopping", "mall", "ショッピング"], searchQuery: "商场 购物", categoryLabel: "购物"),
        IntentRule(
            keywords: [
                "好吃的", "美食", "餐厅", "饭店", "馆子", "吃什么", "去哪吃", "哪里吃", "哪有吃", "吃饭", "聚餐", "早茶", "午饭", "晚饭",
                "restaurant", "food", "eat", "dining", "tasty",
                "美味しい", "おいしい", "グルメ", "レストラン", "食べ",
                "맛집", "음식점", "먹을",
            ],
            searchQuery: "美食 餐厅",
            categoryLabel: "美食"
        ),
        IntentRule(
            keywords: [
                "好玩的", "好玩", "景点", "旅游", "逛逛", "去哪玩", "哪里玩", "哪有玩", "打卡", "游玩", "玩的地方", "约会",
                "things to do", "fun places", "attractions", "places to visit", "sightseeing", "hang out",
                "遊ぶ", "遊び", "観光", "スポット", "おすすめ",
                "놀거리", "갈만한", "명소",
            ],
            searchQuery: "景点 玩乐",
            categoryLabel: "游玩"
        ),
    ]

    private static let nonPlaceBlockers: [String] = [
        "代码", "写一个", "写段", "算法", "函数", "报错", "bug", "swift", "python", "java", "json", "sql",
        "天气", "气温", "下雨", "翻译", "英语怎么说", "什么意思", "原理", "历史背景", "食谱", "怎么做", "做法", "教程",
        "游戏推荐", "手游", "switch", "ps5", "steam", "nsr", "黑帝斯", "丝之歌", "电影", "动漫", "小说", "电视剧",
        "调查", "调研", "这家公司", "什么公司", "公司背景", "企查查", "天眼查", "工商", "融资", "创始人", "官网",
        "财报", "股价", "新闻", "百科", "论文", "简历", "简介", "联网搜索", "网页搜索",
    ]

    private static let mapNegationCues: [String] = [
        "不要调用地图", "别调用地图", "不要用地图", "不用地图", "别用地图", "不要地图", "别开地图",
        "别跳地图", "不要跳地图", "不要显示地图", "别显示地图", "不要地图卡片", "别出地图",
        "禁止地图", "禁用地图", "关闭地图", "不要搜地图", "不用高德", "别用高德", "只联网搜索", "仅联网搜索",
        "只搜网页", "只用网页搜索", "don't use map", "do not use map", "no map", "without map", "web search only",
    ]

    /// Returns true when the user explicitly asks NOT to invoke map / place tools or requests web-search-only mode.
    public static func isMapToolExplicitlyDisallowed(in rawPrompt: String) -> Bool {
        let lower = rawPrompt.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !lower.isEmpty else { return false }
        return mapNegationCues.contains(where: { lower.contains($0) })
    }

    /// Strict gate for exposing `search_places` in text chat mode so the model NEVER calls maps
    /// during company research, general web queries, or whenever the user forbids map tools.
    public static func shouldEnablePlaceSearchTool(for rawPrompt: String) -> Bool {
        let trimmed = rawPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isMapToolExplicitlyDisallowed(in: trimmed) else { return false }
        if trimmed.range(of: #"^(?:请问|告诉我)?我(?:现在|目前|当前)?在哪(?:里|儿)?[呢啊吗？?。]*$"#, options: .regularExpression) != nil {
            return false
        }
        if detect(in: trimmed) != nil { return true }

        let lower = trimmed.lowercased()
        let explicitMapNavCues = [
            "地图", "导航", "怎么走", "路线", "高德", "百度地图", "腾讯地图", "苹果地图",
            "附近", "周边", "离我最近", "在哪儿", "在哪里", "具体地址", "门店地址",
            "directions", "navigate", "nearby", "nearest", "google maps", "apple maps",
        ]
        guard explicitMapNavCues.contains(where: { lower.contains($0) }) else {
            return false
        }
        // Even if "附近" / "在哪" appears inside a research/coding prompt, reject unless it's truly about a place/map.
        let hardNonPlace = ["代码", "报错", "bug", "swift", "python", "json", "sql", "论文", "财报", "股价"]
        if hardNonPlace.contains(where: { lower.contains($0) }) {
            return false
        }
        return true
    }

    private static let knownAreas: [String] = [
        // Popular districts & landmarks first (longer strings win on overlap)
        "新宿歌舞伎町", "歌舞伎町", "秋叶原", "秋葉原", "涩谷", "渋谷", "原宿", "银座", "銀座", "浅草", "淺草", "新宿", "池袋", "上野", "六本木", "道顿堀", "心斋桥", "心斎橋", "梅田", "难波", "難波",
        "中山路", "鼓浪屿", "曾厝垵", "沙坡尾", "八市", "太古里", "春熙路", "宽窄巷子", "解放碑", "洪崖洞", "观音桥", "三里屯", "国贸", "王府井", "南锣鼓巷", "后海", "中关村", "望京",
        "陆家嘴", "静安寺", "新天地", "外滩", "武康路", "田子坊", "徐家汇", "南京西路", "西湖", "湖滨", "河坊街", "夫子庙", "新街口", "大唐不夜城", "回民街", "五一广场", "橘子洲",
        "南山", "福田", "罗湖", "车公庙", "海岸城", "天河", "珠江新城", "北京路", "上下九", "永庆坊", "明洞", "弘大", "江南", "圣水洞", "梨泰院",
        // Cities
        "北京", "上海", "广州", "深圳", "杭州", "成都", "重庆", "武汉", "南京", "西安", "苏州", "天津", "长沙", "郑州", "青岛", "大连", "宁波", "厦门", "福州", "泉州",
        "合肥", "昆明", "贵阳", "南宁", "海口", "三亚", "沈阳", "长春", "哈尔滨", "济南", "太原", "石家庄", "南昌", "兰州", "拉萨", "乌鲁木齐", "无锡", "佛山", "东莞", "珠海",
        "温州", "嘉兴", "绍兴", "常州", "烟台", "威海", "大理", "丽江", "桂林", "张家界", "香港", "澳门", "台北", "高雄", "台中",
        "东京", "東京", "大阪", "京都", "名古屋", "札幌", "福冈", "福岡", "横滨", "横浜", "冲绳", "沖縄", "首尔", "釜山", "新加坡", "曼谷", "伦敦", "巴黎", "纽约", "洛杉矶", "旧金山", "悉尼",
        "shinjuku", "shibuya", "ginza", "akihabara", "asakusa", "tokyo", "osaka", "kyoto", "seoul", "xiamen", "shanghai", "beijing", "chengdu", "shenzhen", "hangzhou", "guangzhou", "new york", "london", "paris",
    ]

    public static func isKnownAreaName(_ name: String) -> Bool {
        let low = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !low.isEmpty else { return false }
        return knownAreas.contains(where: { low.contains($0.lowercased()) })
    }

    public static func detect(in rawPrompt: String) -> Detection? {
        guard !isMapToolExplicitlyDisallowed(in: rawPrompt) else { return nil }
        let trimmed = LiveUtteranceSanitizer.stripInterruptPreamble(rawPrompt)
        guard !trimmed.isEmpty, trimmed.count <= 80 else { return nil }
        let lower = trimmed.lowercased()

        if nonPlaceBlockers.contains(where: { lower.contains($0) }) {
            return nil
        }

        let explicitArea = extractLocationQuery(from: trimmed)

        // 1. Universal nearby / "where is <any brand, store, chain, or landmark>" extractor
        //    Handles e.g. "附近的肯德基在哪里", "离我最近的瑞幸在哪", "附近有没有药店", "厦门中山路附近的肯德基在哪", "where is the nearest KFC"
        if let specificVenue = extractSpecificVenueQuery(from: trimmed, explicitArea: explicitArea) {
            let isNearby = (explicitArea == nil)
            let cat = intentRules.first(where: { rule in
                rule.keywords.contains(where: { specificVenue.lowercased().contains($0) })
            })?.categoryLabel ?? "地点"
            return Detection(
                locationQuery: explicitArea,
                searchKeyword: specificVenue,
                categoryLabel: cat,
                isNearbyQuery: isNearby
            )
        }

        // 2. Category-based food / play / attraction intent rules
        guard let matchedRule = intentRules.first(where: { rule in
            rule.keywords.contains(where: { lower.contains($0) })
        }) else {
            return nil
        }

        // Avoid hijacking pure cooking/abstract questions like "什么水果好吃" unless place/location/recommend cue exists
        let hasSpatialCue = [
            "哪里", "哪儿", "哪有", "哪家", "几家", "附近", "周边", "周围", "这边", "这里", "最近", "在哪", "地址", "怎么走", "推荐", "去哪", "好玩", "好吃的", "店", "馆", "地方", "夜市", "打卡", "逛",
            "near", "nearest", "closest", "around", "where", "in ", "at ", "recommend", "best", "places", "spots",
            "近く", "周辺", "最寄り", "どこ", "で遊", "で食", "おすすめ", "場所", "店",
            "근처", "주변", "어디", "추천",
        ].contains(where: { lower.contains($0) })

        guard hasSpatialCue || explicitArea != nil else {
            return nil
        }

        // If the user named a specific brand keyword (e.g. "海底捞", "喜茶", "711", "全家"), search that exact brand!
        let exactBrandKeyword = matchedRule.keywords.first(where: { kw in
            lower.contains(kw) && !["好吃的", "美食", "餐厅", "饭店", "馆子", "吃什么", "去哪吃", "哪里吃", "哪有吃", "吃饭", "聚餐", "好玩的", "好玩", "景点", "旅游", "逛逛", "去哪玩", "哪里玩", "哪有玩", "打卡", "游玩", "玩的地方", "约会", "food", "eat", "things to do", "fun places", "遊ぶ", "遊び", "おすすめ"].contains(kw)
        })
        let finalKeyword: String = {
            if let exact = exactBrandKeyword, exact.count >= 2,
               matchedRule.searchQuery != exact,
               ["肯德基", "kfc", "麦当劳", "星巴克", "瑞幸", "海底捞", "霸王茶姬", "喜茶", "奈雪", "蜜雪冰城", "茶颜悦色", "一点点", "古茗", "沪上阿姨", "汉堡王", "必胜客", "萨莉亚", "塔斯汀", "华莱士", "吉野家", "味千", "711", "7-11", "全家", "罗森", "沃尔玛", "山姆", "盒马", "充电桩", "药店", "药房", "医院", "诊所", "地铁站", "公交站", "高铁站", "火车站", "停车场"].contains(exact) {
                return exact
            }
            return matchedRule.searchQuery
        }()

        let isNearby = (explicitArea == nil)

        return Detection(
            locationQuery: explicitArea,
            searchKeyword: finalKeyword,
            categoryLabel: matchedRule.categoryLabel,
            isNearbyQuery: isNearby
        )
    }

    /// Extracts an arbitrary store, chain, brand, or facility name from location-seeking prompts like
    /// "附近的肯德基在哪里", "离我最近的星巴克在哪", "附近有没有711", "where is the nearest KFC".
    private static func extractSpecificVenueQuery(from prompt: String, explicitArea: String?) -> String? {
        let trimmed = prompt.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "？?。！!，,")))
        let lower = trimmed.lowercased()

        // Chinese: "(附近|周边|周围|离我最近|最近)(的|有没有|哪里有|哪有|有)? <VENUE> (在哪里|在哪儿|在哪|位置|地址|怎么走|吗)?"
        let zhPatterns = [
            #"(?:附近|周边|周围|离我最近|最近的|最近)(?:的|有没有|哪里有|哪儿有|哪有|哪家|有)?([A-Za-z0-9\p{Han}\-]{2,16}?)(?:在哪里|在哪儿|在哪|位置|地址|怎么走|有吗|吗|呢|$)"#,
            #"(?:请问|帮我找一下|帮我找|帮我查一下|帮我查|找一下|查一下)?([A-Za-z0-9\p{Han}\-]{2,14}?)(?:在哪里|在哪儿|在哪|怎么走|地址是什么)$"#,
        ]
        let genericBlockers: Set<String> = [
            "好吃", "好吃的", "好玩", "好玩的", "什么", "什么好吃", "什么好玩", "有什么", "有什么好吃", "有什么好玩",
            "吃的", "玩的", "地方", "推荐", "去处", "美食", "景点", "餐厅", "哪里", "哪儿", "这边", "这里", "位置", "地址",
            "我", "我们", "你", "现在", "今天", "天气", "时间", "几点",
        ]
        for (idx, pat) in zhPatterns.enumerated() {
            // Pattern 2 ("<X>在哪里") requires an explicit nearby/location cue or specific non-generic store name
            if idx == 1 && !["附近", "周边", "周围", "最近", "店", "馆", "站", "场", "院", "行", "肯德基", "麦当劳", "星巴克", "瑞幸", "海底捞", "全家", "罗森", "超市", "医院", "药店", "银行", "kfc", "starbucks"].contains(where: { lower.contains($0) }) && explicitArea == nil {
                continue
            }
            if let regex = try? NSRegularExpression(pattern: pat, options: [.caseInsensitive]) {
                let ns = trimmed as NSString
                if let m = regex.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)),
                   m.numberOfRanges >= 2 {
                    var venue = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                    if let area = explicitArea, venue.hasPrefix(area), venue.count > area.count {
                        venue = String(venue.dropFirst(area.count))
                    }
                    for pfx in ["的", "有", "一家", "个", "家", "最近", "附近"] {
                        if venue.hasPrefix(pfx) && venue.count > pfx.count {
                            venue = String(venue.dropFirst(pfx.count))
                        }
                    }
                    for sfx in ["店", "分店"] where venue.count > 4 && venue.hasSuffix(sfx) {
                        // Keep short names like "便利店"/"药店", keep full brand+店 as well
                        _ = sfx
                    }
                    let vLow = venue.lowercased()
                    if venue.count >= 2,
                       !genericBlockers.contains(venue),
                       !venue.contains("什么"),
                       !venue.contains("好吃"),
                       !venue.contains("好玩"),
                       !venue.contains("哪里"),
                       !venue.contains("哪儿"),
                       vLow != explicitArea?.lowercased() {
                        return venue
                    }
                }
            }
        }

        // English: "where is the nearest KFC" / "nearest Starbucks" / "KFC near me"
        let enPatterns = [
            #"(?:where(?:'s| is)\s+(?:the\s+)?(?:nearest|closest)\s+|(?:nearest|closest)\s+)([A-Za-z0-9][A-Za-z0-9\s'&\-]{1,28})"#,
            #"^([A-Za-z0-9][A-Za-z0-9\s'&\-]{1,24})\s+(?:near me|nearby|around here)$"#,
        ]
        let enGeneric: Set<String> = ["food", "restaurant", "restaurants", "places", "place", "things to do", "fun", "good food", "best food", "eat", "dining", "cafe", "coffee"]
        for pat in enPatterns {
            if let regex = try? NSRegularExpression(pattern: pat, options: [.caseInsensitive]) {
                let ns = trimmed as NSString
                if let m = regex.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)),
                   m.numberOfRanges >= 2 {
                    var venue = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                    for tail in ["near me", "nearby", "around here"] {
                        if venue.lowercased().hasSuffix(tail) {
                            venue = String(venue.dropLast(tail.count)).trimmingCharacters(in: .whitespacesAndNewlines)
                        }
                    }
                    if venue.count >= 2 && !enGeneric.contains(venue.lowercased()) {
                        return venue
                    }
                }
            }
        }

        // Japanese: "近くの<VENUE>はどこ" / "最寄りの<VENUE>"
        if let regex = try? NSRegularExpression(pattern: #"(?:近くの|周辺の|最寄りの)([^\s、。？?]{2,16}?)(?:はどこ|を教えて|ありますか|ある|$)"#, options: []) {
            let ns = trimmed as NSString
            if let m = regex.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)),
               m.numberOfRanges >= 2 {
                let venue = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                if venue.count >= 2 && !["レストラン", "お店", "店", "美味しい店", "遊び場"].contains(venue) {
                    return venue
                }
            }
        }

        return nil
    }

    private static func extractLocationQuery(from prompt: String) -> String? {
        let lower = prompt.lowercased()
        // 1. Longest-first match against known districts, landmarks, and cities.
        //    If BOTH a city and a sub-area appear (e.g. "厦门" + "中山路"), combine them ("厦门中山路") so MapKit hits the exact city!
        let sortedAreas = knownAreas.sorted { $0.count > $1.count }
        var matchedSpans: [(range: Range<String.Index>, text: String)] = []
        for area in sortedAreas {
            if let r = lower.range(of: area.lowercased()) {
                let overlaps = matchedSpans.contains { existing in
                    existing.range.overlaps(r)
                }
                if !overlaps {
                    let originalSlice = String(prompt[r])
                    matchedSpans.append((r, originalSlice))
                }
                if matchedSpans.count >= 2 { break }
            }
        }
        if !matchedSpans.isEmpty {
            let ordered = matchedSpans.sorted { $0.range.lowerBound < $1.range.lowerBound }
            if ordered.count == 1 {
                return ordered[0].text
            }
            let combined = ordered.map(\.text)
            let isASCII = combined.allSatisfy { $0.allSatisfy(\.isASCII) }
            return combined.joined(separator: isASCII ? " " : "")
        }

        // 2. Chinese pattern: "<地点>附近/周边/一带/有什么好吃的/好玩"
        let zhLocPattern = #"([\p{Han}]{2,6}?)(?:市|区|县|路|街|广场|商圈|地铁站|站)?(?:附近|周边|周围|一带|这边|有什么|哪里有|哪有|推荐|好吃|好玩)"#
        if let regex = try? NSRegularExpression(pattern: zhLocPattern, options: []) {
            let ns = prompt as NSString
            let blockedSubstrings = [
                "附近", "周边", "周围", "这边", "这里", "哪里", "哪儿", "什么", "怎么", "有没有",
                "今天", "今晚", "明天", "现在", "晚上", "周末", "请问", "推荐", "我们",
                "好了", "行了", "算了", "够了", "不要", "不用", "别说", "停", "等等", "打住",
            ]
            // Conversational particles/verbs never belong inside a standalone Chinese district/landmark name
            let blockedConversationalChars: Set<Character> = [
                "了", "不", "别", "要", "说", "吧", "呢", "吗", "啊", "的", "我", "你", "他", "她",
                "给", "帮", "想", "找", "行", "算", "停", "等", "问", "请", "再", "又", "也", "还", "就", "都", "吃", "喝", "玩",
            ]
            for m in regex.matches(in: prompt, range: NSRange(location: 0, length: ns.length)) where m.numberOfRanges >= 2 {
                var cand = ns.substring(with: m.range(at: 1))
                for prefix in ["请问", "帮我查一下", "帮我看看", "帮我找", "帮我", "给我推荐", "给我", "看看", "查一下", "现在", "今晚", "今天", "晚上", "去", "在"] {
                    if cand.hasPrefix(prefix) && cand.count > prefix.count {
                        cand = String(cand.dropFirst(prefix.count))
                    }
                }
                let isBlocked = blockedSubstrings.contains(where: { cand.contains($0) })
                    || cand.contains(where: { blockedConversationalChars.contains($0) })
                if cand.count >= 2 && cand.count <= 6 && !isBlocked {
                    return cand
                }
            }
        }

        // 3. English pattern: "in <Place>" / "around <Place>" / "near <Place>" (excluding "near me")
        if let regex = try? NSRegularExpression(pattern: #"(?:in|around|near)\s+([A-Za-z][A-Za-z\s\-]{1,26})"#, options: .caseInsensitive) {
            let ns = prompt as NSString
            if let m = regex.firstMatch(in: prompt, range: NSRange(location: 0, length: ns.length)), m.numberOfRanges >= 2 {
                var place = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                for stop in ["tonight", "today", "now", "please", "right now"] {
                    if place.lowercased().hasSuffix(stop) {
                        place = String(place.dropLast(stop.count)).trimmingCharacters(in: .whitespacesAndNewlines)
                    }
                }
                let pLow = place.lowercased()
                if place.count >= 2 && pLow != "me" && pLow != "here" && pLow != "my location" {
                    return place
                }
            }
        }

        return nil
    }
}
