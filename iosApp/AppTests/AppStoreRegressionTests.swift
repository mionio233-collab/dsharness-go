import AVFoundation
import DSHarnessCore
@testable import DSHarnessGo
import Foundation
import Network
import Security
import SwiftUI
import os
#if canImport(UIKit)
import UIKit
#endif
import XCTest

private final class MockSecretStorage: SecretStorage, @unchecked Sendable {
    private let lock = NSLock()
    private var values: [String: String] = [:]

    func save(secret: String, account: String) throws {
        lock.lock()
        values[account] = secret
        lock.unlock()
    }

    func load(account: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return values[account]
    }

    func delete(account: String) {
        lock.lock()
        values.removeValue(forKey: account)
        lock.unlock()
    }
}

/// Lightweight in-process HTTP/1.1 SSE mock server using Apple's `Network.NWListener`
/// on `127.0.0.1:0` (ephemeral port) so unit tests never rely on external scripts or fixed ports.
private final class LocalMockSSEServer: @unchecked Sendable {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "top.dsharnessgo.tests.mocksse")
    private let responder: @Sendable (_ requestBody: String) -> (delayMs: Int, content: String)
    private let startLock = NSLock()
    private var startResumed = false
    private(set) var port: UInt16 = 0

    init(responder: @escaping @Sendable (_ requestBody: String) -> (delayMs: Int, content: String)) throws {
        self.responder = responder
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: .any)
        self.listener = try NWListener(using: params)
    }

    func start() async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                self.startLock.lock()
                defer { self.startLock.unlock() }
                guard !self.startResumed else { return }
                switch state {
                case .ready:
                    self.port = self.listener.port?.rawValue ?? 0
                    self.startResumed = true
                    cont.resume()
                case let .failed(err):
                    self.startResumed = true
                    cont.resume(throwing: err)
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [weak self] conn in
                self?.handle(connection: conn)
            }
            listener.start(queue: queue)
        }
    }

    func stop() {
        listener.cancel()
    }

    private func handle(connection: NWConnection) {
        connection.start(queue: queue)
        receiveRequest(connection: connection, buffer: Data())
    }

    private func receiveRequest(connection: NWConnection, buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            var acc = buffer
            if let data { acc.append(data) }

            let separator = Data("\r\n\r\n".utf8)
            if let headerEnd = acc.range(of: separator) {
                let headerStr = String(data: acc[..<headerEnd.lowerBound], encoding: .utf8) ?? ""
                let bodyStart = headerEnd.upperBound
                var contentLength = 0
                for line in headerStr.components(separatedBy: "\r\n") {
                    if line.lowercased().hasPrefix("content-length:") {
                        contentLength = Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
                    }
                }
                if acc.count - bodyStart >= contentLength || isComplete || error != nil {
                    let bodyData = acc[bodyStart..<min(acc.count, bodyStart + contentLength)]
                    let bodyText = String(data: bodyData, encoding: .utf8) ?? ""
                    let reply = self.responder(bodyText)
                    let delay = Double(max(0, reply.delayMs)) / 1000.0
                    self.queue.asyncAfter(deadline: .now() + delay) {
                        self.sendSSE(connection: connection, content: reply.content)
                    }
                    return
                }
            }

            if isComplete || error != nil {
                connection.cancel()
            } else {
                self.receiveRequest(connection: connection, buffer: acc)
            }
        }
    }

    private func sendSSE(connection: NWConnection, content: String) {
        let escaped = (try? JSONSerialization.data(withJSONObject: ["content": content]))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "{\"content\":\"\"}"
        let chunk1 = "data: {\"id\":\"mock\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":\(escaped),\"finish_reason\":null}]}\n\n"
        let chunk2 = "data: {\"id\":\"mock\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
        let done = "data: [DONE]\n\n"
        let body = chunk1 + chunk2 + done
        let response = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nContent-Length: \(body.utf8.count)\r\nConnection: close\r\n\r\n\(body)"
        connection.send(content: Data(response.utf8), completion: .contentProcessed { _ in
            connection.cancel()
        })
    }
}

/// Flexible in-process HTTP/1.1 mock server for testing Account APIs (401, refresh rotation, 503, QR preview/confirm, slow race).
private final class LocalMockHTTPServer: @unchecked Sendable {
    struct Request: Sendable {
        let method: String
        let path: String
        let authorization: String?
        let body: String
    }

    struct Response: Sendable {
        let status: Int
        let delayMs: Int
        let jsonBody: String
    }

    private let listener: NWListener
    private let queue = DispatchQueue(label: "top.dsharnessgo.tests.mockhttp")
    private let handler: @Sendable (Request) -> Response
    private let startLock = NSLock()
    private var startResumed = false
    private(set) var port: UInt16 = 0

    init(handler: @escaping @Sendable (Request) -> Response) throws {
        self.handler = handler
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: .any)
        self.listener = try NWListener(using: params)
    }

    func start() async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                self.startLock.lock()
                defer { self.startLock.unlock() }
                guard !self.startResumed else { return }
                switch state {
                case .ready:
                    self.port = self.listener.port?.rawValue ?? 0
                    self.startResumed = true
                    cont.resume()
                case let .failed(err):
                    self.startResumed = true
                    cont.resume(throwing: err)
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [weak self] conn in
                self?.handle(connection: conn)
            }
            listener.start(queue: queue)
        }
    }

    func stop() {
        listener.cancel()
    }

    private func handle(connection: NWConnection) {
        connection.start(queue: queue)
        receiveRequest(connection: connection, buffer: Data())
    }

    private func receiveRequest(connection: NWConnection, buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            var acc = buffer
            if let data { acc.append(data) }

            let sep = Data("\r\n\r\n".utf8)
            if let headerEnd = acc.range(of: sep) {
                let headerStr = String(data: acc[..<headerEnd.lowerBound], encoding: .utf8) ?? ""
                let lines = headerStr.components(separatedBy: "\r\n")
                let firstParts = (lines.first ?? "").split(separator: " ")
                let method = firstParts.count > 0 ? String(firstParts[0]) : "GET"
                let path = firstParts.count > 1 ? String(firstParts[1]) : "/"
                var contentLength = 0
                var authHeader: String?
                for line in lines.dropFirst() {
                    let lower = line.lowercased()
                    if lower.hasPrefix("content-length:") {
                        contentLength = Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
                    } else if lower.hasPrefix("authorization:") {
                        authHeader = String(line.dropFirst("authorization:".count)).trimmingCharacters(in: .whitespaces)
                    }
                }
                let bodyStart = headerEnd.upperBound
                if acc.count - bodyStart >= contentLength || isComplete || error != nil {
                    let bodyData = acc[bodyStart..<min(acc.count, bodyStart + contentLength)]
                    let bodyStr = String(data: bodyData, encoding: .utf8) ?? ""
                    let req = Request(method: method, path: path, authorization: authHeader, body: bodyStr)
                    let resp = self.handler(req)
                    let delay = Double(max(0, resp.delayMs)) / 1000.0
                    self.queue.asyncAfter(deadline: .now() + delay) {
                        let raw = "HTTP/1.1 \(resp.status) OK\r\nContent-Type: application/json\r\nContent-Length: \(resp.jsonBody.utf8.count)\r\nConnection: close\r\n\r\n\(resp.jsonBody)"
                        connection.send(content: Data(raw.utf8), completion: .contentProcessed { _ in
                            connection.cancel()
                        })
                    }
                    return
                }
            }
            if isComplete || error != nil {
                connection.cancel()
            } else {
                self.receiveRequest(connection: connection, buffer: acc)
            }
        }
    }
}

@MainActor
final class AppStoreRegressionTests: XCTestCase {
    private var tmpDir: URL!
    private var defaultsSuiteName: String!
    private var isolatedDefaults: UserDefaults!

