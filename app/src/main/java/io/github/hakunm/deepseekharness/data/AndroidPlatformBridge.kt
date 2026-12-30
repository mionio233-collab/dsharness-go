package io.github.hakunm.deepseekharness.data

import android.content.Context
import android.os.Build
import io.github.hakunm.deepseekharness.shared.platform.PlatformCapabilities
import io.github.hakunm.deepseekharness.shared.platform.SecureKeyValueVault

/**
 * Android concrete bindings for `:shared-core` cross-platform contracts.
 * iOS will provide Keychain + iOS capability counterparts implementing the same interfaces.
 */
object AndroidPlatformBridge {
    fun capabilities(): PlatformCapabilities {
        val arm64 = Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
        return PlatformCapabilities.android(apiLevel = Build.VERSION.SDK_INT, hasArm64 = arm64)
    }

    fun preferencesVault(context: Context, name: String): SecureKeyValueVault {
        val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
        return object : SecureKeyValueVault {
            override fun getString(key: String): String? = prefs.getString(key, null)
            override fun putString(key: String, value: String?) {
                prefs.edit().apply {
                    if (value == null) remove(key) else putString(key, value)
                }.apply()
            }
            override fun remove(key: String) {
                prefs.edit().remove(key).apply()
            }
        }
    }
}
