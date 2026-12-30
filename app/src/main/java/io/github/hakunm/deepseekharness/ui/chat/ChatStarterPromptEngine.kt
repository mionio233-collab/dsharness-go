package io.github.hakunm.deepseekharness.ui.chat

import androidx.compose.runtime.Immutable
import io.github.hakunm.deepseekharness.AppLocale
import java.util.Calendar
import kotlin.random.Random

/** Distinct suggestion domains for empty-chat starter prompts (1:1 parity with iOS ChatStarterPromptEngine). */
enum class ChatStarterCategory {
    LEARNING,
    WRITING,
    STRATEGY,
    TROUBLESHOOTING,
    LIFESTYLE,
    PRODUCTIVITY,
}

@Immutable
data class ChatStarterPrompt(
    val id: String,
    val category: ChatStarterCategory,
    val iconKey: String,
    val title: String,
    val promptText: String = title,
    val isHot: Boolean = false,
)

/**
 * Dynamic, stratified, 7-language starter prompt engine for the empty chat home screen.
 * Guarantees diverse icons and topics on every fresh chat / return without hardcoding static rows.
 */
object ChatStarterPromptEngine {
    private data class LocalizedEntry(
        val id: String,
        val category: ChatStarterCategory,
        val iconKey: String,
        val preferredHours: IntRange? = null,
        val isHot: Boolean = false,
        val zhHans: String,
        val zhHant: String,
        val en: String,
        val ja: String,
        val ko: String,
        val es: String,
        val fr: String,
    ) {
        fun resolve(lang: AppLocale.SupportedLanguage): ChatStarterPrompt {
            val text = when (lang) {
                AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.SYSTEM -> zhHans
                AppLocale.SupportedLanguage.ZH_HANT -> zhHant
                AppLocale.SupportedLanguage.EN -> en
                AppLocale.SupportedLanguage.JA -> ja
                AppLocale.SupportedLanguage.KO -> ko
                AppLocale.SupportedLanguage.ES -> es
                AppLocale.SupportedLanguage.FR -> fr
            }
            return ChatStarterPrompt(
                id = id,
                category = category,
                iconKey = iconKey,
                title = text,
                promptText = text,
                isHot = isHot,
            )
        }
    }

    private class SplitMix64(private var state: ULong) {
        fun next(): ULong {
            state += 0x9E3779B97F4A7C15UL
            var z = state
            z = (z xor (z shr 30)) * 0xBF58476D1CE4E5B9UL
            z = (z xor (z shr 27)) * 0x94D049BB133111EBUL
            return z xor (z shr 31)
        }

        fun nextInt(upperBound: Int): Int {
            if (upperBound <= 1) return 0
            return (next() % upperBound.toULong()).toInt()
        }
    }

