package io.github.hakunm.deepseekharness.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.offlineDataStore: DataStore<Preferences> by preferencesDataStore(name = "offline_data")

/**
 * 离线数据存储，用于持久化离线会话、工作区和历史记录。
 */
class OfflineDataStore(private val context: Context) {
    
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    
    companion object {
        private val KEY_SESSIONS = stringPreferencesKey("offline_sessions")
        private val KEY_WORKSPACES = stringPreferencesKey("offline_workspaces")
        private val KEY_ROOTS = stringPreferencesKey("offline_roots")
        private val KEY_HISTORIES = stringPreferencesKey("offline_histories")
    }
    
    /** Non-null when the most recent decode encountered unreadable/corrupt data; callers must NOT overwrite persisted blobs. */
    @Volatile
    var lastLoadError: String? = null
        private set

    /**
     * 保存离线会话列表（若此前读取发生损坏且传入为空列表，则拒绝静默覆写原数据）。
     */
    suspend fun saveSessions(sessions: List<ChatSession>) {
        if (sessions.isEmpty() && lastLoadError != null) return
        context.offlineDataStore.edit { preferences ->
            preferences[KEY_SESSIONS] = json.encodeToString(sessions)
        }
        lastLoadError = null
    }

    /**
     * 加载离线会话列表
     */
    suspend fun loadSessions(): List<ChatSession> {
        return context.offlineDataStore.data.map { preferences ->
            val sessionsJson = preferences[KEY_SESSIONS] ?: return@map emptyList()
            try {
                json.decodeFromString<List<ChatSession>>(sessionsJson)
            } catch (e: Exception) {
                lastLoadError = "offline_sessions decode failed: ${e.message}"
                emptyList()
            }
        }.first()
    }

    /**
     * 保存离线工作区列表
     */
    suspend fun saveWorkspaces(workspaces: List<ChatWorkspace>) {
        if (workspaces.isEmpty() && lastLoadError != null) return
        context.offlineDataStore.edit { preferences ->
            preferences[KEY_WORKSPACES] = json.encodeToString(workspaces)
        }
    }

    /**
     * 加载离线工作区列表
     */
    suspend fun loadWorkspaces(): List<ChatWorkspace> {
        return context.offlineDataStore.data.map { preferences ->
            val workspacesJson = preferences[KEY_WORKSPACES] ?: return@map emptyList()
            try {
                json.decodeFromString<List<ChatWorkspace>>(workspacesJson)
            } catch (e: Exception) {
                lastLoadError = "offline_workspaces decode failed: ${e.message}"
                emptyList()
            }
        }.first()
    }

    /**
     * 保存离线根目录列表
     */
    suspend fun saveRoots(roots: List<RootView>) {
        if (roots.isEmpty() && lastLoadError != null) return
        context.offlineDataStore.edit { preferences ->
            preferences[KEY_ROOTS] = json.encodeToString(roots)
        }
    }

    /**
     * 加载离线根目录列表
     */
    suspend fun loadRoots(): List<RootView> {
        return context.offlineDataStore.data.map { preferences ->
            val rootsJson = preferences[KEY_ROOTS] ?: return@map emptyList()
            try {
                json.decodeFromString<List<RootView>>(rootsJson)
            } catch (e: Exception) {
                lastLoadError = "offline_roots decode failed: ${e.message}"
                emptyList()
            }
        }.first()
    }

    /**
     * 保存会话历史记录映射（sessionId -> ChatHistory）
     */
    suspend fun saveHistories(histories: Map<String, ChatHistory>) {
        if (histories.isEmpty() && lastLoadError != null) return
        context.offlineDataStore.edit { preferences ->
            preferences[KEY_HISTORIES] = json.encodeToString(histories)
        }
    }

    /**
     * 加载会话历史记录映射
     */
    suspend fun loadHistories(): Map<String, ChatHistory> {
        return context.offlineDataStore.data.map { preferences ->
            val historiesJson = preferences[KEY_HISTORIES] ?: return@map emptyMap()
            try {
                json.decodeFromString<Map<String, ChatHistory>>(historiesJson)
            } catch (e: Exception) {
                lastLoadError = "offline_histories decode failed: ${e.message}"
                emptyMap()
            }
        }.first()
    }
    
    /**
     * 清除所有离线数据
     */
    suspend fun clearAll() {
        context.offlineDataStore.edit { preferences ->
            preferences.clear()
        }
    }
}