    override func setUpWithError() throws {
        let token = UUID().uuidString
        tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("dsh-appstore-tests-\(token)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defaultsSuiteName = "top.dsharnessgo.tests.\(token)"
        isolatedDefaults = UserDefaults(suiteName: defaultsSuiteName)!
        isolatedDefaults.removePersistentDomain(forName: defaultsSuiteName)
    }

    override func tearDownWithError() throws {
        if let suite = defaultsSuiteName {
            isolatedDefaults?.removePersistentDomain(forName: suite)
        }
        if let tmpDir {
            try? FileManager.default.removeItem(at: tmpDir)
        }
    }

    private func makeIsolatedStore(
        secrets: SecretStorage = MockSecretStorage(),
        storageSubdir: String? = nil,
        userDefaults: UserDefaults? = nil,
        accountClient: AccountClient = AccountClient(),
        autoRunLaunchTasks: Bool = false
    ) -> AppStore {
        let root = tmpDir.appendingPathComponent(storageSubdir ?? "env-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let store = AppStore(
            secrets: secrets,
            conversationDiskStore: ConversationDiskStore(directoryURL: root.appendingPathComponent("conversations", isDirectory: true)),
            userDefaults: userDefaults ?? isolatedDefaults,
            storageRootURL: root,
            accountClient: accountClient,
            enableSystemSideEffects: false,
            autoRunLaunchTasks: autoRunLaunchTasks
        )
        return store
    }

    func testNativeSettingsMigrateAndPersistIndependently() throws {
        isolatedDefaults.set(false, forKey: "dsh.ios.systemToolsEnabled")
        let store = makeIsolatedStore()
        XCTAssertFalse(store.nativeCapabilitySettings.calendarAndReminders)
        XCTAssertFalse(store.nativeCapabilitySettings.systemActions)
        XCTAssertTrue(store.nativeCapabilitySettings.deviceStatus)
        store.nativeCapabilitySettings.calendarAndReminders = true
        store.nativeCapabilitySettings.locationPrivacy = .off
        let data = try XCTUnwrap(isolatedDefaults.data(forKey: "dsh.ios.nativeCapabilities.v1"))
        XCTAssertEqual(try JSONDecoder().decode(NativeCapabilitySettings.self, from: data), store.nativeCapabilitySettings)
        let restored = makeIsolatedStore()
        XCTAssertEqual(restored.nativeCapabilitySettings, store.nativeCapabilitySettings)
        restored.setSystemToolsEnabled(true)
        XCTAssertTrue(restored.nativeCapabilitySettings.calendarAndReminders)
        XCTAssertTrue(restored.nativeCapabilitySettings.systemActions)
        XCTAssertEqual(restored.nativeCapabilitySettings.locationPrivacy, .off)
    }

    func testNearbyPlaceApprovalUsesParsedAreaAndLivePrivacy() async throws {
        let store = makeIsolatedStore()
        let convId = store.activeConversation.id
        func search(_ json: String, automation: Bool = false) async -> AppStore.AgentToolResult {
            await store.executeAgentTool(
                call: ToolCallPayload(id: "nearby", name: "search_places", arguments: json),
                permission: store.permissionMode, automation: automation, allowWrite: false, allowNetwork: true,
                allowImage: false, convId: convId, workspaceTarget: .explicit(nil)
            )
        }
        let nearby = #"{"query":"咖啡"}"#
        store.setPermissionMode(.readOnly)
        for enabled in [true, false] {
            store.nativeCapabilitySettings.locationAndWeather = enabled
            store.nativeCapabilitySettings.locationPrivacy = enabled ? .off : .precise
            for args in [nearby, #"{"query":"咖啡","location":"  "}"#] {
                let result = await search(args)
                XCTAssertEqual(result.output, "error: 当前未开启定位，请先开启定位能力或在参数中指定城市或地区名称。")
                XCTAssertTrue(store.pendingLocalApprovalsByConv.isEmpty)
            }
        }
        store.nativeCapabilitySettings.locationAndWeather = true
        store.nativeCapabilitySettings.locationPrivacy = .precise
        let blocked = await search(nearby)
        XCTAssertTrue(blocked.output.contains("只读"))
        store.setPermissionMode(.auto)
        let background = await search(nearby, automation: true)
        XCTAssertTrue(background.output.contains("后台"))
        XCTAssertTrue(store.pendingLocalApprovalsByConv.isEmpty)

        store.setPermissionMode(.ask)
        let task = Task { await search(nearby) }
        defer { task.cancel() }
        let deadline = Date().addingTimeInterval(2)
        while store.pendingLocalApprovalsByConv[convId] == nil && Date() < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        let request = try XCTUnwrap(store.pendingLocalApprovalsByConv[convId])
        XCTAssertEqual(request.toolName, "search_places")
        store.resolveLocalApproval(approved: false, for: convId)
        let denied = await task.value
        XCTAssertFalse(denied.succeeded)
    }

    func testNativeToolExecutionRejectsUnavailableScopesBeforeOSAccess() async {
        let store = makeIsolatedStore()
        store.nativeCapabilitySettings.locationPrivacy = .off
        store.nativeCapabilitySettings.calendarAndReminders = false
        store.nativeCapabilitySettings.clipboard = true
        store.setPermissionMode(.auto)
        func invoke(_ name: String, _ args: String = "{}", automation: Bool = false) async -> AppStore.AgentToolResult {
            await store.executeAgentTool(
                call: ToolCallPayload(id: name, name: name, arguments: args),
                permission: store.permissionMode, allowNavigation: false, automation: automation, allowWrite: false,
                allowNetwork: true, allowImage: false, workspaceTarget: .explicit(nil)
            )
        }
        let denied = [
            await invoke("get_current_location"), await invoke("get_weather"),
            await invoke("search_contacts", #"{"query":"甲"}"#),
            await invoke("ios_system_action", #"{"action":"create_reminder","title":"test"}"#),
            await invoke("ios_system_action", #"{"action":"navigate_maps","title":"test"}"#),
            await invoke("write_clipboard", #"{"text":"test"}"#),
            await invoke("read_clipboard", automation: true),
        ]
        XCTAssertTrue(denied.allSatisfy { !$0.succeeded && $0.weatherCard == nil })
        store.setPermissionMode(.readOnly)
        let blocked = await invoke("read_clipboard")
        XCTAssertTrue(blocked.output.contains("只读"))
        XCTAssertTrue(store.pendingLocalApprovalsByConv.isEmpty)
    }

    // MARK: - P0 #1: Multi-Session Workspace Isolation

    func testMultiSessionWorkspaceIsolation() {
        let store = makeIsolatedStore()

        store.createNewConversation()
        let convAId = store.activeConversation.id // Unbound -> default sandbox

        store.createNewConversation()
        let convBId = store.activeConversation.id
        let folderB = store.createFolder(name: "BoundB-\(UUID().uuidString.prefix(6))", bindToActive: true)!
        store.selectConversation(convBId)

        let convA = store.conversations.first(where: { $0.id == convAId })!
        XCTAssertNil(convA.boundFolderId)

        let defaultRoot = store.defaultSandboxDirectoryURL().standardizedFileURL.path
        let folderBRoot = store.sandboxDirectoryURL(for: folderB).standardizedFileURL.path

        let resolvedA = store.withBoundWorkspaceRoot(target: .explicit(convA.boundFolderId)) { $0.standardizedFileURL.path }
        let resolvedB = store.withBoundWorkspaceRoot(target: .explicit(folderB.id)) { $0.standardizedFileURL.path }

        XCTAssertEqual(resolvedA, defaultRoot, "Unbound background conversation A must NEVER resolve to foreground conversation B's bound folder")
        XCTAssertNotEqual(resolvedA, folderBRoot)
        XCTAssertEqual(resolvedB, folderBRoot)
    }

    // MARK: - P0 #2: Automation allowWrite == false Enforcement

    func testAutomationReadOnlyWritesZeroFiles() async throws {
        let server = try LocalMockSSEServer { _ in
            (delayMs: 20, content: "Report:\n\n```csv\nname,score\nalice,99\n```\n")
        }
        try await server.start()
        defer { server.stop() }

        let store = makeIsolatedStore()
        store.createNewConversation()
        let folderB = store.createFolder(name: "OtherSession-\(UUID().uuidString.prefix(6))", bindToActive: true)!

        let provider = ApiProviderProfile(
            id: "mock-ro",
            name: "MockRO",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-model"],
            selectedModel: "mock-model"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-test", for: provider.id))

        let defaultRoot = store.defaultSandboxDirectoryURL().standardizedFileURL.path
        let folderBRoot = store.sandboxDirectoryURL(for: folderB).standardizedFileURL.path
        let beforeDefault = Set((try? FileManager.default.contentsOfDirectory(atPath: defaultRoot)) ?? [])
        let beforeFolderB = Set((try? FileManager.default.contentsOfDirectory(atPath: folderBRoot)) ?? [])

        let task = AutomationTaskItem(
            title: "ReadOnly CSV Automation",
            prompt: "Generate CSV",
            providerId: provider.id,
            model: "mock-model",
            schedule: .manual,
            allowWrite: false,
            allowNetwork: false,
            allowImageGeneration: false,
            workspaceFolderId: nil
        )
        await store.runAutomationNow(task)

        let afterDefault = Set((try? FileManager.default.contentsOfDirectory(atPath: defaultRoot)) ?? [])
        let afterFolderB = Set((try? FileManager.default.contentsOfDirectory(atPath: folderBRoot)) ?? [])
        let run = store.automationRuns.first(where: { $0.taskId == task.id })
        let conv = store.conversations.first(where: { $0.id == run?.conversationId })

        XCTAssertEqual(run?.status, .succeeded)
        XCTAssertTrue(conv?.messages.last?.deliveredFiles.isEmpty ?? false, "allowWrite == false must produce zero delivered files")
        XCTAssertEqual(afterDefault, beforeDefault, "allowWrite == false must write zero files to default sandbox")
        XCTAssertEqual(afterFolderB, beforeFolderB, "allowWrite == false must write zero files to another session's folder")
    }

    // MARK: - P0 #3: Duplicate Attachment Filename Integrity & Non-Silent Errors

    func testDuplicateAttachmentFilenamesDoNotOverwriteAndErrorsDoNotSucceed() throws {
        let store = makeIsolatedStore()
        store.createNewConversation()

        let dir1 = tmpDir.appendingPathComponent("a1", isDirectory: true)
        let dir2 = tmpDir.appendingPathComponent("a2", isDirectory: true)
        try FileManager.default.createDirectory(at: dir1, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: dir2, withIntermediateDirectories: true)

        let f1 = dir1.appendingPathComponent("fixture.txt")
        let f2 = dir2.appendingPathComponent("fixture.txt")
        try Data("first".utf8).write(to: f1)
        try Data("second".utf8).write(to: f2)

        store.attachDocumentURL(f1)
        store.attachDocumentURL(f2)

        XCTAssertEqual(store.pendingAttachments.count, 2)
        let path1 = store.pendingAttachments[0].resolvedLocalPath
        let path2 = store.pendingAttachments[1].resolvedLocalPath
        XCTAssertNotEqual(path1, path2)
        XCTAssertEqual(try String(contentsOfFile: path1, encoding: .utf8), "first")
        XCTAssertEqual(try String(contentsOfFile: path2, encoding: .utf8), "second")

        // Missing file must fail gracefully without appending
        store.attachDocumentURL(tmpDir.appendingPathComponent("nonexistent.txt"))
        XCTAssertEqual(store.pendingAttachments.count, 2)
    }

    // MARK: - P0 #4: Desktop Routing Capture & Attachment Preservation

    func testDesktopSendRoutesToCapturedSessionAndPreservesUnsupportedImages() async {
        let store = makeIsolatedStore()
        store.accountCredential = AccountCredential(
            serverUrl: "https://mock.local",
            accessToken: "a",
            refreshToken: "r",
            userId: "u1",
            username: "tester",
            deviceId: "d1"
        )
        store.accountAuthState = .authenticated
        store.desktopCredential = DesktopCredential(
            origin: "https://127.0.0.1:1",
            instanceId: "inst-1",
            deviceId: "d1",
            deviceToken: "tok",
            deviceExpiresAt: 9_999_999_999_000,
            sessionCookie: "c=1",
            computerName: "MockMac"
        )
        store.workspaceEnvironment = .desktop
        store.remoteSessions = [
            RemoteSessionSummary(id: "sess-A", title: "Session A", workspaceId: "ws-1", updatedAtMs: 1000, running: false),
            RemoteSessionSummary(id: "sess-B", title: "Session B", workspaceId: "ws-1", updatedAtMs: 900, running: false),
        ]
        store.activeRemoteSessionId = "sess-A"

        // Image attachment must not be wiped silently (and composer draft stays intact!)
        store.setComposerText("check image", for: store.activeConversation.id)
        store.attachImageData(Data([0x89, 0x50, 0x4E, 0x47]), filename: "capture.png")
        XCTAssertEqual(store.pendingAttachments.count, 1)
        let acceptedImg = store.sendDesktopMessage("check image")
        XCTAssertFalse(acceptedImg)
        XCTAssertEqual(store.pendingAttachments.count, 1, "Unsupported image attachment must stay in composer")
        XCTAssertEqual(store.activeComposerText, "check image", "Draft text must stay intact when send validation fails")
        XCTAssertTrue((store.remoteMessagesBySessionId["sess-A"] ?? []).isEmpty)

        // Switching to Session B immediately after tapping Send must STILL route strictly to Session A
        // And when the virtual desktop send fails (unreachable 127.0.0.1:1), running MUST roll back to false!
        store.setPendingAttachments([], for: store.activeConversation.id)
        let acceptedA = store.sendDesktopMessage("hello only A")
        XCTAssertTrue(acceptedA)
        store.activeRemoteSessionId = "sess-B"
        try? await Task.sleep(for: .milliseconds(350))

        let msgsB = store.remoteMessagesBySessionId["sess-B"] ?? []
        XCTAssertTrue(msgsB.isEmpty, "Session B must receive zero messages after switching")
        XCTAssertEqual(store.remoteSessions.first(where: { $0.id == "sess-A" })?.running, false, "Failed desktop send MUST NOT remain stuck in running/streaming state")
        XCTAssertFalse(store.isCurrentlyStreaming)
    }

    // MARK: - P1 #5: Incremental Conversation Persistence Round-Trip

    func testIncrementalConversationDiskPersistence() {
        let store = makeIsolatedStore(storageSubdir: "incr-store")
        store.conversations = []

        store.createNewConversation()
        let c1 = store.activeConversation.id
        store.renameConversation(c1, title: "持久化会话一")
        store.createNewConversation()
        let c2 = store.activeConversation.id
        store.renameConversation(c2, title: "持久化会话二")
        store.deleteConversation(c1)
        store.flushConversationPersistence()

        let loaded = store.conversationDiskStore.loadAll().conversations
        XCTAssertEqual(loaded.map(\.id), [c2])
        XCTAssertEqual(loaded.first?.title, "持久化会话二")
    }

    // MARK: - P1 #8: Desktop WebSocket 55ms Coalescing

    func testDesktopStreamDeltaCoalescesAndFlushesCleanly() async {
        let store = makeIsolatedStore()
        store.remoteSessions = [
            RemoteSessionSummary(id: "sess-stream", title: "Stream", workspaceId: "ws-1", updatedAtMs: 1000, running: false)
        ]

        // First delta flushes immediately (0ms latency)
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-stream", turn: 1, step: 1, index: 0, isReasoning: false, text: "Hello"))
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-stream"]?.content, "Hello")

        // Rapid burst within 55ms is coalesced into pending buffer before flush
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-stream", turn: 1, step: 1, index: 0, isReasoning: false, text: " "))
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-stream", turn: 1, step: 1, index: 0, isReasoning: false, text: "World"))
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-stream"]?.content, "Hello", "Rapid burst should coalesce instead of rebuilding synchronously every delta")

        try? await Task.sleep(for: .milliseconds(90))
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-stream"]?.content, "Hello World")

        store.handleDesktopStreamEvent(.turnEnd(sessionId: "sess-stream"))
        XCTAssertEqual(store.remoteSessions.first(where: { $0.id == "sess-stream" })?.running, false)
        // Without a successful history backfill covering the assistant reply, live content is preserved so user never sees text vanish!
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-stream"]?.content, "Hello World")
    }

    // MARK: - Round-2 P0: Safe File Import (Self-Copy, Same-Name Directory, GGUF Self-Import)

    func testSafeWorkspaceAndGGUFImportNeverDestroysOriginalsOrDirectories() async throws {
        let store = makeIsolatedStore()
        let wsRoot = store.defaultSandboxDirectoryURL()
        let fm = FileManager.default

        // 1. Importing demo.txt onto itself must NOT delete demo.txt
        let demoURL = wsRoot.appendingPathComponent("demo.txt")
        try Data("hello-demo".utf8).write(to: demoURL)
        let selfImport = store.importFileToWorkspace(demoURL, subpath: "")
        XCTAssertEqual(selfImport?.wasSameFile, true)
        XCTAssertEqual(try String(contentsOf: demoURL, encoding: .utf8), "hello-demo")

        // 2. Importing a regular file named `archive` when `archive/` directory exists MUST fail and preserve marker file!
        let archiveDir = wsRoot.appendingPathComponent("archive", isDirectory: true)
        try fm.createDirectory(at: archiveDir, withIntermediateDirectories: true)
        let markerURL = archiveDir.appendingPathComponent("marker.txt")
        try Data("directory-preserved".utf8).write(to: markerURL)

        let extFile = tmpDir.appendingPathComponent("archive")
        try Data("file-payload".utf8).write(to: extFile)
        let dirResult = await store.importFileToWorkspaceAsync(extFile, subpath: "")
        XCTAssertNil(dirResult, "Regular file MUST NOT replace an existing directory")
        XCTAssertEqual(try String(contentsOf: markerURL, encoding: .utf8), "directory-preserved")

        // 3. Importing a GGUF file onto its own path inside localModelsDirectoryURL() MUST preserve it!
        let ggufURL = store.localModelsDirectoryURL().appendingPathComponent("self-test.gguf")
        var ggufBytes = Data("GGUF".utf8)
        ggufBytes.append(Data(repeating: 0x22, count: 64))
        try ggufBytes.write(to: ggufURL)
        let ggufRes = await store.importLocalGGUFAsync(url: ggufURL)
        XCTAssertEqual(ggufRes?.wasSameFile, true)
        XCTAssertEqual(try Data(contentsOf: ggufURL), ggufBytes)
    }

    // MARK: - Round-2 P1: Unified Account Auth State Machine (401 Expiry, Refresh Rotation, 503 Offline, Logout Race, QR Rotation)

    func testAccountAuthStateMachine401ExpiryRefreshRetryAndGenerationRace() async throws {
        // Scenario A: Persistent 401 -> must clear Keychain, memory, desktop relay, and refuse returning stale relay credentials
        let server401 = try LocalMockHTTPServer { _ in
            LocalMockHTTPServer.Response(status: 401, delayMs: 10, jsonBody: #"{"error":"token_expired"}"#)
        }
        try await server401.start()
        defer { server401.stop() }

        let secrets = MockSecretStorage()
        let store = makeIsolatedStore(secrets: secrets)
        store.createNewConversation()
        store.renameConversation(store.activeConversation.id, title: "保留本地对话")

        let expiredCred = AccountCredential(
            serverUrl: "http://127.0.0.1:\(server401.port)",
            accessToken: "stale-access",
            refreshToken: "stale-refresh",
            userId: "u-401",
            username: "expiredUser",
            deviceId: "dev-1"
        )
        let encodedAcc = String(data: try JSONEncoder().encode(expiredCred), encoding: .utf8)!
        try secrets.save(secret: encodedAcc, account: AppStore.Keys.accountCredentialKey)
        store.accountCredential = expiredCred
        store.accountAuthState = .restoring
        store.desktopCredential = DesktopCredential(
            origin: "https://relay.mock",
            instanceId: "inst-401",
            deviceId: "dev-1",
            deviceToken: "dtok",
            deviceExpiresAt: 9_999_999_999_000,
            sessionCookie: "c=1",
            computerName: "MyMac"
        )

        await store.refreshAccountDevices()

        XCTAssertEqual(store.accountAuthState, .expiredReauthRequired)
        XCTAssertTrue(store.accountSessionExpired)
        XCTAssertNil(store.accountCredential, "Expired account credential MUST be cleared from memory")
        XCTAssertNil(secrets.load(account: AppStore.Keys.accountCredentialKey), "Expired account credential MUST be cleared from Keychain")
        XCTAssertFalse(store.hasActiveDesktopConnection, "Desktop connection MUST NOT remain active after account expiry")
        let forcedRelayCred = await store.freshAccountCredentialForRelay(forceRefresh: true)
        XCTAssertNil(forcedRelayCred, "Force-refresh relay credential MUST return nil after expiry, never stale token")
        XCTAssertEqual(store.expiredAccountDisplayHint?.username, "expiredUser")
        XCTAssertTrue(store.conversations.contains(where: { $0.title == "保留本地对话" }), "Local chats must survive account expiry")

        // Scenario B: First 401 -> single coalesced refresh succeeds -> retry succeeds & persists rotated tokens
        let serverRotate = try LocalMockHTTPServer { req in
            if req.path == "/api/v1/auth/refresh" {
                return LocalMockHTTPServer.Response(
                    status: 200,
                    delayMs: 10,
                    jsonBody: #"{"accessToken":"fresh-access-2","refreshToken":"fresh-refresh-2"}"#
                )
            }
            if req.authorization == "Bearer old-access-1" {
                return LocalMockHTTPServer.Response(status: 401, delayMs: 10, jsonBody: #"{"error":"token_expired"}"#)
            }
            if req.path == "/api/v1/devices" {
                return LocalMockHTTPServer.Response(status: 200, delayMs: 10, jsonBody: #"{"devices":[]}"#)
            }
            if req.path == "/api/v1/me" {
                return LocalMockHTTPServer.Response(
                    status: 200,
                    delayMs: 10,
                    jsonBody: #"{"user":{"id":"u-rot","username":"rotUser","email":"r@test.local","nickname":"Rot"}}"#
                )
            }
            return LocalMockHTTPServer.Response(status: 200, delayMs: 5, jsonBody: #"{}"#)
        }
        try await serverRotate.start()
        defer { serverRotate.stop() }

        let secretsB = MockSecretStorage()
        let storeB = makeIsolatedStore(secrets: secretsB)
        let credB = AccountCredential(
            serverUrl: "http://127.0.0.1:\(serverRotate.port)",
            accessToken: "old-access-1",
            refreshToken: "old-refresh-1",
            userId: "u-rot",
            username: "rotUser",
            deviceId: "dev-rot"
        )
        storeB.accountCredential = credB
        storeB.accountAuthState = .restoring
        await storeB.refreshAccountDevices()

        XCTAssertEqual(storeB.accountAuthState, .authenticated)
        XCTAssertEqual(storeB.accountCredential?.accessToken, "fresh-access-2")
        XCTAssertEqual(storeB.accountCredential?.refreshToken, "fresh-refresh-2")
        let storedJSON = secretsB.load(account: AppStore.Keys.accountCredentialKey) ?? ""
        XCTAssertTrue(storedJSON.contains("fresh-refresh-2"))

        // Scenario C: Transient 503 preserves credentials in `.offlineUnverified` (retryable!)
        let server503 = try LocalMockHTTPServer { _ in
            LocalMockHTTPServer.Response(status: 503, delayMs: 10, jsonBody: #"{"error":"unavailable"}"#)
        }
        try await server503.start()
        defer { server503.stop() }

        let storeC = makeIsolatedStore()
        storeC.accountCredential = AccountCredential(
            serverUrl: "http://127.0.0.1:\(server503.port)",
            accessToken: "ok-access",
            refreshToken: "ok-refresh",
            userId: "u-503",
            username: "offlineUser",
            deviceId: "dev-503"
        )
        storeC.accountAuthState = .restoring
        await storeC.refreshAccountDevices()
        XCTAssertEqual(storeC.accountAuthState, .offlineUnverified)
        XCTAssertNotNil(storeC.accountCredential)
        XCTAssertFalse(storeC.accountSessionExpired)

        // Scenario D: Logout while slow devices request is in-flight -> late response MUST NOT resurrect old session!
        let serverSlow = try LocalMockHTTPServer { req in
            if req.path == "/api/v1/devices" {
                return LocalMockHTTPServer.Response(status: 200, delayMs: 250, jsonBody: #"{"devices":[]}"#)
            }
            return LocalMockHTTPServer.Response(status: 200, delayMs: 5, jsonBody: #"{}"#)
        }
        try await serverSlow.start()
        defer { serverSlow.stop() }

        let storeD = makeIsolatedStore()
        storeD.accountCredential = AccountCredential(
            serverUrl: "http://127.0.0.1:\(serverSlow.port)",
            accessToken: "slow-access",
            refreshToken: "slow-refresh",
            userId: "u-slow",
            username: "slowUser",
            deviceId: "dev-slow"
        )
        storeD.accountAuthState = .authenticated
        let refreshTask = Task { await storeD.refreshAccountDevices() }
        try? await Task.sleep(for: .milliseconds(50))
        await storeD.logoutAccount()
        await refreshTask.value
        XCTAssertEqual(storeD.accountAuthState, .signedOut)
        XCTAssertNil(storeD.accountCredential)
    }

    // MARK: - Round-2 P1: Desktop Stream User Commit & Failed History Never Drop Prefix

    func testDesktopStreamUserCommitAndFailedHistoryNeverDropPrefix() async {
        let store = makeIsolatedStore()
        store.remoteSessions = [
            RemoteSessionSummary(id: "sess-1", title: "S1", workspaceId: "ws-1", updatedAtMs: 1000, running: true),
            RemoteSessionSummary(id: "sess-2", title: "S2", workspaceId: "ws-1", updatedAtMs: 900, running: true),
        ]
        store.activeRemoteSessionId = "sess-1"

        // Repro from audit report: user commit -> "Hello" -> wait 500ms (without history backfill) -> " World"
        store.handleDesktopStreamEvent(.messageCommitted(sessionId: "sess-1", role: "user", turn: 1, step: 0))
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-1", turn: 1, step: 1, index: 0, isReasoning: false, text: "Hello"))
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-2", turn: 1, step: 1, index: 0, isReasoning: false, text: "OtherSession"))
        try? await Task.sleep(for: .milliseconds(450))
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-1", turn: 1, step: 1, index: 0, isReasoning: false, text: " World"))
        try? await Task.sleep(for: .milliseconds(90))

        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-1"]?.content, "Hello World", "User commit + failed history backfill MUST NOT drop 'Hello' prefix!")
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-2"]?.content, "OtherSession")

        // Late older-turn commit MUST NOT wipe newer turn 2 stream
        store.handleDesktopStreamEvent(.delta(sessionId: "sess-1", turn: 2, step: 1, index: 0, isReasoning: false, text: "Turn 2 answer"))
        store.handleDesktopStreamEvent(.messageCommitted(sessionId: "sess-1", role: "assistant", turn: 1, step: 1))
        try? await Task.sleep(for: .milliseconds(420))
        XCTAssertEqual(store.liveRemoteStreamMessagesBySessionId["sess-1"]?.content, "Turn 2 answer")
    }

    // MARK: - Round-2 P1: Voice Pack Scan Never Mutates Engine Choice or License Consent

    func testV3SurvivesLateV1Write() throws {
        let secrets = MockSecretStorage()
        let store = makeIsolatedStore(secrets: secrets)
        let generation = store.accountAuthGeneration
        var value = AccountCredential(serverUrl: "https://test.invalid", accessToken: "a1", refreshToken: "r1",
                                      userId: "test", username: "test", deviceId: "device")
        XCTAssertTrue(store.applyVerifiedAccountCredential(value, expectedGeneration: generation))
        let v1 = value
        let version = store.accountTokenVersion
        for i in 2...3 {
            let source = (value.accessToken, value.refreshToken)
            value.accessToken = "a\(i)"
            value.refreshToken = "r\(i)"
            XCTAssertTrue(store.applyVerifiedAccountCredential(value, expectedGeneration: generation,
                expectedTokenVersion: store.accountTokenVersion, sourceTokens: source))
        }
        _ = store.applyVerifiedAccountCredential(v1, expectedGeneration: generation, expectedTokenVersion: version,
                                                 sourceTokens: (v1.accessToken, v1.refreshToken))
        XCTAssertEqual(store.accountTokenVersion, version + 2)
        XCTAssertEqual(store.accountCredential?.accessToken, "a3")
        let saved = try XCTUnwrap(secrets.load(account: AppStore.Keys.accountCredentialKey))
        XCTAssertEqual(try JSONDecoder().decode(AccountCredential.self, from: Data(saved.utf8)).refreshToken, "r3")
    }

    func testAnthropicToolResultsBudgetAndSingleStop() async throws {
        let captured = OSAllocatedUnfairLock(initialState: "")
        let server = try LocalMockHTTPServer { request in
            captured.withLock { $0 = request.body }
            return .init(status: 200, delayMs: 0, jsonBody: "data: {\"type\":\"message_stop\"}\n\ndata: [DONE]\n\n")
        }
        try await server.start()
        defer { server.stop() }
        let provider = ApiProviderProfile(name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1",
                                          protocolKind: .anthropic, models: ["claude-sonnet-4"])
        let calls = ["a", "b"].map { ToolCallPayload(id: $0, name: "read_file", arguments: "{}") }
        for effort in [ReasoningEffort.high, .xhigh] {
            let stream = await OpenAIChatClient().streamCompletion(provider: provider, apiKey: "mock",
                messages: [.init(role: .user, content: "test")],
                extraToolTurns: [.assistant(content: "", reasoning: nil, toolCalls: calls),
                                 .toolResult(toolCallId: "a", name: "read_file", content: "1"),
                                 .toolResult(toolCallId: "b", name: "read_file", content: "2")],
                systemPrompt: nil, effort: effort, fastBoost: true)
            var stops = 0
            for try await delta in stream where delta.isDone { stops += 1 }
            XCTAssertEqual(stops, 1)
            let body = Data(captured.withLock { $0 }.utf8)
            let json = try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [String: Any])
            let messages = try XCTUnwrap(json["messages"] as? [[String: Any]])
            XCTAssertEqual(messages.count, 3)
            XCTAssertEqual(messages.last?["role"] as? String, "user")
            let results = try XCTUnwrap(messages.last?["content"] as? [[String: Any]])
            XCTAssertEqual(results.compactMap { $0["tool_use_id"] as? String }, ["a", "b"])
            let thinking = try XCTUnwrap(json["thinking"] as? [String: Any])
            XCTAssertGreaterThan(try XCTUnwrap(json["max_tokens"] as? Int), try XCTUnwrap(thinking["budget_tokens"] as? Int))
        }
    }

    func testVoicePackScanNeverMutatesUserEngineOrTermsConsent() throws {
        let store = makeIsolatedStore()
        var settings = LiveVoiceSettings()
        settings.engine = .system
        settings.acceptedNonCommercialVoiceTerms = false
        store.updateLiveVoiceSettings(settings)

        // 创建满足 Kokoro 文件大小检查的稀疏文件，无需下载模型。
        let kokoroPack = OnDeviceVoiceModelCatalog.kokoroZhEn
        let kokoroDir = store.voiceModelDirectory(for: kokoroPack.id)
        try FileManager.default.createDirectory(at: kokoroDir, withIntermediateDirectories: true)
        for f in kokoroPack.files {
            let fileURL = kokoroDir.appendingPathComponent(f.relativePath)
            try FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data([1]).write(to: fileURL)
            let handle = try FileHandle(forWritingTo: fileURL)
            try handle.truncate(atOffset: UInt64(max(1, f.approxBytes)))
            try handle.close()
        }

        store.scanInstalledVoicePacks()
        XCTAssertTrue(store.installedVoicePackIds.contains(kokoroPack.id))
        XCTAssertEqual(store.liveVoiceSettings.engine, .system, "Scanning installed voice packs must NEVER silently override user's selected engine")
        XCTAssertFalse(store.liveVoiceSettings.acceptedNonCommercialVoiceTerms, "Scanning must NEVER silently mark non-commercial voice terms accepted")
    }

    // MARK: - Round-2 P1: Clear Incomplete Model Caches Excludes Active Downloads

    func testClearIncompleteModelCachesExcludesActiveDownloads() throws {
        let store = makeIsolatedStore()
        let modelsDir = store.localModelsDirectoryURL()
        let activeModel = LocalModelCatalog.all[0]
        let activePart = modelsDir.appendingPathComponent("\(activeModel.storageFileName).part")
        let stalePart = modelsDir.appendingPathComponent("orphan-stale.gguf.part")
        try Data("active-bytes".utf8).write(to: activePart)
        try Data("stale-bytes".utf8).write(to: stalePart)

        store.activeDownloads[activeModel.id] = ModelDownloadProgress(modelId: activeModel.id, bytesReceived: 12, totalBytes: 100)
        let res = store.clearIncompleteModelCaches()

        XCTAssertEqual(res.removed, 1)
        XCTAssertEqual(res.skippedActive, 1)
        XCTAssertEqual(res.failed, 0)
        XCTAssertTrue(FileManager.default.fileExists(atPath: activePart.path), "Active download .part file must be preserved")
        XCTAssertFalse(FileManager.default.fileExists(atPath: stalePart.path), "Stale orphan .part file must be removed")
    }

    // MARK: - Round-2 P1: Plugin Hub Content-Hash Key Prevents Collisions

    func testBase64ImageCacheContentKeyAvoidsSameLengthPrefixSuffixCollision() {
        let prefix = String(repeating: "A", count: 64)
        let suffix = String(repeating: "Z", count: 64)
        let img1 = prefix + "MIDDLE_PAYLOAD_ONE_1111" + suffix
        let img2 = prefix + "MIDDLE_PAYLOAD_TWO_2222" + suffix
        XCTAssertEqual(img1.count, img2.count)
        let key1 = MediaAssetCache.contentDigestKey(for: img1, namespace: "test")
        let key2 = MediaAssetCache.contentDigestKey(for: img2, namespace: "test")
        XCTAssertNotEqual(key1, key2, "Two equal-length Base64 images with identical prefix/suffix MUST produce distinct cache keys")
    }

    // MARK: - Round-2 P2: Automation Notification Tap Semantics

    func testAutomationNotificationTapDefaultsToViewAndBlocksDisabledTasks() async {
        let store = makeIsolatedStore()
        store.createNewConversation()
        let resultConvId = store.activeConversation.id

        let disabledTask = AutomationTaskItem(
            title: "已停用任务",
            prompt: "hi",
            providerId: "missing",
            model: "m1",
            schedule: .once,
            enabled: false
        )
        let completedTask = AutomationTaskItem(
            title: "已完成任务",
            prompt: "hi",
            providerId: "missing",
            model: "m1",
            schedule: .once,
            enabled: true
        )
        let slotDate = Date()
        let existingRun = AutomationRunRecord(
            taskId: completedTask.id,
            title: completedTask.title,
            model: completedTask.model,
            startedAt: slotDate,
            finishedAt: slotDate,
            status: .succeeded,
            outputPreview: "done",
            conversationId: resultConvId
        )
        store.automationTasks = [disabledTask, completedTask]
        store.automationRuns = [existingRun]

        // 1. Disabled task must NEVER trigger even with explicitRunAction = true
        let ranDisabled = await store.handleAutomationNotificationTap(taskId: disabledTask.id, explicitRunAction: true)
        XCTAssertFalse(ranDisabled)

        // 2. Default tap opens existing run result without re-running
        store.createNewConversation()
        XCTAssertNotEqual(store.activeConversation.id, resultConvId)
        let ranDefault = await store.handleAutomationNotificationTap(taskId: completedTask.id, scheduledAt: slotDate, explicitRunAction: false)
        XCTAssertFalse(ranDefault)
        XCTAssertEqual(store.activeConversation.id, resultConvId)

        // 3. Explicit run action deduplicates same scheduled slot
        let ranDup = await store.handleAutomationNotificationTap(taskId: completedTask.id, scheduledAt: slotDate, explicitRunAction: true)
        XCTAssertFalse(ranDup)
    }

    func testLiveVoiceTapOnlyUsesPlaybackAndReleasesRecording() {
        let recorder = NativeVoiceRecorder()
        let speaker = NativeSpeechSpeaker()
        speaker.duplexAudioHost = recorder
        let session = AVAudioSession.sharedInstance()
        defer {
            speaker.stop()
            recorder.stopRecording()
        }
        recorder.bargeInSensitivity = .tapOnly
        recorder.isRecording = true
        recorder.startBargeInMonitoring()
        speaker.beginLiveStream(messageId: "tap", locale: Locale(identifier: "zh-CN"))
        XCTAssertFalse(recorder.isRecording)
        XCTAssertFalse(recorder.isBargeInMonitoring)
        XCTAssertEqual(session.category, .playback)
        XCTAssertEqual(session.mode, .spokenAudio)

        for mode in [VoiceBargeInSensitivity.standard, .sensitive] {
            recorder.bargeInSensitivity = mode
            speaker.beginLiveStream(messageId: mode.rawValue, locale: Locale(identifier: "zh-CN"))
            XCTAssertEqual(session.category, .playAndRecord)
            XCTAssertEqual(session.mode, .videoChat)
        }
    }

    func testLiveVoiceStreamingWAVIsPlayableAndSilentClipsFail() throws {
        typealias Clip = NativeSpeechSpeaker.PreparedSpeech
        let samples = (0..<6_000).map { Float(sin(Double($0) * 0.1)) * 0.1 }
        var wav = AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: 24_000)
        // Both sizes may be unknown when a server sends a WAV before finishing synthesis.
        for offset in [4, 40] {
            wav.replaceSubrange(offset..<(offset + 4), with: [0xff, 0xff, 0xff, 0xff])
        }
        let standalone = try Clip(data: wav, interactive: true, playbackOnly: true)
        XCTAssertNil(standalone.duplexSamples)
        let player = try AVAudioPlayer(data: standalone.data)
        XCTAssertEqual(player.duration, 0.25, accuracy: 0.01)
        let duplex = try Clip(data: wav, interactive: true, playbackOnly: false)
        XCTAssertEqual(duplex.duplexSamples?.count, samples.count)

        let silent = AudioReferenceProcessor.encodeWAV(samples: Array(repeating: 0, count: 6_000), sampleRate: 24_000)
        for standalone in [true, false] {
            XCTAssertThrowsError(try Clip(data: silent, interactive: true, playbackOnly: standalone)) { error in
                guard case ExpressiveTTSError.invalidAudioResponse = error else {
                    return XCTFail("Unexpected error: \(error)")
                }
            }
        }
    }

    func testLiveVoiceTapOnlyPlaysFishSentencesInOrder() async throws {
        final class MockFish: URLProtocol, @unchecked Sendable {
            override class func canInit(with request: URLRequest) -> Bool { true }
            override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
            override func stopLoading() {}
            override func startLoading() {
                let samples = (0..<6_000).map { Float(sin(Double($0) * 0.1)) * 0.001 }
                var wav = AudioReferenceProcessor.encodeWAV(samples: samples, sampleRate: 24_000)
                wav.replaceSubrange(40..<44, with: [0xff, 0xff, 0xff, 0xff])
                let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                               headerFields: ["Content-Type": "audio/wav"])!
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: wav)
                client?.urlProtocolDidFinishLoading(self)
            }
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockFish.self]
        let session = URLSession(configuration: config)
        let recorder = NativeVoiceRecorder()
        recorder.bargeInSensitivity = .tapOnly
        let speaker = NativeSpeechSpeaker()
        speaker.duplexAudioHost = recorder
        defer {
            speaker.stop()
            recorder.stopRecording()
            session.invalidateAndCancel()
        }
        // Disable fallback so a failed clip cannot be masked by the simulator's system voice.
        let settings = LiveVoiceSettings(engine: .fishAudio, customBaseURL: "https://voice.invalid",
                                         autoFallbackToSystemVoice: false, bargeInSensitivity: .tapOnly)
        let stream = NativeSpeechSpeaker.ExpressiveStreamConfig(
            client: ExpressiveTTSClient(session: session), engine: settings.engine, voice: settings.activeVoice,
            settings: settings, apiKey: "", referenceAudioData: nil, referenceAudioURL: nil, onDeviceModelDir: nil
        )
        var finishes = 0
        speaker.onFinishSpeaking = { finishes += 1 }
        speaker.beginLiveStream(messageId: "fish", locale: Locale(identifier: "zh-CN"), expressive: stream)
        speaker.enqueueLiveSentence("第一句。")
        speaker.enqueueLiveSentence("第二句。")
        speaker.finishLiveStream()
        var started = false
        for _ in 0..<300 where finishes == 0 {
            started = started || speaker.isActivelyPlayingAudio
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertTrue(started)
        XCTAssertEqual(finishes, 1)
        XCTAssertNil(speaker.lastTTSErrorHint)
        XCTAssertNil(speaker.speakingMessageId)
        XCTAssertEqual(speaker.revealedSpokenText, "第一句。第二句。")
    }

    // MARK: - P1 #9: Live Voice Barge-In Stream Token Isolation

    func testLiveVoiceMergeKeepsOneUserBubbleAndReplacesPlaceholder() throws {
        let store = makeIsolatedStore()
        store.createNewConversation()
        store.sendLiveVoicePrompt("帮我查")
        let first = store.activeConversation.messages
        let userId = try XCTUnwrap(first.first?.id)
        store.sendLiveVoicePrompt("帮我查 上海天气", mergingUserId: userId)
        let merged = store.activeConversation.messages
        XCTAssertEqual(merged.map(\.role), [.user, .assistant])
        XCTAssertEqual(merged.first?.id, userId)
        XCTAssertEqual(merged.first?.content, "帮我查 上海天气")
        XCTAssertNotEqual(merged.last?.id, first.last?.id)
        store.stopStreaming()
    }

    func testLiveVoiceUnsupportedToolsRetriesOnceWithoutSchema() async throws {
        let requests = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { attempt, body in
            requests.withLock { $0.append(body) }
            if attempt == 1 {
                return .badRequest(#"{"error":{"message":"tools not supported"}}"#)
            }
            return .sse("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        }
        try await server.start()
        defer { server.stop() }
        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(id: "mock-voice", name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1",
                                          models: ["mock-flash"], selectedModel: "mock-flash")
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-mock", for: provider.id))
        store.createNewConversation()
        store.sendLiveVoicePrompt("你好")
        let deadline = Date().addingTimeInterval(5)
        while store.isCurrentlyStreaming && Date() < deadline {
            try await Task.sleep(for: .milliseconds(30))
        }
        let bodies = requests.withLock { $0 }
        XCTAssertEqual(bodies.count, 2)
        let first = try XCTUnwrap(bodies.first)
        XCTAssertTrue(first.contains("\"get_weather\""))
        XCTAssertTrue(first.contains("\"search_places\""))
        XCTAssertFalse(first.contains("\"search_contacts\""))
        XCTAssertFalse(first.contains("\"write_file\""))
        XCTAssertFalse(try XCTUnwrap(bodies.last).contains("\"tools\""))
        XCTAssertEqual(store.activeConversation.messages.last?.content, "ok")
        XCTAssertEqual(store.activeConversation.messages.count, 2)
    }

    func testLiveVoiceOptionalRetryKeepsToolsAndSkipsMarkdownApproval() async throws {
        let requests = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { attempt, body in
            requests.withLock { $0.append(body) }
            if attempt == 1 { return .badRequest("Unknown field: temperature") }
            let frame = #"data: {"choices":[{"delta":{"content":"![图](https://example.invalid/test.png)\n```html\n<html><body>live voice delivery fixture for approval</body></html>\n```"},"finish_reason":"stop"}]}"#
            return .sse(frame + "\n\ndata: [DONE]\n\n")
        }
        try await server.start()
        defer { server.stop() }
        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(id: "mock-optional", name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1",
                                          models: ["qwen-flash"], selectedModel: "qwen-flash")
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-mock", for: provider.id))
        store.createNewConversation()
        store.setPermissionMode(.ask)
        store.sendLiveVoicePrompt("你好")
        let deadline = Date().addingTimeInterval(5)
        while store.isCurrentlyStreaming && store.pendingLocalApprovalsByConv.isEmpty && Date() < deadline {
            try await Task.sleep(for: .milliseconds(30))
        }
        XCTAssertTrue(store.pendingLocalApprovalsByConv.isEmpty)
        XCTAssertFalse(store.isCurrentlyStreaming)
        let reply = try XCTUnwrap(store.activeConversation.messages.last)
        XCTAssertFalse(LocalDeliveryExtractor.detectDeliverables(from: reply.content, messageId: reply.id).isEmpty)
        XCTAssertEqual(LocalDeliveryExtractor.extractMarkdownImageURLs(from: reply.content).count, 1)
        XCTAssertTrue(reply.deliveredFiles.isEmpty)
        let bodies = requests.withLock { $0 }
        XCTAssertEqual(bodies.count, 2)
        let first = try XCTUnwrap(bodies.first)
        let last = try XCTUnwrap(bodies.last)
        for field in ["temperature", "enable_thinking"] {
            XCTAssertTrue(first.contains("\"\(field)\""))
            XCTAssertFalse(last.contains("\"\(field)\""))
        }
        XCTAssertTrue(last.contains("\"tools\""))
        XCTAssertTrue(last.contains("\"max_tokens\":1024"))
    }

    func testLiveVoiceDoesNotDropToolsAfterToolRound() async throws {
        let requests = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { attempt, body in
            requests.withLock { $0.append(body) }
            if attempt > 1 { return .badRequest("Unknown field: tools") }
            let frame = #"data: {"choices":[{"index":0,"delta":{"content":"正在查询","tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"fixture_unavailable","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"#
            return .sse(frame + "\n\ndata: [DONE]\n\n")
        }
        try await server.start()
        defer { server.stop() }
        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(id: "mock-followup", name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1",
                                          models: ["mock-flash"], selectedModel: "mock-flash")
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-mock", for: provider.id))
        store.createNewConversation()
        store.sendLiveVoicePrompt("你好")
        let deadline = Date().addingTimeInterval(5)
        while store.isCurrentlyStreaming && Date() < deadline {
            try await Task.sleep(for: .milliseconds(30))
        }
        XCTAssertFalse(store.isCurrentlyStreaming)
        let bodies = requests.withLock { $0 }
        XCTAssertEqual(bodies.count, 2)
        let followup = try XCTUnwrap(bodies.last)
        XCTAssertTrue(followup.contains("\"tool_call_id\""))
        XCTAssertTrue(followup.contains("\"tools\""))
        XCTAssertNotNil(store.activeConversation.messages.last?.errorBanner)
    }

    func testLiveVoiceWaitsForActualRenderTime() {
        XCTAssertNil(NativeVoiceRecorder.renderedSample(nil, segmentStart: 0))
        XCTAssertNil(NativeVoiceRecorder.renderedSample(999, segmentStart: 1000))
        XCTAssertEqual(NativeVoiceRecorder.renderedSample(1000, segmentStart: 1000), 1000)
    }

    func testLiveVoiceThinkingMaskAndSilentBargeInReset() {
        let thinking = NativeVoiceRecorder.LiveChimeKind.thinking
        XCTAssertEqual(thinking.maskDuration(0.38, hardwareAEC: true), 0)
        XCTAssertEqual(thinking.maskDuration(0.38, hardwareAEC: false), 0.47, accuracy: 0.001)
        XCTAssertGreaterThan(NativeVoiceRecorder.LiveChimeKind.cardReady.maskDuration(0.38, hardwareAEC: true), 0.38)
        let recorder = NativeVoiceRecorder()
        recorder.isBargeInMonitoring = true
        var discarded = false
        recorder.onDiscardedUtterance = { discarded = true }
        recorder.processBargeInAudioFrame(normalized: 0.7, frameDuration: 0.1)
        XCTAssertNotNil(recorder.bargeInVoiceOnsetAt)
        recorder.discardLiveUtterance()
        XCTAssertNil(recorder.bargeInVoiceOnsetAt)
        XCTAssertTrue(discarded)
    }

    func testLiveVoiceContextLimitDoesNotRetryAndMapOptOutRemovesSchema() async throws {
        let requests = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { _, body in
            requests.withLock { $0.append(body) }
            return .badRequest(#"{"error":{"code":"context_length_exceeded","message":"too many tokens"}}"#)
        }
        try await server.start()
        defer { server.stop() }
        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(id: "mock-limit", name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1",
                                          models: ["mock-flash"], selectedModel: "mock-flash")
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-mock", for: provider.id))
        store.createNewConversation()
        store.setPermissionMode(.ask)
        store.nativeCapabilitySettings.locationAndWeather = true
        store.nativeCapabilitySettings.systemActions = true
        store.sendLiveVoicePrompt("查上海天气，不要调用地图")
        let deadline = Date().addingTimeInterval(5)
        while store.isCurrentlyStreaming && Date() < deadline {
            try await Task.sleep(for: .milliseconds(30))
        }
        XCTAssertFalse(store.isCurrentlyStreaming)
        let bodies = requests.withLock { $0 }
        XCTAssertEqual(bodies.count, 1)
        let body = try XCTUnwrap(bodies.first)
        XCTAssertTrue(body.contains("\"get_weather\""))
        XCTAssertFalse(body.contains("\"search_places\""))
        XCTAssertFalse(body.contains("\"navigate_maps\""))
        XCTAssertNotNil(store.activeConversation.messages.last?.errorBanner)
    }

    func testDiscardResetsAppleSpeechAndContinuation() {
        let recorder = NativeVoiceRecorder()
        var discarded = false
        recorder.onDiscardedUtterance = { discarded = true }
        recorder.noteAppleSpeech(" …。!? ")
        XCTAssertNil(recorder.appleSpeechStartedAt)
        var starts: [Date] = []
        recorder.onListeningSpeechStart = { starts.append($0) }
        let onset = Date().addingTimeInterval(-1)
        recorder.noteAppleSpeechStart(at: onset)
        XCTAssertEqual(starts, [onset])
        recorder.noteAppleSpeech("查一下")
        recorder.noteAppleSpeech("查一下天气")
        XCTAssertEqual(starts.count, 1)
        XCTAssertEqual(starts.first, recorder.appleSpeechStartedAt)
        XCTAssertNotNil(recorder.appleSpeechStartedAt)
        recorder.discardLiveUtterance()
        XCTAssertTrue(discarded)
        XCTAssertNil(recorder.appleSpeechStartedAt)
        recorder.noteAppleSpeech("下一轮")
        _ = recorder.finishTurnKeepingWarmEngine()
        XCTAssertNil(recorder.appleSpeechStartedAt)
    }

    func testLiveVoiceToolCompatibilityErrors() {
        for body in ["", "invalid model", "invalid_api_key", "context_length_exceeded", "invalid tool arguments",
                     "invalid model: tools not supported"] {
            XCTAssertFalse(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(400, body)))
        }
        XCTAssertTrue(OpenAIChatClient.isToolUnsupportedError(ChatClientError.streamError("Function calling is unsupported")))
        XCTAssertFalse(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(500, "tools not supported")))
        XCTAssertTrue(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(400, "unsupported function_call")))
        XCTAssertTrue(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(422, "不支持工具")))
        XCTAssertFalse(OpenAIChatClient.isToolUnsupportedError(ChatClientError.httpStatus(401, "Unauthorized")))
        XCTAssertFalse(OpenAIChatClient.isToolUnsupportedError(ChatClientError.incompleteStream))
    }

    func testLiveVoiceBargeInPreservesNewStreamingState() async throws {
        let server = try LocalMockSSEServer { body in
            // Full chat history includes prior turns; check the newest turn first!
            if body.contains("second voice turn") {
                return (delayMs: 700, content: "second-reply")
            }
            return (delayMs: 900, content: "first-reply")
        }
        try await server.start()
        defer { server.stop() }

        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(
            id: "mock-voice",
            name: "MockVoice",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-flash"],
            selectedModel: "mock-flash"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-voice", for: provider.id))

        store.createNewConversation()
        let convId = store.activeConversation.id
        store.selectConversation(convId)

        store.sendLiveVoicePrompt("first voice turn")
        try? await Task.sleep(for: .milliseconds(150))
        XCTAssertTrue(store.isCurrentlyStreaming)

        var approval = LocalToolApprovalRequest(toolName: "get_weather", summary: "位置", detail: "")
        approval.replyId = store.activeConversation.messages.last?.id
        let waiting = Task { await store.presentLocalApprovalRequest(approval, for: convId) }
        defer { waiting.cancel() }
        for _ in 0..<100 where store.pendingLocalApproval == nil {
            try await Task.sleep(for: .milliseconds(2))
        }
        XCTAssertEqual(store.pendingLocalApproval?.id, approval.id)
        XCTAssertEqual(DSHLiveVoiceView.pendingVoiceApproval(store, activeReplyId: nil, recording: false)?.id, approval.id)
        XCTAssertNil(DSHLiveVoiceView.pendingVoiceApproval(store, activeReplyId: nil, recording: true))
        store.sendLiveVoicePrompt("second voice turn")
        XCTAssertNil(store.pendingLocalApproval)
        let granted = await waiting.value
        XCTAssertFalse(granted)
        try? await Task.sleep(for: .milliseconds(300))
        XCTAssertTrue(store.isCurrentlyStreaming, "Old cancelled stream must NOT clear the new stream's active state")

        // Wait for second response to complete
        try? await Task.sleep(for: .milliseconds(800))
        let lastMsg = store.conversations.first(where: { $0.id == convId })?.messages.last
        XCTAssertEqual(lastMsg?.content, "second-reply")
        XCTAssertNil(lastMsg?.errorBanner)
        XCTAssertFalse(store.isCurrentlyStreaming)
    }

    // MARK: - Issue #11: Future Once Automation Must Not Fire Early

    func testFutureOnceAutomationIsNotTriggeredEarly() async {
        let store = makeIsolatedStore()
        let futureTask = AutomationTaskItem(
            title: "7 Days Later",
            prompt: "summary",
            providerId: "missing",
            model: "m1",
            schedule: .once,
            wallTime: "09:00",
            onceDate: Date().addingTimeInterval(7 * 86_400),
            enabled: true
        )
        store.automationTasks = [futureTask]
        await store.runDueBackgroundAutomations()
        XCTAssertTrue(store.automationRuns.filter { $0.taskId == futureTask.id }.isEmpty)
    }

    // MARK: - Issues #12 & #13: Local GGUF Usability & Delete Sync

    func testLocalGGUFUsabilityAndDeletePersistence() {
        let store = makeIsolatedStore()
        store.selectLocalChatModel("qwen3.5-2b-q4_k_m")
        XCTAssertFalse(store.hasUsablePhoneModel, "Local GGUF alone must not claim phone chat API is ready")

        store.deleteDownloadedModel("qwen3.5-2b-q4_k_m")
        XCTAssertNil(store.activeLocalChatModelId)
        XCTAssertNil(store.userDefaults.string(forKey: "dsh.ios.localModel.chat"))
    }

    // MARK: - Round-3 P0-1: Unhydrated Conversation Metadata Mutation Never Wipes Disk Messages

    func testUnhydratedConversationMetadataMutationNeverWipesDiskMessages() throws {
        let fm = FileManager.default
        let subdir = "r3-unhydrated-\(UUID().uuidString)"
        let store1 = makeIsolatedStore(storageSubdir: subdir)

        // Create conversation A (older) and B (has 1 user message), then make A newest so B starts unhydrated on relaunch
        store1.createNewConversation()
        let convBId = store1.activeConversation.id
        if let idx = store1.conversations.firstIndex(where: { $0.id == convBId }) {
            store1.conversations[idx].title = "重要会话 B"
            store1.conversations[idx].messages = [ChatMessage(role: .user, content: "绝对不能被置顶清空的正文消息")]
            store1.conversations[idx].updatedAt = Date(timeIntervalSince1970: 1_700_000_100)
        }
        store1.persistConversation(convBId)

        store1.createNewConversation()
        let convAId = store1.activeConversation.id
        if let idx = store1.conversations.firstIndex(where: { $0.id == convAId }) {
            store1.conversations[idx].title = "前台会话 A"
            store1.conversations[idx].messages = [ChatMessage(role: .user, content: "前台消息")]
            store1.conversations[idx].updatedAt = Date(timeIntervalSince1970: 1_700_000_200)
        }
        store1.persistConversation(convAId)
        store1.flushConversationPersistence()

        // Relaunch a fresh AppStore over the same directory; select A -> B stays an unhydrated shell
        let convDir = tmpDir.appendingPathComponent(subdir, isDirectory: true).appendingPathComponent("conversations", isDirectory: true)
        let diskStore = ConversationDiskStore(directoryURL: convDir)
        let convBFileURL = diskStore.fileURL(for: convBId)
        let originalBBytes = try Data(contentsOf: convBFileURL)

        let store2 = makeIsolatedStore(storageSubdir: subdir)
        XCTAssertTrue(store2.unhydratedConversationIds.contains(convBId), "B should initially be an unhydrated shell")

        // Simulate transient disk read failure on B during hydration
        try Data("{corrupted-json".utf8).write(to: convBFileURL)
        let hydrated = store2.hydrateConversationIfNeeded(convBId)
        XCTAssertFalse(hydrated, "Corrupted disk read MUST report failure and keep B marked unhydrated")
        XCTAssertTrue(store2.unhydratedConversationIds.contains(convBId))

        // Restore valid disk body before user taps pin / rename / archive on B
        try originalBBytes.write(to: convBFileURL)

        store2.togglePinConversation(convBId)
        store2.renameConversation(convBId, title: "置顶后的会话 B")
        store2.toggleArchiveConversation(convBId)
        store2.flushConversationPersistence()

        // Reload directly from disk: B's body message MUST remain intact AND metadata updates MUST persist!
        let loadedB = diskStore.loadConversation(id: convBId)
        XCTAssertNotNil(loadedB)
        XCTAssertEqual(loadedB?.messages.count, 1, "Pin/rename/archive on unhydrated chat MUST NEVER overwrite conv-*.json with 0 messages!")
        XCTAssertEqual(loadedB?.messages.first?.content, "绝对不能被置顶清空的正文消息")
        XCTAssertEqual(loadedB?.isPinned, true)
        XCTAssertEqual(loadedB?.title, "置顶后的会话 B")
        XCTAssertEqual(loadedB?.isArchived, true)
    }

    // MARK: - Round-3 P1-2: Concurrent Account Request Started With V1 Never Regresses Rotated V2 Token

    func testConcurrentAccountProfileAndRefreshNeverRegressesNewToken() async throws {
        let server = try LocalMockHTTPServer { req in
            switch (req.method, req.path) {
            case ("PATCH", "/api/v1/me"):
                // Slow request that started with V1 token and completes AFTER V2 refresh has already succeeded
                return LocalMockHTTPServer.Response(
                    status: 200,
                    delayMs: 280,
                    jsonBody: #"{"user":{"id":"u-race","username":"alice","nickname":"新昵称","bio":"新简介"}}"#
                )
            case ("GET", "/api/v1/devices"):
                if req.authorization == "Bearer fresh-access-2" {
                    return LocalMockHTTPServer.Response(status: 200, delayMs: 10, jsonBody: #"{"devices":[]}"#)
                }
                return LocalMockHTTPServer.Response(status: 401, delayMs: 10, jsonBody: #"{"error":"token expired"}"#)
            case ("POST", "/api/v1/auth/refresh"):
                return LocalMockHTTPServer.Response(
                    status: 200,
                    delayMs: 15,
                    jsonBody: #"{"accessToken":"fresh-access-2","refreshToken":"fresh-refresh-2"}"#
                )
            default:
                return LocalMockHTTPServer.Response(status: 200, delayMs: 5, jsonBody: #"{}"#)
            }
        }
        try await server.start()
        defer { server.stop() }

        let secrets = MockSecretStorage()
        let store = makeIsolatedStore(secrets: secrets)
        let v1 = AccountCredential(
            serverUrl: "http://127.0.0.1:\(server.port)",
            accessToken: "old-access-1",
            refreshToken: "old-refresh-1",
            userId: "u-race",
            username: "alice",
            deviceId: "dev-race"
        )
        store.accountCredential = v1
        store.accountAuthState = .authenticated
        if let raw = try? JSONEncoder().encode(v1), let str = String(data: raw, encoding: .utf8) {
            try? secrets.save(secret: str, account: "dsh.go.account.credential")
        }

        // Launch slow profile update (uses V1), then trigger concurrent devices refresh (hits 401 -> rotates to V2)
        let slowProfileTask = Task {
            try await store.updateAccountProfile(nickname: "新昵称", bio: "新简介")
        }
        try? await Task.sleep(for: .milliseconds(50))
        await store.refreshAccountDevices()

        // V2 should already be active immediately after refresh
        XCTAssertEqual(store.accountCredential?.accessToken, "fresh-access-2")
        XCTAssertEqual(store.accountCredential?.refreshToken, "fresh-refresh-2")

        // Now wait for slow V1 profile update to finish — MUST NOT regress V2 back to V1!
        try await slowProfileTask.value

        XCTAssertEqual(store.accountCredential?.accessToken, "fresh-access-2", "Slow V1 request must NEVER overwrite V2 accessToken in memory")
        XCTAssertEqual(store.accountCredential?.refreshToken, "fresh-refresh-2", "Slow V1 request must NEVER overwrite V2 refreshToken in memory")
        XCTAssertEqual(store.accountCredential?.user?.nickname, "新昵称", "Profile update fields should still merge onto V2")

        // Verify persisted Keychain secret also retains V2 tokens AND merged user nickname
        let rawSaved = secrets.load(account: "dsh.go.account.credential")
        let savedCred = rawSaved.flatMap { $0.data(using: .utf8) }.flatMap { try? JSONDecoder().decode(AccountCredential.self, from: $0) }
        XCTAssertEqual(savedCred?.accessToken, "fresh-access-2", "Keychain must retain V2 accessToken")
        XCTAssertEqual(savedCred?.refreshToken, "fresh-refresh-2", "Keychain must retain V2 refreshToken")
        XCTAssertEqual(savedCred?.user?.nickname, "新昵称", "Keychain must retain merged profile fields")
    }

    // MARK: - Round-3 P1-5: Same-Version Plugin Artwork Replacement Invalidates Old Image Under Same AssetKey

    #if canImport(UIKit)
    func testBase64ImageCacheSameAssetKeyUpdatesWhenContentChanges() async throws {
        func makeSolidPNGBase64(red: CGFloat, green: CGFloat, blue: CGFloat) -> String {
            let renderer = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8))
            let img = renderer.image { ctx in
                UIColor(red: red, green: green, blue: blue, alpha: 1.0).setFill()
                ctx.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
            }
            return img.pngData()!.base64EncodedString()
        }

        func centerRGB(of image: UIImage) -> (r: UInt8, g: UInt8, b: UInt8)? {
            guard let cg = image.cgImage else { return nil }
            var pixel: [UInt8] = [0, 0, 0, 0]
            let cs = CGColorSpaceCreateDeviceRGB()
            guard let ctx = CGContext(
                data: &pixel,
                width: 1,
                height: 1,
                bitsPerComponent: 8,
                bytesPerRow: 4,
                space: cs,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return nil }
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: 1, height: 1))
            return (pixel[0], pixel[1], pixel[2])
        }

        let redB64 = makeSolidPNGBase64(red: 1.0, green: 0.0, blue: 0.0)
        let blueB64 = makeSolidPNGBase64(red: 0.0, green: 0.0, blue: 1.0)
        let sharedKey = "bg|same.version.plugin|v1|light"

        let firstImg = await MediaAssetCache.shared.loadBase64ImageAsync(assetKey: sharedKey, base64: redB64, maxPixelEdge: 64)
        let firstRGB = try XCTUnwrap(firstImg.flatMap(centerRGB))
        XCTAssertGreaterThan(firstRGB.r, 200)
        XCTAssertLessThan(firstRGB.b, 50)

        let secondImg = await MediaAssetCache.shared.loadBase64ImageAsync(assetKey: sharedKey, base64: blueB64, maxPixelEdge: 64)
        let secondRGB = try XCTUnwrap(secondImg.flatMap(centerRGB))
        XCTAssertGreaterThan(secondRGB.b, 200, "Replacing artwork under the same assetKey MUST return the updated blue image, not stale cached red")
        XCTAssertLessThan(secondRGB.r, 50)

        // Verify uninstall/invalidation clears cached plugin entry
        MediaAssetCache.shared.invalidatePlugin(id: "same.version.plugin")
        XCTAssertNil(MediaAssetCache.shared.cachedImage(forKey: "\(sharedKey)|p64"))
    }

    func testComposerFormulaConfirmationClearsInputRendersHorizontallyAndSendsWithQuestion() async throws {
        let capturedBodyBox = OSAllocatedUnfairLock(initialState: "")
        let server = try LocalMockSSEServer { body in
            capturedBodyBox.withLock { $0 = body }
            return (delayMs: 30, content: "收敛条件为 Re(alpha) > 0")
        }
        try await server.start()
        defer { server.stop() }

        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(
            id: "mock-math",
            name: "MockMath",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-flash"],
            selectedModel: "mock-flash"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-math", for: provider.id))

        store.createNewConversation()
        let convA = store.activeConversation.id

        let pastedFormula = #"""
        \mathcal{Z}(\alpha,\beta;\gamma,\sigma)
        \;=\;
        \frac{1}{\sqrt{2\pi}\,\Gamma\!\left(\tfrac{3}{2}+\gamma\right)}
        \int_{0}^{\infty}\!\!
        \frac{e^{-\alpha t}\,J_{0}\!\left(\beta\sqrt{t}\,\right)\,
        {}_{2}F_{1}\!\left(\gamma,\,1-\gamma;\tfrac{1}{2};\frac{t}{1+t^2}\right)}
        {\bigl(1+t^2\bigr)^{\sigma}}\;dt
        \;\cdot\;
        \sum_{n=1}^{\infty}
        \frac{(-1)^{n-1}\zeta(n+\sigma)}{n^{\alpha}\binom{2n}{n}}
        """#

        store.setComposerText(pastedFormula, for: convA)
        XCTAssertTrue(store.confirmComposerFormula(for: convA))

        // Confirming a pasted formula MUST move it to pendingFormulas and leave composerText completely empty!
        XCTAssertEqual(store.activeComposerText, "")
        XCTAssertEqual(store.pendingFormulas.count, 1)
        let confirmedLatex = try XCTUnwrap(store.pendingFormulas.first?.latex)
        XCTAssertFalse(confirmedLatex.contains("\n"))

        // Rendered image MUST be horizontal (width >> height), never stacked vertically!
        let rendered = NativeMathTypesetter.shared.render(
            latex: confirmedLatex,
            fontSize: 17.5,
            isDisplay: true,
            inkColor: .label,
            scale: 2.0
        )
        XCTAssertGreaterThan(rendered.size.width, rendered.size.height * 2.5, "Confirmed equation must render horizontally, not vertically")

        // Strict per-conversation isolation: switching to a new conversation MUST NOT carry pendingFormulas!
        store.createNewConversation()
        XCTAssertTrue(store.pendingFormulas.isEmpty)
        store.selectConversation(convA)
        XCTAssertEqual(store.pendingFormulas.count, 1)

        // User types a follow-up question in the empty composer and sends
        store.setComposerText("帮我判断这个积分的收敛条件", for: convA)
        XCTAssertTrue(store.enqueueOrSend(store.activeComposerText))
        XCTAssertEqual(store.activeComposerText, "")
        XCTAssertTrue(store.pendingFormulas.isEmpty)

        try? await Task.sleep(for: .milliseconds(250))

        let userMsg = try XCTUnwrap(store.conversations.first(where: { $0.id == convA })?.messages.first(where: { $0.role == .user }))
        XCTAssertEqual(userMsg.content, "帮我判断这个积分的收敛条件")
        XCTAssertEqual(userMsg.attachedFormulas.count, 1)
        XCTAssertEqual(userMsg.attachedFormulas[0].latex, confirmedLatex)

        let wireBody = capturedBodyBox.withLock { $0 }
        XCTAssertTrue(wireBody.contains("帮我判断这个积分的收敛条件"))
        XCTAssertTrue(wireBody.contains("mathcal"))
        XCTAssertTrue(wireBody.contains("binom"))
        XCTAssertFalse(store.isCurrentlyStreaming)
        store.regenerateLastResponse()
        let regenerated = try XCTUnwrap(store.activeConversation.messages.last { $0.role == .user })
        XCTAssertNotEqual(regenerated.id, userMsg.id)
        XCTAssertEqual(regenerated.attachedFormulas, userMsg.attachedFormulas)
        try await Task.sleep(for: .milliseconds(250))
    }
    #endif

    #if !targetEnvironment(simulator) && os(iOS)
    // MARK: - Physical Device Telemetry: On-Device Voice Metal GPU Memory, Latency & Reclamation

    func testDeviceKeychainColdRead() throws {
        let service = "top.dsharnessgo.tests." + UUID().uuidString
        let account = UUID().uuidString
        let storage = AppleKeychainStore(service: service)
        defer { storage.delete(account: account) }
        try storage.save(secret: "isolated-test", account: account)
        // 直接检查系统项，防止内存或沙盒回退掩盖签名与权限问题。
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: service,
                                    kSecAttrAccount as String: account,
                                    kSecReturnData as String: true]
        var value: CFTypeRef?
        XCTAssertEqual(SecItemCopyMatching(query as CFDictionary, &value), errSecSuccess)
        XCTAssertEqual(value as? Data, Data("isolated-test".utf8))
        XCTAssertEqual(AppleKeychainStore(service: service).load(account: account), "isolated-test")
        storage.delete(account: account)
        XCTAssertEqual(SecItemCopyMatching(query as CFDictionary, nil), errSecItemNotFound)
        XCTAssertNil(AppleKeychainStore(service: service).load(account: account))
    }

    private func currentPhysFootprintMB() -> Double {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size) / 4
        let kr = withUnsafeMutablePointer(to: &info) { ptr in
            ptr.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        guard kr == KERN_SUCCESS else { return -1 }
        return Double(info.phys_footprint) / 1_048_576.0
    }

    func testPhysicalDeviceOnDeviceVoiceMemoryAndLatency() async throws {
        let store = AppStore.sharedLiveInstance ?? makeIsolatedStore()
        store.scanInstalledVoicePacks()

        OnDeviceVoiceEngine.shared.unloadAllModelsSync()
        OnDeviceSenseVoiceRecognizer.shared.releaseSync()
        guard !store.installedVoicePackIds.isEmpty else {
            throw XCTSkip("未预装本地语音包，跳过真机基准")
        }
        let baselineMB = currentPhysFootprintMB()
        let availBeforeMB = Double(os_proc_available_memory()) / 1_048_576.0
        let thermalStart = ProcessInfo.processInfo.thermalState.rawValue
        print(String(format: "[DEVICE-BENCH] baseline phys=%.1f MB avail=%.1f MB thermal=%d installed=%@", baselineMB, availBeforeMB, thermalStart, store.installedVoicePackIds.sorted().joined(separator: ",")))

        // 1. Verify all installed packs pass strict integrity check & orphan `.part` files were cleaned
        let fm = FileManager.default
        for packId in store.installedVoicePackIds {
            let dir = store.voiceModelDirectory(for: packId)
            let partFiles = ((try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [])
                .filter { $0.pathExtension.lowercased() == "part" }
            XCTAssertTrue(partFiles.isEmpty, "Stale .part files should be cleaned once pack \(packId) is verified complete")
        }

        let voice = VoiceProfile.builtInPresets.first!
        var measuredAny = false
        var speechSample: Data?

        // 2. Kokoro INT8 (Sherpa-ONNX CPU)
        if let kokoroDir = store.resolvedOnDeviceModelDir(for: .onDeviceKokoro) {
            measuredAny = true
            let t0 = CFAbsoluteTimeGetCurrent()
            let wav = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                engine: .onDeviceKokoro,
                text: "你好，这是真机端侧语音推理性能与内存测试。",
                modelDir: kokoroDir,
                voice: voice,
                speed: 1.0,
                referenceAudioURL: nil,
                persona: .warm,
                interactiveFastMode: true
            )
            let elapsedMs = (CFAbsoluteTimeGetCurrent() - t0) * 1000.0
            let afterMB = currentPhysFootprintMB()
            XCTAssertGreaterThan(wav.count, 1000)
            speechSample = wav
            print(String(format: "[DEVICE-BENCH] Kokoro-INT8 time=%.0f ms wav=%d B phys=%.1f MB (+%.1f MB)", elapsedMs, wav.count, afterMB, afterMB - baselineMB))
        }

        // 3. OmniVoice Q4 Metal GPU (verifies Kokoro was mutually excluded before loading OmniVoice!)
        let q4Id = OnDeviceVoiceModelCatalog.omniVoiceQ4.id
        if store.installedVoicePackIds.contains(q4Id) {
            measuredAny = true
            let q4Dir = store.voiceModelDirectory(for: q4Id)
            let t0 = CFAbsoluteTimeGetCurrent()
            let wav1 = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                engine: .onDeviceOmniVoice,
                text: "你好，欢迎体验端侧金属加速语音合成。",
                modelDir: q4Dir,
                voice: voice,
                speed: 1.0,
                referenceAudioURL: nil,
                persona: .warm,
                interactiveFastMode: true
            )
            let coldMs = (CFAbsoluteTimeGetCurrent() - t0) * 1000.0
            let t1 = CFAbsoluteTimeGetCurrent()
            let wav2 = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                engine: .onDeviceOmniVoice,
                text: "第二句热推理测试速度非常流畅。",
                modelDir: q4Dir,
                voice: voice,
                speed: 1.0,
                referenceAudioURL: nil,
                persona: .warm,
                interactiveFastMode: true
            )
            let warmMs = (CFAbsoluteTimeGetCurrent() - t1) * 1000.0
            let q4MB = currentPhysFootprintMB()
            XCTAssertGreaterThan(wav1.count, 1000)
            XCTAssertGreaterThan(wav2.count, 1000)
            speechSample = wav2
            print(String(format: "[DEVICE-BENCH] OmniVoice-Q4-Metal cold=%.0f ms warm=%.0f ms wav=%d B phys=%.1f MB (+%.1f MB)", coldMs, warmMs, wav2.count, q4MB, q4MB - baselineMB))
        }

        // 4. OmniVoice Q8 Metal GPU
        let q8Id = OnDeviceVoiceModelCatalog.omniVoiceQ8.id
        if store.installedVoicePackIds.contains(q8Id) {
            measuredAny = true
            let q8Dir = store.voiceModelDirectory(for: q8Id)
            let t0 = CFAbsoluteTimeGetCurrent()
            let wav1 = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                engine: .onDeviceOmniVoice,
                text: "你好，这是旗舰无损声码器端侧测试。",
                modelDir: q8Dir,
                voice: voice,
                speed: 1.0,
                referenceAudioURL: nil,
                persona: .warm,
                interactiveFastMode: true
            )
            let coldMs = (CFAbsoluteTimeGetCurrent() - t0) * 1000.0
            let t1 = CFAbsoluteTimeGetCurrent()
            let wav2 = try await OnDeviceVoiceEngine.shared.synthesizeWAV(
                engine: .onDeviceOmniVoice,
                text: "热启动推理延迟与内存占用测试完成。",
                modelDir: q8Dir,
                voice: voice,
                speed: 1.0,
                referenceAudioURL: nil,
                persona: .warm,
                interactiveFastMode: true
            )
            let warmMs = (CFAbsoluteTimeGetCurrent() - t1) * 1000.0
            let q8MB = currentPhysFootprintMB()
            XCTAssertGreaterThan(wav1.count, 1000)
            XCTAssertGreaterThan(wav2.count, 1000)
            speechSample = wav2
            print(String(format: "[DEVICE-BENCH] OmniVoice-Q8-Metal cold=%.0f ms warm=%.0f ms wav=%d B phys=%.1f MB (+%.1f MB)", coldMs, warmMs, wav2.count, q8MB, q8MB - baselineMB))
        }

        // 5. SenseVoice 5-Language INT8 ASR
        if let svDir = store.resolvedSenseVoiceModelDir {
            measuredAny = true
            // 复用本轮生成的人声，不读麦克风或用户录音。
            let samples: [Float]
            if let speechSample {
                let url = tmpDir.appendingPathComponent("speech.wav")
                try speechSample.write(to: url)
                let pcm = try AudioReferenceProcessor.decodeToMono24kPCM(fileURL: url).samples
                samples = stride(from: 0.0, to: Double(pcm.count), by: 1.5).map { pcm[Int($0)] }
            } else {
                // 只安装了识别模型时，用系统合成测试人声并限制等待时间。
                let synth = AVSpeechSynthesizer()
                let utterance = AVSpeechUtterance(string: "Hello, how are you today?")
                utterance.voice = AVSpeechSynthesisVoice(language: "en-US")
                let buffers = OSAllocatedUnfairLock(initialState: [Float]())
                let finished = expectation(description: "系统合成测试语音")
                synth.write(utterance) { buffer in
                    guard let pcm = buffer as? AVAudioPCMBuffer, pcm.frameLength > 0 else {
                        finished.fulfill()
                        return
                    }
                    guard let channel = pcm.floatChannelData?[0] else { return }
                    let step = pcm.format.sampleRate / 16_000
                    let chunk = stride(from: 0.0, to: Double(pcm.frameLength), by: step).map { channel[Int($0)] }
                    buffers.withLock { $0.append(contentsOf: chunk) }
                }
                await fulfillment(of: [finished], timeout: 10)
                samples = buffers.withLock { $0 }
            }
            XCTAssertGreaterThan(samples.count, 1600)
            let t0 = CFAbsoluteTimeGetCurrent()
            let cold = await OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: samples, modelDir: svDir)
            XCTAssertFalse(try XCTUnwrap(cold).text.isEmpty)
            let coldMs = (CFAbsoluteTimeGetCurrent() - t0) * 1000.0
            let t1 = CFAbsoluteTimeGetCurrent()
            let warm = await OnDeviceSenseVoiceRecognizer.shared.transcribe(samples16k: samples, modelDir: svDir)
            XCTAssertFalse(try XCTUnwrap(warm).text.isEmpty)
            let warmMs = (CFAbsoluteTimeGetCurrent() - t1) * 1000.0
            let peakMB = currentPhysFootprintMB()
            print(String(format: "[DEVICE-BENCH] SenseVoice-INT8 cold=%.0f ms warm=%.0f ms peakWithOmni=%.1f MB", coldMs, warmMs, peakMB))
        }

        // 6. Verify deterministic memory reclamation on unloadAllModelsSync() + releaseSync()
        let beforeUnloadMB = currentPhysFootprintMB()
        OnDeviceVoiceEngine.shared.unloadAllModelsSync()
        OnDeviceSenseVoiceRecognizer.shared.releaseSync()
        try? await Task.sleep(for: .milliseconds(300))
        let afterUnloadMB = currentPhysFootprintMB()
        let thermalEnd = ProcessInfo.processInfo.thermalState.rawValue
        print(String(format: "[DEVICE-BENCH] afterUnload phys=%.1f MB (reclaimed=%.1f MB) thermal=%d", afterUnloadMB, beforeUnloadMB - afterUnloadMB, thermalEnd))

        XCTAssertTrue(measuredAny, "已安装语音包但未执行推理")
        if measuredAny {
            XCTAssertLessThan(afterUnloadMB, beforeUnloadMB - 100.0, "Unloading resident voice models must reclaim >= 100 MB of physical memory")
        }
    }
    #endif
}

extension AppStoreRegressionTests {
    @MainActor
    func testRegistrationRetryReusesOnlyUnexpiredProof() async throws {
        var calls = 0
        let verify = {
            calls += 1
            return try JSONDecoder().decode(AccountProof.self, from: Data(#"{"proof":"test","expiresIn":120}"#.utf8))
        }
        let first = try await RegistrationProof.resolve(nil, verify: verify)
        let retry = try await RegistrationProof.resolve(first, verify: verify)
        XCTAssertEqual(retry.token, "test")
        XCTAssertEqual(calls, 1)
        do {
            _ = try await RegistrationProof.resolve(.init(token: "old", expiresAt: .distantPast), verify: verify)
            XCTFail("已过期凭证不能用于重试")
        } catch {
            XCTAssertEqual(error as? AccountClientError, .httpError(400, "verification_required"))
        }
        XCTAssertEqual(calls, 1)
        _ = try await RegistrationProof.resolve(nil, verify: verify)
        XCTAssertEqual(calls, 2)
    }

    @MainActor
    func testBackgroundStreamKeepAliveReferenceCounting() {
        let keepAlive = BackgroundStreamKeepAlive(enableSystemSideEffects: false)
        XCTAssertFalse(keepAlive.hasActiveStreams)
        XCTAssertFalse(keepAlive.isSceneInactiveOrBackground)

        keepAlive.beginStream("conv-1")
        keepAlive.beginStream("conv-2")
        XCTAssertTrue(keepAlive.hasActiveStreams)
        XCTAssertEqual(keepAlive.activeStreamIds.count, 2)

        keepAlive.sceneDidLeaveForeground()
        XCTAssertTrue(keepAlive.isSceneInactiveOrBackground)

        keepAlive.endStream("conv-1")
        XCTAssertTrue(keepAlive.hasActiveStreams)
        keepAlive.endStream("conv-2")
        XCTAssertFalse(keepAlive.hasActiveStreams)

        keepAlive.sceneDidBecomeActive()
        XCTAssertFalse(keepAlive.isSceneInactiveOrBackground)
    }

    @MainActor
    func testCompanyResearchExcludesMapToolAndBlocksHallucinatedSearchPlaces() async throws {
        try await checkMapOptOut(liveVoice: false)
    }

    func testVoiceMapOptOutBlocksHallucinatedSearchPlaces() async throws {
        try await checkMapOptOut(liveVoice: true)
    }

    private func checkMapOptOut(liveVoice: Bool) async throws {
        let capturedBodies = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { attempt, body in
            capturedBodies.withLock { $0.append(body) }
            if attempt == 1 {
                // Even if an upstream model hallucinates a search_places tool call, the app MUST block it and attach 0 map cards!
                let toolSSE = """
                data: {"id":"mock-1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_bad_map","type":"function","function":{"name":"search_places","arguments":"{\\"query\\":\\"纸猴子\\"}"}}]},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """
                return .sse(toolSSE)
            }
            let finalSSE = """
            data: {"id":"mock-2","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"已通过纯文本/联网方式整理厦门纸猴子资料。"},"finish_reason":null}]}

            data: {"id":"mock-2","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """
            return .sse(finalSSE)
        }
        try await server.start()
        defer { server.stop() }

        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(
            id: "mock-research",
            name: "MockResearch",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-ultra"],
            selectedModel: "mock-ultra"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-research", for: provider.id))

        store.createNewConversation()
        let convId = store.activeConversation.id
        store.selectConversation(convId)
        let prompt = "详细调查厦门纸猴子这家公司，不要调用地图工具，只联网搜索"
        if liveVoice {
            store.sendLiveVoicePrompt(prompt)
        } else {
            store.sendMessage(prompt, conversationId: convId)
        }

        let deadline = Date().addingTimeInterval(5.0)
        while store.isConversationStreaming(convId) && Date() < deadline {
            try? await Task.sleep(for: .milliseconds(40))
        }

        let bodies = capturedBodies.withLock { $0 }
        XCTAssertEqual(bodies.count, 2, "Should complete round 1 blocked tool call + round 2 final answer")
        let first = try XCTUnwrap(bodies.first)
        XCTAssertEqual(first.contains("\"web_search\""), !liveVoice)
        XCTAssertFalse(first.contains("\"search_places\""))
        XCTAssertTrue(try XCTUnwrap(bodies.last).contains("已明确禁止调用地图工具"))

        let assistant = store.conversations.first(where: { $0.id == convId })?.messages.last
        XCTAssertEqual(assistant?.content, "已通过纯文本/联网方式整理厦门纸猴子资料。")
        XCTAssertTrue(assistant?.deliveredPlaces.isEmpty == true, "Blocked search_places MUST NEVER attach map cards")
        XCTAssertEqual(assistant?.toolCalls.first?.name, "search_places")
        XCTAssertEqual(assistant?.toolCalls.first?.succeeded, false)
    }

    @MainActor
    func testTransientNetworkDropAutoRetriesAndRecoversCleanly() async throws {
        let store = makeIsolatedStore()
        store.nativeCapabilitySettings.deviceStatus = true
        let capturedBodies = OSAllocatedUnfairLock(initialState: [String]())
        let server = try LocalRawChatMockServer { attempt, body in
            capturedBodies.withLock { $0.append(body) }
            if attempt == 1 {
                // Simulate sudden TCP drop when user locks screen or switches apps (-1005 networkConnectionLost)
                Task { @MainActor in store.nativeCapabilitySettings.deviceStatus = false }
                return .dropConnection
            }
            let okSSE = """
            data: {"id":"mock-retry","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"recovered-after-drop"},"finish_reason":null}]}

            data: {"id":"mock-retry","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """
            return .sse(okSSE)
        }
        try await server.start()
        defer { server.stop() }

        let provider = ApiProviderProfile(
            id: "mock-retry",
            name: "MockRetry",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-ultra"],
            selectedModel: "mock-ultra"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-retry", for: provider.id))

        store.createNewConversation()
        let convId = store.activeConversation.id
        store.selectConversation(convId)
        store.sendMessage("请帮我总结一下今天的会议要点", conversationId: convId)

        let deadline = Date().addingTimeInterval(6.0)
        while store.isConversationStreaming(convId) && Date() < deadline {
            try? await Task.sleep(for: .milliseconds(50))
        }

        let bodies = capturedBodies.withLock { $0 }
        XCTAssertGreaterThanOrEqual(bodies.count, 2)
        XCTAssertEqual(bodies.first?.contains("\"get_device_status\""), true)
        XCTAssertEqual(bodies.last?.contains("\"get_device_status\""), false)
        let assistant = store.conversations.first(where: { $0.id == convId })?.messages.last
        XCTAssertEqual(assistant?.content, "recovered-after-drop")
        XCTAssertNil(assistant?.errorBanner, "Auto-recovered drop must not show an error banner")
        XCTAssertEqual(assistant?.isInterrupted, false)
    }

    func testShareCardExportRendersMarkdownTablesFormulasAndCodeSynchronously() async throws {
        let store = makeIsolatedStore()
        let formula = AttachedFormula(latex: #"\int_{0}^{\infty} e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}"#)
        let userMsg = ChatMessage(role: .user, content: "推导这个积分并用表格总结常见结果", attachedFormulas: [formula])
        let assistantMarkdown = """
        ## 高斯积分推导

        令 $I = \\int_0^\\infty e^{-x^2}\\,dx$，使用极坐标变换：

        $$
        I^2 = \\int_0^{\\pi/2} \\int_0^\\infty e^{-r^2} r\\,dr\\,d\\theta = \\frac{\\pi}{4}
        $$

        | 积分形式 | 解析结果 | 适用范围 |
        | :--- | :---: | ---: |
        | $\\int_{-\\infty}^{\\infty} e^{-x^2}dx$ | $\\sqrt{\\pi}$ | $a = 1$ |
        | $\\int_{0}^{\\infty} e^{-ax^2}dx$ | $\\frac{1}{2}\\sqrt{\\frac{\\pi}{a}}$ | $a > 0$ |

        - [x] 已验证数值精度 `1e-9`
        - [ ] 拓展到复平面解析延拓

        ```swift
        let gaussian = sqrt(Double.pi) / 2.0
        ```
        """
        let assistantMsg = ChatMessage(role: .assistant, content: assistantMarkdown, modelLabel: "deepseek-reasoner", durationSeconds: 2.4)
        let conv = ChatConversation(title: "新会话", messages: [userMsg, assistantMsg])

        await ShareCardSheet.prewarmAssets(messages: [userMsg, assistantMsg], style: .glass)
        let image = ShareCardSheet.renderExportImageSync(
            conversation: conv,
            messages: [userMsg, assistantMsg],
            style: .glass,
            includeMeta: true,
            accent: Color.blue,
            qrImage: ShareCardSheet.generateQRCode(from: "https://github.com/mionio233-collab/dsharness-go"),
            store: store
        )

        let exported = try XCTUnwrap(image, "ShareCardSheet must export a non-nil UIImage")
        let cg = try XCTUnwrap(exported.cgImage)
        XCTAssertGreaterThanOrEqual(cg.width, 900, "3x retina card width must be >= 900px")
        XCTAssertGreaterThan(cg.height, 600, "Rich Markdown + table + formula card height must reflect full content")
        // Verify dark card mode also renders cleanly without crashing
        let darkImage = ShareCardSheet.renderExportImageSync(
            conversation: conv,
            messages: [userMsg, assistantMsg],
            style: .dark,
            includeMeta: true,
            accent: Color.blue,
            qrImage: nil,
            store: store
        )
        XCTAssertNotNil(darkImage?.cgImage)
    }

    @MainActor
    func testReadOnlyInteractiveChatPromptsApprovalInsteadOfHardFail() async throws {
        let store = makeIsolatedStore()
        store.setPermissionMode(.readOnly)
        store.createNewConversation()
        let convId = store.activeConversation.id
        store.selectConversation(convId)

        let call = ToolCallPayload(id: "call_ro_ws", name: "web_search", arguments: #"{"query":"厦门纸猴子"}"#)
        let task = Task {
            // 任务允许联网，当前只读模式要求用户授权。
            await store.executeAgentTool(
                call: call,
                permission: .readOnly,
                automation: false,
                allowWrite: false,
                allowNetwork: true,
                allowImage: false,
                convId: convId,
                workspaceTarget: .explicit(nil)
            )
        }

        // Wait until the interactive approval card surfaces
        let deadline = Date().addingTimeInterval(2.0)
        while store.pendingLocalApprovalsByConv[convId] == nil && Date() < deadline {
            try? await Task.sleep(for: .milliseconds(20))
        }
        let req = try XCTUnwrap(store.pendingLocalApprovalsByConv[convId], "ReadOnly interactive web_search MUST prompt user approval instead of hard-failing")
        XCTAssertEqual(req.toolName, "web_search")
        XCTAssertEqual(req.detail, "厦门纸猴子")
        XCTAssertEqual(req.kind, .network)

        // Denying resolves cleanly without hanging
        store.resolveLocalApproval(approved: false, for: convId)
        let denied = await task.value
        XCTAssertFalse(denied.succeeded)
        XCTAssertTrue(denied.output.contains("用户拒绝"))

        // Unattended automation in ReadOnly MUST still fail closed immediately without prompting
        let autoRes = await store.executeAgentTool(
            call: call,
            permission: .readOnly,
            automation: true,
            allowWrite: false,
            allowNetwork: false,
            allowImage: false,
            convId: convId,
            workspaceTarget: .explicit(nil)
        )
        XCTAssertFalse(autoRes.succeeded)
        XCTAssertNil(store.pendingLocalApprovalsByConv[convId])
    }

    @MainActor
    func testTaskLimitsAndOneTimeWriteApproval() async throws {
        let store = makeIsolatedStore()
        store.createNewConversation(taskMode: .smart)
        let convId = store.activeConversation.id
        let write = ToolCallPayload(id: "file", name: "write_file", arguments: #"{"path":"scope.txt","content":"local"}"#)
        let file = store.defaultSandboxDirectoryURL().appendingPathComponent("scope.txt")
        store.setPermissionMode(.auto)
        let denied = await store.executeAgentTool(
            call: write, permission: .auto, allowWrite: false, allowNetwork: false,
            allowImage: false, convId: convId, workspaceTarget: .explicit(nil)
        )
        XCTAssertFalse(denied.succeeded)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
        let network = await store.executeAgentTool(
            call: ToolCallPayload(id: "net", name: "http_get", arguments: "{}"),
            permission: .auto, allowWrite: false, allowNetwork: false,
            allowImage: false, convId: convId, workspaceTarget: .explicit(nil)
        )
        XCTAssertFalse(network.succeeded)
        XCTAssertTrue(network.output.contains("联网权限"))

        store.setPermissionMode(.readOnly)
        for switchToAuto in [false, true] {
            let task = Task {
                await store.executeAgentTool(
                    call: write, permission: .readOnly, allowWrite: true, allowNetwork: false,
                    allowImage: false, convId: convId, workspaceTarget: .explicit(nil)
                )
            }
            defer { task.cancel() }
            let deadline = Date().addingTimeInterval(2)
            while store.pendingLocalApprovalsByConv[convId] == nil && Date() < deadline {
                try await Task.sleep(for: .milliseconds(20))
            }
            let request = try XCTUnwrap(store.pendingLocalApprovalsByConv[convId])
            XCTAssertEqual(request.toolName, "write_file")
            if switchToAuto { store.setPermissionMode(.auto) }
            store.resolveLocalApproval(approved: true, for: convId)
            let result = await task.value
            XCTAssertTrue(result.succeeded)
            XCTAssertEqual(store.permissionMode, switchToAuto ? .auto : .readOnly)
            XCTAssertEqual(try String(contentsOf: file, encoding: .utf8), "local")
        }
    }

    @MainActor
    func testReadOnlyBeforeDeliveryAndEmptyReplyStatus() async throws {
        let server = try LocalRawChatMockServer { attempt, _ in
            if attempt > 1 { return .sse("data: [DONE]\n\n") }
            return .sse("""
            data: {"choices":[{"index":0,"delta":{"content":"<!doctype html><html><head><title>scope</title></head><body>isolated delivery fixture</body></html>"},"finish_reason":null}]}

            data: [DONE]

            """)
        }
        try await server.start()
        defer { server.stop() }
        let store = makeIsolatedStore()
        let provider = ApiProviderProfile(id: "mock-scope", name: "Mock", baseURL: "http://127.0.0.1:\(server.port)/v1", models: ["mock"], selectedModel: "mock")
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-mock", for: provider.id))
        store.setPermissionMode(.auto)
        for expectFile in [true, false] {
            store.createNewConversation(taskMode: .smart)
            let id = store.activeConversation.id
            store.sendMessage("本地测试", conversationId: id)
            if expectFile { store.setPermissionMode(.readOnly) }
            let deadline = Date().addingTimeInterval(5)
            while store.isConversationStreaming(id) && Date() < deadline {
                try await Task.sleep(for: .milliseconds(20))
            }
            let reply = try XCTUnwrap(store.activeConversation.messages.last)
            if expectFile {
                let file = try XCTUnwrap(reply.deliveredFiles.first)
                XCTAssertFalse(FileManager.default.fileExists(atPath: store.defaultSandboxDirectoryURL().appendingPathComponent(file.name).path))
            } else {
                XCTAssertTrue(reply.isInterrupted)
                XCTAssertNotNil(reply.errorBanner)
                XCTAssertEqual(store.timeline.phase, .failed)
            }
        }
    }

    @MainActor
    func testRunawayToolLoopTriggersGuaranteedNoToolsFinalSynthesis() async throws {
        let sawNoToolsFinalRound = OSAllocatedUnfairLock(initialState: false)
        let server = try LocalRawChatMockServer { attempt, body in
            let hasTools = body.contains("\"tools\"")
            if hasTools {
                // 每轮 9 次，在第三轮内跨过聊天 24 次、自动化 20 次的上限。
                var callsJSON: [String] = []
                for idx in 0..<9 {
                    callsJSON.append(#"{"index":\#(idx),"id":"call_\#(attempt)_\#(idx)","type":"function","function":{"name":"list_files","arguments":"{\"path\":\"\"}"}}"#)
                }
                let sse = """
                data: {"id":"runaway-\(attempt)","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"tool_calls":[\(callsJSON.joined(separator: ","))]},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """
                return .sse(sse)
            }
            if body.contains("auto-empty-fixture") { return .sse("data: [DONE]\n\n") }
            sawNoToolsFinalRound.withLock { $0 = true }
            let finalSSE = """
            data: {"id":"synth","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"最终汇总报告：已完成全部资料整理。"},"finish_reason":null}]}

            data: {"id":"synth","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

            data: [DONE]

            """
            return .sse(finalSSE)
        }
        try await server.start()
        defer { server.stop() }

        let store = makeIsolatedStore()
        store.setPermissionMode(.auto)
        let provider = ApiProviderProfile(
            id: "mock-synth",
            name: "MockSynth",
            baseURL: "http://127.0.0.1:\(server.port)/v1",
            models: ["mock-ultra"],
            selectedModel: "mock-ultra"
        )
        store.providers = [provider]
        store.activeProviderId = provider.id
        XCTAssertTrue(store.saveApiKey("sk-synth", for: provider.id))

        store.createNewConversation()
        let convId = store.activeConversation.id
        store.selectConversation(convId)
        store.setTaskMode(.smart)
        store.sendMessage("详细调查厦门纸猴子这家公司", conversationId: convId)

        let deadline = Date().addingTimeInterval(8.0)
        while store.isConversationStreaming(convId) && Date() < deadline {
            try? await Task.sleep(for: .milliseconds(40))
        }

        XCTAssertTrue(sawNoToolsFinalRound.withLock { $0 }, "Exhausting the tool budget MUST trigger a final no-tools synthesis call instead of ending blank!")
        let assistant = store.conversations.first(where: { $0.id == convId })?.messages.last
        XCTAssertEqual(assistant?.content, "最终汇总报告：已完成全部资料整理。")
        XCTAssertNil(assistant?.errorBanner)
        XCTAssertEqual(assistant?.isInterrupted, false)
        XCTAssertEqual(assistant?.toolCalls.count, 27)
        XCTAssertEqual(assistant?.toolCalls.filter(\.succeeded).count, 24)

        let task = AutomationTaskItem(
            title: "离线测试", prompt: "auto-empty-fixture", providerId: provider.id, model: "mock-ultra",
            schedule: .manual, allowWrite: false, allowNetwork: false
        )
        await store.runAutomationNow(task)
        let run = try XCTUnwrap(store.automationRuns.first(where: { $0.taskId == task.id }))
        XCTAssertEqual(run.status, .failed)
        let reply = try XCTUnwrap(store.conversations.first(where: { $0.id == run.conversationId })?.messages.last)
        XCTAssertEqual(reply.toolCalls.count, 27)
        XCTAssertEqual(reply.toolCalls.filter(\.succeeded).count, 20)
        XCTAssertTrue(reply.isInterrupted)
        XCTAssertNotNil(reply.errorBanner)
    }
}

private final class LocalRawChatMockServer: @unchecked Sendable {
    enum Action: Sendable {
        case sse(String)
        case badRequest(String)
        case dropConnection
    }

    private let listener: NWListener
    private let queue = DispatchQueue(label: "top.dsharnessgo.tests.rawmock")
    private let handler: @Sendable (_ attempt: Int, _ body: String) -> Action
    private let lock = NSLock()
    private var startResumed = false
    private var attemptCount = 0
    private(set) var port: UInt16 = 0

    init(handler: @escaping @Sendable (_ attempt: Int, _ body: String) -> Action) throws {
        self.handler = handler
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: .any)
        self.listener = try NWListener(using: params)
    }

    func start() async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                self.lock.lock()
                defer { self.lock.unlock() }
                guard !self.startResumed else { return }
                switch state {
                case .ready:
                    self.port = self.listener.port?.rawValue ?? 0
                    self.startResumed = true
                    cont.resume()
                case let .failed(err):
                    self.startResumed = true
                    cont.resume(throwing: err)
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [weak self] conn in
                self?.handle(connection: conn)
            }
            listener.start(queue: queue)
        }
    }

    func stop() {
        listener.cancel()
    }

    private func handle(connection: NWConnection) {
        connection.start(queue: queue)
        receive(connection: connection, buffer: Data())
    }

    private func receive(connection: NWConnection, buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            var acc = buffer
            if let data { acc.append(data) }
            let sep = Data("\r\n\r\n".utf8)
            if let headerEnd = acc.range(of: sep) {
                let headerStr = String(data: acc[..<headerEnd.lowerBound], encoding: .utf8) ?? ""
                let bodyStart = headerEnd.upperBound
                var contentLength = 0
                for line in headerStr.components(separatedBy: "\r\n") {
                    if line.lowercased().hasPrefix("content-length:") {
                        contentLength = Int(line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) ?? 0
                    }
                }
                if acc.count - bodyStart >= contentLength || isComplete || error != nil {
                    let bodyData = acc[bodyStart..<min(acc.count, bodyStart + contentLength)]
                    let bodyText = String(data: bodyData, encoding: .utf8) ?? ""
                    self.lock.lock()
                    self.attemptCount += 1
                    let attempt = self.attemptCount
                    self.lock.unlock()
                    switch self.handler(attempt, bodyText) {
                    case .dropConnection:
                        // Send partial HTTP headers/SSE frame then abruptly drop TCP to simulate mid-stream -1005 drop
                        let partial = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n"
                        connection.send(content: Data(partial.utf8), completion: .contentProcessed { _ in
                            connection.forceCancel()
                        })
                    case let .badRequest(body):
                        let resp = "HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\nContent-Length: \(body.utf8.count)\r\nConnection: close\r\n\r\n\(body)"
                        connection.send(content: Data(resp.utf8), completion: .contentProcessed { _ in connection.cancel() })
                    case let .sse(body):
                        let resp = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nContent-Length: \(body.utf8.count)\r\nConnection: close\r\n\r\n\(body)"
                        connection.send(content: Data(resp.utf8), completion: .contentProcessed { _ in
                            connection.cancel()
                        })
                    }
                    return
                }
            }
            if isComplete || error != nil {
                connection.cancel()
            } else {
                self.receive(connection: connection, buffer: acc)
            }
        }
    }
}