    private val catalog: List<LocalizedEntry> = listOf(
        // Learning & Quiz (5)
        LocalizedEntry(
            id = "learn_datascience", category = ChatStarterCategory.LEARNING, iconKey = "quiz",
            zhHans = "和我一起复习数据科学主题",
            zhHant = "和我一起複習資料科學主題",
            en = "Quiz me on data science topics",
            ja = "データサイエンスのテーマを一緒に復習しよう",
            ko = "데이터 사이언스 주제를 같이 복습해 줘",
            es = "Repasa conmigo temas de ciencia de datos",
            fr = "Révise des thèmes de science des données avec moi",
        ),
        LocalizedEntry(
            id = "learn_quantum", category = ChatStarterCategory.LEARNING, iconKey = "school",
            zhHans = "用生活例子讲懂量子纠缠",
            zhHant = "用生活例子講懂量子糾纏",
            en = "Explain quantum entanglement simply",
            ja = "量子もつれを身近な例でわかりやすく教えて",
            ko = "양자 얽힘을 일상 예시로 쉽게 설명해 줘",
            es = "Explícame el entrelazamiento cuántico con ejemplos",
            fr = "Explique-moi l'intrication quantique simplement",
        ),
        LocalizedEntry(
            id = "learn_books", category = ChatStarterCategory.LEARNING, iconKey = "book", preferredHours = 19..23,
            zhHans = "推荐三本值得细读的好书",
            zhHant = "推薦三本值得細讀的好書",
            en = "Recommend three must-read books",
            ja = "じっくり読みたい名著を3冊おすすめして",
            ko = "주말에 읽기 좋은 명저 3권 추천해 줘",
            es = "Recomiéndame tres libros imprescindibles",
            fr = "Recommande-moi trois livres incontournables",
        ),
        LocalizedEntry(
            id = "learn_speaking", category = ChatStarterCategory.LEARNING, iconKey = "psychology", preferredHours = 7..12,
            zhHans = "出 5 道情景英语口语题",
            zhHant = "出 5 道情境英語口說題",
            en = "Practice a real-world language dialogue",
            ja = "実践的な英会話ロールプレイを5問出して",
            ko = "실전 영어 회화 상황극 5문제 내줘",
            es = "Hazme 5 preguntas prácticas de conversación",
            fr = "Fais-moi pratiquer 5 dialogues du quotidien",
        ),
        LocalizedEntry(
            id = "learn_ai_trends", category = ChatStarterCategory.LEARNING, iconKey = "science",
            zhHans = "梳理今年热门科技趋势",
            zhHant = "梳理今年熱門科技趨勢",
            en = "Break down this year's biggest tech shifts",
            ja = "今年注目の最新テクノロジートレンドを整理して",
            ko = "올해 주목할 핵심 테크 트렌드를 정리해 줘",
            es = "Resume las principales tendencias tecnológicas actuales",
            fr = "Résume les grandes tendances tech du moment",
        ),

        // Writing & Creativity (5)
        LocalizedEntry(
            id = "write_rewrite", category = ChatStarterCategory.WRITING, iconKey = "edit",
            zhHans = "换个语气重写这段内容",
            zhHant = "換個語氣重寫這段內容",
            en = "Rewrite this in a different tone",
            ja = "この文章を別のトーンで書き直して",
            ko = "이 문장을 다른 어조로 다듬어 줘",
            es = "Reescribe este texto con otro tono",
            fr = "Réécris ce texte sur un autre ton",
        ),
        LocalizedEntry(
            id = "write_spark", category = ChatStarterCategory.WRITING, iconKey = "auto_fix",
            zhHans = "重燃创作热情",
            zhHant = "重燃創作熱情",
            en = "Reignite my creative spark",
            ja = "創作意欲をもう一度かき立てて",
            ko = "창작 열정을 다시 불태울 아이디어 줘",
            es = "Reaviva mi chispa creativa",
            fr = "Ravive mon inspiration créative",
        ),
        LocalizedEntry(
            id = "write_copy", category = ChatStarterCategory.WRITING, iconKey = "format_quote",
            zhHans = "润色一段自然走心的文案",
            zhHant = "潤飾一段自然走心的文案",
            en = "Polish a short post so it sounds natural",
            ja = "自然で伝わりやすいキャッチコピーに磨いて",
            ko = "자연스럽고 센스 있는 문구로 다듬어 줘",
            es = "Pule un texto corto para que suene natural",
            fr = "Peaufine un texte court pour qu'il sonne naturel",
        ),
        LocalizedEntry(
            id = "write_email", category = ChatStarterCategory.WRITING, iconKey = "mail", preferredHours = 8..18,
            zhHans = "起草一封礼貌高效的邮件",
            zhHant = "起草一封禮貌高效的郵件",
            en = "Draft a clear and polite email",
            ja = "丁寧で簡潔なビジネスメールを下書きして",
            ko = "정중하고 깔끔한 이메일 초안 써 줘",
            es = "Redacta un correo claro y amable",
            fr = "Rédige un e-mail clair et courtois",
        ),
        LocalizedEntry(
            id = "write_outline", category = ChatStarterCategory.WRITING, iconKey = "notes",
            zhHans = "把零散想法整理成大纲",
            zhHant = "把零散想法整理成大綱",
            en = "Turn messy notes into a clear outline",
            ja = "バラバラなメモをわかりやすい構成案にまとめて",
            ko = "흩어진 아이디어를 깔끔한 목차로 정리해 줘",
            es = "Organiza mis ideas sueltas en un esquema claro",
            fr = "Transforme mes idées en un plan structuré",
        ),

        // Strategy & Brainstorming (5)
        LocalizedEntry(
            id = "strat_social", category = ChatStarterCategory.STRATEGY, iconKey = "campaign",
            zhHans = "制定社交媒体策略",
            zhHant = "制定社群媒體策略",
            en = "Build a social media strategy",
            ja = "SNS発信の戦略を一緒に立てよう",
            ko = "소셜 미디어 콘텐츠 전략을 세워 줘",
            es = "Diseña una estrategia para redes sociales",
            fr = "Élabore une stratégie pour les réseaux sociaux",
        ),
        LocalizedEntry(
            id = "strat_ideas", category = ChatStarterCategory.STRATEGY, iconKey = "lightbulb",
            zhHans = "头脑风暴 5 个副业创意",
            zhHant = "腦力激盪 5 個副業創意",
            en = "Brainstorm 5 creative side-project ideas",
            ja = "面白いサイドプロジェクト案を5つブレストして",
            ko = "흥미로운 사이드 프로젝트 아이디어 5개 뽑아 줘",
            es = "Genera 5 ideas creativas de proyectos paralelos",
            fr = "Trouve 5 idées créatives de projets annexes",
        ),
        LocalizedEntry(
            id = "strat_party", category = ChatStarterCategory.STRATEGY, iconKey = "sparkles", preferredHours = 16..23,
            zhHans = "策划一场轻松的朋友聚会",
            zhHant = "策劃一場輕鬆的朋友聚會",
            en = "Plan a fun and relaxed get-together",
            ja = "気軽に楽しめる友達との集まりを企画して",
            ko = "부담 없이 즐길 수 있는 친구 모임 기획해 줘",
            es = "Organiza una reunión divertida con amigos",
            fr = "Organise une soirée conviviale entre amis",
        ),
        LocalizedEntry(
            id = "strat_growth", category = ChatStarterCategory.STRATEGY, iconKey = "trending_up", preferredHours = 6..12,
            zhHans = "制定本季度个人成长计划",
            zhHant = "制定本季度個人成長計畫",
            en = "Break down a realistic 90-day goal plan",
            ja = "実行しやすい3か月の成長プランを作って",
            ko = "실천 가능한 분기별 성장 계획을 짜 줘",
            es = "Desglosa un plan realista de metas a 90 días",
            fr = "Décompose un plan d'objectifs réaliste sur 90 jours",
        ),
        LocalizedEntry(
            id = "strat_decision", category = ChatStarterCategory.STRATEGY, iconKey = "compare",
            zhHans = "对比两个方案帮我做决策",
            zhHant = "對比兩個方案幫我做決策",
            en = "Weigh the pros and cons of two options",
            ja = "2つの選択肢のメリット・デメリットを比較して",
            ko = "두 가지 선택지의 장단점을 비교해 줘",
            es = "Compara los pros y contras de dos opciones",
            fr = "Compare les avantages et inconvénients de deux choix",
        ),

        // Troubleshooting & Tech (5)
        LocalizedEntry(
            id = "tech_network", category = ChatStarterCategory.TROUBLESHOOTING, iconKey = "build",
            zhHans = "排查家庭网络问题",
            zhHant = "排查家庭網路問題",
            en = "Troubleshoot home Wi-Fi issues",
            ja = "自宅のネットワーク不具合を切り分けて",
            ko = "집 와이파이 연결 문제를 점검해 줘",
            es = "Soluciona problemas con el Wi-Fi de casa",
            fr = "Dépanne un problème de Wi-Fi à la maison",
        ),
        LocalizedEntry(
            id = "tech_code", category = ChatStarterCategory.TROUBLESHOOTING, iconKey = "code",
            zhHans = "换种思路重构这段代码",
            zhHant = "換種思路重構這段程式碼",
            en = "Refactor and optimize a snippet of code",
            ja = "別のアプローチでこのコードをリファクタして",
            ko = "다른 관점으로 이 코드를 리팩토링해 줘",
            es = "Refactoriza y optimiza este fragmento de código",
            fr = "Refactorise et optimise cet extrait de code",
        ),
        LocalizedEntry(
            id = "tech_hardware", category = ChatStarterCategory.TROUBLESHOOTING, iconKey = "memory",
            zhHans = "挑一台高性价比日常设备",
            zhHant = "挑一台高性價比日常裝置",
            en = "Help me compare devices before buying",
            ja = "コスパの良い普段使いのガジェットを選んで",
            ko = "가성비 좋은 데일리 기기 고르는 것 도와줘",
            es = "Ayúdame a comparar dispositivos antes de comprar",
            fr = "Aide-moi à comparer des appareils avant d'acheter",
        ),
        LocalizedEntry(
            id = "tech_privacy", category = ChatStarterCategory.TROUBLESHOOTING, iconKey = "wifi",
            zhHans = "检查手机隐私与安全设置",
            zhHant = "檢查手機隱私與安全設定",
            en = "Give me a quick phone privacy checklist",
            ja = "スマホのプライバシーと安全チェックリストを作って",
            ko = "스마트폰 개인정보·보안 점검 체크리스트 만들어 줘",
            es = "Crea una lista rápida de privacidad para mi móvil",
            fr = "Fais-moi une checklist sécurité pour mon téléphone",
        ),
        LocalizedEntry(
            id = "tech_debug", category = ChatStarterCategory.TROUBLESHOOTING, iconKey = "terminal",
            zhHans = "帮我定位这个报错原因",
            zhHant = "幫我定位這個報錯原因",
            en = "Walk through debugging an error message",
            ja = "このエラーメッセージの原因を順を追って特定して",
            ko = "이 오류 메시지의 원인을 단계별로 찾아 줘",
            es = "Analiza paso a paso este mensaje de error",
            fr = "Analyse étape par étape ce message d'erreur",
        ),

        // Lifestyle, Food & Travel (5)
        LocalizedEntry(
            id = "life_food", category = ChatStarterCategory.LIFESTYLE, iconKey = "restaurant", preferredHours = 11..20,
            zhHans = "找找附近评分高的美食",
            zhHant = "找找附近評分高的美食",
            en = "Find great places to eat nearby",
            ja = "近くで評判のおいしいお店を探して",
            ko = "근처에서 평점 좋은 맛집 찾아 줘",
            es = "Busca buenos sitios para comer cerca",
            fr = "Trouve de bons endroits où manger à proximité",
        ),
        LocalizedEntry(
            id = "life_trip", category = ChatStarterCategory.LIFESTYLE, iconKey = "flight",
            zhHans = "规划三天两夜轻松短途游",
            zhHant = "規劃三天兩夜輕鬆短途遊",
            en = "Plan a relaxed 3-day weekend getaway",
            ja = "2泊3日のゆったり週末旅行を計画して",
            ko = "2박 3일 여유로운 근교 여행 일정 짜 줘",
            es = "Planifica una escapada relajada de 3 días",
            fr = "Planifie une escapade détente de 3 jours",
        ),
        LocalizedEntry(
            id = "life_dinner", category = ChatStarterCategory.LIFESTYLE, iconKey = "local_cafe", preferredHours = 16..21,
            zhHans = "推荐几道快手家常晚餐",
            zhHant = "推薦幾道快手家常晚餐",
            en = "Suggest quick 15-minute weeknight meals",
            ja = "15分で作れる手軽な晩ごはんレシピを教えて",
            ko = "15분 만에 만드는 간단한 집밥 메뉴 추천해 줘",
            es = "Sugiere cenas rápidas en 15 minutos",
            fr = "Suggère des repas rapides en 15 minutes",
        ),
        LocalizedEntry(
            id = "life_stretch", category = ChatStarterCategory.LIFESTYLE, iconKey = "directions_walk", preferredHours = 7..11,
            zhHans = "10 分钟肩颈放松拉伸计划",
            zhHant = "10 分鐘肩頸放鬆伸展計畫",
            en = "Build a 10-minute desk stretch routine",
            ja = "10分でできる肩・首ほぐしストレッチを教えて",
            ko = "10분 만에 끝내는 목·어깨 스트레칭 루틴 짜 줘",
            es = "Crea una rutina de estiramientos de 10 minutos",
            fr = "Crée une routine d'étirements de 10 minutes",
        ),
        LocalizedEntry(
            id = "life_weekend", category = ChatStarterCategory.LIFESTYLE, iconKey = "map",
            zhHans = "周末周边放松拍照好去处",
            zhHant = "週末周邊放鬆拍照好去處",
            en = "Suggest scenic spots to unwind this weekend",
            ja = "週末にのんびり写真を楽しめるスポットを探して",
            ko = "주말에 산책하고 사진 찍기 좋은 곳 추천해 줘",
            es = "Recomienda lugares tranquilos para este fin de semana",
            fr = "Propose des endroits sympas pour ce week-end",
        ),

        // Productivity, Docs & Design (6, including featured hot Pelican prompt!)
        LocalizedEntry(
            id = "prod_doc", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "description", preferredHours = 9..19,
            zhHans = "整理一份简洁的周报文档",
            zhHant = "整理一份簡潔的週報文件",
            en = "Turn my updates into a crisp weekly report",
            ja = "進捗メモからすっきりした週報を作って",
            ko = "업무 내용을 깔끔한 주간 보고서로 정리해 줘",
            es = "Convierte mis notas en un informe semanal claro",
            fr = "Transforme mes notes en un rapport hebdomadaire clair",
        ),
        LocalizedEntry(
            id = "prod_budget", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "table_chart",
            zhHans = "做一份月度收支预算表",
            zhHant = "做一份月度收支預算表",
            en = "Create a simple monthly budget tracker",
            ja = "シンプルな毎月の家計・予算管理表を作って",
            ko = "간단한 월간 예산·지출 관리표 만들어 줘",
            es = "Crea una tabla sencilla de presupuesto mensual",
            fr = "Crée un tableau simple de budget mensuel",
        ),
        LocalizedEntry(
            id = "prod_slides", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "slideshow",
            zhHans = "写一份 8 页产品 PPT 大纲",
            zhHant = "寫一份 8 頁產品 PPT 大綱",
            en = "Outline an 8-slide presentation deck",
            ja = "8枚のプレゼン資料の構成案を作って",
            ko = "8장짜리 발표 자료 목차를 구성해 줘",
            es = "Estructura una presentación de 8 diapositivas",
            fr = "Structure une présentation en 8 diapositives",
        ),
        LocalizedEntry(
            id = "prod_schedule", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "calendar_today", preferredHours = 6..12,
            zhHans = "安排今天的高效日程表",
            zhHant = "安排今天的高效日程表",
            en = "Organize today's tasks into a focused schedule",
            ja = "今日のタスクを効率的なタイムスケジュールに組んで",
            ko = "오늘 할 일을 집중력 높은 시간표로 정리해 줘",
            es = "Organiza mis tareas de hoy en un horario enfocado",
            fr = "Organise mes tâches du jour en un planning efficace",
        ),
        LocalizedEntry(
            id = "prod_design", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "brush",
            zhHans = "设计极简交互网页灵感",
            zhHant = "設計極簡互動網頁靈感",
            en = "Design a clean interactive web page concept",
            ja = "ミニマルで美しいWebページのコンセプトを考えて",
            ko = "미니멀하고 감각적인 웹페이지 콘셉트 잡아 줘",
            es = "Diseña el concepto de una web minimalista e interactiva",
            fr = "Imagine le concept d'une page web minimaliste",
        ),
        LocalizedEntry(
            id = "hot_pelican_bike", category = ChatStarterCategory.PRODUCTIVITY, iconKey = "bicycle", isHot = true,
            zhHans = "写一个鹈鹕骑自行车",
            zhHant = "寫一個鵜鶘騎自行車",
            en = "Draw a pelican riding a bicycle",
            ja = "自転車に乗るペリカンを描いて",
            ko = "자전거 타는 펠리컨을 그려 줘",
            es = "Dibuja un pelícano montando en bicicleta",
            fr = "Dessine un pélican à vélo",
        ),
    )

