package io.github.hakunm.deepseekharness.data

import io.github.hakunm.deepseekharness.local.LocalModel
import io.github.hakunm.deepseekharness.local.LocalModelStore

/**
 * 统一模型提供者：合并本地模型和 API 模型，呈现为单一的 [SessionModels]。
 *
 * 本地模型显示在单独的 "本地模型" 分栏，可与 API 模型混合使用。
 */
object UnifiedModelsProvider {

    /**
     * 将 API 的 [SessionModels] 与本地模型合并。
     *
     * @param apiModels API 返回的原始模型列表
     * @param localModels 本地 GGUF 模型列表
     * @return 增强后的 [SessionModels]，包含本地分栏（即使为空）
     */
    fun mergeWithLocal(
        apiModels: SessionModels,
        localModels: List<LocalModel>,
    ): SessionModels {
        // 总是添加本地模型分组，即使为空
        val localGroup = ModelProviderGroup(
            id = "local",
            name = "本地",
            models = localModels.map { model ->
                ModelView(
                    id = model.id,
                    name = model.name,
                    description = "离线推理 · ${model.contextSize}ctx",
                    contextWindow = model.contextSize.toLong(),
                    maxTokens = model.contextSize.toLong(),
                    reasoning = null,
                )
            },
        )

        return apiModels.copy(
            groups = apiModels.groups + localGroup,
        )
    }

    /**
     * 构建完整的模型选择 UI 数据，包含本地和 API 模型。
     * 在 ViewModel 中每次刷新时调用。
     */
    fun buildSessionModels(
        apiModels: SessionModels,
        localModelStore: LocalModelStore,
    ): SessionModels {
        return try {
            val localModels = localModelStore.list()
            android.util.Log.d("UnifiedModelsProvider", "Loaded ${localModels.size} local models: ${localModels.map { it.name }}")
            mergeWithLocal(apiModels, localModels)
        } catch (e: Exception) {
            // 本地模型加载失败，返回仅包含 API 模型
            android.util.Log.e("UnifiedModelsProvider", "Error loading local models", e)
            apiModels
        }
    }
}
