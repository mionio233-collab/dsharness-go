import WeatherKit
import CoreLocation
import Foundation

// MARK: - Live Voice Native Weather Card & Source Attribution Helpers

/// Hourly forecast slot rendered inside the Gemini-parity Live Voice interactive Weather Card.
public struct LiveWeatherHourlySlot: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let hourLabel: String
    public let tempC: Int
    public let precipProbability: Int
    public let windKmh: Int
    public let sfSymbol: String

    public init(
        id: String,
        hourLabel: String,
        tempC: Int,
        precipProbability: Int,
        windKmh: Int,
        sfSymbol: String
    ) {
        self.id = id
        self.hourLabel = hourLabel
        self.tempC = tempC
        self.precipProbability = precipProbability
        self.windKmh = windKmh
        self.sfSymbol = sfSymbol
    }
}

/// Complete structured weather snapshot rendered natively inside the Live Voice conversation feed.
public struct LiveWeatherCardSnapshot: Identifiable, Codable, Sendable, Equatable {
    public let id: String
    public let locationHeader: String
    public let cityDisplayName: String
    public let currentTempC: Int
    public let highTempC: Int
    public let lowTempC: Int
    public let precipProbability: Int
    public let conditionText: String
    public let sfSymbol: String
    public let hourlySlots: [LiveWeatherHourlySlot]
    public let spokenSummary: String
    public let sourceDomain: String
    public let sourceURL: String
    public let languageCode: String

    public init(
        id: String = UUID().uuidString,
        locationHeader: String,
        cityDisplayName: String,
        currentTempC: Int,
        highTempC: Int,
        lowTempC: Int,
        precipProbability: Int,
        conditionText: String,
        sfSymbol: String,
        hourlySlots: [LiveWeatherHourlySlot],
        spokenSummary: String,
        sourceDomain: String = "weather.apple.com",
        sourceURL: String = "https://weatherkit.apple.com/legal-attribution.html",
        languageCode: String = "zh"
    ) {
        self.id = id
        self.locationHeader = locationHeader
        self.cityDisplayName = cityDisplayName
        self.currentTempC = currentTempC
        self.highTempC = highTempC
        self.lowTempC = lowTempC
        self.precipProbability = precipProbability
        self.conditionText = conditionText
        self.sfSymbol = sfSymbol
        self.hourlySlots = hourlySlots
        self.spokenSummary = spokenSummary
        self.sourceDomain = sourceDomain
        self.sourceURL = sourceURL
        self.languageCode = languageCode
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        locationHeader = try c.decode(String.self, forKey: .locationHeader)
        cityDisplayName = try c.decode(String.self, forKey: .cityDisplayName)
        currentTempC = try c.decode(Int.self, forKey: .currentTempC)
        highTempC = try c.decode(Int.self, forKey: .highTempC)
        lowTempC = try c.decode(Int.self, forKey: .lowTempC)
        precipProbability = try c.decode(Int.self, forKey: .precipProbability)
        conditionText = try c.decode(String.self, forKey: .conditionText)
        sfSymbol = try c.decode(String.self, forKey: .sfSymbol)
        hourlySlots = try c.decode([LiveWeatherHourlySlot].self, forKey: .hourlySlots)
        spokenSummary = try c.decode(String.self, forKey: .spokenSummary)
        sourceDomain = try c.decodeIfPresent(String.self, forKey: .sourceDomain) ?? "weather.apple.com"
        sourceURL = try c.decodeIfPresent(String.self, forKey: .sourceURL) ?? "https://weatherkit.apple.com/legal-attribution.html"
        languageCode = try c.decodeIfPresent(String.self, forKey: .languageCode) ?? "zh"
    }
}

/// Compact clickable web source chip displayed below Live Voice replies (mirrors Gemini's `🌐 domain.com` pill).
public struct LiveSourceChip: Identifiable, Hashable, Sendable {
    public let id: String
    public let domain: String
    public let url: URL

    public init(domain: String, url: URL) {
        self.id = url.absoluteString
        self.domain = domain
        self.url = url
    }
}

