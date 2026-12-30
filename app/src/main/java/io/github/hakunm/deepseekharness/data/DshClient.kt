package io.github.hakunm.deepseekharness.data

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.source

class DshClient(
    endpoint: String,
    private val token: String? = null,
    private val http: OkHttpClient = defaultHttpClient,
    private val mobile: MobileGateway? = null,
    private val language: () -> String = { java.util.Locale.getDefault().toLanguageTag() },
) : Closeable {
    val cacheIdentity: String get() = mobile?.credential?.let {
        "${it.instanceId}:${it.deviceId}:${it.relay?.accountUserId.orEmpty()}"
    } ?: "$endpoint:$token"
    override fun close() { mobile?.close() }
    /** Verifies or rebuilds the loopback account relay proxy (must run off the main thread). */
    fun ensureRelayHealthy(forceRestart: Boolean = false) { mobile?.ensureRelayHealthy(forceRestart) }
    /** Credential of the paired mobile gateway, used to persist a freshly issued token. */
    val mobileCredential: MobileCredential? get() = mobile?.credential
    val endpoint: String = normalizeEndpoint(endpoint)
    private val base: HttpUrl = (this.endpoint.trimEnd('/') + "/").toHttpUrl()
    private val json = Json { ignoreUnknownKeys = true }

    fun health(): HealthView = get("healthz", HealthView.serializer(), authenticated = mobile != null)

    fun pair(code: String, deviceName: String): PairingResult = post(
        "pairings/exchange",
        PairingRequest(code.trim(), deviceName.trim()),
        PairingRequest.serializer(),
        PairingResult.serializer(),
        authenticated = false,
    )

    fun currentDevice(): DeviceView = get("devices/self", DeviceView.serializer())

    fun desktopItems(kind: String): kotlinx.serialization.json.JsonArray {
        require(kind == "plugins" || kind == "automations")
        val result = get(pathUrl("desktop", kind), kotlinx.serialization.json.JsonObject.serializer())
        return result["items"] as? kotlinx.serialization.json.JsonArray ?: error("Invalid desktop response")
    }

    fun desktopAutomationAction(action: String, request: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject = post(
        pathUrl("desktop", "automations", "action"),
        kotlinx.serialization.json.buildJsonObject {
            put("action", kotlinx.serialization.json.JsonPrimitive(action))
            put("request", request)
        }, kotlinx.serialization.json.JsonObject.serializer(), kotlinx.serialization.json.JsonObject.serializer(),
    )

    fun roots(): List<RootView> = get("roots", RootList.serializer()).items

    fun entries(rootId: String, path: String = "", cursor: String? = null): DirectoryPage {
        val url = pathUrl("roots", rootId, "entries").newBuilder()
            .addQueryParameter("path", path)
            .apply { if (cursor != null) addQueryParameter("cursor", cursor) }
            .build()
        return executeJson(Request.Builder().url(url).get(), DirectoryPage.serializer())
    }

    fun readFile(rootId: String, path: String): FileContent {
        val url = pathUrl("roots", rootId, "content").newBuilder().addQueryParameter("path", path).build()
        execute(Request.Builder().url(url).get()).use { response ->
            ensureSuccess(response)
            return FileContent(
                response.body?.bytes() ?: ByteArray(0),
                response.header("ETag").orEmpty(),
                response.header("Content-Type"),
            )
        }
    }

    fun downloadFile(rootId: String, path: String, output: OutputStream) {
        val url = pathUrl("roots", rootId, "content").newBuilder().addQueryParameter("path", path).build()
        execute(Request.Builder().url(url).get()).use { response ->
            ensureSuccess(response)
            response.body?.byteStream()?.use { input -> output.use { destination -> input.copyTo(destination) } }
        }
    }

    fun writeFile(rootId: String, path: String, bytes: ByteArray, etag: String? = null): String {
        return writeFile(rootId, path, bytes.toRequestBody(OCTET_STREAM), etag)
    }

    fun writeFile(
        rootId: String,
        path: String,
        length: Long,
        openInput: () -> InputStream,
        etag: String? = null,
    ): String = writeFile(rootId, path, object : okhttp3.RequestBody() {
        override fun contentType() = OCTET_STREAM
        override fun contentLength() = length
        override fun writeTo(sink: BufferedSink) {
            openInput().source().use(sink::writeAll)
        }
    }, etag)

    private fun writeFile(rootId: String, path: String, body: okhttp3.RequestBody, etag: String?): String {
        val url = pathUrl("roots", rootId, "content").newBuilder().addQueryParameter("path", path).build()
        val request = Request.Builder().url(url).put(body).apply {
            if (etag == null) header("If-None-Match", "*") else header("If-Match", etag)
        }
        execute(request).use { response ->
            ensureSuccess(response)
            return response.header("ETag").orEmpty()
        }
    }

    fun createEntry(rootId: String, path: String, directory: Boolean) {
        postUnit(
            pathUrl("roots", rootId, "entries"),
            CreateEntryRequest(path, if (directory) "directory" else "file"),
            CreateEntryRequest.serializer(),
        )
    }

    fun moveEntry(rootId: String, path: String, destinationPath: String) {
        patchUnit(pathUrl("roots", rootId, "entries"), MoveEntryRequest(path, destinationPath), MoveEntryRequest.serializer())
    }

    fun trashEntry(rootId: String, path: String) {
        val url = pathUrl("roots", rootId, "entries").newBuilder().addQueryParameter("path", path).build()
        execute(Request.Builder().url(url).delete()).use(::ensureSuccess)
    }

    fun trash(): List<TrashEntry> = get("trash", TrashList.serializer()).items

    fun restoreTrash(id: String) {
        execute(Request.Builder().url(pathUrl("trash", id, "restore")).post(EMPTY_BODY)).use(::ensureSuccess)
    }

    fun sessions(): List<ChatSession> = get("chat/sessions", SessionList.serializer()).items

    fun chatWorkspaces(): List<ChatWorkspace> = get("chat/workspaces", ChatWorkspaceList.serializer()).items

    fun createChatWorkspace(rootId: String, path: String): ChatWorkspace = post(
        "chat/workspaces",
        CreateWorkspaceRequest(rootId.trim(), path.trim().trim('/')),
        CreateWorkspaceRequest.serializer(),
        CreatedWorkspaceEnvelope.serializer(),
    ).workspace

    fun renameChatWorkspace(workspaceId: String, title: String): ChatWorkspace = patch(
        pathUrl("chat", "workspaces", workspaceId),
        RenameRequest(title),
        RenameRequest.serializer(),
        CreatedWorkspaceEnvelope.serializer(),
    ).workspace

    fun deleteChatWorkspace(workspaceId: String) {
        execute(Request.Builder().url(pathUrl("chat", "workspaces", workspaceId)).delete()).use(::ensureSuccess)
    }

    fun agentPresets(): List<AgentPreset> = get("chat/agent-presets", AgentPresetList.serializer()).items.map { it.localized(language()) }

    fun selectAgentPreset(sessionId: String, agentPreset: String): String = put(
        pathUrl("chat", "sessions", sessionId, "agent-preset"),
        AgentPresetSelection(agentPreset),
        AgentPresetSelection.serializer(),
        SelectedAgentPresetEnvelope.serializer(),
    ).agentPreset

    fun modelCatalog(): SessionModels = get("chat/models", SessionModels.serializer())

    fun permissionCatalog(): PermissionCatalog = get("chat/permissions", PermissionCatalog.serializer())

    fun sessionModels(sessionId: String): SessionModels =
        get(pathUrl("chat", "sessions", sessionId, "models"), SessionModels.serializer())

    fun selectModel(sessionId: String, selection: ModelSelection): ModelSelection = put(
        pathUrl("chat", "sessions", sessionId, "model"),
        selection,
        ModelSelection.serializer(),
        SelectedModelEnvelope.serializer(),
    ).selected

    fun providerSettings(): ProviderSettings = get("settings/providers", ProviderSettings.serializer())

    fun updateProvider(providerId: String, patch: ProviderPatch): ProviderSettings = patch(
        pathUrl("settings", "providers", providerId),
        patch,
        ProviderPatch.serializer(),
        ProviderSettings.serializer(),
    )

    fun createCustomProvider(provider: CustomProviderCreate): ProviderSettings = post(
        "settings/providers",
        provider,
        CustomProviderCreate.serializer(),
        ProviderSettings.serializer(),
    )

    fun discoverModels(providerId: String, baseURL: String?, api: String?, apiKey: String?): List<ProviderModel> = post(
        pathUrl("settings", "providers", providerId, "discover"),
        DiscoverModelsRequest(baseURL, api, apiKey),
        DiscoverModelsRequest.serializer(),
        DiscoveredModelsEnvelope.serializer(),
    ).models

    fun createSession(workspaceId: String, agentPreset: String? = null): CreatedSession = post(
        "chat/sessions",
        CreateSessionRequest(workspaceId, agentPreset, UUID.randomUUID().toString()),
        CreateSessionRequest.serializer(),
        CreatedSessionEnvelope.serializer(),
    ).session

    fun renameSession(sessionId: String, title: String): RenamedSession = patch(
        pathUrl("chat", "sessions", sessionId),
        RenameRequest(title),
        RenameRequest.serializer(),
        RenamedSession.serializer(),
    )

    fun forkSession(sessionId: String, atSeq: Int? = null): String = post(
        pathUrl("chat", "sessions", sessionId, "fork"),
        ForkSessionRequest(atSeq),
        ForkSessionRequest.serializer(),
        ForkedSessionEnvelope.serializer(),
    ).sessionId

    fun archiveSession(sessionId: String) {
        execute(Request.Builder().url(pathUrl("chat", "sessions", sessionId, "archive")).post(EMPTY_BODY)).use(::ensureSuccess)
    }

    fun history(sessionId: String, beforeSeq: Int? = null, maxMessages: Int? = null): ChatHistory {
        val url = pathUrl("chat", "sessions", sessionId, "messages").newBuilder().apply {
            beforeSeq?.let { addQueryParameter("beforeSeq", it.toString()) }
            maxMessages?.let { addQueryParameter("maxMessages", it.toString()) }
        }.build()
        // Read the JSON with a hard byte budget and retry once: a very large conversation could
        // otherwise materialize a multi-megabyte string and OOM the 256 MB phone heap while
        // decoding (which showed up as an instant process crash), and relay hiccups surface as
        // "unexpected end of stream" on the first attempt.
        var last: java.io.IOException? = null
        for (attempt in 0..2) {
            try {
                execute(Request.Builder().url(url).get()).use { response ->
                    ensureSuccess(response)
                    val body = response.body ?: throw java.io.IOException("Empty history response")
                    if (body.contentLength() > MAX_HISTORY_RESPONSE_BYTES) {
                        throw java.io.IOException("HISTORY_TOO_LARGE")
                    }
                    val source = body.source()
                    val buffer = okio.Buffer()
                    while (buffer.size <= MAX_HISTORY_RESPONSE_BYTES) {
                        if (source.read(buffer, MAX_HISTORY_RESPONSE_BYTES + 1 - buffer.size) == -1L) break
                    }
                    if (buffer.size > MAX_HISTORY_RESPONSE_BYTES) throw java.io.IOException("HISTORY_TOO_LARGE")
                    return json.decodeFromString(ChatHistory.serializer(), buffer.readUtf8())
                }
            } catch (failure: java.io.IOException) {
                last = failure
                if (failure.message == "HISTORY_TOO_LARGE" || attempt == 2) throw failure
                Thread.sleep(150L * (attempt + 1))
            }
        }
        throw last ?: java.io.IOException("History request failed")
    }

    fun completeHistory(sessionId: String): ChatHistory = syncHistory(sessionId, null)

    /**
     * Catch up from the newest page towards [cached], stopping at the oldest event the cache
     * already holds.
     *
     * [maxPages] bounds bulk/preview refreshes so a large account cannot materialize entire
     * histories in RAM; when it stops early the untouched older pages stay represented by
     * `hasMore` and can be loaded on demand by the conversation UI. Removing the cached
     * `hasMore == false` requirement also stops partially cached conversations from being
     * downloaded from scratch on every refresh.
     */
    fun syncHistory(
        sessionId: String,
        cached: ChatHistory?,
        maxPages: Int? = null,
        pageSize: Int = 100,
    ): ChatHistory {
        var result = history(sessionId, maxMessages = pageSize)
        var pages = 1
        val through = cached?.events?.maxOfOrNull { it.event.seq }
        while (result.hasMore && (maxPages == null || pages < maxPages)) {
            val before = result.events.minOfOrNull { it.event.seq } ?: error("Empty history page with more data")
            if (through != null && before <= through) break
            val page = history(sessionId, before, pageSize)
            require(page.events.isNotEmpty() && page.events.all { it.event.seq < before }) { "History pagination did not advance" }
            result = result.copy(events = (page.events + result.events).distinctBy { it.event.seq }, hasMore = page.hasMore)
            pages++
        }
        return cached?.mergeTail(result) ?: result
    }

    fun editLatest(sessionId: String, seq: Int, text: String): String = post(
        pathUrl("chat", "sessions", sessionId, "edit-latest"),
        EditLatestRequest(seq, text, TimeZone.getDefault().id, UUID.randomUUID().toString()),
        EditLatestRequest.serializer(), ForkedSessionEnvelope.serializer(),
    ).sessionId

    /** Builds normalized asset path candidates mirroring iOS `RemoteAssetPathResolver`. */
    private fun assetPathCandidates(path: String): List<String> {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return emptyList()
        val normalized = trimmed.replace('\\', '/').replace(Regex("/{2,}"), "/")
        val out = linkedSetOf(trimmed, normalized)
        if (normalized.startsWith("./")) out += normalized.removePrefix("./")
        if (normalized.startsWith("/") && normalized.length > 1) out += normalized.removePrefix("/")
        return out.filter { it.isNotBlank() }
    }

    fun readChatAsset(sessionId: String, path: String): FileContent {
        val candidates = assetPathCandidates(path).ifEmpty { listOf(path) }
        var lastFailure: Exception? = null
        for (candidate in candidates) {
            val url = pathUrl("chat", "sessions", sessionId, "asset").newBuilder().addQueryParameter("path", candidate).build()
            try {
                execute(Request.Builder().url(url).get()).use { response ->
                    ensureSuccess(response)
                    val source = response.body?.source() ?: error("Empty image response")
                    val buffer = okio.Buffer()
                    val limit = 20L * 1024 * 1024
                    while (buffer.size <= limit && source.read(buffer, limit + 1 - buffer.size) != -1L) { }
                    require(buffer.size <= limit) { "Image too large" }
                    val bytes = buffer.readByteArray()
                    return FileContent(bytes, response.header("ETag").orEmpty(), response.header("Content-Type"))
                }
            } catch (e: DshApiException) {
                lastFailure = e
                if (e.status != 404 && e.status != 415) throw e
            }
        }
        throw lastFailure ?: error("Asset not found: $path")
    }

    /** Stream a delivered file to disk with candidate path fallback so arbitrary documents do not allocate in app heap. */
    fun downloadChatAsset(
        sessionId: String,
        path: String,
        target: java.io.File,
        maxBytes: Long = 128L * 1024 * 1024,
        onProgress: (downloaded: Long, total: Long?) -> Unit = { _, _ -> },
    ) {
        require(maxBytes > 0)
        val candidates = assetPathCandidates(path).ifEmpty { listOf(path) }
        val parent = target.absoluteFile.parentFile ?: error("Download target has no parent")
        parent.mkdirs()
        var lastFailure: Exception? = null
        for (candidate in candidates) {
            val url = pathUrl("chat", "sessions", sessionId, "asset").newBuilder().addQueryParameter("path", candidate).build()
            val temporary = java.io.File(parent, target.name + ".part")
            try {
                execute(Request.Builder().url(url).get()).use { response ->
                    ensureSuccess(response)
                    val body = response.body ?: error("Empty file response")
                    val declared = body.contentLength()
                    require(declared < 0 || declared <= maxBytes) { "File too large" }
                    val knownTotal = declared.takeIf { it >= 0 }
                    onProgress(0L, knownTotal)
                    var total = 0L
                    var lastReportAt = System.nanoTime()
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= maxBytes) { "File too large" }
                                output.write(buffer, 0, count)
                                val now = System.nanoTime()
                                if (now - lastReportAt >= 100_000_000L) {
                                    onProgress(total, knownTotal)
                                    lastReportAt = now
                                }
                            }
                            output.flush()
                            runCatching { output.fd.sync() }
                        }
                    }
                    onProgress(total, knownTotal ?: total)
                }
                io.github.hakunm.deepseekharness.local.SafeFileImporter.moveAtomically(temporary, target)
                return
            } catch (failure: DshApiException) {
                temporary.delete()
                lastFailure = failure
                if (failure.status != 404 && failure.status != 415) throw failure
            } catch (failure: Exception) {
                temporary.delete()
                throw failure
            }
        }
        throw lastFailure ?: error("Asset not found: $path")
    }

    fun pendingApprovals(sessionId: String): List<PendingApproval> =
        get(pathUrl("chat", "sessions", sessionId, "approvals"), PendingApprovalList.serializer()).items

    /** Interactive questions the desktop's agent is currently waiting on. */
    fun pendingQuestions(sessionId: String): List<PendingQuestion> =
        get(pathUrl("chat", "sessions", sessionId, "questions"), PendingQuestionList.serializer()).items

    /** Submit one complete answer batch for a pending question call. */
    fun answerQuestion(sessionId: String, questionId: String, answer: UserQuestionAnswerBatch) {
        postUnit(pathUrl("chat", "sessions", sessionId, "questions", questionId, "answer"), answer, UserQuestionAnswerBatch.serializer())
    }

    fun decideApproval(sessionId: String, approvalId: String, allowOnce: Boolean) {
        // Approval may sit idle for minutes. Use a fresh tunnel, retaining the paired TLS,
        // proxy and origin checks, and never replay a decision after an ambiguous failure.
        val pool = okhttp3.ConnectionPool(0, 1, java.util.concurrent.TimeUnit.SECONDS)
        val transport = http.newBuilder().connectionPool(pool).retryOnConnectionFailure(false).build()
        try {
            val body = json.encodeToString(ApprovalDecision.serializer(),
                ApprovalDecision(if (allowOnce) "allowed-once" else "rejected")).toRequestBody(JSON_MEDIA)
            execute(
                Request.Builder().url(pathUrl("chat", "sessions", sessionId, "approvals", approvalId, "decision")).post(body),
                transport = transport,
                allowUnauthorizedRetry = false,
            ).use(::ensureSuccess)
        } finally { pool.evictAll() }
    }

    fun sessionCommands(sessionId: String): List<CommandDescriptor> =
        get(pathUrl("chat", "sessions", sessionId, "commands"), CommandDescriptorList.serializer()).items

    fun executeCommand(sessionId: String, line: String): CommandExecution = post(
        pathUrl("chat", "sessions", sessionId, "commands"),
        CommandRequest(line),
        CommandRequest.serializer(),
        CommandExecutionEnvelope.serializer(),
    ).execution

    fun sendMessage(sessionId: String, text: String, steer: Boolean) {
        postJsonElement(
            pathUrl("chat", "sessions", sessionId, "messages"),
            SendMessageRequest(text, if (steer) "steer" else "queue", TimeZone.getDefault().id, UUID.randomUUID().toString()),
            SendMessageRequest.serializer(),
        )
    }

    fun cancel(sessionId: String) {
        execute(Request.Builder().url(pathUrl("chat", "runs", sessionId, "cancel")).post(EMPTY_BODY)).use(::ensureSuccess)
    }

    fun events(listener: (WorkspaceEvent) -> Unit, connection: (Boolean) -> Unit): Closeable {
        val request = { authenticated(Request.Builder().url(eventsUrl())).build() }
        return ReconnectingEvents(
            http = http,
            request = request,
            json = json,
            listener = listener,
            connection = connection,
            expired = { mobile?.invalidateSession() },
            onOpenFailed = { runCatching { mobile?.ensureRelayHealthy(forceRestart = true) } },
        ).apply { start() }
    }

    internal fun eventsUrl(): HttpUrl = base.newBuilder().addPathSegment("events").build()

    private fun <T> get(relative: String, serializer: KSerializer<T>, authenticated: Boolean = true): T =
        get(resolve(relative), serializer, authenticated)

    private fun <T> get(url: HttpUrl, serializer: KSerializer<T>, authenticated: Boolean = true): T =
        executeJson(Request.Builder().url(url).get(), serializer, authenticated)

    private fun <B, T> post(
        relative: String,
        body: B,
        bodySerializer: KSerializer<B>,
        responseSerializer: KSerializer<T>,
        authenticated: Boolean = true,
    ): T {
        val requestBody = json.encodeToString(bodySerializer, body).toRequestBody(JSON_MEDIA)
        return executeJson(Request.Builder().url(resolve(relative)).post(requestBody), responseSerializer, authenticated)
    }

    private fun <B, T> post(
        url: HttpUrl,
        body: B,
        bodySerializer: KSerializer<B>,
        responseSerializer: KSerializer<T>,
    ): T {
        val requestBody = json.encodeToString(bodySerializer, body).toRequestBody(JSON_MEDIA)
        return executeJson(Request.Builder().url(url).post(requestBody), responseSerializer)
    }

    private fun <B, T> put(
        url: HttpUrl,
        body: B,
        bodySerializer: KSerializer<B>,
        responseSerializer: KSerializer<T>,
    ): T {
        val requestBody = json.encodeToString(bodySerializer, body).toRequestBody(JSON_MEDIA)
        return executeJson(Request.Builder().url(url).put(requestBody), responseSerializer)
    }

    private fun <B, T> patch(
        url: HttpUrl,
        body: B,
        bodySerializer: KSerializer<B>,
        responseSerializer: KSerializer<T>,
    ): T {
        val requestBody = json.encodeToString(bodySerializer, body).toRequestBody(JSON_MEDIA)
        return executeJson(Request.Builder().url(url).patch(requestBody), responseSerializer)
    }

    private fun <B> postJsonElement(url: HttpUrl, body: B, serializer: KSerializer<B>): JsonElement {
        val requestBody = json.encodeToString(serializer, body).toRequestBody(JSON_MEDIA)
        return executeJson(Request.Builder().url(url).post(requestBody), JsonElement.serializer())
    }

    private fun <B> postUnit(url: HttpUrl, body: B, serializer: KSerializer<B>) {
        val requestBody = json.encodeToString(serializer, body).toRequestBody(JSON_MEDIA)
        execute(Request.Builder().url(url).post(requestBody)).use(::ensureSuccess)
    }

    private fun <B> patchUnit(url: HttpUrl, body: B, serializer: KSerializer<B>) {
        val requestBody = json.encodeToString(serializer, body).toRequestBody(JSON_MEDIA)
        execute(Request.Builder().url(url).patch(requestBody)).use(::ensureSuccess)
    }

    private fun <T> executeJson(
        builder: Request.Builder,
        serializer: KSerializer<T>,
        authenticated: Boolean = true,
    ): T {
        val readable = builder.build().method in setOf("GET", "HEAD")
        for (attempt in 0..2) {
            try {
                execute(builder, authenticated).use { response ->
                    ensureSuccess(response)
                    return json.decodeFromString(serializer, response.body?.string() ?: "{}")
                }
            } catch (failure: java.io.IOException) {
                if (!readable || attempt == 2) throw failure
                Thread.sleep(150L * (attempt + 1))
            }
        }
        error("Unreachable")
    }

    private fun execute(
        builder: Request.Builder,
        authenticated: Boolean = true,
        transport: OkHttpClient = http,
        allowUnauthorizedRetry: Boolean = true,
    ): Response {
        builder.header("Accept-Language", language())
        val first = transport.newCall(if (authenticated) authenticated(builder).build() else builder.build()).execute()
        // Gateway HTTP 401 rejected the expired cookie BEFORE reaching the business handler,
        // so retrying once with a freshly renewed cookie is safe for GET/POST/PUT/PATCH/DELETE.
        if (authenticated && allowUnauthorizedRetry && mobile != null && first.code == 401) {
            first.close()
            mobile.invalidateSession()
            return transport.newCall(authenticated(builder).build()).execute()
        }
        return first
    }

    private fun authenticated(builder: Request.Builder): Request.Builder =
        mobile?.authenticate(builder) ?: builder.header("Accept", "application/json").header("Authorization", "Bearer ${requireNotNull(token)}")

    private fun ensureSuccess(response: Response) {
        if (response.isSuccessful) return
        if (mobile != null && response.code == 401) mobile.invalidateSession()
        val raw = response.peekBody(16_384).string()
        val error = runCatching { json.decodeFromString(ErrorEnvelope.serializer(), raw).error }.getOrNull()
        val gatewayCode = runCatching {
            (json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject)
                ?.get("error")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        }.getOrNull()
        throw DshApiException(response.code, error?.code ?: gatewayCode ?: "HTTP_ERROR",
            error?.message ?: if (mobile != null) "Mobile request failed (HTTP ${response.code}). / 移动访问请求失败，请重试。" else "HTTP ${response.code}")
    }

    private fun resolve(relative: String): HttpUrl = base.resolve(relative)
        ?: throw IllegalArgumentException("Invalid API path: $relative")

    private fun pathUrl(vararg segments: String): HttpUrl = base.newBuilder().apply {
        segments.forEach(::addPathSegment)
    }.build()

    companion object {
        /** Hard cap for one history page: keeps the 256 MB phone heap from OOM-ing on decode. */
        private const val MAX_HISTORY_RESPONSE_BYTES = 4L * 1024 * 1024
        private val JSON_MEDIA = "application/json".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(OCTET_STREAM)
        private val defaultHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        fun normalizeEndpoint(value: String): String {
            val input = value.trim().trimEnd('/')
            require(input.startsWith("http://") || input.startsWith("https://")) {
                "Endpoint must start with http:// or https://"
            }
            val url = input.toHttpUrl()
            return if (url.encodedPath.trimEnd('/').endsWith("/api/v1")) input else "$input/api/v1"
        }
    }
}

