import BackgroundTasks
import DSHarnessCore
import SwiftUI
import UserNotifications

final class DshNotificationDelegate: NSObject, UNUserNotificationCenterDelegate, Sendable {
    static let shared = DshNotificationDelegate()

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        let userInfo = response.notification.request.content.userInfo
        if let convId = userInfo["conversationId"] as? String, !convId.isEmpty {
            await MainActor.run {
                NotificationCenter.default.post(name: .dshOpenConversationNotification, object: convId)
            }
        } else if let taskId = userInfo["automationTaskId"] as? String, !taskId.isEmpty {
            let scheduledTs = userInfo["scheduledAt"] as? TimeInterval
            let explicitRun = (response.actionIdentifier == "DSH_AUTOMATION_RUN_AGAIN")
            await MainActor.run {
                var payload: [String: Any] = [
                    "taskId": taskId,
                    "explicitRun": explicitRun,
                ]
                if let scheduledTs { payload["scheduledAt"] = scheduledTs }
                NotificationCenter.default.post(name: .dshRunAutomationNotification, object: taskId, userInfo: payload)
            }
        }
    }
}

private final class DshBGTaskCompletionBox: @unchecked Sendable {
    private let lock = NSLock()
    private let task: BGTask
    private var completed = false

    init(_ task: BGTask) {
        self.task = task
    }

    func complete(success: Bool) {
        lock.lock()
        guard !completed else {
            lock.unlock()
            return
        }
        completed = true
        lock.unlock()
        task.setTaskCompleted(success: success)
    }
}

