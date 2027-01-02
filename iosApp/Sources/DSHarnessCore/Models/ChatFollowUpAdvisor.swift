import Foundation

/// Gemini-style one-tap response refinement presets.
public enum ResponseModifyStyle: String, CaseIterable, Identifiable, Sendable {
    case shorter
    case detailed
    case simpler
    case professional

    public var id: String { rawValue }

    public var titleKey: String {
        switch self {
        case .shorter: return "更简短"
        case .detailed: return "更详细"
        case .simpler: return "更通俗"
        case .professional: return "更专业"
        }
    }

    public var iconName: String {
        switch self {
        case .shorter: return "text.badge.minus"
        case .detailed: return "text.badge.plus"
        case .simpler: return "lightbulb"
        case .professional: return "briefcase"
        }
    }

    public func instruction(in lang: AppLanguagePreference) -> String {
        switch self {
        case .shorter:
            return L10n.t("请把上一条回复精简提炼，保留最关键的结论。", lang: lang)
        case .detailed:
            return L10n.t("请把上一条回复展开得更详细，补充具体步骤和细节。", lang: lang)
        case .simpler:
            return L10n.t("请用更通俗易懂的语言重新解释上一条回复。", lang: lang)
        case .professional:
            return L10n.t("请用更严谨、专业的工程风格重写上一条回复。", lang: lang)
        }
    }
}

/// Contextual greeting, follow-up chip advisor, and Markdown-to-speech cleaner.
public enum ChatFollowUpAdvisor {
    /// Returns a canonical Simplified Chinese greeting key based on local hour (`0...23`).
    public static func greetingKey(for hour: Int) -> String {
        switch hour {
        case 5..<12: return "早安"
        case 12..<18: return "下午好"
        case 18..<23: return "晚上好"
        default: return "夜深了"
        }
    }

    /// Generates 3 lightweight, context-aware follow-up prompt suggestions for the latest assistant reply.
    public static func suggestions(for message: ChatMessage, lang: AppLanguagePreference) -> [String] {
        guard message.role == .assistant else { return [] }
        let content = message.content.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !content.isEmpty, message.errorBanner == nil else { return [] }

        let hasCode = content.contains("```") || message.deliveredFiles.contains(where: { $0.kind == .code || $0.kind == .html })
        let hasStructuredList = content.count > 340 || content.contains("\n- ") || content.contains("\n1. ") || content.contains("| ")

        let keys: [String]
        if hasCode {
            keys = ["解释核心实现逻辑", "帮我补充单元测试", "优化性能与边界情况"]
        } else if hasStructuredList {
            keys = ["提炼成 3 条核心要点", "给出具体可执行步骤", "举个实际例子说明"]
        } else {
            keys = ["继续深入展开讲讲", "换个角度对比优缺点", "总结成行动清单"]
        }
        return keys.map { L10n.t($0, lang: lang) }
    }

    /// Cleans Markdown syntax so system TTS reads replies naturally without reading `#`, `*`, backticks, or code walls.
    private static let codeRegex = try! NSRegularExpression(pattern: "```[\\s\\S]*?```", options: [])
    private static let linkRegex = try! NSRegularExpression(pattern: "\\[([^\\]]+)\\]\\([^\\)]+\\)", options: [])
    private static let markdownPatterns = [
            "(?m)^#{1,6}\\s+",
            "(?m)^>\\s?",
            "(?m)^\\s*[-*+]\\s+",
            "[*_`~]+",
        ].map { try! NSRegularExpression(pattern: $0) }

    public static func stripMarkdownForSpeech(_ raw: String) -> String {
        // Inline `[sad]` / `[laughing]` emotion cues are for the expressive TTS engine only, never for display.
        var text = LiveEmotionCue.stripCues(raw)
        // Replace fenced code blocks with a brief pause
        text = codeRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: " ")
        // Replace Markdown links [label](url) -> label
        text = linkRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "$1")
        // Strip heading hashes, list bullets, bold/italic markers, inline backticks, blockquote markers
        for regex in markdownPatterns {
            text = regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "")
        }
        // Collapse repeated whitespace
        let collapsed = text
            .components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        return collapsed
    }
}

/// Distinct suggestion domains for empty-chat starter prompts (mirroring Gemini's varied everyday mix).
public enum ChatStarterCategory: String, CaseIterable, Sendable, Equatable {
    case learning
    case writing
    case strategy
    case troubleshooting
    case lifestyle
    case productivity
}

public struct ChatStarterPrompt: Identifiable, Sendable, Equatable {
    public let id: String
    public let category: ChatStarterCategory
    public let icon: String
    public let title: String
    public let promptText: String
    public let isHot: Bool

    public init(id: String, category: ChatStarterCategory, icon: String, title: String, promptText: String? = nil, isHot: Bool = false) {
        self.id = id
        self.category = category
        self.icon = icon
        self.title = title
        self.promptText = promptText ?? title
        self.isHot = isHot
    }
}

/// Dynamic, stratified, 7-language starter prompt engine for the empty chat home screen.
/// Guarantees diverse icons and topics on every fresh chat / return without hardcoding static rows.
public enum ChatStarterPromptEngine {
    private struct LocalizedEntry: Sendable {
        let id: String
        let category: ChatStarterCategory
        let icon: String
        let preferredHours: ClosedRange<Int>?
        let isHot: Bool
        let zhHans: String
        let zhHant: String
        let en: String
        let ja: String
        let ko: String
        let es: String
        let fr: String

        init(
            id: String,
            category: ChatStarterCategory,
            icon: String,
            preferredHours: ClosedRange<Int>? = nil,
            isHot: Bool = false,
            zhHans: String,
            zhHant: String,
            en: String,
            ja: String,
            ko: String,
            es: String,
            fr: String
        ) {
            self.id = id
            self.category = category
            self.icon = icon
            self.preferredHours = preferredHours
            self.isHot = isHot
            self.zhHans = zhHans
            self.zhHant = zhHant
            self.en = en
            self.ja = ja
            self.ko = ko
            self.es = es
            self.fr = fr
        }

        func resolve(lang: ResolvedLanguage) -> ChatStarterPrompt {
            let text: String
            switch lang {
            case .zhHans: text = zhHans
            case .zhHant: text = zhHant
            case .en: text = en
            case .ja: text = ja
            case .ko: text = ko
            case .es: text = es
            case .fr: text = fr
            }
            return ChatStarterPrompt(id: id, category: category, icon: icon, title: text, promptText: text, isHot: isHot)
        }
    }

    private struct SplitMix64 {
        var state: UInt64
        mutating func next() -> UInt64 {
            state &+= 0x9E3779B97F4A7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
            z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
            return z ^ (z >> 31)
        }
        mutating func nextInt(upperBound: Int) -> Int {
            guard upperBound > 1 else { return 0 }
            return Int(next() % UInt64(upperBound))
        }
    }