    fun hotBadgeLabel(language: AppLocale.SupportedLanguage): String = when (language) {
        AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.SYSTEM -> "热门"
        AppLocale.SupportedLanguage.ZH_HANT -> "熱門"
        AppLocale.SupportedLanguage.EN -> "Hot"
        AppLocale.SupportedLanguage.JA -> "人気"
        AppLocale.SupportedLanguage.KO -> "인기"
        AppLocale.SupportedLanguage.ES -> "Popular"
        AppLocale.SupportedLanguage.FR -> "Populaire"
    }

    fun heroGreeting(nickname: String?, language: AppLocale.SupportedLanguage): String {
        val name = nickname?.trim().orEmpty()
        return when (language) {
            AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.SYSTEM ->
                if (name.isEmpty()) "你好！今天有什么安排？" else "${name}，你好！今天有什么安排？"
            AppLocale.SupportedLanguage.ZH_HANT ->
                if (name.isEmpty()) "你好！今天有什麼安排？" else "${name}，你好！今天有什麼安排？"
            AppLocale.SupportedLanguage.EN ->
                if (name.isEmpty()) "Hello! Where should we start?" else "Hi $name, what's on your mind?"
            AppLocale.SupportedLanguage.JA ->
                if (name.isEmpty()) "こんにちは！今日は何をしましょう？" else "${name}さん、今日は何をしましょう？"
            AppLocale.SupportedLanguage.KO ->
                if (name.isEmpty()) "안녕하세요! 오늘 무엇을 해볼까요?" else "${name}님, 오늘 어떤 계획이 있나요?"
            AppLocale.SupportedLanguage.ES ->
                if (name.isEmpty()) "¡Hola! ¿Qué planes tienes hoy?" else "Hola $name, ¿qué planes tienes hoy?"
            AppLocale.SupportedLanguage.FR ->
                if (name.isEmpty()) "Bonjour ! Par quoi commence-t-on ?" else "Bonjour $name, qu'avez-vous prévu aujourd'hui ?"
        }
    }