@main
struct DSHarnessGoApp: App {
    @State private var store = AppStore()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        let center = UNUserNotificationCenter.current()
        center.delegate = DshNotificationDelegate.shared
        let runAgainAction = UNNotificationAction(
            identifier: "DSH_AUTOMATION_RUN_AGAIN",
            title: "立即执行",
            options: [.foreground]
        )
        let autoCategory = UNNotificationCategory(
            identifier: "DSH_AUTOMATION_REMINDER",
            actions: [runAgainAction],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([autoCategory])
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: AppStore.automationBGTaskId,
            using: nil
        ) { task in
            let completion = DshBGTaskCompletionBox(task)
            let runner = Task { @MainActor in
                if let liveStore = AppStore.sharedLiveInstance {
                    await liveStore.runDueBackgroundAutomations()
                    liveStore.flushConversationPersistence()
                }
                completion.complete(success: !Task.isCancelled)
            }
            task.expirationHandler = {
                runner.cancel()
                completion.complete(success: false)
            }
        }
    }

    var body: some Scene {
        WindowGroup {
            MainShellView()
                .environment(store)
                .environment(\.locale, store.resolvedLocale)
                .preferredColorScheme(store.preferredSwiftUIColorScheme)
                .task {
                    store.drainPendingIntents()
                    #if DEBUG
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-thinking-plugin") {
                        if let url = Bundle.main.url(forResource: "go.official.rice.thinking", withExtension: "json", subdirectory: "Marketplace")
                            ?? Bundle.main.url(forResource: "go.official.rice.thinking", withExtension: "json"),
                           let raw = try? String(contentsOf: url, encoding: .utf8) {
                            try? store.installPluginJSON(raw)
                        }
                    }
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-seeking") {
                        let convId = "preview-seeking-conv"
                        let userMsg = ChatMessage(
                            role: .user,
                            content: "帮我深度分析一下 Swift 6 并发与 Android 协程的核心差异",
                            createdAt: Date().addingTimeInterval(-4)
                        )
                        let streamingAssistant = ChatMessage(
                            role: .assistant,
                            content: "",
                            createdAt: Date().addingTimeInterval(-3)
                        )
                        let previewConv = ChatConversation(
                            id: convId,
                            title: "Swift 6 与 Kotlin 协程对比",
                            messages: [userMsg, streamingAssistant],
                            updatedAt: Date()
                        )
                        store.conversations.removeAll { $0.id == convId }
                        store.conversations.insert(previewConv, at: 0)
                        store.activeConversationId = convId
                        store.setDebugPreviewStreaming(conversationId: convId, active: true)
                    }
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-math") {
                        let bgTaskId = "preview-bg-task"
                        let bgConv = ChatConversation(
                            id: bgTaskId,
                            title: "后台运行中的任务",
                            taskMode: .smart,
                            messages: [
                                ChatMessage(role: .user, content: "帮我分析工作区代码"),
                                ChatMessage(role: .assistant, content: "正在分析中…"),
                            ],
                            updatedAt: Date()
                        )
                        let mathConvId = "preview-math-conv"
                        let mathConv = ChatConversation(
                            id: mathConvId,
                            title: "数学公式渲染测试",
                            taskMode: .chat,
                            messages: [
                                ChatMessage(
                                    role: .user,
                                    content: "求解一元二次方程 $ax^2 + bx + c = 0$，并计算 $$\\int_0^{\\infty} e^{-x^2}\\,dx$$"
                                ),
                                ChatMessage(
                                    role: .assistant,
                                    content: """
                                    当 $\\Delta = b^2 - 4ac \\ge 0$ 时，一元二次方程的求根公式为：

                                    $$
                                    x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}
                                    $$

                                    高斯积分与分段函数、矩阵：

                                    \\[
                                    \\int_{0}^{\\infty} e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}, \\quad \\sum_{k=1}^{n} k^2 = \\frac{n(n+1)(2n+1)}{6}
                                    \\]

                                    $$
                                    f(x) = \\begin{cases} x^2 + 1 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}, \\quad A = \\begin{pmatrix} \\alpha & \\beta \\\\ \\gamma & \\delta \\end{pmatrix}
                                    $$

                                    - 欧拉恒等式：$e^{i\\pi} + 1 = 0$，其中 $i = \\sqrt{-1}$ 且 $x \\in \\mathbb{R}$。
                                    """
                                ),
                            ],
                            updatedAt: Date()
                        )
                        store.conversations.removeAll { $0.id == bgTaskId || $0.id == mathConvId }
                        store.conversations.insert(bgConv, at: 0)
                        store.conversations.insert(mathConv, at: 0)
                        store.activeConversationId = mathConvId
                        // Background task is streaming, yet active mathConv composer MUST stay completely independent!
                        store.setDebugPreviewStreaming(conversationId: bgTaskId, active: true)
                        store.setComposerText("验证 $\\vec{F} = m\\vec{a}$ 与 $$\\lim_{x \\to 0} \\frac{\\sin x}{x} = 1$$", for: mathConvId)
                    }
                    if ProcessInfo.processInfo.arguments.contains("-dsh-preview-table") {
                        let tableConvId = "preview-table-conv"
                        let userTableMsg = ChatMessage(
                            role: .user,
                            content: """
                            请帮我整理这份进度表并展开风险与下一步计划：

                            | 模块 | 负责人 | 当前状态 |
                            | :--- | :---: | ---: |
                            | 会员权益 | 林知微 | 78% |
                            | 支付对账 | 陈墨 | 62% |
                            | 弱网性能 | 许然 | 91% |
                            """
                        )
                        let assistantTableMsg = ChatMessage(
                            role: .assistant,
                            content: """
                            已按模块完成汇总。先看核心指标概览（3 行 × 3 列窄表）：

                            | 指标项 | 本周达成 | 目标口径 |
                            | :--- | :---: | ---: |
                            | 核心转化率 | 14.8% | 15.0% |
                            | 首屏 P95 耗时 | 412ms | 450ms |
                            | 回归通过率 | 99.4% | 99.0% |

                            下面是一份完整项目跟踪大表，共 20 行 × 9 列，单元格包含长段说明文字、换行、公式与长链接：

                            | 序号 | 模块 | 优先级 | 负责人 | 风险与问题 | 下一步计划 | 截止日期 | 预算偏差 | 参考链接 |
                            | :---: | :--- | :---: | :--- | :--- | :--- | :---: | ---: | :--- |
                            | 01 | 调研抽样 | P0 | 林知微 | 样本中低线城市用户占比偏低，结论代表性有限，需要补充一二线样本并做分层抽样。 | 组织产品、运营、数据三方评审，明确第一期的功能清单与验收标准，安排分层补采。 | 2026-05-01 | +4.2% | https://docs.dsharnessgo.top/reports/2026/q2/stratified-sampling-audit-v1 |
                            | 02 | 会员权益 | P0 | 周叙白 | 会员等级权益成本超出预算约 18%，需要在权益力度与毛利保护之间寻找平衡。 | 与财务核对补贴测算模型，调整权益梯度，输出最终版权益方案文档。 | 2026-05-02 | +18.0% | `billing/tier-model.yaml` |
                            | 03 | 联调排期 | P0 | 陈墨 | 联调时间被压缩，可能影响整体研发进度；若开发延期超过两周，测试时间窗口将被大幅压缩。 | 梳理各端接口契约清单，必要时将两个低优先级模块延后至下个迭代，保障核心链路。<br>同时每日站会同步阻塞项。 | 2026-05-03 | +6.5% | `docs/api-contract.md` |
                            | 04 | 压测环境 | P1 | 许然 | 压测环境监控探针需要提前准备，当前日志链路难以快速定位慢查询与内存抖动。 | 完成测试环境搭建，补充性能与安全测试方案，约定每周二联合压测并归档瓶颈清单。 | 2026-05-04 | -2.1% | `ops/perf-suite` |
                            | 05 | 埋点口径 | P0 | 苏晚 | 新版埋点字段存在缺失和命名混乱，导致指标口径不一致，历史数据无法直接对齐。 | 联合数据组对齐核心指标定义，完成指标字典评审，并安排一次历史回溯校验脚本。 | 2026-05-05 | +1.4% | `$O(n \\log n)$ 校验` |
                            | 06 | 渠道投放 | P1 | 陆川 | 部分头部达人报价涨幅超 20%，需要重新评估投放 ROI 并收紧素材审核节奏。 | 输出渠道复盘与执行清单，完成三支核心短视频脚本定稿并锁定备选达人排期。 | 2026-05-06 | +21.3% | `mkt/q2-plan` |
                            | 07 | 供应链 | P1 | 顾宁 | 受产能爬坡与核心物料交期限制，短期内难以实现预期降本目标，备货波动较大。 | 启动备选供应商比价与样品测试，形成替换方案建议书并提前锁价。 | 2026-05-07 | +9.8% | `scm/vendor-b` |
                            | 08 | 客服值守 | P2 | 沈安 | 夜间在线客服的响应时长波动偏大，高峰期排队等待超过 90 秒导致满意度下滑。 | 建立弹性排班机制，试点智能辅助回复，持续跟踪服务满意度与首次解决率。 | 2026-05-08 | -3.5% | `cs/roster-v2` |
                            | 09 | 数据合规 | P0 | 程野 | 跨部门数据共享流程缺少书面授权记录，存在合规审计与最小权限风险。 | 补齐脱敏与授权文件，组织一次全员数据安全培训，并输出整改完成情况记录。 | 2026-05-09 | +0.0% | `sec/audit-2026` |
                            | 10 | 老机型适配 | P1 | 许然 | 中低端机型仍有明显卡顿，老旧机型适配成本高，收益递减趋势明显。 | 聚焦前 5 个卡顿场景进行专项改造，建立性能看板并每周跟踪帧率与内存指标。 | 2026-05-10 | +3.7% | `perf/frame-budget` |
                            | 11 | 渠道结算 | P1 | 周叙白 | 商家结算规则与分成比例差异较大，统一标准难度高，对账周期偏长。 | 筛选 3 家优先级最高的渠道，输出试点合作方案与分账规则模板。 | 2026-05-11 | +5.1% | `fin/settlement` |
                            | 12 | 线下迁移 | P2 | 林知微 | 历史线下审批流程缺少电子化基础，迁移需要人工补录，推进节奏偏慢。 | 完成剩余节点流程梳理，安排一轮集中补录，同步开展操作培训与答疑。 | 2026-05-12 | +2.9% | `ops/migration` |
                            | 13 | 团队培训 | P2 | 沈安 | 业务团队参与意愿不均衡，部分团队难以保证培训出勤与作业提交率。 | 与各部门负责人确认培训名额与时间安排，先试点一轮小范围标杆课程。 | 2026-05-13 | -1.2% | `hr/enablement` |
                            | 14 | 费用归集 | P1 | 程野 | 部分项目费用归集口径不统一，月度对账仍需较多人工核对与手工调整。 | 推动费用报销系统与预算系统对接，实现自动校验与实时预警提醒。 | 2026-05-14 | +7.4% | `fin/budget-sync` |
                            | 15 | 活动档期 | P1 | 陆川 | 高度依赖平台资源位，档期协调尚未最终确认，存在时间冲突风险。 | 锁定核心资源位档期，确定活动主视觉，提前完成物料设计与审核流程。 | 2026-05-15 | +4.8% | `campaign/618` |
                            | 16 | 门店改造 | P2 | 顾宁 | 施工期间客流受到一定影响，单店改造周期比预期长 5 天左右。 | 复盘首批门店的转化与客单价数据，形成标准化改造手册降低停业时长。 | 2026-05-16 | +11.2% | `retail/playbook` |
                            | 17 | 信息同步 | P2 | 苏晚 | 一线反馈信息获取时效性偏弱，跨区域同步缺少统一看板导致响应滞后。 | 补充一线反馈渠道，完善每日早报机制与异常工单自动升级策略。 | 2026-05-17 | -0.8% | `ops/daily-brief` |
                            | 18 | 商品库 | P1 | 陈墨 | 商品数据库字段结构分散，部分品类属性缺少枚举约束，检索命中率偏低。 | 统一商品主数据字段规范，完成存量数据清洗脚本并上线入库校验。 | 2026-05-18 | +3.3% | `data/catalog-v3` |
                            | 19 | 需求澄清 | P1 | 林知微 | 部分品类需求描述不清晰，研发与业务对边界条件理解存在偏差。 | 组织需求澄清会，明确技术边界、验收用例与灰度放量节奏。 | 2026-05-19 | +0.5% | `pm/prd-review` |
                            | 20 | 灰度发布 | P0 | 许然 | 灰度回滚预案尚未演练，核心指标告警阈值缺少实测基线支撑。 | 完成一键回滚演练，配置 5 分钟级异常自动熔断与值班响应 SOP。 | 2026-05-20 | -1.5% | `release/canary` |

                            以上表格已覆盖全部 20 项跟踪任务，可左右/上下滚动查看，也可以点击右上角全屏展开阅读。
                            """
                        )
                        let tableConv = ChatConversation(
                            id: tableConvId,
                            title: "项目风险与进度大表",
                            taskMode: .chat,
                            messages: [userTableMsg, assistantTableMsg],
                            updatedAt: Date()
                        )
                        store.conversations.removeAll { $0.id == tableConvId }
                        store.conversations.insert(tableConv, at: 0)
                        store.activeConversationId = tableConvId
                    }
                    #endif
                    #if !APPSTORE
                    if store.autoCheckUpdates {
                        await store.checkForUpdates(silentIfLatest: true)
                    }
                    #endif
                }
                .onChange(of: scenePhase) { _, phase in
                    store.isAppInBackground = (phase != .active)
                    if phase == .active {
                        BackgroundStreamKeepAlive.shared.sceneDidBecomeActive()
                        store.drainPendingIntents()
                        store.refreshSystemPermissionsTrigger += 1
                        store.handleAppReturnedToForeground()
                    } else if phase == .inactive {
                        // Arm background keep-alive immediately on `.inactive` (right as the user presses
                        // the power/lock button or begins swiping away) BEFORE iOS suspends open sockets!
                        BackgroundStreamKeepAlive.shared.sceneDidLeaveForeground()
                    } else if phase == .background {
                        BackgroundStreamKeepAlive.shared.sceneDidLeaveForeground()
                        store.flushConversationPersistence()
                        store.scheduleNextBackgroundAutomationRefresh()
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutAskPrompt)) { note in
                    if let prompt = note.object as? String, !prompt.isEmpty {
                        _ = DshIntentInbox.drainPrompt()
                        store.createNewConversation()
                        store.enqueueOrSend(prompt)
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutNewChat)) { _ in
                    if DshIntentInbox.drainNewChat() { store.createNewConversation() }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshShortcutRunAutomation)) { note in
                    if let title = note.object as? String, !title.isEmpty {
                        _ = DshIntentInbox.drainAutomationTitle()
                        if let found = store.automationTasks.first(where: { $0.title.localizedCaseInsensitiveContains(title) }) {
                            Task { await store.runAutomationNow(found) }
                        }
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshOpenConversationNotification)) { note in
                    if let convId = note.object as? String {
                        store.selectConversation(convId)
                    }
                }
                .onReceive(NotificationCenter.default.publisher(for: .dshRunAutomationNotification)) { note in
                    guard let taskId = note.object as? String else { return }
                    if taskId == "__DUE__" {
                        Task { await store.runDueBackgroundAutomations() }
                    } else {
                        let scheduledAt = (note.userInfo?["scheduledAt"] as? TimeInterval).map(Date.init(timeIntervalSince1970:))
                        let explicitRun = (note.userInfo?["explicitRun"] as? Bool) ?? false
                        Task {
                            await store.handleAutomationNotificationTap(
                                taskId: taskId,
                                scheduledAt: scheduledAt,
                                explicitRunAction: explicitRun
                            )
                        }
                    }
                }
                .onOpenURL { url in
                    if let route = DshDeepLinkRouter.parse(url) {
                        NotificationCenter.default.post(name: .dshOpenDeepLinkNotification, object: route)
                    }
                }
        }
    }
}