private class ReconnectingEvents(
    private val http: OkHttpClient,
    private val request: () -> Request,
    private val json: Json,
    private val listener: (WorkspaceEvent) -> Unit,
    private val connection: (Boolean) -> Unit,
    private val expired: () -> Unit,
    private val onOpenFailed: () -> Unit = {},
) : Closeable {
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "dsh-events").apply { isDaemon = true }
    }
    @Volatile private var closed = false
    @Volatile private var socket: WebSocket? = null
    private val backoff = EventReconnectBackoff()

    fun start() { executor.execute(::connect) }

    private fun connect() {
        if (closed) return
        val terminal = AtomicBoolean(false)
        val opened = AtomicBoolean(false)
        val next = try { request() } catch (_: Exception) {
            reconnectOnce(terminal, openFailed = true)
            return
        }
        if (closed) return
        socket = http.newWebSocket(next, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed || terminal.get()) { webSocket.cancel(); return }
                opened.set(true)
                backoff.opened()
                connection(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed || terminal.get()) return
                runCatching { json.decodeFromString(WorkspaceEvent.serializer(), text) }.onSuccess(listener)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (closed || terminal.get()) return
                if (code == 4001) expired()
                webSocket.close(code, null)
                reconnectOnce(terminal, openFailed = !opened.get())
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = reconnectOnce(terminal, openFailed = !opened.get())
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (closed || terminal.get()) return
                if (response?.code == 401) expired()
                reconnectOnce(terminal, openFailed = !opened.get())
            }
        }).also { if (closed) it.cancel() }
    }

    private fun reconnectOnce(terminal: AtomicBoolean, openFailed: Boolean = false) {
        if (!terminal.compareAndSet(false, true)) return
        if (closed) return
        connection(false)
        if (closed) return
        val delay = backoff.nextDelaySeconds()
        try {
            executor.schedule({
                if (closed) return@schedule
                if (openFailed) runCatching { onOpenFailed() }
                connect()
            }, delay, TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // close() may shut down the executor between the ownership check and scheduling.
        }
    }

    override fun close() {
        closed = true
        connection(false)
        socket?.cancel()
        socket = null
        executor.shutdownNow()
    }
}