public enum LiveSourceExtractor {
    /// Extracts up to 3 unique clickable source domain chips from assistant Markdown links or raw HTTPS URLs.
    public static func extractSources(from text: String) -> [LiveSourceChip] {
        guard !text.isEmpty else { return [] }
        var seenDomains = Set<String>()
        var chips: [LiveSourceChip] = []

        let pattern = #"https?://[^\s\)\]>\"'，。；！？]+"#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: []) else { return [] }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        for m in matches {
            var raw = ns.substring(with: m.range)
            while let last = raw.last, ".,;:!?\"')]}".contains(last) {
                raw.removeLast()
            }
            guard let url = URL(string: raw), let host = url.host?.lowercased(), !host.isEmpty else { continue }
            let cleanDomain = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
            if seenDomains.insert(cleanDomain).inserted {
                chips.append(LiveSourceChip(domain: cleanDomain, url: url))
                if chips.count >= 3 { break }
            }
        }
        return chips
    }
}

/// Detects natural-language weather questions in Chinese / English / Japanese / Korean and extracts an optional city name.
public enum LiveWeatherQueryDetector {
    public struct Detection: Sendable, Equatable {
        public let cityQuery: String?
        public let asksTomorrow: Bool

        public init(cityQuery: String?, asksTomorrow: Bool) {
            self.cityQuery = cityQuery
            self.asksTomorrow = asksTomorrow
        }
    }

    public static func detect(in rawPrompt: String) -> Detection? {
        let trimmed = LiveUtteranceSanitizer.stripInterruptPreamble(rawPrompt)
        guard !trimmed.isEmpty, trimmed.count <= 48 else { return nil }
        let lower = trimmed.lowercased()

        guard !["发烧", "体温", "cpu", "gpu", "显卡", "沸点", "熔点", "水温", "烤箱", "空调设定"].contains(where: lower.contains) else { return nil }
        let triggers = ["天气", "天氣", "气温", "氣溫", "下雨", "温度", "溫度", "weather", "forecast", "temperature", "天気", "날씨"]
        guard triggers.contains(where: { lower.contains($0) }) else { return nil }

        // Avoid hijacking deep science/coding questions that merely mention "temperature" or "天气"
        let nonWeatherHints = ["模型", "代码", "脚本", "api", "json", "参数", "temperature=", "llm", "写作", "诗", "作文"]
        if nonWeatherHints.contains(where: { lower.contains($0) }) { return nil }

        let asksTomorrow = lower.contains("明天") || lower.contains("tomorrow") || lower.contains("明日") || lower.contains("내일")
        let city = extractCityName(from: trimmed)
        return Detection(cityQuery: city, asksTomorrow: asksTomorrow)
    }

    private static let knownCities: [String] = [
        // Major Chinese municipalities, provincial capitals, prefecture cities & popular travel cities
        "北京", "上海", "广州", "深圳", "杭州", "成都", "重庆", "武汉", "南京", "西安",
        "苏州", "天津", "长沙", "郑州", "青岛", "大连", "宁波", "厦门", "福州", "泉州",
        "漳州", "莆田", "龙岩", "三明", "南平", "宁德", "合肥", "昆明", "贵阳", "南宁",
        "海口", "三亚", "沈阳", "长春", "哈尔滨", "济南", "太原", "石家庄", "南昌", "兰州",
        "银川", "西宁", "拉萨", "乌鲁木齐", "呼和浩特", "无锡", "佛山", "东莞", "珠海", "中山",
        "惠州", "江门", "汕头", "湛江", "温州", "嘉兴", "绍兴", "金华", "台州", "湖州",
        "舟山", "常州", "南通", "徐州", "扬州", "镇江", "泰州", "盐城", "连云港", "烟台",
        "潍坊", "威海", "临沂", "淄博", "洛阳", "开封", "襄阳", "宜昌", "株洲", "岳阳",
        "张家界", "桂林", "柳州", "北海", "大理", "丽江", "西双版纳", "香格里拉", "九寨沟", "绵阳",
        "乐山", "宜宾", "保定", "唐山", "秦皇岛", "邯郸", "大同", "包头", "鞍山", "吉林",
        "大庆", "芜湖", "黄山", "赣州", "九江", "景德镇", "遵义", "咸阳", "宝鸡", "延安",
        "喀什", "吐鲁番", "香港", "澳门", "台北", "高雄", "台中", "台南", "新竹", "花莲",
        // Popular international cities in Chinese & Japanese Kanji
        "东京", "東京", "大阪", "京都", "名古屋", "札幌", "福冈", "福岡", "横滨", "横浜", "冲绳", "沖縄", "首尔", "釜山",
        "济州", "新加坡", "曼谷", "清迈", "普吉", "吉隆坡", "雅加达", "巴厘岛", "马尼拉", "河内",
        "胡志明", "伦敦", "巴黎", "柏林", "慕尼黑", "罗马", "米兰", "马德里", "巴塞罗那", "阿姆斯特丹",
        "苏黎世", "维也纳", "布拉格", "莫斯科", "纽约", "洛杉矶", "旧金山", "西雅图", "芝加哥", "波士顿",
        "华盛顿", "迈阿密", "拉斯维加斯", "多伦多", "温哥华", "蒙特利尔", "悉尼", "墨尔本", "布里斯班", "奥克兰", "迪拜",
    ]