    fun mentionHintPlaceholder(language: AppLocale.SupportedLanguage): String = when (language) {
        AppLocale.SupportedLanguage.ZH_HANS, AppLocale.SupportedLanguage.SYSTEM -> "输入 @ 可选择更多工具"
        AppLocale.SupportedLanguage.ZH_HANT -> "輸入 @ 可選擇更多工具"
        AppLocale.SupportedLanguage.EN -> "Type @ to choose more tools"
        AppLocale.SupportedLanguage.JA -> "@ を入力してツールを選択"
        AppLocale.SupportedLanguage.KO -> "@ 입력으로 도구 더 보기"
        AppLocale.SupportedLanguage.ES -> "Escribe @ para elegir más herramientas"
        AppLocale.SupportedLanguage.FR -> "Tapez @ pour choisir plus d'outils"
    }

    /**
     * Samples [count] diverse starter prompts across distinct categories and icons.
     * Avoids recently shown IDs ([excludingIds]) so every fresh chat rotates cleanly like Gemini/iOS.
     */
    fun sample(
        count: Int = 3,
        language: AppLocale.SupportedLanguage,
        hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        excludingIds: Set<String> = emptySet(),
        seed: ULong? = null,
    ): List<ChatStarterPrompt> {
        if (count <= 0) return emptyList()
        val initialSeed = seed ?: Random.nextLong().toULong().let { if (it == 0UL) 1UL else it }
        val rng = SplitMix64(initialSeed)

        val categories = ChatStarterCategory.entries.toMutableList()
        for (i in categories.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = categories[i]
            categories[i] = categories[j]
            categories[j] = tmp
        }

        val chosen = mutableListOf<ChatStarterPrompt>()
        val usedIcons = mutableSetOf<String>()

        for (category in categories) {
            if (chosen.size >= count) break
            val inCategory = catalog.filter { it.category == category && it.iconKey !in usedIcons }
            val fresh = inCategory.filter { it.id !in excludingIds }
            val pool = if (fresh.isEmpty()) inCategory else fresh
            if (pool.isEmpty()) continue

            val weighted = mutableListOf<LocalizedEntry>()
            for (entry in pool) {
                weighted += entry
                if (entry.isHot) {
                    weighted += entry
                    weighted += entry
                }
                if (entry.preferredHours != null && hour in entry.preferredHours) {
                    weighted += entry
                }
            }
            val picked = weighted[rng.nextInt(weighted.size)]
            usedIcons += picked.iconKey
            chosen += picked.resolve(language)
        }

        return chosen
    }
}
