# 02 账号认证、BYOK 服务商与电脑端互联

> 所属体系：[功能总索引](README.md) · [系统架构](../ARCHITECTURE.md)

## 1. 功能范围

- **BYOK 服务商与模型探测**：支持 DeepSeek、OpenAI、Anthropic 及兼容中转站配置、自动拉取可用模型与上下文窗口、DeepSeek 余额查询。
- **账号系统**：邮箱/用户名登录注册、验证码校验、个人资料与头像更新、绑定设备管理、桌面扫码登录审批、应用内自助注销账号。
- **电脑端互联（联机模式）**：局域网扫码配对或同账号中继连电脑，跨设备续聊电脑端工作区与会话、查看远端文件、审批电脑端工具问答卡片。

## 2. 核心业务规则

### BYOK 本机隐私与凭据存储

- **零云端上传**：BYOK 服务商地址与 API Key 仅保存于设备本机，账号服务端不提供也不同步手机端 API Key（参见 [隐私政策](../../privacy.html)）。
- **加密存储与隔离**：Android 通过 [SecureConnectionStore.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/SecureConnectionStore.kt)（Android Keystore 加密存储）、iOS 通过 [KeychainStore.swift](../../iosApp/Sources/DSHarnessCore/Network/KeychainStore.swift)（Apple Keychain，`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）持久化密钥；真机若曾因签名异常回退写入 `DSHarnessGoSecrets` 沙箱文件，启动或读取时自动迁回系统 Keychain 并清理沙箱明文；无 API Key 或无有效 Host 的服务商不进入可选模型列表。

### 账号状态机与防并发回写

- 登录、刷新、登出与 401 失效统一经过单调递增令牌版本号（`accountTokenVersion` / `generation`）校验，拒绝过期并发请求回写旧令牌或触发假登录。
- 邮箱注册先校验用户名合法性，重试时复用有效验证码凭证；自助注销须校验当前密码并清除本机全部账号凭据。

### 电脑端配对、中继与证书安全

- **双通道连接**：局域网直连支持 `dsh2` / `dsh1` / Base64 配对码；跨网段通过 `issueRelayPairingToken` 与 `AccountRelayProxy` 建立同账号中继隧道。
- **TLS 证书链与 CA 指纹固定**：远端 HTTPS 与事件 WebSocket 强制校验证书链与配对时记录的 CA SHA-256 指纹，拒绝附带无关 CA 的自签证书与错误指纹。
- **会话与历史分页**：隐藏桌面端空白会话与子代理会话；超大会话按需分页增量同步并缓存至本地。

## 3. 模块与契约映射

| 层 | 入口文件 | 职责 |
|---|---|---|
| Android 账号与互联 | [AccountClient.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/AccountClient.kt) · [AccountRepository.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/AccountRepository.kt) · [AccountRelayProxy.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/AccountRelayProxy.kt) · [DshClient.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/DshClient.kt) · [SecureConnectionStore.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/data/SecureConnectionStore.kt) | 账号 API、令牌版本锁、中继代理、桌面网关与 Keystore 加密存储 |
| Android BYOK | [LocalProvider.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/LocalProvider.kt) · [ModelDiscovery.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/local/ModelDiscovery.kt) · [AccountScreen.kt](../../app/src/main/java/io/github/hakunm/deepseekharness/ui/AccountScreen.kt) | 本机服务商配置、模型探测与账号界面 |
| iOS 账号与互联 | [AccountClient.swift](../../iosApp/Sources/DSHarnessCore/Network/AccountClient.swift) · [AccountRelayProxy.swift](../../iosApp/Sources/DSHarnessCore/Network/AccountRelayProxy.swift) · [DesktopGatewayClient.swift](../../iosApp/Sources/DSHarnessCore/Network/DesktopGatewayClient.swift) · [PinnedEventWebSocket.swift](../../iosApp/Sources/DSHarnessCore/Network/PinnedEventWebSocket.swift) · [KeychainStore.swift](../../iosApp/Sources/DSHarnessCore/Network/KeychainStore.swift) | 账号认证、中继隧道、桌面原生 API、证书固定与 Apple Keychain |
| iOS 状态与视图 | [AppStore+Account.swift](../../iosApp/App/State/AppStore+Account.swift) · [AppStore+Desktop.swift](../../iosApp/App/State/AppStore+Desktop.swift) · [AppStore+Providers.swift](../../iosApp/App/State/AppStore+Providers.swift) · [AccountView.swift](../../iosApp/App/Views/AccountView.swift) · [DesktopConnectSheet.swift](../../iosApp/App/Views/DesktopConnectSheet.swift) | 账号/桌面/供应商状态协调与扫码配对界面 |
| 契约测试 | [AccountAndDesktopSafetyTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/data/AccountAndDesktopSafetyTest.kt) · [AccountRelayProxyTest.kt](../../app/src/test/java/io/github/hakunm/deepseekharness/data/AccountRelayProxyTest.kt) · [DSHarnessCoreTests.swift](../../iosApp/Tests/DSHarnessCoreTests/DSHarnessCoreTests.swift) | 令牌竞态、CA 固定拒绝、配对码解析与中继单测 |