    private static let catalog: [LocalizedEntry] = [
        // MARK: Learning & Quiz (5)
        LocalizedEntry(
            id: "learn_datascience", category: .learning, icon: "die.face.2", preferredHours: nil,
            zhHans: "和我一起复习数据科学主题",
            zhHant: "和我一起複習資料科學主題",
            en: "Quiz me on data science topics",
            ja: "データサイエンスのテーマを一緒に復習しよう",
            ko: "데이터 사이언스 주제를 같이 복습해 줘",
            es: "Repasa conmigo temas de ciencia de datos",
            fr: "Révise des thèmes de science des données avec moi"
        ),
        LocalizedEntry(
            id: "learn_quantum", category: .learning, icon: "graduationcap", preferredHours: nil,
            zhHans: "用生活例子讲懂量子纠缠",
            zhHant: "用生活例子講懂量子糾纏",
            en: "Explain quantum entanglement simply",
            ja: "量子もつれを身近な例でわかりやすく教えて",
            ko: "양자 얽힘을 일상 예시로 쉽게 설명해 줘",
            es: "Explícame el entrelazamiento cuántico con ejemplos",
            fr: "Explique-moi l'intrication quantique simplement"
        ),
        LocalizedEntry(
            id: "learn_books", category: .learning, icon: "book.closed", preferredHours: 19...23,
            zhHans: "推荐三本值得细读的好书",
            zhHant: "推薦三本值得細讀的好書",
            en: "Recommend three must-read books",
            ja: "じっくり読みたい名著を3冊おすすめして",
            ko: "주말에 읽기 좋은 명저 3권 추천해 줘",
            es: "Recomiéndame tres libros imprescindibles",
            fr: "Recommande-moi trois livres incontournables"
        ),
        LocalizedEntry(
            id: "learn_speaking", category: .learning, icon: "brain.head.profile", preferredHours: 7...12,
            zhHans: "出 5 道情景英语口语题",
            zhHant: "出 5 道情境英語口說題",
            en: "Practice a real-world language dialogue",
            ja: "実践的な英会話ロールプレイを5問出して",
            ko: "실전 영어 회화 상황극 5문제 내줘",
            es: "Hazme 5 preguntas prácticas de conversación",
            fr: "Fais-moi pratiquer 5 dialogues du quotidien"
        ),
        LocalizedEntry(
            id: "learn_ai_trends", category: .learning, icon: "atom", preferredHours: nil,
            zhHans: "梳理今年热门科技趋势",
            zhHant: "梳理今年熱門科技趨勢",
            en: "Break down this year's biggest tech shifts",
            ja: "今年注目の最新テクノロジートレンドを整理して",
            ko: "올해 주목할 핵심 테크 트렌드를 정리해 줘",
            es: "Resume las principales tendencias tecnológicas actuales",
            fr: "Résume les grandes tendances tech du moment"
        ),

        // MARK: Writing & Creativity (5)
        LocalizedEntry(
            id: "write_rewrite", category: .writing, icon: "pencil", preferredHours: nil,
            zhHans: "换个语气重写这段内容",
            zhHant: "換個語氣重寫這段內容",
            en: "Rewrite this in a different tone",
            ja: "この文章を別のトーンで書き直して",
            ko: "이 문장을 다른 어조로 다듬어 줘",
            es: "Reescribe este texto con otro tono",
            fr: "Réécris ce texte sur un autre ton"
        ),
        LocalizedEntry(
            id: "write_spark", category: .writing, icon: "wand.and.stars", preferredHours: nil,
            zhHans: "重燃创作热情",
            zhHant: "重燃創作熱情",
            en: "Reignite my creative spark",
            ja: "創作意欲をもう一度かき立てて",
            ko: "창작 열정을 다시 불태울 아이디어 줘",
            es: "Reaviva mi chispa creativa",
            fr: "Ravive mon inspiration créative"
        ),
        LocalizedEntry(
            id: "write_copy", category: .writing, icon: "text.quote", preferredHours: nil,
            zhHans: "润色一段自然走心的文案",
            zhHant: "潤飾一段自然走心的文案",
            en: "Polish a short post so it sounds natural",
            ja: "自然で伝わりやすいキャッチコピーに磨いて",
            ko: "자연스럽고 센스 있는 문구로 다듬어 줘",
            es: "Pule un texto corto para que suene natural",
            fr: "Peaufine un texte court pour qu'il sonne naturel"
        ),
        LocalizedEntry(
            id: "write_email", category: .writing, icon: "envelope", preferredHours: 8...18,
            zhHans: "起草一封礼貌高效的邮件",
            zhHant: "起草一封禮貌高效的郵件",
            en: "Draft a clear and polite email",
            ja: "丁寧で簡潔なビジネスメールを下書きして",
            ko: "정중하고 깔끔한 이메일 초안 써 줘",
            es: "Redacta un correo claro y amable",
            fr: "Rédige un e-mail clair et courtois"
        ),
        LocalizedEntry(
            id: "write_outline", category: .writing, icon: "note.text", preferredHours: nil,
            zhHans: "把零散想法整理成大纲",
            zhHant: "把零散想法整理成大綱",
            en: "Turn messy notes into a clear outline",
            ja: "バラバラなメモをわかりやすい構成案にまとめて",
            ko: "흩어진 아이디어를 깔끔한 목차로 정리해 줘",
            es: "Organiza mis ideas sueltas en un esquema claro",
            fr: "Transforme mes idées en un plan structuré"
        ),

        // MARK: Strategy & Brainstorming (5)
        LocalizedEntry(
            id: "strat_social", category: .strategy, icon: "megaphone", preferredHours: nil,
            zhHans: "制定社交媒体策略",
            zhHant: "制定社群媒體策略",
            en: "Build a social media strategy",
            ja: "SNS発信の戦略を一緒に立てよう",
            ko: "소셜 미디어 콘텐츠 전략을 세워 줘",
            es: "Diseña una estrategia para redes sociales",
            fr: "Élabore une stratégie pour les réseaux sociaux"
        ),
        LocalizedEntry(
            id: "strat_ideas", category: .strategy, icon: "lightbulb", preferredHours: nil,
            zhHans: "头脑风暴 5 个副业创意",
            zhHant: "腦力激盪 5 個副業創意",
            en: "Brainstorm 5 creative side-project ideas",
            ja: "面白いサイドプロジェクト案を5つブレストして",
            ko: "흥미로운 사이드 프로젝트 아이디어 5개 뽑아 줘",
            es: "Genera 5 ideas creativas de proyectos paralelos",
            fr: "Trouve 5 idées créatives de projets annexes"
        ),
        LocalizedEntry(
            id: "strat_party", category: .strategy, icon: "sparkles", preferredHours: 16...23,
            zhHans: "策划一场轻松的朋友聚会",
            zhHant: "策劃一場輕鬆的朋友聚會",
            en: "Plan a fun and relaxed get-together",
            ja: "気軽に楽しめる友達との集まりを企画して",
            ko: "부담 없이 즐길 수 있는 친구 모임 기획해 줘",
            es: "Organiza una reunión divertida con amigos",
            fr: "Organise une soirée conviviale entre amis"
        ),
        LocalizedEntry(
            id: "strat_growth", category: .strategy, icon: "chart.line.uptrend.xyaxis", preferredHours: 6...12,
            zhHans: "制定本季度个人成长计划",
            zhHant: "制定本季度個人成長計畫",
            en: "Break down a realistic 90-day goal plan",
            ja: "実行しやすい3か月の成長プランを作って",
            ko: "실천 가능한 분기별 성장 계획을 짜 줘",
            es: "Desglosa un plan realista de metas a 90 días",
            fr: "Décompose un plan d'objectifs réaliste sur 90 jours"
        ),
        LocalizedEntry(
            id: "strat_decision", category: .strategy, icon: "scope", preferredHours: nil,
            zhHans: "对比两个方案帮我做决策",
            zhHant: "對比兩個方案幫我做決策",
            en: "Weigh the pros and cons of two options",
            ja: "2つの選択肢のメリット・デメリットを比較して",
            ko: "두 가지 선택지의 장단점을 비교해 줘",
            es: "Compara los pros y contras de dos opciones",
            fr: "Compare les avantages et inconvénients de deux choix"
        ),

        // MARK: Troubleshooting & Tech (5)
        LocalizedEntry(
            id: "tech_network", category: .troubleshooting, icon: "wrench", preferredHours: nil,
            zhHans: "排查家庭网络问题",
            zhHant: "排查家庭網路問題",
            en: "Troubleshoot home Wi-Fi issues",
            ja: "自宅のネットワーク不具合を切り分けて",
            ko: "집 와이파이 연결 문제를 점검해 줘",
            es: "Soluciona problemas con el Wi-Fi de casa",
            fr: "Dépanne un problème de Wi-Fi à la maison"
        ),
        LocalizedEntry(
            id: "tech_code", category: .troubleshooting, icon: "chevron.left.forwardslash.chevron.right", preferredHours: nil,
            zhHans: "换种思路重构这段代码",
            zhHant: "換種思路重構這段程式碼",
            en: "Refactor and optimize a snippet of code",
            ja: "別のアプローチでこのコードをリファクタして",
            ko: "다른 관점으로 이 코드를 리팩토링해 줘",
            es: "Refactoriza y optimiza este fragmento de código",
            fr: "Refactorise et optimise cet extrait de code"
        ),
        LocalizedEntry(
            id: "tech_hardware", category: .troubleshooting, icon: "cpu", preferredHours: nil,
            zhHans: "挑一台高性价比日常设备",
            zhHant: "挑一台高性價比日常裝置",
            en: "Help me compare devices before buying",
            ja: "コスパの良い普段使いのガジェットを選んで",
            ko: "가성비 좋은 데일리 기기 고르는 것 도와줘",
            es: "Ayúdame a comparar dispositivos antes de comprar",
            fr: "Aide-moi à comparer des appareils avant d'acheter"
        ),
        LocalizedEntry(
            id: "tech_privacy", category: .troubleshooting, icon: "wifi", preferredHours: nil,
            zhHans: "检查手机隐私与安全设置",
            zhHant: "檢查手機隱私與安全設定",
            en: "Give me a quick phone privacy checklist",
            ja: "スマホのプライバシーと安全チェックリストを作って",
            ko: "스마트폰 개인정보·보안 점검 체크리스트 만들어 줘",
            es: "Crea una lista rápida de privacidad para mi móvil",
            fr: "Fais-moi une checklist sécurité pour mon téléphone"
        ),
        LocalizedEntry(
            id: "tech_debug", category: .troubleshooting, icon: "terminal", preferredHours: nil,
            zhHans: "帮我定位这个报错原因",
            zhHant: "幫我定位這個報錯原因",
            en: "Walk through debugging an error message",
            ja: "このエラーメッセージの原因を順を追って特定して",
            ko: "이 오류 메시지의 원인을 단계별로 찾아 줘",
            es: "Analiza paso a paso este mensaje de error",
            fr: "Analyse étape par étape ce message d'erreur"
        ),

        // MARK: Lifestyle, Food & Travel (5)
        LocalizedEntry(
            id: "life_food", category: .lifestyle, icon: "fork.knife", preferredHours: 11...20,
            zhHans: "找找附近评分高的美食",
            zhHant: "找找附近評分高的美食",
            en: "Find great places to eat nearby",
            ja: "近くで評判のおいしいお店を探して",
            ko: "근처에서 평점 좋은 맛집 찾아 줘",
            es: "Busca buenos sitios para comer cerca",
            fr: "Trouve de bons endroits où manger à proximité"
        ),
        LocalizedEntry(
            id: "life_trip", category: .lifestyle, icon: "airplane", preferredHours: nil,
            zhHans: "规划三天两夜轻松短途游",
            zhHant: "規劃三天兩夜輕鬆短途遊",
            en: "Plan a relaxed 3-day weekend getaway",
            ja: "2泊3日のゆったり週末旅行を計画して",
            ko: "2박 3일 여유로운 근교 여행 일정 짜 줘",
            es: "Planifica una escapada relajada de 3 días",
            fr: "Planifie une escapade détente de 3 jours"
        ),
        LocalizedEntry(
            id: "life_dinner", category: .lifestyle, icon: "cup.and.saucer", preferredHours: 16...21,
            zhHans: "推荐几道快手家常晚餐",
            zhHant: "推薦幾道快手家常晚餐",
            en: "Suggest quick 15-minute weeknight meals",
            ja: "15分で作れる手軽な晩ごはんレシピを教えて",
            ko: "15분 만에 만드는 간단한 집밥 메뉴 추천해 줘",
            es: "Sugiere cenas rápidas en 15 minutos",
            fr: "Suggère des repas rapides en 15 minutes"
        ),
        LocalizedEntry(
            id: "life_stretch", category: .lifestyle, icon: "figure.walk", preferredHours: 7...11,
            zhHans: "10 分钟肩颈放松拉伸计划",
            zhHant: "10 分鐘肩頸放鬆伸展計畫",
            en: "Build a 10-minute desk stretch routine",
            ja: "10分でできる肩・首ほぐしストレッチを教えて",
            ko: "10분 만에 끝내는 목·어깨 스트레칭 루틴 짜 줘",
            es: "Crea una rutina de estiramientos de 10 minutos",
            fr: "Crée une routine d'étirements de 10 minutes"
        ),
        LocalizedEntry(
            id: "life_weekend", category: .lifestyle, icon: "map", preferredHours: nil,
            zhHans: "周末周边放松拍照好去处",
            zhHant: "週末周邊放鬆拍照好去處",
            en: "Suggest scenic spots to unwind this weekend",
            ja: "週末にのんびり写真を楽しめるスポットを探して",
            ko: "주말에 산책하고 사진 찍기 좋은 곳 추천해 줘",
            es: "Recomienda lugares tranquilos para este fin de semana",
            fr: "Propose des endroits sympas pour ce week-end"
        ),

        // MARK: Productivity, Docs & Design (5)
        LocalizedEntry(
            id: "prod_doc", category: .productivity, icon: "doc.richtext", preferredHours: 9...19,
            zhHans: "整理一份简洁的周报文档",
            zhHant: "整理一份簡潔的週報文件",
            en: "Turn my updates into a crisp weekly report",
            ja: "進捗メモからすっきりした週報を作って",
            ko: "업무 내용을 깔끔한 주간 보고서로 정리해 줘",
            es: "Convierte mis notas en un informe semanal claro",
            fr: "Transforme mes notes en un rapport hebdomadaire clair"
        ),
        LocalizedEntry(
            id: "prod_budget", category: .productivity, icon: "tablecells", preferredHours: nil,
            zhHans: "做一份月度收支预算表",
            zhHant: "做一份月度收支預算表",
            en: "Create a simple monthly budget tracker",
            ja: "シンプルな毎月の家計・予算管理表を作って",
            ko: "간단한 월간 예산·지출 관리표 만들어 줘",
            es: "Crea una tabla sencilla de presupuesto mensual",
            fr: "Crée un tableau simple de budget mensuel"
        ),
        LocalizedEntry(
            id: "prod_slides", category: .productivity, icon: "rectangle.on.rectangle.angled", preferredHours: nil,
            zhHans: "写一份 8 页产品 PPT 大纲",
            zhHant: "寫一份 8 頁產品 PPT 大綱",
            en: "Outline an 8-slide presentation deck",
            ja: "8枚のプレゼン資料の構成案を作って",
            ko: "8장짜리 발표 자료 목차를 구성해 줘",
            es: "Estructura una presentación de 8 diapositivas",
            fr: "Structure une présentation en 8 diapositives"
        ),
        LocalizedEntry(
            id: "prod_schedule", category: .productivity, icon: "calendar", preferredHours: 6...12,
            zhHans: "安排今天的高效日程表",
            zhHant: "安排今天的高效日程表",
            en: "Organize today's tasks into a focused schedule",
            ja: "今日のタスクを効率的なタイムスケジュールに組んで",
            ko: "오늘 할 일을 집중력 높은 시간표로 정리해 줘",
            es: "Organiza mis tareas de hoy en un horario enfocado",
            fr: "Organise mes tâches du jour en un planning efficace"
        ),
        LocalizedEntry(
            id: "prod_design", category: .productivity, icon: "paintbrush", preferredHours: nil,
            zhHans: "设计极简交互网页灵感",
            zhHant: "設計極簡互動網頁靈感",
            en: "Design a clean interactive web page concept",
            ja: "ミニマルで美しいWebページのコンセプトを考えて",
            ko: "미니멀하고 감각적인 웹페이지 콘셉트 잡아 줘",
            es: "Diseña el concepto de una web minimalista e interactiva",
            fr: "Imagine le concept d'une page web minimaliste"
        ),
        LocalizedEntry(
            id: "hot_pelican_bike", category: .productivity, icon: "bicycle", preferredHours: nil, isHot: true,
            zhHans: "写一个鹈鹕骑自行车",
            zhHant: "寫一個鵜鶘騎自行車",
            en: "Draw a pelican riding a bicycle",
            ja: "自転車に乗るペリカンを描いて",
            ko: "자전거 타는 펠리컨을 그려 줘",
            es: "Dibuja un pelícano montando en bicicleta",
            fr: "Dessine un pélican à vélo"
        ),
    ]