/** A successful upgrade alone does not mean the desktop event subscriptions are healthy. */
internal class EventReconnectBackoff(
    private val clockNanos: () -> Long = System::nanoTime,
) {
    private var retries = 0
    private var openedAt: Long? = null

    @Synchronized
    fun opened() { openedAt = clockNanos() }

    @Synchronized
    fun nextDelaySeconds(): Long {
        val started = openedAt
        if (started != null && clockNanos() - started >= TimeUnit.SECONDS.toNanos(30)) retries = 0
        openedAt = null
        val delay = (1L shl retries.coerceAtMost(5)).coerceAtMost(30L)
        retries = (retries + 1).coerceAtMost(5)
        return delay
    }
}

@Serializable private data class RootList(val items: List<RootView>)
@Serializable private data class TrashList(val items: List<TrashEntry>)
@Serializable private data class SessionList(val items: List<ChatSession>)
@Serializable private data class PendingApprovalList(val items: List<PendingApproval>)
@Serializable private data class ApprovalDecision(val outcome: String)
@Serializable private data class CommandDescriptorList(val items: List<CommandDescriptor>)
@Serializable private data class CommandRequest(val line: String)
@Serializable private data class CommandExecutionEnvelope(val execution: CommandExecution)
@Serializable private data class ChatWorkspaceList(val items: List<ChatWorkspace>)
@Serializable private data class CreatedWorkspaceEnvelope(val workspace: ChatWorkspace)
@Serializable private data class RenameRequest(val title: String)
@Serializable private data class ForkSessionRequest(val atSeq: Int? = null)
@Serializable private data class EditLatestRequest(val seq: Int, val text: String, val clientTimeZone: String, val clientRequestId: String)
@Serializable private data class ForkedSessionEnvelope(val sessionId: String)
@Serializable private data class AgentPresetList(val items: List<AgentPreset>)
@Serializable private data class AgentPresetSelection(val agentPreset: String)
@Serializable private data class SelectedAgentPresetEnvelope(val agentPreset: String)
@Serializable private data class SelectedModelEnvelope(val selected: ModelSelection)
@Serializable private data class DiscoveredModelsEnvelope(val models: List<ProviderModel>)
@Serializable private data class DiscoverModelsRequest(
    val baseURL: String? = null,
    val api: String? = null,
    val apiKey: String? = null,
)
@Serializable private data class PairingRequest(val code: String, val deviceName: String)
@Serializable private data class CreateEntryRequest(val path: String, val kind: String)
@Serializable private data class MoveEntryRequest(val path: String, val destinationPath: String)
@Serializable private data class CreateWorkspaceRequest(val rootId: String, val path: String)
@Serializable private data class CreateSessionRequest(
    val workspaceId: String,
    val agentPreset: String? = null,
    val clientRequestId: String,
)
@Serializable private data class CreatedSessionEnvelope(val session: CreatedSession)
@Serializable private data class SendMessageRequest(
    val text: String,
    val mode: String,
    val clientTimeZone: String,
    val clientRequestId: String,
)
@Serializable private data class ErrorEnvelope(val error: ApiErrorBody)
@Serializable private data class ApiErrorBody(val code: String, val message: String, val requestId: String? = null)
