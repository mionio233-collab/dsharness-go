package io.github.hakunm.deepseekharness

import androidx.annotation.StringRes

/**
 * 应用的连接模式
 */
enum class ConnectionMode(@StringRes val labelRes: Int, @StringRes val descRes: Int) {
    /** 离线模式：使用本地数据，不连接网络 */
    OFFLINE(R.string.mode_offline, R.string.mode_offline_desc),
    
    /** 本地API模式：使用自己的API Key直接请求AI服务 */
    LOCAL_API(R.string.mode_api, R.string.mode_api_desc),
    
    /** 联机模式：连接到DSH服务器 */
    ONLINE(R.string.mode_online, R.string.mode_online_desc);
    
    companion object {
        fun derive(serverConnected: Boolean, hasUsableApi: Boolean): ConnectionMode = when {
            serverConnected -> ONLINE
            hasUsableApi -> LOCAL_API
            else -> OFFLINE
        }
    }
}