    /// Localized micro-badge label for featured hot starter prompts across all 7 languages.
    public static func hotBadgeLabel(language: AppLanguagePreference) -> String {
        switch L10n.resolve(language) {
        case .zhHans: return "热门"
        case .zhHant: return "熱門"
        case .en: return "Hot"
        case .ja: return "人気"
        case .ko: return "인기"
        case .es: return "Popular"
        case .fr: return "Populaire"
        }
    }

    /// Warm, airy Gemini-style empty-chat greeting across all 7 languages.
    public static func heroGreeting(nickname: String?, language: AppLanguagePreference) -> String {
        let name = nickname?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        switch L10n.resolve(language) {
        case .zhHans:
            return name.isEmpty ? "你好！今天有什么安排？" : "\(name)，你好！今天有什么安排？"
        case .zhHant:
            return name.isEmpty ? "你好！今天有什麼安排？" : "\(name)，你好！今天有什麼安排？"
        case .en:
            return name.isEmpty ? "Hello! Where should we start?" : "Hi \(name), what's on your mind?"
        case .ja:
            return name.isEmpty ? "こんにちは！今日は何をしましょう？" : "\(name)さん、今日は何をしましょう？"
        case .ko:
            return name.isEmpty ? "안녕하세요! 오늘 무엇을 해볼까요?" : "\(name)님, 오늘 어떤 계획이 있나요?"
        case .es:
            return name.isEmpty ? "¡Hola! ¿Qué planes tienes hoy?" : "Hola \(name), ¿qué planes tienes hoy?"
        case .fr:
            return name.isEmpty ? "Bonjour ! Par quoi commence-t-on ?" : "Bonjour \(name), qu'avez-vous prévu aujourd'hui ?"
        }
    }

    /// Samples `count` diverse starter prompts across distinct categories and icons.
    /// Avoids recently shown IDs (`excludingIds`) so every fresh chat rotates cleanly like Gemini.
    public static func sample(
        count: Int = 3,
        language: AppLanguagePreference,
        hour: Int = Calendar.current.component(.hour, from: Date()),
        excludingIds: Set<String> = [],
        seed: UInt64? = nil
    ) -> [ChatStarterPrompt] {
        guard count > 0 else { return [] }
        let resolved = L10n.resolve(language)
        var rng = SplitMix64(state: seed ?? UInt64.random(in: 1...UInt64.max))

        // Shuffle all 6 categories so every row represents a distinct domain & icon style.
        var categories = ChatStarterCategory.allCases
        for i in stride(from: categories.count - 1, through: 1, by: -1) {
            let j = rng.nextInt(upperBound: i + 1)
            categories.swapAt(i, j)
        }

        var chosen: [ChatStarterPrompt] = []
        var usedIcons: Set<String> = []

        for category in categories {
            if chosen.count >= count { break }
            let inCategory = catalog.filter { $0.category == category && !usedIcons.contains($0.icon) }
            let fresh = inCategory.filter { !excludingIds.contains($0.id) }
            let pool = fresh.isEmpty ? inCategory : fresh
            guard !pool.isEmpty else { continue }

            // Softly weight hot & time-relevant prompts without ever locking them into fixed slots.
            var weighted: [LocalizedEntry] = []
            for entry in pool {
                weighted.append(entry)
                if entry.isHot {
                    weighted.append(entry)
                    weighted.append(entry)
                }
                if let range = entry.preferredHours, range.contains(hour) {
                    weighted.append(entry)
                }
            }
            let picked = weighted[rng.nextInt(upperBound: weighted.count)]
            usedIcons.insert(picked.icon)
            chosen.append(picked.resolve(lang: resolved))
        }

        return chosen
    }
}

/// Cleanly appends dictated speech to an existing composer draft without overwriting it on silent stops.
public enum DictationTextMerger {
    private static let noLeadingSpaceSuffixes: Set<Character> = [
        " ", "\t", "\n", "。", "！", "？", "，", "、", "；", "：", "）", "】", "》", "”", "’", "!", "?", ".", ",",
    ]

    public static func merge(existing: String, spoken: String) -> String {
        let trimmedSpoken = spoken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedSpoken.isEmpty else { return existing }
        if existing.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return trimmedSpoken
        }
        if let last = existing.last, noLeadingSpaceSuffixes.contains(last) {
            return existing + trimmedSpoken
        }
        if let lastScalar = existing.unicodeScalars.last,
           let firstScalar = trimmedSpoken.unicodeScalars.first,
           isCJK(lastScalar) || isCJK(firstScalar) {
            return existing + trimmedSpoken
        }
        return existing + " " + trimmedSpoken
    }

    private static func isCJK(_ s: UnicodeScalar) -> Bool {
        switch s.value {
        case 0x4E00...0x9FFF, 0x3400...0x4DBF, 0x3040...0x30FF, 0xAC00...0xD7AF:
            return true
        default:
            return false
        }
    }
}

/// Low-latency streaming sentence chunker for Real-Time Live Voice TTS.
/// Extracts speakable clauses/sentences incrementally as tokens stream in, so TTS begins
/// speaking within ~300–500ms of the first token instead of waiting for the full reply.
public enum LiveVoiceSentenceChunker {
    public struct ExtractionResult: Equatable, Sendable {
        public let chunks: [String]
        public let nextSpokenCharCount: Int

        public init(chunks: [String], nextSpokenCharCount: Int) {
            self.chunks = chunks
            self.nextSpokenCharCount = nextSpokenCharCount
        }
    }

    private static let strongDelimiters: Set<Character> = ["。", "！", "？", "；", "!", "?", ";", "\n"]
    private static let softDelimiters: Set<Character> = ["，", ",", "：", ":", "、"]
    private static let trailingClosers: Set<Character> = ["”", "’", "\"", "'", "）", ")", "」", "』", "》", "】", "]"]

    /// Cleans Markdown while preserving line breaks as natural speech pauses so sentence boundaries remain stable during streaming.
    private static let codeRegex = try! NSRegularExpression(pattern: "```[\\s\\S]*?```", options: [])
    private static let linkRegex = try! NSRegularExpression(pattern: "\\[([^\\]]+)\\]\\([^\\)]+\\)", options: [])
    private static let hSpaceRegex = try! NSRegularExpression(pattern: "[ \\t]{2,}", options: [])
    private static let markdownPatterns = [
            "(?m)^#{1,6}\\s+",
            "(?m)^>\\s?",
            "(?m)^\\s*[-*+]\\s+",
            "[*_`~]+",
        ].map { try! NSRegularExpression(pattern: $0) }