    private static let nonCityWords: Set<String> = [
        "今天", "今日", "明天", "明日", "后天", "昨天", "现在", "目前", "这会儿", "最近", "未来", "本周", "周末",
        "上午", "下午", "晚上", "今晚", "明早", "白天", "夜间",
        "春天", "夏天", "秋天", "冬天", "春季", "夏季", "秋季", "冬季",
        "本地", "当地", "这里", "这边", "那里", "外面", "室外", "全国", "附近", "我这里", "我这边", "我所在的位置",
        "什么", "怎么", "怎样", "如何", "哪里", "哪个", "为什么", "一下", "一点",
        "天气", "天氣", "气温", "氣溫", "温度", "溫度", "下雨", "下雪", "刮风",
        "请问", "帮我", "给我", "告诉", "问的", "问的是", "查一下", "看看", "还给我",
    ]

    private static func extractCityName(from prompt: String) -> String? {
        // 1. High-precision scan for known Chinese & World cities (picks the FIRST mentioned city in the sentence,
        //    so even complaints like "今天我问的是厦门的天气怎么还给我东京的天气" accurately select "厦门"!)
        var earliestCity: (name: String, index: String.Index)?
        for city in knownCities {
            if let range = prompt.range(of: city) {
                if let current = earliestCity {
                    if range.lowerBound < current.index || (range.lowerBound == current.index && city.count > current.name.count) {
                        earliestCity = (city, range.lowerBound)
                    }
                } else {
                    earliestCity = (city, range.lowerBound)
                }
            }
        }
        if let earliestCity {
            return earliestCity.name
        }

        // 2. English patterns: "weather in <city>" / "forecast for <city>" / "<city> weather"
        if let regex = try? NSRegularExpression(pattern: #"(?:in|for|at)\s+([A-Za-z][A-Za-z\s\-]{1,28})"#, options: .caseInsensitive) {
            let ns = prompt as NSString
            if let match = regex.firstMatch(in: prompt, range: NSRange(location: 0, length: ns.length)),
               match.numberOfRanges >= 2 {
                var city = ns.substring(with: match.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                for suffix in ["today", "tomorrow", "now", "tonight", "this afternoon"] {
                    if city.lowercased().hasSuffix(suffix) {
                        city = String(city.dropLast(suffix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
                    }
                }
                if city.count >= 2 { return city }
            }
        }

        // 3. Targeted Chinese regex capturing a 2–5 char place right before optional time + weather noun
        let zhPattern = #"([\p{Han}]{2,6})(?:市|区|县|州)?(?:今天|今日|明天|明日|后天|现在|目前|这会儿|下午|上午|晚上|最近)?(?:的)?(?:天气|天氣|气温|氣溫|温度|溫度|下雨|下雪)"#
        if let regex = try? NSRegularExpression(pattern: zhPattern, options: []) {
            let ns = prompt as NSString
            let matches = regex.matches(in: prompt, range: NSRange(location: 0, length: ns.length))
            let leadingFillers = [
                "今天我问的是", "我问的是", "问的是", "问的", "请问", "帮我查一下", "帮我看看", "帮我查", "帮我看",
                "查一下", "查查", "看看", "告诉我", "想知道", "给我查", "给我看", "还给我", "给我",
                "今天下午", "今天上午", "今天晚上", "今天", "今日", "明天", "明日", "后天", "现在", "目前",
                "中国", "中國", "一下", "一下下", "怎么", "为什么",
            ]
            for m in matches where m.numberOfRanges >= 2 {
                var cand = ns.substring(with: m.range(at: 1))
                if cand.hasSuffix("的") { cand.removeLast() }
                var changed = true
                while changed {
                    changed = false
                    for filler in leadingFillers {
                        if cand.hasPrefix(filler) && cand.count > filler.count {
                            cand = String(cand.dropFirst(filler.count))
                            changed = true
                        }
                    }
                }
                if cand.count >= 2 && cand.count <= 6 && !nonCityWords.contains(cand) {
                    return cand
                }
            }
        }

        // 4. Fallback clean stripping for terse prompts like "中国厦门的天气"
        var s = prompt
        let stripTokens = [
            "请问", "帮我查一下", "帮我看看", "查一下", "查查", "看看", "告诉我", "想知道", "给我查", "给我看",
            "中国", "中國", "省", "市", "区", "縣", "县",
            "今天下午", "今天上午", "今天晚上", "今天", "今日", "明天", "明日", "后天", "现在", "目前", "这会儿", "下午", "上午", "晚上",
            "天气预报", "天氣預報", "天气怎么样", "天气如何", "的天气", "天气", "天氣", "气温", "氣溫", "温度", "溫度", "怎么样", "如何", "吗", "呢", "啊", "吧", "的",
            "?", "？", "。", "，", ",", "!", "！"
        ]
        for tok in stripTokens {
            s = s.replacingOccurrences(of: tok, with: "")
        }
        s = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.count >= 2 && s.count <= 8 && !nonCityWords.contains(s) {
            return s
        }
        return nil
    }
}

public struct LiveWeatherService: Sendable {
    public struct DeviceLocationHint: Sendable, Equatable {
        public let latitude: Double
        public let longitude: Double
        public let city: String
        public let region: String

        public let district: String?
        public let street: String?
        public let country: String?

        public init(latitude: Double, longitude: Double, city: String, region: String,
                    district: String? = nil, street: String? = nil, country: String? = nil) {
            self.latitude = latitude
            self.longitude = longitude
            self.city = city
            self.region = region
            self.district = district
            self.street = street
            self.country = country
        }
    }

    public init() {}

    public func fetchWeather(
        cityQuery: String?,
        asksTomorrow: Bool = false,
        language: AppLanguagePreference = .zhHans,
        deviceLocation: DeviceLocationHint? = nil
    ) async throws -> LiveWeatherCardSnapshot {
        let lang = L10n.resolve(language)
        let isZh = (lang == .zhHans || lang == .zhHant)
        let isJa = (lang == .ja)
        let isKo = (lang == .ko)

        let geocoder = CLGeocoder()
        let mark: CLPlacemark?
        if let cityQuery, !cityQuery.isEmpty {
            mark = try await geocoder.geocodeAddressString(cityQuery).first
        } else if let deviceLocation {
            let location = CLLocation(latitude: deviceLocation.latitude, longitude: deviceLocation.longitude)
            mark = try await geocoder.reverseGeocodeLocation(location).first
        } else {
            throw CLError(.denied)
        }
        guard let mark, let location = mark.location, let zone = mark.timeZone else { throw CLError(.geocodeFoundNoResult) }
        let coords = (city: mark.locality ?? cityQuery ?? deviceLocation?.city ?? mark.administrativeArea ?? "", region: mark.administrativeArea ?? "")
        let service = WeatherService.shared
        let (current, hourly, daily) = try await service.weather(for: location, including: .current, .hourly, .daily)
        let attribution = try await service.attribution
        let offset = asksTomorrow ? 1 : 0
        guard daily.count > offset else { throw WeatherError.unknown }
        let day = daily[offset]
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let now = Date()
        let hours = hourly.filter {
            asksTomorrow ? calendar.isDate($0.date, inSameDayAs: day.date) : $0.date >= now
        }
        let slots = hours.prefix(7).map { hour in
            let h = calendar.component(.hour, from: hour.date)
            return LiveWeatherHourlySlot(
                id: hour.date.ISO8601Format(),
                hourLabel: isZh ? "\(h)时" : (isJa ? "\(h)時" : (isKo ? "\(h)시" : "\(h):00")),
                tempC: Int(hour.temperature.converted(to: .celsius).value.rounded()),
                precipProbability: Int((hour.precipitationChance * 100).rounded()),
                windKmh: Int(hour.wind.speed.converted(to: .kilometersPerHour).value.rounded()),
                sfSymbol: hour.symbolName)
        }
        let highTemp = Int(day.highTemperature.converted(to: .celsius).value.rounded())
        let lowTemp = Int(day.lowTemperature.converted(to: .celsius).value.rounded())
        let curTemp = asksTomorrow ? (slots.first?.tempC ?? highTemp) : Int(current.temperature.converted(to: .celsius).value.rounded())
        let precipMax = Int((day.precipitationChance * 100).rounded())
        let cond = (text: (asksTomorrow ? day.condition : current.condition).description,
                    symbol: asksTomorrow ? day.symbolName : current.symbolName)
        let weekdayStr = formattedWeekday(date: day.date, zone: zone, lang: lang)
        let locHeader = coords.region.isEmpty
            ? "\(weekdayStr) · \(coords.city)"
            : "\(weekdayStr) · \(coords.region)，\(coords.city)"

        let spoken: String
        if isZh {
            let dayWord = asksTomorrow ? "明天" : "今天"
            spoken = "\(coords.city)\(dayWord)\(cond.text)，\(spokenZhTemp(curTemp))，最高\(spokenZhTemp(highTemp))，最低\(spokenZhTemp(lowTemp))，降水概率百分之\(precipMax)。详细信息已经呈现在屏幕上了。"
        } else if isJa {
            let dayWord = asksTomorrow ? "明日" : "今日"
            spoken = "\(coords.city)の\(dayWord)の天気は\(cond.text)です。気温は\(curTemp)度、最高\(highTemp)度、最低\(lowTemp)度、降水確率は\(precipMax)パーセントです。"
        } else if isKo {
            let dayWord = asksTomorrow ? "내일" : "오늘"
            spoken = "\(coords.city)의 \(dayWord) 날씨는 \(cond.text)이며, \(curTemp)도, 최고 \(highTemp)도, 최저 \(lowTemp)도입니다."
        } else {
            let dayWord = asksTomorrow ? "tomorrow" : "today"
            spoken = "In \(coords.city) \(dayWord), it's \(cond.text.lowercased()) at \(curTemp) degrees, with a high of \(highTemp) and a low of \(lowTemp). Full details are on your screen."
        }

        let langCode: String = switch lang {
        case .zhHans, .zhHant: "zh"
        case .ja: "ja"
        case .ko: "ko"
        case .es: "es"
        case .fr: "fr"
        default: "en"
        }

        return LiveWeatherCardSnapshot(
            locationHeader: locHeader,
            cityDisplayName: coords.city,
            currentTempC: curTemp,
            highTempC: highTemp,
            lowTempC: lowTemp,
            precipProbability: precipMax,
            conditionText: cond.text,
            sfSymbol: cond.symbol,
            hourlySlots: slots,
            spokenSummary: spoken,
            sourceDomain: "weather.apple.com",
            sourceURL: attribution.legalPageURL.absoluteString,
            languageCode: langCode
        )
    }

    /// Polyphone Chinese cities & Chinese exonyms for world cities where Mandarin `toLatin`
    /// would produce a wrong reading (e.g., 厦门 -> shamen instead of Xiamen, 重庆 -> zhongqing instead of Chongqing).
    private static let canonicalEnglishOverrides: [String: String] = [
        "厦门": "Xiamen", "重庆": "Chongqing", "长沙": "Changsha", "长春": "Changchun",
        "东莞": "Dongguan", "蚌埠": "Bengbu", "六安": "Lu'an", "丽水": "Lishui",
        "哈尔滨": "Harbin", "乌鲁木齐": "Urumqi", "呼和浩特": "Hohhot", "拉萨": "Lhasa",
        "香港": "Hong Kong", "澳门": "Macau", "台北": "Taipei", "高雄": "Kaohsiung",
        "台中": "Taichung", "台南": "Tainan", "新竹": "Hsinchu", "花莲": "Hualien",
        "东京": "Tokyo", "東京": "Tokyo", "大阪": "Osaka", "京都": "Kyoto", "名古屋": "Nagoya",
        "札幌": "Sapporo", "福冈": "Fukuoka", "福岡": "Fukuoka", "横滨": "Yokohama", "横浜": "Yokohama", "冲绳": "Naha", "沖縄": "Naha",
        "首尔": "Seoul", "釜山": "Busan", "济州": "Jeju", "新加坡": "Singapore",
        "曼谷": "Bangkok", "清迈": "Chiang Mai", "普吉": "Phuket", "吉隆坡": "Kuala Lumpur",
        "雅加达": "Jakarta", "巴厘岛": "Denpasar", "马尼拉": "Manila", "河内": "Hanoi",
        "胡志明": "Ho Chi Minh City", "伦敦": "London", "巴黎": "Paris", "柏林": "Berlin",
        "慕尼黑": "Munich", "罗马": "Rome", "米兰": "Milan", "马德里": "Madrid",
        "巴塞罗那": "Barcelona", "阿姆斯特丹": "Amsterdam", "苏黎世": "Zurich", "维也纳": "Vienna",
        "布拉格": "Prague", "莫斯科": "Moscow", "纽约": "New York", "洛杉矶": "Los Angeles",
        "旧金山": "San Francisco", "西雅图": "Seattle", "芝加哥": "Chicago", "波士顿": "Boston",
        "华盛顿": "Washington", "迈阿密": "Miami", "拉斯维加斯": "Las Vegas", "多伦多": "Toronto",
        "温哥华": "Vancouver", "蒙特利尔": "Montreal", "悉尼": "Sydney", "墨尔本": "Melbourne",
        "布里斯班": "Brisbane", "奥克兰": "Auckland", "迪拜": "Dubai",
    ]

    /// Generates ordered  geocoding lookup candidates so Chinese prefecture cities like "厦门"
    /// (indexed in GeoNames as "厦门市" / "Xiamen") always resolve accurately on the first pass!
    public static func geocodingCandidates(for rawCity: String) -> [String] {
        let trimmed = rawCity.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }
        var out: [String] = []
        func push(_ v: String) {
            let clean = v.trimmingCharacters(in: .whitespacesAndNewlines)
            if !clean.isEmpty && !out.contains(where: { $0.caseInsensitiveCompare(clean) == .orderedSame }) {
                out.append(clean)
            }
        }

        let hasHan = trimmed.unicodeScalars.contains { (0x4E00...0x9FFF).contains($0.value) }
        if hasHan {
            let bare = trimmed.hasSuffix("市") && trimmed.count > 2 ? String(trimmed.dropLast()) : trimmed
            let hasAdminSuffix = ["市", "县", "区", "州", "盟", "省", "岛", "港", "澳"].contains { trimmed.hasSuffix($0) }
            if let override = canonicalEnglishOverrides[bare] {
                if !hasAdminSuffix {
                    push(trimmed + "市")
                }
                push(override)
                push(trimmed)
                return out
            }
            if !hasAdminSuffix {
                // 's GeoNames prefix index stores Chinese prefecture cities like "厦门市"/"福州市" with "市"
                push(trimmed + "市")
            }
            push(trimmed)
            // Built-in Foundation Mandarin Latin/Pinyin transliteration ("福州" -> "fuzhou", "三亚" -> "sanya")
            if let latin = trimmed.applyingTransform(.toLatin, reverse: false)?
                .applyingTransform(.stripDiacritics, reverse: false) {
                let compactPinyin = latin.lowercased().filter { $0.isASCII && $0.isLetter }
                if compactPinyin.count >= 3 {
                    push(compactPinyin)
                }
            }
        } else {
            push(trimmed)
        }
        return out
    }

    private func spokenZhTemp(_ c: Int) -> String {
        c < 0 ? "零下\(abs(c))度" : "\(c)度"
    }

    private func formattedWeekday(date: Date, zone: TimeZone, lang: ResolvedLanguage) -> String {
        let fmt = DateFormatter()
        let locId: String = switch lang {
        case .zhHans: "zh-CN"
        case .zhHant: "zh-TW"
        case .ja: "ja-JP"
        case .ko: "ko-KR"
        case .es: "es-ES"
        case .fr: "fr-FR"
        default: "en-US"
        }
        fmt.timeZone = zone
        fmt.locale = Locale(identifier: locId)
        fmt.dateFormat = "EEEE"
        return fmt.string(from: date)
    }
}
