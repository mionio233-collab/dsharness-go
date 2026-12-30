package io.github.hakunm.deepseekharness

import io.github.hakunm.deepseekharness.data.mergeTail
import io.github.hakunm.deepseekharness.data.displayItems

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.hakunm.deepseekharness.data.ChatHistory
import io.github.hakunm.deepseekharness.data.ChatSession
import io.github.hakunm.deepseekharness.data.ChatWorkspace
import io.github.hakunm.deepseekharness.data.CommandDescriptor
import io.github.hakunm.deepseekharness.data.CustomProviderCreate
import io.github.hakunm.deepseekharness.data.DeviceView
import io.github.hakunm.deepseekharness.data.DirectoryPage
import io.github.hakunm.deepseekharness.data.DshApiException
import io.github.hakunm.deepseekharness.data.DshClient
import io.github.hakunm.deepseekharness.data.FileEntry
import io.github.hakunm.deepseekharness.data.LiveChatState
import io.github.hakunm.deepseekharness.data.RootView
import io.github.hakunm.deepseekharness.data.AgentPreset
import io.github.hakunm.deepseekharness.data.ModelSelection
import io.github.hakunm.deepseekharness.data.PendingApproval
import io.github.hakunm.deepseekharness.data.ProviderModel
import io.github.hakunm.deepseekharness.data.ProviderPatch
import io.github.hakunm.deepseekharness.data.ProviderSettings
import io.github.hakunm.deepseekharness.data.SessionModels
import io.github.hakunm.deepseekharness.data.SecureConnectionStore
import io.github.hakunm.deepseekharness.data.OfflineDataStore
import io.github.hakunm.deepseekharness.data.TrashEntry
import io.github.hakunm.deepseekharness.data.WorkspaceEvent
import io.github.hakunm.deepseekharness.data.chatDelta
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

private const val REFRESH_PAGE_SIZE = 25
private const val SESSION_TOO_LARGE_MESSAGE =
    "该会话内容过大，手机上只加载最近消息；完整历史请在电脑端查看。 / This conversation is too large for the phone; only recent messages are loaded."
private const val DESKTOP_EVENT_STREAM_ERROR = "Desktop event stream interrupted. Reconnecting. / 桌面事件流中断，正在重连。"
private const val REFRESH_FAILED_MESSAGE = "刷新对话失败，请稍后再试 / Could not refresh this conversation. Try again later."
/** Bulk sync keeps only the newest messages per conversation; older pages load on demand. */
private const val SYNC_PREVIEW_PAGE_SIZE = 30
/** Upper bound for an interactive catch-up so one huge conversation cannot exhaust the heap. */
private const val SYNC_CATCHUP_MAX_PAGES = 5

data class OpenDocument(
    val entry: FileEntry,
    val text: String? = null,
    val etag: String = "",
    val hasBom: Boolean = false,
    val lineEnding: String = "\n",
    val contentType: String? = null,
    val rootId: String = "",
)

sealed interface ApprovalUiState {
    data object None : ApprovalUiState
    data object Loading : ApprovalUiState
    data class Pending(val items: List<PendingApproval>) : ApprovalUiState
    data class Deciding(val item: PendingApproval, val items: List<PendingApproval>) : ApprovalUiState
}

data class HarnessState(
    val syncCompleted: Int = 0,
    val syncTotal: Int = 0,
    val syncing: Boolean = false,
    val syncFailed: Int = 0,
    val restoring: Boolean = true,
    val busy: Boolean = false,
    val endpointDraft: String = "http://10.0.2.2:3080",
    val healthOk: Boolean = false,
    val connected: Boolean = false,
    val endpoint: String = "",
    val device: DeviceView? = null,
    val roots: List<RootView> = emptyList(),
    val rootSetupRequired: Boolean = false,
    val sessions: List<ChatSession> = emptyList(),
    /** Live interactive questions the desktop agent is waiting on. */
    val pendingQuestions: List<io.github.hakunm.deepseekharness.data.PendingQuestion> = emptyList(),
    /** Account computer id of the current relay pairing, for "已连接" status in settings. */
    val connectedComputerId: String? = null,
    val chatWorkspaces: List<ChatWorkspace> = emptyList(),
    val agentPresets: List<AgentPreset> = emptyList(),
    val workspacePickerRootId: String? = null,
    val workspacePickerPath: String = "",
    val workspacePickerDirectory: DirectoryPage? = null,
    val sessionModels: SessionModels? = null,
    /** Provider/model catalog independent of any server session, used by the new-session Hero. */
    val modelCatalog: SessionModels? = null,
    /** Permission presets independent of any server session. */
    val permissionCatalog: io.github.hakunm.deepseekharness.data.PermissionCatalog? = null,
    val commands: List<CommandDescriptor> = emptyList(),
    val providerSettings: ProviderSettings? = null,
    val discoveredModels: List<ProviderModel> = emptyList(),
    val selectedSessionId: String? = null,
    val history: ChatHistory? = null,
    val loadingOlderSessionId: String? = null,
    val liveChat: LiveChatState? = null,
    val approvalState: ApprovalUiState = ApprovalUiState.None,
    val eventsConnected: Boolean = false,
    val selectedRootId: String? = null,
    val currentPath: String = "",
    val directory: DirectoryPage? = null,
    val document: OpenDocument? = null,
    val trash: List<TrashEntry> = emptyList(),
    val error: String? = null,
)

class HarnessViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SecureConnectionStore(application)
    private val accountRepository = io.github.hakunm.deepseekharness.data.AccountRepository(
        io.github.hakunm.deepseekharness.data.AccountClient(), io.github.hakunm.deepseekharness.data.AccountStore(application))
    private var accountRelayOwner: String? = null
    private val offlineStore = OfflineDataStore(application)
    private val mutableState = MutableStateFlow(HarnessState())
    val state: StateFlow<HarnessState> = mutableState.asStateFlow()
    private var client: DshClient? = null
    private val conversationCaches = java.util.concurrent.ConcurrentHashMap<String, io.github.hakunm.deepseekharness.data.RemoteConversationCache>()
    private fun cacheFor(api: DshClient): io.github.hakunm.deepseekharness.data.RemoteConversationCache = conversationCaches.computeIfAbsent(api.cacheIdentity) {
        io.github.hakunm.deepseekharness.data.RemoteConversationCache(java.io.File(getApplication<Application>().noBackupFilesDir, "remote-conversations"), it)
    }
    private val dirtySessions = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val activeOperations = java.util.concurrent.atomic.AtomicInteger()

    fun cachedHistory(id: String): ChatHistory? = client?.let { cacheFor(it).get(id)?.history }

    private fun cacheHistory(api: DshClient, id: String, tail: ChatHistory): ChatHistory {
        if (client !== api) return tail
        val cache = cacheFor(api)
        val merged = cache.get(id)?.history?.mergeTail(tail) ?: tail
        cache.put(id, mutableState.value.sessions.firstOrNull { it.id == id }?.updatedAt ?: 0, merged)
        return merged
    }
    /** 本机发起、尚未结束的电脑端会话：结束时若应用在后台就发通知。 */
    private val awaitingTurnEnd = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var pendingMobileInput: io.github.hakunm.deepseekharness.data.MobilePairing? = null
    private var pendingMobileGateway: io.github.hakunm.deepseekharness.data.MobileGateway? = null
    private var eventSubscription: Closeable? = null
    private var chatRefreshJob: Job? = null
    private var fileLoadJob: Job? = null
    private val fileLoadGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val foregroundRecovering = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var chatRefreshPending = false
    @Volatile private var chatSessionRefreshPending = false
    private val liveBuffersBySession = java.util.concurrent.ConcurrentHashMap<String, LiveChatState>()
    private val liveFinalizeTargetsBySession = java.util.concurrent.ConcurrentHashMap<String, LiveKey>()
    private var liveFlushJob: Job? = null
    private val liveFlushLock = Any()

    init {
        viewModelScope.launch {
            // Verify stored account session on cold launch BEFORE restoring desktop relay (covers phone-only too!).
            if (io.github.hakunm.deepseekharness.data.AccountStore.current.value != null) {
                accountRepository.verifySession()
            }
            restoreConnection()
        }
        viewModelScope.launch {
            var hadAccountOrConnection = io.github.hakunm.deepseekharness.data.AccountStore.current.value != null
            io.github.hakunm.deepseekharness.data.AccountStore.authState.collect { auth ->
                val account = io.github.hakunm.deepseekharness.data.AccountStore.current.value
                if (auth == io.github.hakunm.deepseekharness.data.AccountAuthState.Authenticated) {
                    hadAccountOrConnection = true
                }
                val lostSession = auth == io.github.hakunm.deepseekharness.data.AccountAuthState.ExpiredReauthRequired ||
                    (hadAccountOrConnection && auth == io.github.hakunm.deepseekharness.data.AccountAuthState.SignedOut)
                if (lostSession && client != null) {
                    // Disconnect BOTH Account Relay and LAN pairings on account sign-out / expiry.
                    disconnect()
                } else if (accountRelayOwner != null && accountRelayOwner != account?.userId) {
                    disconnect()
                }
            }
        }
    }

    fun pairMobile(key: String, deviceName: String, gatewayOrigin: String? = null, onConnected: (() -> Unit)? = null) {
        // One-time pairing must not race a rapid double tap or a repeated scanner result.
        if (mutableState.value.busy) return
        update { copy(busy = true, error = null) }
        launchOperation {
            require(deviceName.isNotBlank()) { "Device name is required." }
            val input = io.github.hakunm.deepseekharness.data.MobilePairing.parse(key, gatewayOrigin)
            val previous = pendingMobileInput
            // A downstream health/snapshot failure occurs AFTER the QR was used. Retry that
            // issued device credential rather than submitting the consumed QR a second time.
            val gateway = pendingMobileGateway?.takeIf {
                previous?.origin == input.origin && previous.instanceId == input.instanceId &&
                    previous.token == input.token && it.credential.deviceExpiresAt > System.currentTimeMillis()
            } ?: io.github.hakunm.deepseekharness.data.MobileGateway.pair(input, deviceName)
            pendingMobileInput = input
            pendingMobileGateway = gateway
            store.save(gateway.credential)
            val paired = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway, language = { AppLocale.currentTag(getApplication()) })
            paired.health()
            val snapshot = loadSnapshot(paired, paired.currentDevice())
            client?.close(); client = paired; accountRelayOwner = null
            update { snapshot.copy(restoring = false, busy = true, connected = true, connectedComputerId = gateway.credential.relay?.computerId, healthOk = true) }
            connectEvents(paired)
            pendingMobileInput = null
            pendingMobileGateway = null
            onConnected?.let { withContext(Dispatchers.Main) { it() } }
        }
    }

    private fun accountRelayCredential(): io.github.hakunm.deepseekharness.data.AccountCredential = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
        accountRepository.freshRelayCredential(forceRefresh = false)
            ?: throw io.github.hakunm.deepseekharness.data.AccountHttpException(401, "authentication_required")
    }

    private fun isAuthFailure(failure: Throwable): Boolean {
        if (failure is DshApiException && (failure.status == 401 || failure.status == 403)) return true
        val message = failure.message.orEmpty()
        return message.contains("HTTP 401") || message.contains("HTTP 403") || message.contains("account_approval_required")
    }

    fun connectAccountComputer(computer: io.github.hakunm.deepseekharness.data.AccountDevice, onConnected: (() -> Unit)? = null) {
        if (mutableState.value.busy) return
        update { copy(busy = true, error = null) }
        launchOperation {
            val account = accountRelayCredential()
            val saved = store.load()?.mobile
            val remote = requireNotNull(computer.remote) { "电脑未开启远程连接" }
            val sameComputer = saved?.relay?.let { it.computerId == computer.id && it.accountUserId == account.userId && it.serverUrl == account.serverUrl } == true
            if (sameComputer) require(saved!!.instanceId == remote.instanceId && saved.ca == remote.ca) { "电脑安全身份已更改，请先断开原连接并重新核对安全码" }
            // A saved device token dies when the desktop plugin is reinstalled or the device is
            // removed/revoked in Mobile Access. The same account is still logged in here, so on
            // any 401/403 while opening the connection fall back to account pairing (which the
            // desktop shows as a "请求连接" approval) instead of forcing a QR re-pair.
            suspend fun openConnection(withSaved: Boolean): DshClient {
                val gateway = if (withSaved && sameComputer && saved!!.origin == remote.origin) {
                    io.github.hakunm.deepseekharness.data.MobileGateway.restore(saved, ::accountRelayCredential)
                } else {
                    io.github.hakunm.deepseekharness.data.MobileGateway.pairAccount(computer, account, ::accountRelayCredential)
                }
                val client = DshClient(gateway.endpoint, http = gateway.http, mobile = gateway, language = { AppLocale.currentTag(getApplication()) })
                // restore() does not authenticate; the first request (healthz) is where a dead
                // device token surfaces as 401. Fail here so the caller can retry with account
                // pairing instead of showing the misleading "generate a new QR" error.
                try {
                    client.health()
                    client.currentDevice()
                } catch (failure: Throwable) {
                    client.close()
                    throw failure
                }
                return client
            }
            var paired: DshClient
            try {
                paired = openConnection(withSaved = sameComputer)
            } catch (failure: Throwable) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                if (!sameComputer || !isAuthFailure(failure)) throw failure
                store.clear()
                paired = openConnection(withSaved = false)
            }
            try {
                val snapshot = loadSnapshot(paired, paired.currentDevice())
                require(io.github.hakunm.deepseekharness.data.AccountStore.current.value?.userId == account.userId) { "账号已退出，请重新登录" }
                store.save(paired.mobileCredential!!)
                eventSubscription?.close(); client?.close(); client = paired; accountRelayOwner = account.userId
                update { snapshot.copy(restoring = false, busy = true, connected = true, connectedComputerId = paired.mobileCredential?.relay?.computerId, healthOk = true) }
                connectEvents(paired)
            } catch (failure: Exception) { paired.close(); throw failure }
            onConnected?.let { withContext(Dispatchers.Main) { it() } }
        }
    }

    fun disconnect() {
        chatRefreshJob?.cancel(); chatRefreshJob = null
        fileLoadJob?.cancel(); fileLoadJob = null
        fileLoadGeneration.incrementAndGet()
        synchronized(liveFlushLock) { liveFlushJob?.cancel(); liveFlushJob = null }
        liveBuffersBySession.clear()
        liveFinalizeTargetsBySession.clear()
        conversationCaches.clear(); dirtySessions.clear()
        accountRelayOwner = null
        pendingMobileInput = null
        pendingMobileGateway = null
        eventSubscription?.close()
        eventSubscription = null
        client?.close(); client = null
        store.clear()
        mutableState.value = HarnessState(restoring = false)
    }

    fun skipConnection() {
        conversationCaches.clear(); dirtySessions.clear()
        accountRelayOwner = null
        eventSubscription?.close()
        eventSubscription = null
        client?.close(); client = null
        viewModelScope.launch {
            // 从持久化存储加载数据
            val savedSessions = withContext(Dispatchers.IO) { offlineStore.loadSessions() }
            val savedWorkspaces = withContext(Dispatchers.IO) { offlineStore.loadWorkspaces() }
            val savedRoots = withContext(Dispatchers.IO) { offlineStore.loadRoots() }
            
            // 如果没有保存的数据，创建默认数据
            val roots = if (savedRoots.isEmpty()) {
                val internalRoot = RootView(
                    id = "offline-internal",
                    label = "应用内部存储",
                    createdAt = System.currentTimeMillis()
                )
                listOf(internalRoot)
            } else {
                savedRoots
            }
            
            val workspaces = if (savedWorkspaces.isEmpty()) {
                val defaultWorkspace = ChatWorkspace(
                    id = "offline-default",
                    title = "默认工作区",
                    rootId = roots.first().id,
                    path = "default",
                    createdAt = java.time.Instant.now().toString(),
                    updatedAt = java.time.Instant.now().toString()
                )
                listOf(defaultWorkspace)
            } else {
                savedWorkspaces
            }
            
            val offlineDevice = DeviceView(
                id = "offline",
                name = "离线模式",
                scopes = listOf("chat.read", "files.read", "chat.write", "files.write"),
                rootIds = roots.map { it.id }
            )
            
            update {
                copy(
                    restoring = false,
                    connected = false,
                    healthOk = false,
                    eventsConnected = false,
                    busy = false,
                    error = null,
                    device = offlineDevice,
                    endpoint = "离线模式",
                    roots = roots,
                    sessions = savedSessions,
                    chatWorkspaces = workspaces,
                    workspacePickerRootId = roots.first().id,
                    agentPresets = emptyList()
                )
            }
            
            // 如果是首次创建，保存默认数据（读取损坏时禁止覆盖旧数据）
            if (savedRoots.isEmpty() && offlineStore.lastLoadError == null) {
                withContext(Dispatchers.IO) {
                    offlineStore.saveRoots(roots)
                    offlineStore.saveWorkspaces(workspaces)
                }
            }
        }
    }

    suspend fun desktopItems(kind: String): kotlinx.serialization.json.JsonArray {
        val api = client ?: error("Not connected")
        val result = withContext(Dispatchers.IO) { api.desktopItems(kind) }
        check(client === api) { "Connection changed" }
        return result
    }

    suspend fun desktopAutomationAction(action: String, request: JsonObject): JsonObject {
        val api = client ?: error("Not connected")
        val result = withContext(Dispatchers.IO) { api.desktopAutomationAction(action, request) }
        check(client === api) { "Connection changed" }
        return result
    }

    fun clearError() = update { copy(error = null) }

    /**
     * Called when MainActivity returns to foreground. Always re-verifies signed-in phone accounts
     * (even without desktop pairing), then verifies relay/LAN desktop tunnel health and refreshes chat.
     */
    fun onAppForegrounded() {
        if (!foregroundRecovering.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // 1. Always re-verify phone account session on foreground return (including phone-only & offlineUnverified).
                val hasAccount = io.github.hakunm.deepseekharness.data.AccountStore.current.value != null
                val authNow = io.github.hakunm.deepseekharness.data.AccountStore.authState.value
                if (hasAccount || authNow == io.github.hakunm.deepseekharness.data.AccountAuthState.OfflineUnverified) {
                    val ok = accountRepository.verifySession()
                    if (!ok && io.github.hakunm.deepseekharness.data.AccountStore.authState.value ==
                        io.github.hakunm.deepseekharness.data.AccountAuthState.ExpiredReauthRequired
                    ) {
                        if (client != null) disconnect()
                        return@launch
                    }
                }

                // 2. Recover active desktop connection if connected & not busy.
                val api = client ?: return@launch
                if (!mutableState.value.connected || mutableState.value.busy) return@launch
                var directLanAuthRejected = false
                withContext(Dispatchers.IO) {
                    val dropped = !mutableState.value.eventsConnected || mutableState.value.error != null
                    api.ensureRelayHealthy(forceRestart = dropped)
                    val healthResult = runCatching { api.health() }
                    if (healthResult.isFailure) {
                        val failure = healthResult.exceptionOrNull()
                        if (accountRelayOwner == null && failure != null && isAuthFailure(failure)) {
                            directLanAuthRejected = true
                        } else {
                            api.ensureRelayHealthy(forceRestart = true)
                            runCatching { api.health() }
                        }
                    }
                }
                if (directLanAuthRejected && client === api) {
                    // Direct LAN 401/403 disconnects desktop pairing only without signing out phone account!
                    disconnect()
                    update { copy(error = "电脑端局域网授权已失效，请重新配对电脑。") }
                    return@launch
                }
                if (client === api && (!mutableState.value.eventsConnected || mutableState.value.error == DESKTOP_EVENT_STREAM_ERROR)) {
                    connectEvents(api)
                }
                if (client === api) {
                    chatSessionRefreshPending = true
                    scheduleChatRefresh()
                }
            } finally {
                foregroundRecovering.set(false)
            }
        }
    }

    /** Forces a fresh relay tunnel + event stream reconnect and dashboard sync. */
    fun reconnectDesktop() = withClient { api ->
        api.ensureRelayHealthy(forceRestart = true)
        api.health()
        val snapshot = loadSnapshot(api, api.currentDevice(), syncHistories = false)
        if (client === api) {
            val selected = mutableState.value.selectedSessionId
            update {
                snapshot.copy(
                    connectedComputerId = api.mobileCredential?.relay?.computerId ?: connectedComputerId,
                    selectedSessionId = selected?.takeIf { id -> snapshot.sessions.any { it.id == id } },
                    history = selected?.let(::cachedHistory),
                    error = null,
                )
            }
            connectEvents(api)
        }
    }

    fun retryConversationSync() = withClient { api ->
        val selected = mutableState.value.selectedSessionId
        val snapshot = loadSnapshot(api, api.currentDevice())
        if (client === api) update { snapshot.copy(selectedSessionId = selected, history = selected?.let(::cachedHistory)) }
    }

    fun refreshDashboard() = withClient { api ->
        val device = api.currentDevice()
        val roots = if ("files.read" in device.scopes) api.roots() else emptyList()
        val selectedRoot = mutableState.value.selectedRootId
            ?.takeIf { id -> roots.any { it.id == id } }
            ?: roots.firstOrNull()?.id
        val sessions = if ("chat.read" in device.scopes) api.sessions() else emptyList()
        val workspaces = if ("chat.read" in device.scopes) api.chatWorkspaces() else emptyList()
        val presets = if ("chat.read" in device.scopes) api.agentPresets() else emptyList()
        val directory = selectedRoot?.let { api.entries(it) }
        update {
            copy(
                restoring = false,
                device = device,
                roots = roots,
                rootSetupRequired = "files.read" in device.scopes && roots.isEmpty(),
                selectedRootId = selectedRoot,
                directory = directory,
                sessions = sessions,
                chatWorkspaces = workspaces,
                agentPresets = presets,
                selectedSessionId = selectedSessionId?.takeIf { id -> sessions.any { it.id == id } },
            )
        }
    }

    fun selectSession(id: String?) {
        update {
            copy(
                selectedSessionId = id,
                history = null,
                liveChat = id?.let { liveBuffersBySession[it] },
                sessionModels = null,
                commands = emptyList(),
                approvalState = ApprovalUiState.None,
                pendingQuestions = emptyList(),
            )
        }
        if (id != null) {
            // Reading a cached history decodes a potentially multi-megabyte JSON file, so it
            // must not run on the main thread (jank/OOM risk). The conversation appears as
            // soon as the disk read resolves; refreshHistory below skips the network entirely
            // when that cached revision is already current.
            val cachedApi = client
            if (cachedApi != null) viewModelScope.launch(Dispatchers.IO) {
                val cached = runCatching { cacheFor(cachedApi).get(id)?.history }.getOrNull()
                if (cached != null && client === cachedApi && mutableState.value.selectedSessionId == id &&
                    mutableState.value.history == null) {
                    update { copy(history = cached) }
                }
            }
            refreshHistory()
            refreshSessionModels()
            refreshPendingApprovals()
            refreshPendingQuestions()
            refreshCommands()
        }
    }

    fun refreshHistory(force: Boolean = false) = withClient { api ->
        val id = mutableState.value.selectedSessionId ?: return@withClient
        val session = mutableState.value.sessions.firstOrNull { it.id == id }
        val cachedEntry = cacheFor(api).get(id)
        // A finished conversation whose revision did not change cannot have new messages.
        // Show its cached history immediately instead of refetching (and showing a spinner)
        // every time the user opens it; the header refresh button passes force = true.
        if (!force && session != null && !session.running && cachedEntry != null && cachedEntry.revision == session.updatedAt) {
            if (client === api && mutableState.value.selectedSessionId == id && mutableState.value.history == null) {
                update { copy(history = cachedEntry.history) }
            }
            return@withClient
        }
        try {
            val cached = cachedEntry?.history
            // Prefer a full recent page (100 messages) so opening a session shows the whole
            // conversation window instead of only the last few tool events. If that page is
            // too big for the phone heap/bridge, fall back to smaller pages instead of failing.
            var loaded: ChatHistory? = null
            var tooLargeFailure: Throwable? = null
            for (size in intArrayOf(100, 50, 25)) {
                try {
                    loaded = api.syncHistory(id, cached, maxPages = 1, pageSize = size)
                    break
                } catch (failure: Throwable) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    val tooLarge = failure is OutOfMemoryError || failure.message == "HISTORY_TOO_LARGE"
                    if (!tooLarge) throw failure
                    tooLargeFailure = failure
                }
            }
            val history = cacheHistory(
                api,
                id,
                loaded ?: throw (tooLargeFailure ?: IllegalStateException("History unavailable")),
            )
            if (client === api && mutableState.value.selectedSessionId == id) update { copy(history = history) }
        } catch (failure: Throwable) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            // The desktop bridge currently returns an opaque INTERNAL_ERROR for a few
            // migrated/sub-agent conversations; keep a friendly, actionable message instead
            // of surfacing the raw "INTERNAL_ERROR: An internal server error occurred.".
            if (client === api) {
                val friendly = when {
                    failure is OutOfMemoryError -> SESSION_TOO_LARGE_MESSAGE
                    failure is DshApiException && failure.code == "INTERNAL_ERROR" -> REFRESH_FAILED_MESSAGE
                    failure.message == "HISTORY_TOO_LARGE" -> SESSION_TOO_LARGE_MESSAGE
                    else -> messageOf(failure as? Exception ?: Exception(failure))
                }
                update { copy(error = friendly) }
            }
        }
    }

    fun loadOlderHistory() {
        val api = client ?: return
        val current = mutableState.value
        val id = current.selectedSessionId ?: return
        val history = current.history ?: return
        if (!history.hasMore || current.loadingOlderSessionId != null) return
        val beforeSeq = history.events.minOfOrNull { it.event.seq } ?: return
        update { copy(loadingOlderSessionId = id) }
        launchOperation {
            try {
                val older = api.history(id, beforeSeq, maxMessages = 10)
                require(older.events.isNotEmpty() || !older.hasMore) { "History pagination did not advance" }
                require(older.events.all { it.event.seq < beforeSeq }) { "Invalid history page" }
                if (client === api) {
                    val latest = cacheFor(api).get(id)?.history ?: history
                    val merged = latest.copy(
                        events = (older.events + latest.events).distinctBy { it.event.seq }.sortedBy { it.event.seq },
                        hasMore = older.hasMore,
                        projections = latest.projections ?: older.projections,
                    )
                    cacheFor(api).put(id, mutableState.value.sessions.firstOrNull { it.id == id }?.updatedAt ?: 0, merged)
                    update { if (selectedSessionId == id) copy(history = merged) else this }
                }
            } finally {
                update { if (loadingOlderSessionId == id) copy(loadingOlderSessionId = null) else this }
            }
        }
    }

    fun createSession(
        workspaceId: String,
        preset: String?,
        selection: ModelSelection? = null,
        permissionPreset: String? = null,
    ) {
        // Offline mode: create local session
        if (mutableState.value.endpoint == "离线模式") {
            viewModelScope.launch {
                val sessionId = "offline-session-${System.currentTimeMillis()}"
                val emptyHistory = ChatHistory(
                    events = emptyList(),
                    hasMore = false,
                    projections = null
                )
                val session = ChatSession(
                    id = sessionId,
                    rootId = "offline-internal",
                    cwd = "/",
                    updatedAt = System.currentTimeMillis(),
                    running = false,
                    blank = true,
                    title = "新会话",
                    workspaceId = workspaceId,
                    workspaceTitle = null,
                    agentPreset = preset,
                    parentSessionId = null,
                    origin = null,
                    pendingInteraction = null
                )
                val updatedSessions = mutableState.value.sessions + session
                update {
                    copy(
                        sessions = updatedSessions,
                        selectedSessionId = sessionId,
                        history = emptyHistory,
                        sessionModels = null,
                        commands = emptyList(),
                        approvalState = ApprovalUiState.None,
                    )
                }
                // 保存会话数据到持久化存储
                withContext(Dispatchers.IO) {
                    offlineStore.saveSessions(updatedSessions)
                }
            }
            return
        }
        
        // Online mode: use API
        withClient { api ->
            val created = api.createSession(workspaceId, preset?.takeIf(String::isNotBlank))
            selection?.let { api.selectModel(created.id, it) }
            permissionPreset?.takeIf(String::isNotBlank)?.let { applyPermissionPreset(api, created.id, it) }
            val sessions = api.sessions()
            val history = api.history(created.id)
            val models = api.sessionModels(created.id)
            val commands = api.sessionCommands(created.id)
            update {
                copy(
                    sessions = sessions,
                    selectedSessionId = created.id,
                    history = history,
                    sessionModels = models,
                    commands = commands,
                    approvalState = ApprovalUiState.None,
                )
            }
        }
    }

    /** Creates a real server session and submits the first prompt in one operation. */
    fun createSessionAndSend(
        workspaceId: String,
        preset: String?,
        text: String,
        selection: ModelSelection? = null,
        permissionPreset: String? = null,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        if (text.isBlank()) {
            onResult?.invoke(false)
            return
        }
        val api = client ?: run { onResult?.invoke(false); return }
        launchOperation {
            var createdId: String? = null
            try {
                val created = api.createSession(workspaceId, preset?.takeIf(String::isNotBlank))
                createdId = created.id
                selection?.let { api.selectModel(created.id, it) }
                permissionPreset?.takeIf(String::isNotBlank)?.let { applyPermissionPreset(api, created.id, it) }
                val sessions = api.sessions()
                val history = api.history(created.id)
                val models = api.sessionModels(created.id)
                val commands = api.sessionCommands(created.id)
                update {
                    copy(
                        sessions = sessions,
                        selectedSessionId = created.id,
                        history = history,
                        sessionModels = models,
                        commands = commands,
                        approvalState = ApprovalUiState.None,
                    )
                }
                awaitingTurnEnd += created.id
                api.sendMessage(created.id, text, steer = false)
                onResult?.let { withContext(Dispatchers.Main) { it(true) } }
            } catch (failure: Exception) {
                createdId?.let { awaitingTurnEnd.remove(it) }
                onResult?.let { withContext(Dispatchers.Main) { it(false) } }
                throw failure
            }
        }
    }

    private fun applyPermissionPreset(api: DshClient, sessionId: String, preset: String) {
        require(preset.matches(Regex("[A-Za-z0-9._-]+"))) { "Invalid permission preset" }
        val execution = api.executeCommand(sessionId, "/permission $preset")
        if (execution.result.kind == "error") {
            throw DshApiException(409, "COMMAND_FAILED", execution.result.text ?: "Permission change failed.")
        }
    }

    fun prepareWorkspacePicker() {
        val rootId = mutableState.value.workspacePickerRootId
            ?.takeIf { id -> mutableState.value.roots.any { it.id == id } }
            ?: mutableState.value.selectedRootId
            ?: mutableState.value.roots.firstOrNull()?.id
        update { copy(workspacePickerRootId = rootId, workspacePickerPath = "", workspacePickerDirectory = null) }
        if (rootId != null) loadWorkspacePickerDirectory("")
    }

    fun selectWorkspacePickerRoot(rootId: String) {
        update { copy(workspacePickerRootId = rootId, workspacePickerPath = "", workspacePickerDirectory = null) }
        loadWorkspacePickerDirectory("")
    }

    fun loadWorkspacePickerDirectory(path: String) = withClient { api ->
        val rootId = mutableState.value.workspacePickerRootId ?: return@withClient
        val normalized = path.trim('/').replace(Regex("/{2,}"), "/")
        val page = api.entries(rootId, normalized)
        update { copy(workspacePickerPath = normalized, workspacePickerDirectory = page) }
    }

    fun createWorkspaceAndSession(rootId: String, path: String, preset: String?) = withClient { api ->
        val workspace = api.createChatWorkspace(rootId, path.trim('/'))
        val created = api.createSession(workspace.id, preset?.takeIf(String::isNotBlank))
        val sessions = api.sessions()
        val workspaces = api.chatWorkspaces()
        val apiModels = api.sessionModels(created.id)
        val localModelStore = io.github.hakunm.deepseekharness.local.LocalModelStore(getApplication())
        val unifiedModels = io.github.hakunm.deepseekharness.data.UnifiedModelsProvider.buildSessionModels(apiModels, localModelStore)
        update {
            copy(
                chatWorkspaces = workspaces,
                sessions = sessions,
                selectedSessionId = created.id,
                history = api.history(created.id),
                sessionModels = unifiedModels,
                commands = api.sessionCommands(created.id),
                approvalState = ApprovalUiState.None,
            )
        }
    }

    fun renameWorkspace(workspaceId: String, title: String) = withClient { api ->
        api.renameChatWorkspace(workspaceId, title)
        update { copy(chatWorkspaces = api.chatWorkspaces(), sessions = api.sessions()) }
    }

    fun deleteWorkspace(workspaceId: String) = withClient { api ->
        api.deleteChatWorkspace(workspaceId)
        update { copy(chatWorkspaces = api.chatWorkspaces(), sessions = api.sessions()) }
    }

    fun renameSession(sessionId: String, title: String) = withClient { api ->
        api.renameSession(sessionId, title)
        update { copy(sessions = api.sessions()) }
    }

    fun forkSession(sessionId: String) = withClient { api ->
        val forkedId = api.forkSession(sessionId)
        val apiModels = api.sessionModels(forkedId)
        val localModelStore = io.github.hakunm.deepseekharness.local.LocalModelStore(getApplication())
        val unifiedModels = io.github.hakunm.deepseekharness.data.UnifiedModelsProvider.buildSessionModels(apiModels, localModelStore)
        update {
            copy(
                sessions = api.sessions(),
                selectedSessionId = forkedId,
                history = api.history(forkedId),
                sessionModels = unifiedModels,
                commands = api.sessionCommands(forkedId),
                approvalState = ApprovalUiState.None,
                liveChat = null,
            )
        }
    }

    fun archiveSession(sessionId: String) = withClient { api ->
        api.archiveSession(sessionId)
        val sessions = api.sessions()
        update {
            if (selectedSessionId == sessionId) {
                copy(
                    sessions = sessions,
                    selectedSessionId = null,
                    history = null,
                    liveChat = null,
                    sessionModels = null,
                    commands = emptyList(),
                    approvalState = ApprovalUiState.None,
                )
            } else copy(sessions = sessions)
        }
    }

    fun sendMessage(
        text: String,
        steer: Boolean,
        targetSessionId: String? = mutableState.value.selectedSessionId,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        // Synchronously capture session ID BEFORE launching IO so switching sessions mid-tap never misroutes!
        val id = targetSessionId ?: run { onResult?.invoke(false); return }
        if (text.isBlank()) {
            onResult?.invoke(false)
            return
        }
        val api = client ?: run { onResult?.invoke(false); return }
        launchOperation {
            try {
                val line = text.trimEnd()
                if (line.startsWith('/')) {
                    val execution = api.executeCommand(id, line)
                    if (execution.result.kind == "error") {
                        throw DshApiException(409, "COMMAND_FAILED", execution.result.text ?: "Command failed.")
                    }
                    if (client === api && mutableState.value.selectedSessionId == id) {
                        update { copy(history = api.history(id), commands = api.sessionCommands(id)) }
                    }
                    onResult?.let { withContext(Dispatchers.Main) { it(true) } }
                    return@launchOperation
                }
                awaitingTurnEnd += id
                api.sendMessage(id, text, steer)
                chatSessionRefreshPending = true
                scheduleChatRefresh()
                onResult?.let { withContext(Dispatchers.Main) { it(true) } }
            } catch (failure: Exception) {
                awaitingTurnEnd.remove(id)
                onResult?.let { withContext(Dispatchers.Main) { it(false) } }
                throw failure
            }
        }
    }

    fun editLatestMessage(
        seq: Int,
        text: String,
        targetSessionId: String? = mutableState.value.selectedSessionId,
        onSuccess: () -> Unit,
    ) {
        val id = targetSessionId ?: return
        withClient { api ->
            val forked = api.editLatest(id, seq, text)
            if (client !== api) return@withClient
            val sessions = api.sessions()
            update { copy(sessions = sessions) }
            selectSession(forked)
            awaitingTurnEnd += forked
            withContext(Dispatchers.Main) { onSuccess() }
        }
    }

    suspend fun chatAsset(sessionId: String, path: String): io.github.hakunm.deepseekharness.data.FileContent? = withContext(Dispatchers.IO) {
        val api = client ?: return@withContext null
        val cache = cacheFor(api)
        cache?.asset(sessionId, path) ?: runCatching { api.readChatAsset(sessionId, path) }.getOrNull()?.takeIf { client === api }?.also {
            cache?.putAsset(sessionId, path, it)
        }
    }

    suspend fun downloadChatFile(
        sessionId: String,
        path: String,
        target: java.io.File,
        onProgress: (downloaded: Long, total: Long?) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        val api = client ?: error("Desktop connection is unavailable")
        api.downloadChatAsset(sessionId, path, target, onProgress = onProgress)
    }

    fun refreshCommands() = withClient { api ->
        val id = mutableState.value.selectedSessionId ?: return@withClient
        val commands = api.sessionCommands(id)
        if (client === api && mutableState.value.selectedSessionId == id) update { copy(commands = commands) }
    }

    fun selectPermissionPreset(preset: String) {
        val id = mutableState.value.selectedSessionId ?: return
        withClient { api ->
            val execution = api.executeCommand(id, "/permission $preset")
            if (execution.result.kind == "error") {
                throw DshApiException(409, "COMMAND_FAILED", execution.result.text ?: "Permission change failed.")
            }
            if (client === api && mutableState.value.selectedSessionId == id) {
                update { copy(history = api.history(id), commands = api.sessionCommands(id)) }
            }
        }
    }

    fun refreshSessionModels() = withClient { api ->
        val id = mutableState.value.selectedSessionId ?: return@withClient
        val apiModels = api.sessionModels(id)
        val localModelStore = io.github.hakunm.deepseekharness.local.LocalModelStore(getApplication())
        val unifiedModels = io.github.hakunm.deepseekharness.data.UnifiedModelsProvider.buildSessionModels(
            apiModels,
            localModelStore
        )
        if (client === api && mutableState.value.selectedSessionId == id) update { copy(sessionModels = unifiedModels) }
    }

    fun refreshModelCatalog() = withClient { api ->
        val catalog = api.modelCatalog()
        if (client === api) update { copy(modelCatalog = catalog) }
    }

    fun refreshNewSessionCatalogs() = withClient { api ->
        val models = api.modelCatalog()
        val permissions = api.permissionCatalog()
        if (client === api) update { copy(modelCatalog = models, permissionCatalog = permissions) }
    }

    /** 不需要特殊处理，直接使用 API 设备上的 sessionModels 即可 */
    private suspend fun mergeSessionModels(apiModels: SessionModels): SessionModels {
        val localModelStore = io.github.hakunm.deepseekharness.local.LocalModelStore(getApplication())
        return io.github.hakunm.deepseekharness.data.UnifiedModelsProvider.buildSessionModels(apiModels, localModelStore)
    }

    fun selectModel(selection: ModelSelection) {
        val id = mutableState.value.selectedSessionId ?: return
        withClient { api ->
            // 本地模型不调用 API，仅刷新本地模型列表
            if (selection.provider != "local") {
                api.selectModel(id, selection)
            }
            val apiModels = api.sessionModels(id)
            val localModelStore = io.github.hakunm.deepseekharness.local.LocalModelStore(getApplication())
            val unifiedModels = io.github.hakunm.deepseekharness.data.UnifiedModelsProvider.buildSessionModels(apiModels, localModelStore)
            if (client === api && mutableState.value.selectedSessionId == id) {
                update { copy(sessionModels = unifiedModels) }
            }
        }
    }

    fun selectAgentPreset(agentPreset: String) {
        val id = mutableState.value.selectedSessionId ?: return
        withClient { api ->
            api.selectAgentPreset(id, agentPreset)
            val sessions = api.sessions()
            val models = api.sessionModels(id)
            val commands = api.sessionCommands(id)
            if (client === api) {
                update {
                    if (selectedSessionId == id) copy(sessions = sessions, sessionModels = models, commands = commands)
                    else copy(sessions = sessions)
                }
            }
        }
    }

    fun refreshProviderSettings() = withClient { api ->
        if ("settings.read" !in mutableState.value.device?.scopes.orEmpty()) return@withClient
        update { copy(providerSettings = api.providerSettings()) }
    }

    fun updateProvider(providerId: String, patch: ProviderPatch) = withClient { api ->
        update { copy(providerSettings = api.updateProvider(providerId, patch), discoveredModels = emptyList()) }
    }

    fun createCustomProvider(provider: CustomProviderCreate) = withClient { api ->
        update { copy(providerSettings = api.createCustomProvider(provider), discoveredModels = emptyList()) }
    }

    fun discoverModels(providerId: String, baseURL: String?, protocol: String?, apiKey: String?) = withClient { api ->
        update { copy(discoveredModels = api.discoverModels(providerId, baseURL, protocol, apiKey)) }
    }

    fun clearDiscoveredModels() = update { copy(discoveredModels = emptyList()) }

    fun cancelRun() {
        val id = mutableState.value.selectedSessionId ?: return
        withClient { api ->
            api.cancel(id)
            chatSessionRefreshPending = true
            scheduleChatRefresh()
        }
    }

    fun refreshPendingApprovals() {
        val api = client ?: return
        val id = mutableState.value.selectedSessionId ?: return
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { api.pendingApprovals(id) } }
            if (client !== api || mutableState.value.selectedSessionId != id) return@launch
            result
                .onSuccess { approvals -> update { copy(approvalState = approvals.toApprovalState()) } }
                .onFailure { error ->
                    update {
                        copy(
                            approvalState = ApprovalUiState.None,
                            error = if (error is DshApiException && error.code == "RATE_LIMITED") null else messageOf(error),
                        )
                    }
                }
        }
    }

    fun refreshPendingQuestions() {
        val api = client ?: return
        val id = mutableState.value.selectedSessionId ?: return
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { api.pendingQuestions(id) } }
            if (client !== api || mutableState.value.selectedSessionId != id) return@launch
            result.onSuccess { questions -> update { copy(pendingQuestions = questions) } }
        }
    }

    /** Submit the whole answer batch for a pending interactive question card. */
    fun answerQuestion(question: io.github.hakunm.deepseekharness.data.PendingQuestion, answers: List<io.github.hakunm.deepseekharness.data.UserQuestionAnswerItem>) {
        val id = mutableState.value.selectedSessionId ?: return
        if (question.sessionId.isNotBlank() && question.sessionId != id) return
        withClient { api ->
            api.answerQuestion(id, question.questionId, io.github.hakunm.deepseekharness.data.UserQuestionAnswerBatch(answers))
            update { copy(pendingQuestions = pendingQuestions.filterNot { it.questionId == question.questionId }) }
        }
    }

    fun decideApproval(approval: PendingApproval, allowOnce: Boolean) {
        val api = client ?: return
        val id = mutableState.value.selectedSessionId ?: return
        if (approval.sessionId != id) return
        if (mutableState.value.approvalState is ApprovalUiState.Deciding) return
        val items = when (val current = mutableState.value.approvalState) {
            is ApprovalUiState.Pending -> current.items
            is ApprovalUiState.Deciding -> current.items
            else -> listOf(approval)
        }
        viewModelScope.launch {
            update { copy(approvalState = ApprovalUiState.Deciding(approval, items), error = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    io.github.hakunm.deepseekharness.data.submitApproval(approval.id,
                        decide = { api.decideApproval(id, approval.id, allowOnce) },
                        readPending = { api.pendingApprovals(id) })
                }
            }.onSuccess { result ->
                if (client === api && mutableState.value.selectedSessionId == id) {
                    val pending = result.pending ?: items.filterNot { it.id == approval.id }
                    update { copy(approvalState = pending.toApprovalState(), error = when {
                        !result.accepted -> getApplication<Application>().getString(R.string.approval_already_resolved)
                        result.pending == null -> getApplication<Application>().getString(R.string.approval_refresh_failed)
                        else -> null
                    }) }
                    chatSessionRefreshPending = true
                    scheduleChatRefresh()
                    refreshPendingApprovals()
                }
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (client === api && mutableState.value.selectedSessionId == id) {
                    update { copy(approvalState = ApprovalUiState.Pending(items), error =
                        if (error is java.io.IOException) getApplication<Application>().getString(R.string.approval_connection_failed)
                        else messageOf(error)) }
                }
            }
        }
    }

    fun selectRoot(id: String) {
        fileLoadJob?.cancel()
        fileLoadGeneration.incrementAndGet()
        update { copy(selectedRootId = id, currentPath = "", directory = null, document = null) }
        loadDirectory("")
    }

    fun loadDirectory(path: String = mutableState.value.currentPath) {
        val api = client ?: return
        val root = mutableState.value.selectedRootId ?: return
        val normalized = path.trim('/')
        val gen = fileLoadGeneration.incrementAndGet()
        fileLoadJob?.cancel()
        update { copy(currentPath = normalized, directory = null, document = null, error = null) }
        fileLoadJob = viewModelScope.launch {
            activeOperations.incrementAndGet()
            update { copy(busy = true) }
            try {
                val page = withContext(Dispatchers.IO) { api.entries(root, normalized) }
                if (client === api && fileLoadGeneration.get() == gen && mutableState.value.selectedRootId == root) {
                    update { copy(currentPath = normalized, directory = page, document = null) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (client === api && fileLoadGeneration.get() == gen) {
                    update { copy(error = messageOf(failure)) }
                }
            } finally {
                update { copy(busy = activeOperations.decrementAndGet() > 0) }
            }
        }
    }

    fun loadNextDirectoryPage() {
        val api = client ?: return
        val current = mutableState.value.directory ?: return
        val cursor = current.nextCursor ?: return
        val root = mutableState.value.selectedRootId ?: return
        val gen = fileLoadGeneration.get()
        launchOperation {
            val next = api.entries(root, current.path, cursor)
            if (client === api && fileLoadGeneration.get() == gen && mutableState.value.selectedRootId == root) {
                update {
                    copy(directory = current.copy(
                        entries = (current.entries + next.entries).distinctBy { it.path },
                        nextCursor = next.nextCursor,
                    ))
                }
            }
        }
    }

    fun openEntry(entry: FileEntry) {
        if (entry.kind == "directory") {
            loadDirectory(entry.path)
            return
        }
        val root = mutableState.value.selectedRootId ?: return
        val gen = fileLoadGeneration.get()
        withClient { api ->
            if (entry.size > MAX_EDIT_BYTES) {
                if (client === api && fileLoadGeneration.get() == gen && mutableState.value.selectedRootId == root) {
                    update { copy(document = OpenDocument(entry, rootId = root), error = "FILE_TOO_LARGE") }
                }
                return@withClient
            }
            val content = api.readFile(root, entry.path)
            val decoded = decodeUtf8(content.bytes)
            if (client === api && fileLoadGeneration.get() == gen && mutableState.value.selectedRootId == root) {
                update {
                    copy(
                        document = OpenDocument(
                            entry = entry,
                            text = decoded?.text,
                            etag = content.etag,
                            hasBom = decoded?.hasBom == true,
                            lineEnding = decoded?.lineEnding ?: "\n",
                            contentType = content.contentType,
                            rootId = root,
                        ),
                        error = if (decoded == null) "BINARY_FILE" else null,
                    )
                }
            }
        }
    }

    fun selectEntryForAction(entry: FileEntry) {
        val root = mutableState.value.selectedRootId.orEmpty()
        update { copy(document = OpenDocument(entry, rootId = root)) }
    }

    fun updateDocument(text: String) = update {
        copy(document = document?.copy(text = text))
    }

    fun saveDocument() {
        val document = mutableState.value.document ?: return
        val root = document.rootId.ifBlank { mutableState.value.selectedRootId.orEmpty() }
        if (root.isBlank()) return
        val text = document.text ?: return
        val dirPath = mutableState.value.currentPath
        withClient { api ->
            val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
            val encoded = when (document.lineEnding) {
                "\r\n" -> normalized.replace("\n", "\r\n")
                "\r" -> normalized.replace("\n", "\r")
                else -> normalized
            }.toByteArray(Charsets.UTF_8)
            val bytes = if (document.hasBom) UTF8_BOM + encoded else encoded
            val etag = api.writeFile(root, document.entry.path, bytes, document.etag)
            if (client === api && mutableState.value.document?.entry?.path == document.entry.path &&
                (mutableState.value.document?.rootId.orEmpty().ifBlank { root }) == root
            ) {
                update { copy(document = this.document?.copy(etag = etag)) }
            }
            if (client === api && mutableState.value.selectedRootId == root) {
                val page = api.entries(root, dirPath)
                if (mutableState.value.selectedRootId == root && mutableState.value.currentPath == dirPath) {
                    update { copy(directory = page) }
                }
            }
        }
    }

    fun createEntry(name: String, directory: Boolean) {
        val root = mutableState.value.selectedRootId ?: return
        val dirPath = mutableState.value.currentPath
        val path = childPath(dirPath, name)
        withClient { api ->
            api.createEntry(root, path, directory)
            if (client === api && mutableState.value.selectedRootId == root && mutableState.value.currentPath == dirPath) {
                update { copy(directory = api.entries(root, dirPath)) }
            }
        }
    }

    fun moveSelected(destination: String) {
        val document = mutableState.value.document ?: return
        val root = document.rootId.ifBlank { mutableState.value.selectedRootId.orEmpty() }
        if (root.isBlank()) return
        val dirPath = mutableState.value.currentPath
        withClient { api ->
            api.moveEntry(root, document.entry.path, destination.trim('/'))
            val nextDir = if (mutableState.value.selectedRootId == root) api.entries(root, dirPath) else null
            if (client === api) {
                update {
                    copy(
                        document = if (this.document?.entry?.path == document.entry.path) null else this.document,
                        directory = if (selectedRootId == root && currentPath == dirPath && nextDir != null) nextDir else directory,
                    )
                }
            }
        }
    }

    fun trashSelected() {
        val document = mutableState.value.document ?: return
        val root = document.rootId.ifBlank { mutableState.value.selectedRootId.orEmpty() }
        if (root.isBlank()) return
        val dirPath = mutableState.value.currentPath
        withClient { api ->
            api.trashEntry(root, document.entry.path)
            val nextDir = if (mutableState.value.selectedRootId == root) api.entries(root, dirPath) else null
            val nextTrash = api.trash()
            if (client === api) {
                update {
                    copy(
                        document = if (this.document?.entry?.path == document.entry.path) null else this.document,
                        directory = if (selectedRootId == root && currentPath == dirPath && nextDir != null) nextDir else directory,
                        trash = nextTrash,
                    )
                }
            }
        }
    }

    fun upload(name: String, length: Long, openInput: () -> InputStream) {
        val root = mutableState.value.selectedRootId ?: return
        val dirPath = mutableState.value.currentPath
        val targetPath = childPath(dirPath, name)
        withClient { api ->
            api.writeFile(root, targetPath, length, openInput)
            if (client === api && mutableState.value.selectedRootId == root && mutableState.value.currentPath == dirPath) {
                update { copy(directory = api.entries(root, dirPath)) }
            }
        }
    }

    fun replaceSelected(length: Long, openInput: () -> InputStream) {
        val document = mutableState.value.document ?: return
        val root = document.rootId.ifBlank { mutableState.value.selectedRootId.orEmpty() }
        if (root.isBlank()) return
        withClient { api ->
            val etag = document.etag.ifBlank { api.readFile(root, document.entry.path).etag }
            api.writeFile(root, document.entry.path, length, openInput, etag)
            if (client === api && mutableState.value.selectedRootId == root) {
                openEntry(document.entry.copy(size = length))
            }
        }
    }

    fun downloadSelected(openOutput: () -> OutputStream) {
        val document = mutableState.value.document ?: return
        val root = document.rootId.ifBlank { mutableState.value.selectedRootId.orEmpty() }
        if (root.isBlank()) return
        withClient { api ->
            api.downloadFile(root, document.entry.path, openOutput())
        }
    }

    fun loadTrash() = withClient { api -> update { copy(trash = api.trash()) } }

    fun restoreTrash(id: String) = withClient { api ->
        api.restoreTrash(id)
        update { copy(trash = api.trash()) }
        loadDirectory()
    }

    private fun restoreConnection() {
        viewModelScope.launch {
            // Local API mode must stay completely offline on launch: do not auto-connect or sync.
            val preferLocal = getApplication<Application>()
                .getSharedPreferences("connection_mode", android.content.Context.MODE_PRIVATE)
                .getBoolean("prefer_local", false)
            val stored = withContext(Dispatchers.IO) { store.load() }
            val authState = io.github.hakunm.deepseekharness.data.AccountStore.authState.value
            val canRestoreDesktop = stored != null && !preferLocal &&
                (stored.mobile?.relay == null || authState == io.github.hakunm.deepseekharness.data.AccountAuthState.Authenticated)
            if (!canRestoreDesktop) {
                // 没有存储的连接、账号已失效或用户已切到本地模式：自动进入离线模式
                skipConnection()
                return@launch
            }
            var restoringClient: DshClient? = null
            runCatching {
                val restored = withContext(Dispatchers.IO) {
                    stored.mobile?.let { credential ->
                        val gateway = io.github.hakunm.deepseekharness.data.MobileGateway.restore(credential, ::accountRelayCredential)
                        DshClient(gateway.endpoint, http = gateway.http, mobile = gateway, language = { AppLocale.currentTag(getApplication()) })
                    } ?: DshClient(stored.endpoint, stored.token, language = { AppLocale.currentTag(getApplication()) })
                }
                restoringClient = restored
                val device = withContext(Dispatchers.IO) { restored.currentDevice() }
                // Opening the app must not download conversation histories: only metadata is
                // restored here, and a conversation is refreshed when it is opened or when the
                // user explicitly connects from the connect screen.
                val snapshot = withContext(Dispatchers.IO) { loadSnapshot(restored, device, syncHistories = false) }
                val relayOwner = stored.mobile?.relay?.accountUserId
                if (relayOwner != null) require(io.github.hakunm.deepseekharness.data.AccountStore.current.value?.userId == relayOwner) { "请登录原账号后连接电脑" }
                accountRelayOwner = relayOwner
                client = restored
                update { snapshot.copy(restoring = false, connected = true, connectedComputerId = stored.mobile?.relay?.computerId, endpointDraft = restored.endpoint.removeSuffix("/api/v1")) }
                connectEvents(restored)
            }.onFailure {
                // Close OkHttp/TLS resources off the main thread: evicting a live TLS socket
                // writes a close_notify packet and StrictMode aborts it as NetworkOnMainThread.
                withContext(Dispatchers.IO) { runCatching { restoringClient?.close() } }
                // Connectivity failure does not revoke or erase a saved pairing.
                // Exception: a revoked device token (HTTP 401) can never work again. Drop it
                // quietly so the next "connect" uses account pairing instead of showing the
                // misleading "generate a new QR" message for the same logged-in account.
                val revoked = stored.mobile != null && messageOf(it).contains("HTTP 401")
                if (revoked) store.clear()
                update { copy(restoring = false, error = if (revoked) null else messageOf(it)) }
            }
        }
    }

    /** Publishes buffered live stream state for the currently selected session (0ms on first delta / step change, 55ms coalesced on rapid deltas). */
    private fun scheduleLiveChatFlush(sessionId: String, immediate: Boolean) {
        if (mutableState.value.selectedSessionId != sessionId) return
        if (immediate) {
            synchronized(liveFlushLock) { liveFlushJob?.cancel(); liveFlushJob = null }
            val latest = liveBuffersBySession[sessionId]
            update { if (selectedSessionId == sessionId) copy(liveChat = latest) else this }
            return
        }
        synchronized(liveFlushLock) {
            if (liveFlushJob?.isActive == true) return
            liveFlushJob = viewModelScope.launch {
                delay(55)
                val selected = mutableState.value.selectedSessionId
                if (selected != null) {
                    val latest = liveBuffersBySession[selected]
                    update { if (selectedSessionId == selected) copy(liveChat = latest) else this }
                }
            }
        }
    }

    private fun connectEvents(api: DshClient) {
        eventSubscription?.close()
        eventSubscription = api.events(
            listener = { event ->
                val delta = event.chatDelta()
                if (delta != null) {
                    // Only reallocate sessions list if running flag wasn't already true.
                    if (mutableState.value.sessions.any { it.id == delta.sessionId && !it.running }) {
                        update { copy(sessions = sessions.map {
                            if (it.id == delta.sessionId) it.copy(running = true) else it
                        }) }
                    }
                    val prev = liveBuffersBySession[delta.sessionId]
                    val next = (prev ?: LiveChatState(delta.sessionId, delta.turn, delta.step)).append(delta)
                    liveBuffersBySession[delta.sessionId] = next
                    val immediate = prev == null || prev.turn != next.turn || prev.step != next.step
                    scheduleLiveChatFlush(delta.sessionId, immediate = immediate)
                } else if (event.type.startsWith("chat.")) {
                    val sessionId = event.dataString("sessionId")
                    if (sessionId != null) { dirtySessions.add(sessionId); chatSessionRefreshPending = true }
                    when (event.type) {
                        "chat.tool.call" -> {
                            val turn = event.dataInt("turn")
                            val step = event.dataInt("step")
                            val name = event.dataString("name").orEmpty()
                            if (sessionId != null && turn != null && step != null && name.isNotBlank()) {
                                val entry = io.github.hakunm.deepseekharness.data.toolProcessEntry(
                                    name,
                                    event.dataString("arguments"),
                                )
                                if (mutableState.value.sessions.any { it.id == sessionId && !it.running }) {
                                    update { copy(sessions = sessions.map { if (it.id == sessionId) it.copy(running = true) else it }) }
                                }
                                val next = (liveBuffersBySession[sessionId] ?: LiveChatState(sessionId, turn, step))
                                    .appendAction(sessionId, turn, step, entry)
                                liveBuffersBySession[sessionId] = next
                                scheduleLiveChatFlush(sessionId, immediate = true)
                            }
                            scheduleChatRefresh()
                        }
                        "chat.tool.result" -> {
                            val turn = event.dataInt("turn")
                            val step = event.dataInt("step")
                            if (sessionId != null && turn != null && step != null && event.dataBoolean("isError") == true) {
                                val entry = io.github.hakunm.deepseekharness.data.ProcessEntry(
                                    io.github.hakunm.deepseekharness.data.ProcessEntryKind.TOOL,
                                    event.dataString("text").orEmpty().ifBlank { "Tool call failed" },
                                    isError = true,
                                )
                                val next = (liveBuffersBySession[sessionId] ?: LiveChatState(sessionId, turn, step))
                                    .appendAction(sessionId, turn, step, entry)
                                liveBuffersBySession[sessionId] = next
                                scheduleLiveChatFlush(sessionId, immediate = true)
                            }
                            scheduleChatRefresh()
                        }
                        "chat.message.committed" -> {
                            if (sessionId != null) {
                                // Only assistant commits may finalize the live stream, and NEVER older (turn, step) commits!
                                if (event.dataString("role") == "assistant") {
                                    val turn = event.dataInt("turn")
                                    val step = event.dataInt("step")
                                    if (turn != null && step != null) {
                                        val active = liveBuffersBySession[sessionId]
                                        val isOlder = active != null && (turn < active.turn || (turn == active.turn && step < active.step))
                                        if (!isOlder) {
                                            liveFinalizeTargetsBySession[sessionId] = LiveKey(sessionId, turn, step, isTurnEnd = false)
                                        }
                                    }
                                }
                                scheduleChatRefresh()
                            }
                        }
                        "chat.turn.start", "chat.turn.end", "chat.session.status" -> {
                            if (sessionId != null && event.type != "chat.session.status") {
                                val running = event.type == "chat.turn.start"
                                update { copy(
                                    sessions = sessions.map { if (it.id == sessionId) it.copy(running = running) else it },
                                ) }
                                // On chat.turn.end, keep liveChat visible until syncHistory confirms coverage (never drop text prematurely!).
                                if (!running) {
                                    val live = liveBuffersBySession[sessionId]
                                    if (live != null) {
                                        liveFinalizeTargetsBySession[sessionId] = LiveKey(sessionId, live.turn, live.step, isTurnEnd = true)
                                    }
                                }
                            }
                            chatSessionRefreshPending = true
                            scheduleChatRefresh()
                            if (event.type == "chat.turn.end" && sessionId != null && awaitingTurnEnd.remove(sessionId)) {
                                val title = mutableState.value.sessions.firstOrNull { it.id == sessionId }?.title.orEmpty()
                                ChatNotifications.notifyDesktop(getApplication(), sessionId, title)
                            }
                        }
                        "chat.agent-preset.selected" -> {
                            chatSessionRefreshPending = true
                            scheduleChatRefresh()
                            if (sessionId == mutableState.value.selectedSessionId) refreshSessionModels()
                        }
                        "chat.approval.requested", "chat.approval.resolved" -> {
                            chatSessionRefreshPending = true
                            scheduleChatRefresh()
                            if (sessionId == mutableState.value.selectedSessionId) refreshPendingApprovals()
                        }
                        "chat.question.requested" -> {
                            val questionId = event.dataString("questionId")
                            val data = event.data as? kotlinx.serialization.json.JsonObject
                            if (questionId != null && sessionId != null) {
                                val questions = (data?.get("questions") as? kotlinx.serialization.json.JsonArray)?.let { array ->
                                    runCatching {
                                        kotlinx.serialization.json.Json.decodeFromJsonElement(
                                            kotlinx.serialization.builtins.ListSerializer(
                                                io.github.hakunm.deepseekharness.data.UserQuestionItem.serializer(),
                                            ),
                                            array,
                                        )
                                    }.getOrNull()
                                }.orEmpty()
                                if (sessionId == mutableState.value.selectedSessionId) {
                                    val pending = io.github.hakunm.deepseekharness.data.PendingQuestion(
                                        sessionId = sessionId,
                                        questionId = questionId,
                                        callId = event.dataString("callId"),
                                        questions = questions,
                                    )
                                    update { copy(pendingQuestions = pendingQuestions.filterNot { it.questionId == questionId } + pending) }
                                }
                            }
                            chatSessionRefreshPending = true
                            scheduleChatRefresh()
                        }
                        "chat.question.resolved" -> {
                            val questionId = event.dataString("questionId")
                            if (questionId != null) {
                                update { copy(pendingQuestions = pendingQuestions.filterNot { it.questionId == questionId }) }
                            }
                            chatSessionRefreshPending = true
                            scheduleChatRefresh()
                        }
                        else -> if (sessionId == mutableState.value.selectedSessionId) scheduleChatRefresh()
                    }
                }
                if (event.type.startsWith("file.")) loadDirectory()
                if (event.type == "connection.error") {
                    update { copy(eventsConnected = false, error = DESKTOP_EVENT_STREAM_ERROR) }
                }
            },
            connection = { connected ->
                update { copy(eventsConnected = connected, error = if (connected && error == DESKTOP_EVENT_STREAM_ERROR) null else error) }
                if (connected) {
                    chatSessionRefreshPending = true
                    // Do NOT eagerly wipe liveChat on reconnect; let syncHistory clear it once history covers it.
                    mutableState.value.selectedSessionId?.let { sid ->
                        liveBuffersBySession[sid]?.let { live ->
                            liveFinalizeTargetsBySession[sid] = LiveKey(sid, live.turn, live.step, isTurnEnd = false)
                        }
                    }
                    scheduleChatRefresh()
                    refreshPendingApprovals()
                    refreshCommands()
                }
            },
        )
    }

    private suspend fun loadSnapshot(api: DshClient, device: DeviceView, syncHistories: Boolean = true): HarnessState {
        val roots = if ("files.read" in device.scopes) api.roots() else emptyList()
        val canReadChat = "chat.read" in device.scopes
        val sessions = if (canReadChat) api.sessions() else emptyList()
        val cache = cacheFor(api)
        cache.retain(sessions.map { it.id }.toSet())
        // Sub-agent child sessions are hidden by the official session list and are backed by
        // the parent; older v3 ones cannot even return projections (HTTP 400). Skipping them
        // removes the "N conversations failed to sync" banner and most of the download volume.
        val syncSessions = if (syncHistories) cache.sessionsNeedingSync(sessions) else emptyList()
        if (syncHistories) update { copy(syncing = syncSessions.isNotEmpty(), syncCompleted = 0, syncTotal = syncSessions.size, syncFailed = 0) }
        var failures = 0
        val retry = mutableListOf<io.github.hakunm.deepseekharness.data.ChatSession>()
        try {
            if (syncHistories) syncSessions.forEachIndexed { index, session ->
                val previous = cache.get(session.id)
                if (previous == null || previous.revision != session.updatedAt || session.running) {
                    try {
                        // Bounded preview only. Downloading the complete history of every
                        // conversation before showing the app exhausted the heap on large
                        // accounts and crashed the process; older pages stay reachable through
                        // ChatHistory.hasMore / the conversation's "load older" action.
                        cache.put(
                            session.id,
                            session.updatedAt,
                            api.syncHistory(
                                session.id,
                                previous?.history,
                                maxPages = 1,
                                pageSize = SYNC_PREVIEW_PAGE_SIZE,
                            ),
                        )
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { failures++; retry += session }
                }
                // Attachments are fetched lazily by chatAsset() when a conversation is opened.
                update { copy(syncCompleted = index + 1 - failures, syncFailed = failures) }
            }
            // A single quiet retry absorbs relay hiccups; the previous bulk sync surfaced dozens
            // of transient failures for one large account even though a refresh fixed them.
            if (syncHistories && retry.isNotEmpty()) {
                delay(500)
                retry.forEach { session ->
                    try {
                        cache.put(
                            session.id,
                            session.updatedAt,
                            api.syncHistory(
                                session.id,
                                cache.get(session.id)?.history,
                                maxPages = 1,
                                pageSize = SYNC_PREVIEW_PAGE_SIZE,
                            ),
                        )
                        failures--
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { /* keep it counted for the refresh prompt */ }
                    update { copy(syncCompleted = syncSessions.size - failures, syncFailed = failures) }
                }
                update { copy(syncFailed = failures) }
            }
        } finally { update { copy(syncing = false) } }
        val chatWorkspaces = if (canReadChat) api.chatWorkspaces() else emptyList()
        val agentPresets = if (canReadChat) api.agentPresets() else emptyList()
        val canReadSettings = "settings.read" in device.scopes
        val selectedRoot = roots.firstOrNull()?.id
        val directory = selectedRoot?.let { api.entries(it) }
        return HarnessState(
            syncCompleted = syncSessions.size - failures,
            syncTotal = syncSessions.size,
            syncFailed = failures,
            restoring = false,
            connected = true,
            endpoint = api.endpoint,
            endpointDraft = api.endpoint.removeSuffix("/api/v1"),
            healthOk = true,
            device = device,
            roots = roots,
            rootSetupRequired = "files.read" in device.scopes && roots.isEmpty(),

            sessions = sessions,
            chatWorkspaces = chatWorkspaces,
            agentPresets = agentPresets,
            providerSettings = if (canReadSettings) api.providerSettings() else null,
            selectedRootId = selectedRoot,
            directory = directory,
            trash = if ("files.read" in device.scopes) api.trash() else emptyList(),
        )
    }

    private fun scheduleChatRefresh() {
        chatRefreshPending = true
        if (chatRefreshJob?.isActive == true) return
        chatRefreshJob = viewModelScope.launch {
            delay(250)
            while (chatRefreshPending || chatSessionRefreshPending) {
                chatRefreshPending = false
                val refreshSessions = chatSessionRefreshPending
                chatSessionRefreshPending = false
                val api = client ?: break
                val id = mutableState.value.selectedSessionId
                val finalizeTarget = id?.let { liveFinalizeTargetsBySession.remove(it) }
                if (id != null) {
                    runCatching { withContext(Dispatchers.IO) { cacheHistory(api, id, api.syncHistory(id, cacheFor(api).get(id)?.history, maxPages = SYNC_CATCHUP_MAX_PAGES)) } }
                        .onSuccess { history ->
                            if (client === api && mutableState.value.selectedSessionId == id) {
                                val activeLive = liveBuffersBySession[id]
                                val shouldClear = finalizeTarget != null && activeLive != null &&
                                    activeLive.sessionId == finalizeTarget.sessionId &&
                                    activeLive.turn == finalizeTarget.turn &&
                                    activeLive.step == finalizeTarget.step &&
                                    activeLive.isCoveredBy(history, allowTurnEndFallback = finalizeTarget.isTurnEnd)
                                if (shouldClear) {
                                    liveBuffersBySession.remove(id)
                                }
                                update {
                                    copy(
                                        history = history,
                                        liveChat = if (shouldClear) null else liveBuffersBySession[id] ?: liveChat,
                                    )
                                }
                            }
                        }
                        .onFailure { error ->
                            if (finalizeTarget != null) liveFinalizeTargetsBySession[id] = finalizeTarget
                            if (error !is DshApiException || error.code != "RATE_LIMITED") {
                                update { copy(error = messageOf(error)) }
                            } else {
                                chatRefreshPending = true
                            }
                        }
                }
                if (refreshSessions) {
                    runCatching { withContext(Dispatchers.IO) { api.sessions() } }
                        .onSuccess { sessions ->
                            if (client === api) {
                                update { copy(sessions = sessions) }
                                val cache = cacheFor(api)
                                withContext(Dispatchers.IO) {
                                    cache?.retain(sessions.map { it.id }.toSet())
                                    sessions.filter { it.id != id }.forEach { session ->
                                        val previous = cache?.get(session.id)
                                        if (dirtySessions.remove(session.id) || previous == null || previous.revision != session.updatedAt) {
                                            runCatching {
                                                val tail = api.syncHistory(session.id, previous?.history)
                                                if (client === api) cache?.put(session.id, session.updatedAt, previous?.history?.mergeTail(tail) ?: tail)
                                            }.onFailure { dirtySessions.add(session.id) }
                                        }
                                    }
                                }
                            }
                        }
                        .onFailure { error ->
                            if (error is DshApiException && error.code == "RATE_LIMITED") {
                                chatSessionRefreshPending = true
                            } else {
                                update { copy(error = messageOf(error)) }
                            }
                        }
                }
                delay(1_000)
            }
        }
    }

    private fun withClient(block: suspend (DshClient) -> Unit) {
        val api = client ?: return
        launchOperation { block(api) }
    }

    private fun launchOperation(block: suspend () -> Unit) {
        viewModelScope.launch {
            activeOperations.incrementAndGet()
            update { copy(busy = true, error = null) }
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) { update { copy(error = messageOf(failure)) } }
            finally { update { copy(busy = activeOperations.decrementAndGet() > 0) } }
        }
    }

    private fun update(transform: HarnessState.() -> HarnessState) {
        mutableState.update { current -> current.transform() }
    }

    override fun onCleared() {
        client?.close()
        chatRefreshJob?.cancel()
        eventSubscription?.close()
        super.onCleared()
    }

    private data class DecodedText(val text: String, val hasBom: Boolean, val lineEnding: String)
    private data class LiveKey(val sessionId: String, val turn: Int, val step: Int, val isTurnEnd: Boolean = false)

    private fun decodeUtf8(bytes: ByteArray): DecodedText? {
        val hasBom = bytes.size >= 3 && bytes.copyOfRange(0, 3).contentEquals(UTF8_BOM)
        val content = if (hasBom) bytes.copyOfRange(3, bytes.size) else bytes
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = runCatching { decoder.decode(ByteBuffer.wrap(content)).toString() }.getOrNull() ?: return null
        if ('\u0000' in text) return null
        val lineEnding = when {
            "\r\n" in text -> "\r\n"
            '\r' in text -> "\r"
            else -> "\n"
        }
        return DecodedText(text, hasBom, lineEnding)
    }

    private fun childPath(parent: String, name: String): String =
        if (parent.isBlank()) name.trim('/') else "$parent/${name.trim('/')}"

    private fun messageOf(error: Throwable): String = when (error) {
        is DshApiException -> "${error.code}: ${error.message}"
        else -> error.message ?: error::class.java.simpleName
    }

    private companion object {
        const val MAX_EDIT_BYTES = 2L * 1024 * 1024
        val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}

private fun WorkspaceEvent.dataString(key: String): String? =
    ((data as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull

private fun WorkspaceEvent.dataInt(key: String): Int? =
    ((data as? JsonObject)?.get(key) as? JsonPrimitive)?.intOrNull

private fun WorkspaceEvent.dataBoolean(key: String): Boolean? =
    ((data as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull

private fun List<PendingApproval>.toApprovalState(): ApprovalUiState =
    if (isEmpty()) ApprovalUiState.None else ApprovalUiState.Pending(this)