    public static func cleanForStreamingSpeech(_ raw: String) -> String {
        var text = raw
        text = codeRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "\n")
        // Strip an unclosed trailing code fence while streaming
        if let openFenceRange = text.range(of: "```") {
            text = String(text[..<openFenceRange.lowerBound])
        }
        text = linkRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "$1")
        for regex in markdownPatterns {
            text = regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "")
        }
        // Normalize CRLF -> LF, collapse horizontal spaces without destroying newlines
        text = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        text = hSpaceRegex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: " ")
        return text
    }

    /// Extracts ready-to-speak sentence chunks starting from `spokenCharCount` in the cleaned stream.
    /// - Parameters:
    ///   - rawMarkdown: Full assistant message content accumulated so far.
    ///   - spokenCharCount: Character offset already consumed from previous cleaned output.
    ///   - flushAll: Pass `true` when streaming ends to flush any remaining trailing text.
    public static func extractReadyChunks(
        fromRawMarkdown rawMarkdown: String,
        spokenCharCount: Int,
        flushAll: Bool
    ) -> ExtractionResult {
        let cleaned = cleanForStreamingSpeech(rawMarkdown)
        let chars = Array(cleaned)
        let total = chars.count
        let start = min(max(0, spokenCharCount), total)
        guard start < total else {
            return ExtractionResult(chunks: [], nextSpokenCharCount: total)
        }

        var chunks: [String] = []
        var cursor = start
        var isFirstChunk = (spokenCharCount == 0)
        // Inline emotion cues like `[aggrieved, holding back tears]` must never be split at their inner comma.
        var bracketDepth = 0

        var i = start
        while i < total {
            let ch = chars[i]
            if ch == "[" {
                // 单次合成只能指定一种语气。转调或重置前先送出积压的短句，标签留给下一段。
                if bracketDepth == 0, i > cursor, let end = chars[i...].firstIndex(of: "]"),
                   end + 1 < total, chars[end + 1] != "(",
                   LiveEmotionCue.containsCue(String(chars[i...end])),
                   LiveEmotionCue.classifyCueBody(String(chars[(i + 1)..<end])) != .pause {
                    let pending = String(chars[cursor..<i]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if hasSpeakableContent(pending) {
                        chunks.append(pending)
                        cursor = i
                        isFirstChunk = false
                    }
                }
                bracketDepth += 1
                i += 1
                continue
            }
            if ch == "]" {
                // 完整链接已被替换为标题。半截 URL 的冒号不能推进朗读位置。
                if !flushAll, bracketDepth == 1, i + 1 < total, chars[i + 1] == "(" { break }
                bracketDepth = max(0, bracketDepth - 1)
                i += 1
                continue
            }
            if bracketDepth > 0 {
                i += 1
                continue
            }
            let isStrong: Bool
            if strongDelimiters.contains(ch) {
                isStrong = true
            } else if ch == "." {
                isStrong = isSafePeriodBoundary(chars: chars, index: i, flushAll: flushAll)
            } else {
                isStrong = false
            }

            let isSoft = !isStrong && softDelimiters.contains(ch)

            if isStrong || isSoft {
                var end = i + 1
                while end < total && trailingClosers.contains(chars[end]) {
                    end += 1
                }
                let slice = String(chars[cursor..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
                let units = speechUnits(slice)
                let shouldEmit: Bool
                if isStrong {
                    // First sentence flushes immediately (lowest TTFA). Afterwards, merge short sentences
                    // (< ~12 CJK chars) with the next one so there are fewer clip boundaries and steadier prosody.
                    shouldEmit = hasSpeakableContent(slice) && (isFirstChunk || units >= 24)
                } else if isFirstChunk {
                    // Ultra-low TTFA: flush the very first clause as soon as ~6 CJK chars or ~12 Latin chars hit a pause
                    shouldEmit = units >= 12
                } else {
                    // Subsequent clauses are synthesized in larger (~28 CJK chars) segments for natural flow
                    shouldEmit = units >= 56
                }

                if shouldEmit {
                    chunks.append(slice)
                    cursor = end
                    isFirstChunk = false
                    i = end
                    continue
                }
            }
            i += 1
        }

        if flushAll && cursor < total {
            let tail = String(chars[cursor..<total]).trimmingCharacters(in: .whitespacesAndNewlines)
            if hasSpeakableContent(tail) {
                chunks.append(tail)
            }
            cursor = total
        }

        return ExtractionResult(chunks: chunks, nextSpokenCharCount: cursor)
    }

    private static func isSafePeriodBoundary(chars: [Character], index: Int, flushAll: Bool) -> Bool {
        let prevIsDigit = index > 0 && chars[index - 1].isNumber
        let nextChar: Character? = (index + 1 < chars.count) ? chars[index + 1] : nil
        // Never split decimals or versions like 3.14 / v4.1 / iOS 26.1
        if prevIsDigit, let next = nextChar, next.isNumber {
            return false
        }
        // Avoid splitting mid-token domains/abbreviations while still streaming (e.g. "apple.com")
        if let next = nextChar {
            if next.isWhitespace || next == "\n" || trailingClosers.contains(next) || isCJK(next) {
                return true
            }
            return false
        }
        return flushAll
    }

    private static func isCJK(_ ch: Character) -> Bool {
        guard let scalar = ch.unicodeScalars.first else { return false }
        switch scalar.value {
        case 0x4E00...0x9FFF, 0x3400...0x4DBF, 0x3040...0x30FF, 0xAC00...0xD7AF:
            return true
        default:
            return false
        }
    }

    private static func speechUnits(_ text: String) -> Int {
        var units = 0
        var depth = 0
        for ch in text {
            if ch == "[" { depth += 1; continue }
            if ch == "]" { depth = max(0, depth - 1); continue }
            if depth > 0 { continue }
            if ch.isWhitespace { continue }
            if isCJK(ch) {
                units += 2
            } else if ch.isLetter || ch.isNumber {
                units += 1
            }
        }
        return units
    }

    private static func hasSpeakableContent(_ text: String) -> Bool {
        var depth = 0
        for ch in text {
            if ch == "[" { depth += 1; continue }
            if ch == "]" { depth = max(0, depth - 1); continue }
            if depth > 0 { continue }
            if ch.isLetter || ch.isNumber || isCJK(ch) { return true }
        }
        return false
    }
}

/// Pure, echo-aware Voice Barge-In classifier used during full-duplex Live Voice playback.
/// Rejects residual loudspeaker bleed that matches what the assistant is currently saying,
/// while triggering instant interruption (<200ms) the moment the user speaks new words.
public enum LiveVoiceBargeInFilter {
    private static let stopCommands: Set<String> = [
        "停", "停下", "停一下", "停下来", "先停一下", "好了停", "好了停一下", "别说了", "不要说了",
        "不用说了", "好了别说了", "打住", "闭嘴", "stop", "stop talking", "be quiet", "quiet",
    ]

    public static func isPureStopCommand(_ raw: String) -> Bool {
        stopCommands.contains(raw.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(.punctuationCharacters)).lowercased())
    }

    private static let interruptCommands: Set<String> = [
        "停", "等", "别", "换", "打断", "停下", "等等", "等一下", "不对", "不是", "好了", "够了", "闭嘴",
        "算了", "不用", "行了", "别说", "暂停", "打住",
        "stop", "wait", "hold", "pause", "no", "cancel", "quiet",
        "待って", "止めて", "잠깐", "멈춰",
    ]
    // 问候与语气词可以是正常转写，但不能像“停”一样跳过续声检查。
    fileprivate static let speechKeywords = interruptCommands.union([
        "喂", "先", "那个", "我想", "请问", "嗯", "哈喽", "你好", "hey", "excuse", "hello", "sorry",
    ])

    private static func speechText(_ text: String) -> String {
        let stripped = text.contains("<|")
            ? text.replacingOccurrences(of: #"<\|[^|]*\|>"#, with: "", options: .regularExpression)
            : text
        return stripped.lowercased()
    }

    public static func normalizedSpeechTokens(_ text: String) -> String {
        String(speechText(text).filter { $0.isLetter || $0.isNumber })
    }

    public static func isInterruptCommand(_ text: String) -> Bool {
        isPureStopCommand(text) || interruptCommands.contains(normalizedSpeechTokens(text))
    }

    /// 仅过滤语音识别的空结果和静音时常见的孤立冠词，保留单字口令。
    public static func hasRecognizedSpeech(_ text: String) -> Bool {
        let tokens = normalizedSpeechTokens(text)
        return !tokens.isEmpty && tokens != "the"
    }

    /// Removes a leading stretch of the user's transcript that is really loudspeaker echo of what the assistant
    /// was saying when the user interrupted (the barge-in pre-roll often captures the AI's last few words).
    /// - Returns: the transcript without the echoed prefix, or `""` when the whole transcript is echo.
    public static func stripLeadingEcho(userText: String, assistantSpoken: String) -> String {
        let trimmed = userText.trimmingCharacters(in: .whitespacesAndNewlines)
        let assistantNorm = normalizedSpeechTokens(assistantSpoken)
        guard !trimmed.isEmpty, assistantNorm.count >= 2 else { return trimmed }
        let chars = Array(trimmed)
        // Map each normalized token back to its index in the original transcript
        var normChars: [Character] = []
        var normToOriginal: [Int] = []
        for (idx, ch) in chars.enumerated() {
            let lower = Character(ch.lowercased())
            if lower.isLetter || lower.isNumber {
                normChars.append(lower)
                normToOriginal.append(idx)
            }
        }
        guard normChars.count >= 2 else { return trimmed }
        // Longest normalized prefix (>= 2 tokens) that appears verbatim inside the assistant's spoken text
        var echoLen = 0
        var len = normChars.count
        while len >= 2 {
            if assistantNorm.contains(String(normChars[0..<len])) {
                echoLen = len
                break
            }
            len -= 1
        }
        guard echoLen > 0 else { return trimmed }
        if echoLen == normChars.count { return "" }
        let restStart = normToOriginal[echoLen]
        let rest = String(chars[restStart...])
            .trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "，,。.！!？?、；;：:…")))
        // Keep the original if what remains is too short to be a real request (avoid eating the user's words)
        let remainder = normalizedSpeechTokens(rest)
        return remainder.count >= 2 || speechKeywords.contains(remainder) ? rest : trimmed
    }

    private static let digits: [Character: Int64] = [
        "零": 0, "〇": 0, "一": 1, "二": 2, "两": 2, "三": 3, "四": 4,
        "五": 5, "六": 6, "七": 7, "八": 8, "九": 9,
    ]
    private static let units: [Character: Int64] = ["十": 10, "百": 100, "千": 1000, "万": 10000]

    private static func decimalDigits(_ run: String) -> String {
        func literal() -> String {
            run.map { ch in digits[ch].map { String($0) } ?? String(ch) }.joined()
        }
        guard run.contains(where: { units[$0] != nil }) else { return literal() }

        // 万前后各限一个四位节，节内单位严格递减，避免畸形长串累乘溢出。
        var high: Int64 = 0
        var section: Int64 = 0
        var place: Int64 = 10000
        var pending: Int64?
        var zero = false
        for ch in run {
            if let digit = digits[ch] {
                guard pending == nil else { return literal() }
                if digit == 0 {
                    guard !zero, high + section > 0 else { return literal() }
                    zero = true
                } else {
                    pending = digit
                }
            } else if ch == "万" {
                guard high == 0, !zero || pending != nil else { return literal() }
                high = (section + (pending ?? 0)) * 10000
                guard high > 0 else { return literal() }
                section = 0
                place = 10000
                pending = nil
                zero = false
            } else if let unit = units[ch] {
                guard unit < place, pending != nil || (unit == 10 && section == 0 && !zero) else { return literal() }
                section += (pending ?? 1) * unit
                pending = nil
                place = unit
                zero = false
            }
        }
        guard !zero || pending != nil else { return literal() }
        // 末尾省略单位时，“一百五”按 150 读，“一百零五”按 105 读。
        return String(high + section + (pending ?? 0) * (zero ? 1 : place / 10))
    }

    public static func echoComparableTokens(_ text: String) -> String {
        var spoken = speechText(text)
        for unit in ["℃", "°c", "摄氏度", "℉", "°f", "华氏度"] {
            spoken = spoken.replacingOccurrences(of: unit, with: "度")
        }
        spoken = spoken.replacingOccurrences(of: #"(\d+(?:\.\d+)?)%"#, with: "百分之$1", options: .regularExpression)
        var result = ""
        var run = ""
        for ch in spoken {
            if digits[ch] != nil || units[ch] != nil {
                run.append(ch)
            } else {
                if !run.isEmpty {
                    result += decimalDigits(run)
                    run = ""
                }
                result.append(ch)
            }
        }
        if !run.isEmpty { result += decimalDigits(run) }
        let decimal = result.replacingOccurrences(of: #"(?<=[0-9])点(?=[0-9])"#, with: "", options: .regularExpression)
        return String(decimal.filter { $0.isLetter || $0.isNumber })
    }

    public static func phoneticSyllables(_ text: String) -> [String] {
        let comparable = echoComparableTokens(text)
        guard comparable.unicodeScalars.contains(where: { (0x4E00...0x9FFF).contains($0.value) }) else { return [] }
        let latin = NSMutableString(string: comparable)
        CFStringTransform(latin, nil, kCFStringTransformToLatin, false)
        CFStringTransform(latin, nil, kCFStringTransformStripDiacritics, false)
        return latin.lowercased.split(whereSeparator: \.isWhitespace).compactMap { part in
            let token = String(part.filter { $0.isASCII && ($0.isLetter || $0.isNumber) })
            return token.isEmpty ? nil : token
        }
    }

    private static func pairOverlap<T: Equatable>(_ user: [T], _ assistant: [T]) -> Double {
        let pairs = zip(assistant, assistant.dropFirst())
        let matched = zip(user, user.dropFirst()).count { pair in
            pairs.contains { $0 == pair }
        }
        return Double(matched) / Double(user.count - 1)
    }

    // 数字归一化后系统可能把“查一下”转写成 cha1xia，逐位比对时恢复数字两侧的音节边界。
    private static func positionalSyllables(_ syllables: [String]) -> [String] {
        syllables.flatMap { token -> [String] in
            guard token.contains(where: \.isNumber) else { return [token] }
            return token.replacingOccurrences(of: #"([0-9]+)"#, with: " $1 ", options: .regularExpression)
                .split(separator: " ").map(String.init)
        }
    }

    private static func areSimilarSyllables(_ lhs: String, _ rhs: String) -> Bool {
        if lhs == rhs { return true }
        let minLen = min(lhs.count, rhs.count)
        if minLen >= 2 && (lhs.hasPrefix(rhs) || rhs.hasPrefix(lhs)) { return true }
        guard let lf = lhs.first, let rf = rhs.first, lf == rf, minLen >= 2, abs(lhs.count - rhs.count) <= 1 else {
            return false
        }
        // 首字母相同且仅相差一个字符，例如 wo/wa、ni/nin、zhe/zhi。
        let a = Array(lhs), b = Array(rhs)
        if a.count == b.count {
            return zip(a, b).count(where: !=) == 1
        }
        let shorter = a.count < b.count ? a : b
        let longer = a.count < b.count ? b : a
        var i = 0, j = 0, diffs = 0
        while i < shorter.count && j < longer.count {
            if shorter[i] == longer[j] {
                i += 1
            } else {
                diffs += 1
                if diffs > 1 { return false }
            }
            j += 1
        }
        return true
    }

    private static func isEchoedPureStop(_ userText: String, assistantSpoken: String) -> Bool {
        let uNorm = normalizedSpeechTokens(userText)
        guard uNorm.count >= 2 else { return false }
        let recent80 = String(echoComparableTokens(assistantSpoken).suffix(80))
        return recent80.contains(echoComparableTokens(userText))
    }

    public static func isLikelyAssistantEcho(userText: String, assistantSpoken: String) -> Bool {
        let user = userText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard hasRecognizedSpeech(user) else { return false }
        let aComp = echoComparableTokens(assistantSpoken)
        guard aComp.count >= 2 else { return false }
        if isPureStopCommand(user) { return isEchoedPureStop(user, assistantSpoken: assistantSpoken) }

        // 先比对完整转写，避免剥离前缀后丢失单位或同音字的上下文。
        let fullUComp = echoComparableTokens(user)
        if fullUComp.count >= 2 && aComp.contains(fullUComp) { return true }
        let aSyl = phoneticSyllables(assistantSpoken)
        let fullUSyl = phoneticSyllables(user)
        if fullUSyl.count >= 3, aSyl.indices.contains(where: { aSyl[$0...].starts(with: fullUSyl) }) { return true }

        let stripped = stripLeadingEcho(userText: user, assistantSpoken: assistantSpoken)
        guard hasRecognizedSpeech(stripped) else { return true }
        if stripped != user && isPureStopCommand(stripped) {
            return isEchoedPureStop(stripped, assistantSpoken: assistantSpoken)
        }

        let sanitized = LiveUtteranceSanitizer.recognizedInput(stripped, interrupted: true)
        let target = sanitized.replacesTurn ? sanitized.text : stripped
        let uComp = echoComparableTokens(target)
        guard uComp.count >= 2 else { return false }
        if aComp.contains(uComp) { return true }
        let uChars = Array(uComp)
        let aChars = Array(aComp)
        if sanitized.replacesTurn {
            return uChars.count >= 4 && pairOverlap(uChars, aChars) >= 0.75
        }
        if uChars.count == 3, !uChars[1].isASCII,
           let leadInitial = phoneticSyllables(String(uChars[0])).first?.first {
            for idx in aChars.indices.dropFirst().dropLast()
                where aChars[idx] == uChars[1] && aChars[idx + 1] == uChars[2] {
                if phoneticSyllables(String(aChars[idx - 1])).first?.first == leadInitial { return true }
            }
        }
        if uChars.count >= 4, pairOverlap(uChars, aChars) >= 0.65 { return true }

        let uSyl = phoneticSyllables(target)
        if uSyl.count >= 3, aSyl.indices.contains(where: { aSyl[$0...].starts(with: uSyl) }) { return true }
        if uSyl.count >= 4 && pairOverlap(uSyl, aSyl) >= 0.65 { return true }
        let userPositions = positionalSyllables(uSyl)
        guard userPositions.count >= 5 else { return false }
        let assistantPositions = positionalSyllables(aSyl)
        if assistantPositions.count >= userPositions.count {
            window: for start in 0...(assistantPositions.count - userPositions.count) {
                var exactMatches = 0
                for offset in userPositions.indices {
                    let lhs = userPositions[offset], rhs = assistantPositions[start + offset]
                    if lhs == rhs {
                        exactMatches += 1
                    } else if !areSimilarSyllables(lhs, rhs) {
                        continue window
                    }
                }
                if Double(exactMatches) / Double(userPositions.count) >= 0.80 { return true }
            }
        }
        return false
    }

    public static func shouldTriggerBargeIn(
        userPartial: String, assistantSpoken: String, playbackActive: Bool = false
    ) -> Bool {
        guard hasRecognizedSpeech(userPartial) else { return false }
        if isPureStopCommand(userPartial) { return !isEchoedPureStop(userPartial, assistantSpoken: assistantSpoken) }
        let assistantNorm = normalizedSpeechTokens(assistantSpoken)
        if assistantNorm.isEmpty {
            let uNorm = normalizedSpeechTokens(userPartial)
            if playbackActive { return isInterruptCommand(userPartial) }
            return speechKeywords.contains(uNorm) || uNorm.count >= 2
        }
        if isLikelyAssistantEcho(userText: userPartial, assistantSpoken: assistantSpoken) { return false }
        let newWords = stripLeadingEcho(userText: userPartial, assistantSpoken: assistantSpoken)
        guard hasRecognizedSpeech(newWords) else { return false }
        if isPureStopCommand(newWords) { return !isEchoedPureStop(newWords, assistantSpoken: assistantSpoken) }
        let userNorm = normalizedSpeechTokens(newWords)
        let recentAssistant = assistantNorm.count > 80 ? String(assistantNorm.suffix(80)) : assistantNorm
        if speechKeywords.contains(userNorm) {
            return !(userNorm.count <= 1 && recentAssistant.contains(userNorm))
        }
        guard userNorm.count >= 2 else { return false }
        return !isLikelyAssistantEcho(userText: newWords, assistantSpoken: assistantSpoken)
    }
}

/// 在同一线性尺度比较降音前后的能量。两者都可能超过 1，截幅会掩盖外放衰减。
public enum LiveVoiceDuckRatioVerifier {
    public static func shouldConfirmHumanBargeIn(
        preDuckRMS: Double,
        postDuckRMS: Double,
        noiseFloor: Double,
        sensitivity: VoiceBargeInSensitivity
    ) -> Bool {
        guard sensitivity != .tapOnly else { return false }
        guard preDuckRMS > 0.01 else { return false }

        let minPostFloorMargin: Double = (sensitivity == .sensitive) ? 0.07 : 0.09
        let minAbsPostRMS: Double = (sensitivity == .sensitive) ? 0.17 : 0.22
        let minRetentionRatio: Double = (sensitivity == .sensitive) ? 0.48 : 0.56

        guard postDuckRMS >= max(minAbsPostRMS, noiseFloor + minPostFloorMargin) else {
            return false
        }
        let ratio = postDuckRMS / preDuckRMS
        return ratio >= minRetentionRatio
    }
}

/// Combines SenseVoice 5-language offline ASR (instant ZH/EN/JA/KO auto-detection) with Apple's full neural
/// `SFSpeechRecognizer` (superior Chinese homophone, punctuation, and mixed proper-noun accuracy like "NS2"/"Switch"):
/// - When the user speaks in the primary Apple ASR language (e.g. Chinese or ZH+EN), prefers Apple's higher-accuracy
///   neural transcript whenever it captured a complete utterance.
/// - When the user switches to another language (e.g. Japanese / Korean / fluent English), immediately uses SenseVoice!
public enum LiveVoiceASRFusion {
    public struct FusedTranscript: Sendable, Equatable {
        public let text: String
        public let language: LiveDetectedLanguage
        public let source: String
        public var replacesTurn: Bool { LiveUtteranceSanitizer.recognizedInput(text, interrupted: true).replacesTurn }

        public init(text: String, language: LiveDetectedLanguage, source: String) {
            self.text = text
            self.language = language
            self.source = source
        }
    }

    /// True only when the transcript contains at least one real letter or digit (ignoring SenseVoice
    /// `<|...|>` control tokens, whitespace, and bare punctuation like `"."`, `"。"`, `"..."`, `"?"`).
    public static func hasMeaningfulSpeechContent(_ raw: String) -> Bool {
        !LiveVoiceBargeInFilter.normalizedSpeechTokens(raw).isEmpty
    }

    public static func selectBestTranscript(
        senseVoiceText: String?,
        senseVoiceLanguage: LiveDetectedLanguage?,
        appleText: String?,
        appleLocaleIdentifier: String,
        appleReportedNoSpeech: Bool = false
    ) -> FusedTranscript? {
        func candidate(_ text: String?) -> String {
            let value = (text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return LiveVoiceBargeInFilter.hasRecognizedSpeech(value) ? value : ""
        }
        let sv = candidate(senseVoiceText)
        let ap = candidate(appleText)

        if sv.isEmpty && ap.isEmpty {
            return nil
        }

        let applePrimaryLang = primaryLanguage(forLocaleId: appleLocaleIdentifier)

        // If SenseVoice produced nothing (e.g. very soft utterance), trust Apple Neural ASR if substantive
        if sv.isEmpty {
            let detected = LiveSpeechLanguageDetector.detect(text: ap)
            return FusedTranscript(text: ap, language: detected, source: "apple_fallback")
        }

        let svLang = senseVoiceLanguage ?? LiveSpeechLanguageDetector.detect(text: sv)

        // 只有 Apple 明确判定无语音时，才抑制另一引擎单独产生的短碎片。离线场景不依赖 Apple。
        if appleReportedNoSpeech && ap.isEmpty {
            let tokens = LiveVoiceBargeInFilter.normalizedSpeechTokens(sv)
            let shortWord = tokens.count <= 2 || (tokens.count <= 4 && tokens.allSatisfy(\.isASCII))
            if shortWord && !LiveVoiceBargeInFilter.speechKeywords.contains(tokens) { return nil }
        }

        // If user switched to a foreign language (e.g. Japanese / Korean / pure English while Apple ASR is zh-CN),
        // ALWAYS trust SenseVoice's multilingual recognition so mid-conversation language switching works seamlessly!
        if svLang != applePrimaryLang {
            return FusedTranscript(text: sv, language: svLang, source: "sensevoice_multilingual")
        }

        // Same language as Apple's full neural ASR (e.g. Chinese / ZH+EN mixed):
        // Prefer Apple's cloud neural model whenever it captured a complete non-truncated transcript!
        if !ap.isEmpty {
            let svTokens = LiveVoiceBargeInFilter.normalizedSpeechTokens(sv)
            let apTokens = LiveVoiceBargeInFilter.normalizedSpeechTokens(ap)
            let minExpected = max(1, Int(ceil(Double(svTokens.count) * 0.75)))
            // Apple 并行识别在切入聆听后才启动，可能只听到插话口令之后的内容。
            let remainder = LiveUtteranceSanitizer.stripInterruptPreamble(sv)
            let body = LiveVoiceBargeInFilter.normalizedSpeechTokens(remainder)
            if remainder != sv && (body.hasSuffix(apTokens) || !apTokens.hasPrefix(body.prefix(2))) {
                return FusedTranscript(text: sv, language: svLang, source: "sensevoice")
            }
            if svTokens.hasSuffix(apTokens),
               LiveVoiceBargeInFilter.speechKeywords.contains(String(svTokens.dropLast(apTokens.count))) {
                return FusedTranscript(text: sv, language: svLang, source: "sensevoice")
            }
            if apTokens.count >= minExpected {
                // 提交层只接收文本，保留原口令供其识别换轮意图。
                let prefix = remainder != sv && LiveUtteranceSanitizer.stripInterruptPreamble(ap) == ap
                    ? String(sv.dropLast(remainder.count)) : ""
                return FusedTranscript(text: prefix + ap, language: svLang, source: "apple_neural")
            }
        }

        return FusedTranscript(text: sv, language: svLang, source: "sensevoice")
    }

    private static func primaryLanguage(forLocaleId id: String) -> LiveDetectedLanguage {
        let lower = id.replacingOccurrences(of: "_", with: "-").lowercased()
        if lower.hasPrefix("zh") { return .zh }
        if lower.hasPrefix("ja") { return .ja }
        if lower.hasPrefix("ko") { return .ko }
        if lower.hasPrefix("es") { return .es }
        if lower.hasPrefix("fr") { return .fr }
        return .en
    }
}

/// Spoken turn language automatically detected from SenseVoice ASR tags or Unicode script analysis,
/// driving per-turn LLM reply language lock and automatic multilingual TTS engine routing.
public enum LiveDetectedLanguage: String, Codable, Sendable, CaseIterable, Equatable {
    case zh
    case en
    case ja
    case ko
    case es
    case fr

    public var speechLocale: Locale {
        switch self {
        case .zh: return Locale(identifier: "zh-CN")
        case .en: return Locale(identifier: "en-US")
        case .ja: return Locale(identifier: "ja-JP")
        case .ko: return Locale(identifier: "ko-KR")
        case .es: return Locale(identifier: "es-ES")
        case .fr: return Locale(identifier: "fr-FR")
        }
    }

    public var appLanguage: AppLanguagePreference {
        switch self {
        case .zh: return .zhHans
        case .en: return .en
        case .ja: return .ja
        case .ko: return .ko
        case .es: return .es
        case .fr: return .fr
        }
    }

    public var badgeLabel: String {
        switch self {
        case .zh: return "中"
        case .en: return "EN"
        case .ja: return "日本語"
        case .ko: return "한국어"
        case .es: return "ES"
        case .fr: return "FR"
        }
    }

    public var llmReplyDirective: String {
        llmReplyDirective(isUserLocked: false)
    }

    public func llmReplyDirective(isUserLocked: Bool) -> String {
        if isUserLocked {
            switch self {
            case .zh:
                return "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): The user explicitly asked YOU to reply in Chinese even if they speak another language. Reply ONLY in natural spoken Chinese starting RIGHT NOW (including any confirmation). Do NOT ask the user to change the language they speak."
            case .en:
                return "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): The user explicitly asked YOU to reply in English while they may continue speaking Chinese or another language. Reply ONLY in natural spoken English starting RIGHT NOW (even your confirmation like 'Got it' MUST be in English, NOT Chinese). Do NOT ask the user to speak English."
            case .ja:
                return "USER-REQUESTED REPLY LANGUAGE (MANDATORY — ACTIVE IMMEDIATELY ON THIS VERY TURN): ユーザーは返答言語として日本語を指定しました。中国語の文字・単語・前置き（「好的」「抱歉」など）を一切使わず、この返答の最初の一文字から最後まで必ず自然な話し言葉の日本語（ひらがな・カタカナを含む）のみで返答してください。ユーザーは中国語のまま話して構いません。"
            case .ko:
                return "USER-REQUESTED REPLY LANGUAGE (MANDATORY — ACTIVE IMMEDIATELY ON THIS VERY TURN): 사용자가 한국어로 답변하도록 지정했습니다. 중국어를 단 한 글자도 쓰지 말고, 지금 이 답변의 첫 글자부터 끝까지 자연스러운 구어체 한국어(한글)로만 답변하세요."
            case .es:
                return "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): Reply ONLY in natural spoken Spanish starting RIGHT NOW, even if the user keeps speaking Chinese or another language."
            case .fr:
                return "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): Réponds UNIQUEMENT en français naturel dès CETTE réponse, même si l'utilisateur continue à parler chinois ou une autre langue."
            }
        }
        switch self {
        case .zh:
            return "LANGUAGE MATCHING: The user just spoke in Chinese. Reply in natural spoken Chinese by default — HOWEVER, if the user explicitly asks you to reply, speak, or translate in another language (e.g. '我说中文你说英文'), ALWAYS follow the user's explicit target language instead."
        case .en:
            return "LANGUAGE MATCHING: The user just spoke in English. Reply ONLY in natural spoken English (do NOT reply in Chinese), unless the user explicitly asks you to reply in another language."
        case .ja:
            return "LANGUAGE MATCHING: ユーザーは日本語で話しました。自然な話し言葉の日本語のみで返答してください（ユーザーが明示的に別言語での返答を求めた場合を除く）。"
        case .ko:
            return "LANGUAGE MATCHING: 사용자가 한국어로 말했습니다. 자연스러운 구어체 한국어로만 답변하세요 (사용자가 다른 언어로 답변을 명시적으로 요청한 경우 제외)."
        case .es:
            return "LANGUAGE MATCHING: The user just spoke in Spanish. Reply ONLY in natural spoken Spanish unless they explicitly request another language."
        case .fr:
            return "LANGUAGE MATCHING: The user just spoke in French. Reply ONLY in natural spoken French unless they explicitly request another language."
        }
    }

    /// Wire-only hint appended ONLY to the HTTP request body (never displayed in the UI),
    /// preventing Chinese-heavy models from reverting to earlier turns' language.
    public var wireLanguageHint: String {
        wireLanguageHint(isUserLocked: false)
    }

    public func wireLanguageHint(isUserLocked: Bool) -> String {
        if isUserLocked {
            switch self {
            case .zh: return "[用户已指定你从本轮起立刻用中文回复：请严格仅用自然中文口语回答]"
            case .en: return "[ACTIVE IMMEDIATELY ON THIS REPLY: Reply strictly in natural spoken English right now (do NOT confirm in Chinese, and do NOT tell the user to speak English — they may speak Chinese)]"
            case .ja: return "[重要・今すぐ日本語のみで返答：『好的』『抱歉』など中国語は一切禁止。最初から最後までひらがな・カタカナを含む自然な日本語のみで答えてください]"
            case .ko: return "[중요・지금 즉시 한국어로만 답변: 중국어 금지, 처음부터 끝까지 자연스러운 한글 구어체로만 답하세요]"
            case .es: return "[Responde ahora mismo únicamente en español natural]"
            case .fr: return "[Réponds dès maintenant uniquement en français naturel]"
            }
        }
        switch self {
        case .zh: return "[默认用自然中文口语回复；若用户明确要求用其他语言回复，请严格改用用户指定的语言]"
        case .en: return "[Reply strictly in natural spoken English only unless user explicitly asked for another language]"
        case .ja: return "[必ず自然な話し言葉の日本語のみで返答してください]"
        case .ko: return "[반드시 자연스러운 구어체 한국어로만 답변하세요]"
        case .es: return "[Responde únicamente en español natural]"
        case .fr: return "[Réponds uniquement en français naturel]"
        }
    }

    /// True when ZH/EN-only on-device packs (Kokoro ZH-EN / ZipVoice ZH-EN) can natively synthesize this language.
    public var supportedByZhEnOnlyTTS: Bool {
        self == .zh || self == .en
    }
}

/// Detects explicit user directives controlling the AI's reply language in Live Voice mode
/// (e.g. "我说中文，你说英文", "以后用日语回复我", "Reply in English from now on", "恢复自动语言").
public enum LiveReplyLanguageDirective: Sendable, Equatable {
    case lockReplyLanguage(LiveDetectedLanguage)
    case resetToAutoMatch
    case oneTurnFlexible
    case none

    public struct Resolution: Sendable, Equatable {
        public let directive: LiveReplyLanguageDirective
        public let nextSessionOverride: LiveDetectedLanguage?
        /// Target language enforced on the LLM/Weather/TTS for this turn (`nil` on `.oneTurnFlexible` so the LLM can answer cross-language freely).
        public let effectiveReplyLanguage: LiveDetectedLanguage?
        public let isUserLocked: Bool
    }

    /// Resolves how a new spoken utterance updates the persistent session override and this turn's reply language.
    public static func resolve(
        utterance: String,
        spokenLanguage: LiveDetectedLanguage,
        currentSessionOverride: LiveDetectedLanguage?
    ) -> Resolution {
        let directive = detect(in: utterance)
        switch directive {
        case let .lockReplyLanguage(target):
            return Resolution(
                directive: directive,
                nextSessionOverride: target,
                effectiveReplyLanguage: target,
                isUserLocked: true
            )
        case .resetToAutoMatch:
            return Resolution(
                directive: directive,
                nextSessionOverride: nil,
                effectiveReplyLanguage: spokenLanguage,
                isUserLocked: false
            )
        case .oneTurnFlexible:
            return Resolution(
                directive: directive,
                nextSessionOverride: currentSessionOverride,
                effectiveReplyLanguage: nil,
                isUserLocked: false
            )
        case .none:
            if let locked = currentSessionOverride {
                return Resolution(
                    directive: .none,
                    nextSessionOverride: locked,
                    effectiveReplyLanguage: locked,
                    isUserLocked: true
                )
            }
            return Resolution(
                directive: .none,
                nextSessionOverride: nil,
                effectiveReplyLanguage: spokenLanguage,
                isUserLocked: false
            )
        }
    }

    private static let resetPatterns = [
            #"恢复.{0,4}(自动|正常|默认).{0,4}(语言|切换|对话)"#,
            #"我说什么(语言)?你(就)?说什么"#,
            #"我说啥你(就)?说啥"#,
            #"(取消|关闭|解除|停止).{0,4}(英文|英语|日语|日文|韩语|韩文|法语|西语|西班牙语|外语).{0,4}(模式|限制|回复|回答)?"#,
            #"(不用|不要|别)(一直|再|只)?(说|讲|用)(英文|英语|日语|日文|韩语|韩文|法语|西班牙语)了?"#,
            #"match\s+my\s+language"#,
            #"auto(\s|-)?(detect|switch)?\s+language"#,
            #"stop\s+(speaking|replying\s+in|answering\s+in)\s+(english|chinese|mandarin|japanese|korean|spanish|french)"#,
            #"back\s+to\s+(auto|normal)(\s+language)?"#,
        ].map { try! NSRegularExpression(pattern: $0, options: [.caseInsensitive]) }
    private static let zhPairedPattern = try! NSRegularExpression(pattern: #"(?:我(?:说|讲|用)[^，,。；;！？!?\n]{0,16}[，,、\s]*(?:然后|而)?你|你(?:就|以后|接下来|全程|只|都|来|负责|帮我|给我)?)\s*(?:也|就|只|一直|全程|改|换|切|可以|请)?\s*(?:说|讲|用|改用|换成|切换成|切换为|改成|回复|回答|回|答|聊)\s*(?:一下|一点|纯|的)?\s*(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)"#, options: [.caseInsensitive])
    private static let enPairedPattern = try! NSRegularExpression(pattern: #"(?:you\s+(?:only\s+)?(?:speak|reply|answer|respond|talk)|(?:reply|answer|respond)\s+(?:to\s+me\s+)?(?:only\s+)?)(?:in\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)\b"#, options: [.caseInsensitive])
    private static let oneTurnPatterns = [
            #"(怎么说|怎么读|怎么念|怎么写|怎么表达|怎么翻译|翻译成|译成|什么意思)"#,
            #"(how\s+do\s+you\s+say|how\s+to\s+say|translate\s+.*\s+(?:to|into)|what\s+is\s+.*\s+in\s+(?:english|chinese|japanese|korean|spanish|french))"#,
        ].map { try! NSRegularExpression(pattern: $0, options: [.caseInsensitive]) }
    private static let zhDirectPatterns = [
            #"(?:请|以后|接下来|从现在(?:起|开始)?|一直|全程|现在|麻烦|可以|能不能|帮我|给我|咱们|我们|不是要|怎么不|为什么不|为啥不|说好|让你|叫你|要你|我要你|回答我|回复我|直接|重新|再|赶快|快|得|要).{0,10}(?:用|说|讲|改用|改为|改成|换成|换用|切换成|切换为|切回|切到)\s*(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)"#,
            #"(?:只|全|改|换|切)?(?:用|改用|换成|切换成|切换为|切回|切到)(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)\s*(?:来|再|重新|给我|帮我|跟我)?\s*(?:回复|回答|说|讲|念|读|播报|聊|聊天|对话|交流|一遍|一下|吧|好吗|可以吗|行吗|吗|嘛|哦|啊|$)"#,
            #"(?:^|[，,。；;！？!?\s])(?:只|全|改|换|切)?(?:说|讲)(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)(?:回复|回答|聊天|对话|跟我聊|交流|吧|好吗|可以吗|行吗|吗|嘛|哦|啊|$)"#,
            #"(?:^|[，,。；;！？!?\s])(?:请|直接|全部|全都|都|只)?(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)(?:回复|回答)(?:我|吧|一下|好吗|可以吗|$)"#,
            #"(?:练|练习)(英文|英语|日语|日文|韩语|韩文|法语|法文|西班牙语|西语)(?:口语|对话|听力)"#,
        ].map { try! NSRegularExpression(pattern: $0, options: [.caseInsensitive]) }
    private static let enDirectPatterns = [
            #"(?:switch|change)(?:\s+(?:your\s+)?(?:language|replies|responses))?\s+to\s+(english|chinese|mandarin|japanese|korean|spanish|french)\b"#,
            #"(?:please\s+|supposed\s+to\s+)?(?:speak|talk|say\s+(?:it|that)|repeat(?:\s+(?:it|that))?|answer(?:\s+me)?|reply(?:\s+to\s+me)?)\s+(?:to\s+me\s+)?(?:only\s+)?(?:in\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)(?:\s+only|\s+please|\s+from\s+now\s+on|\s+to\s+me|\s+again|[.!?\s]*$)"#,
            #"use\s+(?:only\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)\s+(?:from\s+now\s+on|for\s+(?:your\s+)?replies|to\s+reply|to\s+answer)"#,
        ].map { try! NSRegularExpression(pattern: $0, options: [.caseInsensitive]) }
    private static let jaPattern = try! NSRegularExpression(pattern: #"(英語|えいご|中国語|ちゅうごくご|日本語|にほんご|韓国語|かんこくご|フランス語|スペイン語)で(?:話して|はなして|答えて|こたえて|返して|かえして|返信|会話)"#, options: [.caseInsensitive])
    private static let koPattern = try! NSRegularExpression(pattern: #"(영어|중국어|일본어|한국어|프랑스어|스페인어)로\s*(?:말해|대답해|답해|대화)"#, options: [.caseInsensitive])
    private static let persistentCue = try! NSRegularExpression(pattern: #"(以后|接下来|从现在|一直|全程|一直用|跟我聊|跟我对话|练口语|陪我练|from\s+now\s+on|always\s+reply)"#, options: [.caseInsensitive])
    private static let selfDescription = try! NSRegularExpression(pattern: #"我(?:只|只会|会|不会|不懂|听不懂|说不好|能|习惯|正在学|学过)(?:说|讲|用)?(?:英文|英语|中文|汉语|普通话|日语|日文|韩语|韩文|法语|西班牙语)"#, options: [.caseInsensitive])
    private static let replyCue = try! NSRegularExpression(pattern: #"(你|回复|回答|切换|改用|换成|练|对话|以后|接下来|不是要|重新|再说|播报)"#, options: [.caseInsensitive])

    public static func detect(in rawText: String) -> LiveReplyLanguageDirective {
        let text = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return .none }
        let lower = text.lowercased()

        // 1. Explicit reset / cancel persistent language override
        if resetPatterns.contains(where: { matches($0, in: lower) }) {
            return .resetToAutoMatch
        }

        // 2. Asymmetric paired bilingual directives ("我说中文，你说英文" / "我说英语我说中文你说的英语" / "I speak Chinese, you speak English")
        // Always capture the FINAL clause governed by "你" / "you" / "reply" / "answer" (tolerating optional "的" from ASR)!
        if let langToken = lastCapture(zhPairedPattern, in: lower), let lang = parseLanguageToken(langToken) {
            return .lockReplyLanguage(lang)
        }

        if let langToken = lastCapture(enPairedPattern, in: lower), let lang = parseLanguageToken(langToken) {
            return .lockReplyLanguage(lang)
        }

        // 3. One-off translation / "how do you say X in Y?" questions (do NOT lock the session, and do NOT force Chinese-only!)
        let hasPersistentCue = matches(persistentCue, in: lower)
        if !hasPersistentCue && oneTurnPatterns.contains(where: { matches($0, in: lower) }) {
            return .oneTurnFlexible
        }

        // 4. Direct persistent AI reply language directives ("以后用英文回答", "请说英文", "用日语跟我对话", "Switch to English", "英語で答えて", "영어로 대답해")
        for pat in zhDirectPatterns {
            if let langToken = lastCapture(pat, in: lower), let lang = parseLanguageToken(langToken) {
                // Guard against statements about the user's own language ("我只会说中文" / "我说英文") without AI reply cue
                if matches(selfDescription, in: lower)
                    && !matches(replyCue, in: lower) {
                    continue
                }
                return .lockReplyLanguage(lang)
            }
        }

        for pat in enDirectPatterns {
            if let langToken = lastCapture(pat, in: lower), let lang = parseLanguageToken(langToken) {
                return .lockReplyLanguage(lang)
            }
        }

        if let langToken = lastCapture(jaPattern, in: text), let lang = parseLanguageToken(langToken) {
            return .lockReplyLanguage(lang)
        }

        if let langToken = lastCapture(koPattern, in: text), let lang = parseLanguageToken(langToken) {
            return .lockReplyLanguage(lang)
        }

        return .none
    }

    private static func parseLanguageToken(_ raw: String) -> LiveDetectedLanguage? {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        switch t {
        case "英文", "英语", "美式英语", "英式英语", "english", "英語", "えいご", "영어":
            return .en
        case "中文", "汉语", "普通话", "国语", "chinese", "mandarin", "中国語", "ちゅうごくご", "중국어":
            return .zh
        case "日语", "日文", "japanese", "日本語", "にほんご", "일본어":
            return .ja
        case "韩语", "韩文", "朝鲜语", "korean", "韓国語", "かんこくご", "한국어":
            return .ko
        case "法语", "法文", "french", "フランス語", "프랑스어":
            return .fr
        case "西班牙语", "西语", "spanish", "スペイン語", "스페인어":
            return .es
        default:
            return nil
        }
    }

    private static func matches(_ re: NSRegularExpression, in text: String) -> Bool {
        let ns = text as NSString
        return re.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)) != nil
    }

    private static func lastCapture(_ re: NSRegularExpression, in text: String) -> String? {
        let ns = text as NSString
        let all = re.matches(in: text, range: NSRange(location: 0, length: ns.length))
        guard let m = all.last, m.numberOfRanges >= 2, m.range(at: 1).location != NSNotFound else { return nil }
        return ns.substring(with: m.range(at: 1))
    }
}

/// Deterministic, zero-latency spoken language classifier combining SenseVoice `<|lang|>` tags with Unicode script verification.
public enum LiveSpeechLanguageDetector {
    /// Verifies that generated prose actually matches the requested target script (preventing models from
    /// slipping back into Chinese when locked to Japanese, Korean, or English!).
    public static func matchesExpectedLanguage(_ text: String, expected: LiveDetectedLanguage) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        var kana = 0
        var hangul = 0
        var han = 0
        var latin = 0
        for scalar in trimmed.unicodeScalars {
            let v = scalar.value
            if (0x3040...0x30FF).contains(v) { kana += 1 }
            else if (0xAC00...0xD7AF).contains(v) || (0x1100...0x11FF).contains(v) { hangul += 1 }
            else if (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v) { han += 1 }
            else if (0x0041...0x005A).contains(v) || (0x0061...0x007A).contains(v) { latin += 1 }
        }
        switch expected {
        case .ja:
            // Genuine Japanese sentences ALWAYS include Hiragana/Katakana particles or verb endings
            return kana >= 2
        case .ko:
            return hangul >= 2
        case .en, .es, .fr:
            return latin >= 6 && latin > han * 2
        case .zh:
            return han >= 2 || (han + latin) >= 2
        }
    }

    public static func detect(text: String, asrLangTag: String? = nil) -> LiveDetectedLanguage {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)

        var kanaCount = 0
        var hangulCount = 0
        var hanCount = 0
        var latinCount = 0
        for scalar in trimmed.unicodeScalars {
            let v = scalar.value
            if (0x3040...0x309F).contains(v) || (0x30A0...0x30FF).contains(v) || (0x31F0...0x31FF).contains(v) {
                kanaCount += 1
            } else if (0xAC00...0xD7AF).contains(v) || (0x1100...0x11FF).contains(v) {
                hangulCount += 1
            } else if (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v) {
                hanCount += 1
            } else if (0x0041...0x005A).contains(v) || (0x0061...0x007A).contains(v) || (0x00C0...0x024F).contains(v) {
                latinCount += 1
            }
        }

        // 1. Unmistakable script overrides (Kana => Japanese, Hangul => Korean)
        if kanaCount >= 1 && kanaCount >= hangulCount {
            return .ja
        }
        if hangulCount >= 1 {
            return .ko
        }

        // 2. Trust SenseVoice native acoustic language tag when consistent with script
        if let rawTag = asrLangTag?.lowercased() {
            let clean = rawTag
                .replacingOccurrences(of: "<|", with: "")
                .replacingOccurrences(of: "|>", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            switch clean {
            case "ja", "jp":
                if hanCount > 0 || kanaCount > 0 { return .ja }
            case "ko", "kr":
                if hangulCount > 0 { return .ko }
            case "en":
                if latinCount > 0 && hanCount == 0 { return .en }
                if latinCount >= hanCount * 3 { return .en }
            case "zh", "yue", "cn":
                if hanCount > 0 { return .zh }
            default:
                break
            }
        }

        // 3. Script ratio fallback for Chinese vs English/Spanish/French
        if hanCount > 0 {
            if latinCount > 0 && hanCount <= 1 && latinCount >= 12 {
                return .en
            }
            return .zh
        }

        if latinCount > 0 {
            let lower = trimmed.lowercased()
            if lower.contains("¿") || lower.contains("¡") || lower.contains("ñ") {
                return .es
            }
            let frenchHints = ["bonjour", "merci", "comment", "est-ce", "aujourd'hui", "s'il vous"]
            if frenchHints.contains(where: { lower.contains($0) }) {
                return .fr
            }
            return .en
        }

        return .zh
    }
}

public enum LiveVoiceEndpointPolicy {
    public static let mergeSeconds = 1.2

    public static func canMerge(committedAt: Date, startedAt: Date, now: Date,
                                playingAudio: Bool, playbackStartedAt: Date? = nil, usedTool: Bool) -> Bool {
        // 已出声后只允许播放前起声的那一次验证继续，段间停顿也不重新开窗。
        let beganBeforePlayback = playbackStartedAt.map { $0 < committedAt || startedAt < $0 } ?? !playingAudio
        return beganBeforePlayback && !usedTool && startedAt >= committedAt &&
            startedAt <= committedAt.addingTimeInterval(mergeSeconds) &&
            now <= committedAt.addingTimeInterval(maxUtteranceSeconds)
    }

    public static let maxUtteranceSeconds = 25.0
    private static let unfinished = [
        "然后", "但是", "不过", "而且", "或者", "那个", "就是", "还有", "因为", "所以", "如果",
        "我想问", "帮我查", "请问", "帮我", "嗯",
    ]

    public static func effectiveSilenceSeconds(baseSilenceSeconds: Double, activeText: String, speechDuration: Double) -> Double {
        let text = activeText.trimmingCharacters(in: .whitespacesAndNewlines)
        if let last = text.last, ",，、：:".contains(last) { return max(baseSilenceSeconds, 1.20) }
        var core = text[...]
        while let last = core.last, last.isWhitespace || "。.？?！!…".contains(last) { core.removeLast() }
        if unfinished.contains(where: core.hasSuffix) { return max(baseSilenceSeconds, 1.20) }
        if speechDuration >= 0.60, let last = text.last, "？！?!".contains(last) { return min(baseSilenceSeconds, 0.65) }
        return baseSilenceSeconds
    }
}
