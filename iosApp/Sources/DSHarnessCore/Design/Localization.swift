import Foundation

/// Live bilingual (Chinese / English) localization dictionary bound to `AppLanguagePreference`,
/// matching Android `AppLocale.kt` so switching language immediately updates UI copy without restart.
public enum L10n {
    public static func isEnglish(_ pref: AppLanguagePreference) -> Bool {
        switch pref {
        case .en: return true
        case .zhHans: return false
        case .system:
            let preferred = Locale.preferredLanguages.first?.lowercased() ?? "zh"
            return preferred.hasPrefix("en")
        }
    }

    public static func t(_ zh: String, lang: AppLanguagePreference) -> String {
        guard isEnglish(lang) else { return zh }
        return enMap[zh] ?? zh
    }

    private static let enMap: [String: String] = [
        "新会话": "New Chat",
        "新建会话": "New Chat",
        "搜索会话...": "Search chats...",
        "工作区": "Workspaces",
        "未分组": "Ungrouped",
        "文件": "Files",
        "插件": "Plugins",
        "插件广场": "Plugin Hub",
        "自动化": "Automations",
        "自动化任务": "Automations",
        "设置": "Settings",
        "关闭": "Close",
        "完成": "Done",
        "取消": "Cancel",
        "保存": "Save",
        "删除": "Delete",
        "确认": "Confirm",
        "编辑": "Edit",
        "探索未至之境": "Explore the Uncharted",
        "给 DSH 发消息...": "Message DSH...",
        "聊天": "Chat",
        "任务": "Task",
        "纯聊天": "Chat Only",
        "智能任务": "Smart",
        "手机能力": "Phone",
        "工作台": "Workbench",
        "快捷": "Quick",
        "终端": "Terminal",
        "时间线": "Timeline",
        "选择模型": "Select Model",
        "其他 API 厂商": "Other APIs",
        "全部厂商": "All Providers",
        "主题与液态玻璃": "Theme & Liquid Glass",
        "主题风格": "Visual Theme",
        "外观模式": "Appearance",
        "跟随系统": "System",
        "浅色": "Light",
        "深色": "Dark",
        "主题配色（OKLCH 感知均匀色域）": "Accent Color (OKLCH)",
        "磨砂强度": "Glass Density",
        "轻透": "Light",
        "均衡": "Balanced",
        "浓雾磨砂": "Frosted",
        "官方桌面图标": "App Icon",
        "功能图标风格": "Feature Icon Style",
        "极简开发模式 · Slim Mode": "Slim Mode",
        "连接": "Connection",
        "我的电脑": "My Computers",
        "局域网配对": "LAN Pairing",
        "当前连接": "Current Connection",
        "电脑端插件与任务": "Desktop Plugins & Tasks",
        "电脑端模型供应商": "Desktop Providers",
        "模型": "Models",
        "手机端 API 服务": "Mobile API Services",
        "本地模型": "Local Models",
        "多模态": "Multimodal",
        "能力与自动化": "Capabilities & Automation",
        "手机能力、权限与 AI 技能": "Capabilities, Permissions & Skills",
        "外观与生态": "Appearance & Ecosystem",
        "应用语言": "Language",
        "导入 DeepSeek 聊天记录": "Import DeepSeek Chats",
        "关于与更新": "About & Updates",
        "检查版本更新": "Check for Updates",
        "内置浏览器": "In-App Browser",
        "登录 / 注册": "Sign In / Register",
        "连接电脑端": "Connect Desktop",
        "切回本地 API 模式": "Switch to Local API Mode",
        "本地 API 模式": "Local API Mode",
        "电脑端已连接": "Desktop Connected",
        "整理当前工作区并总结项目结构": "Inspect workspace & summarize project structure",
        "换种思路重构并优化这段代码": "Rethink, refactor & optimize this code",
        "做个可交互的星空地球单页": "Build an interactive starry Earth single-page app",
        "发现": "Discover",
        "已安装": "Installed",
        "导入 / 创作": "Import / Create",
        "安全模式": "Safe Mode",
        "发送": "Send",
        "停止": "Stop",
        "排队": "Queue",
        "允许一次": "Allow Once",
        "拒绝": "Deny",
        "确认执行": "Approve",
    ]
}
