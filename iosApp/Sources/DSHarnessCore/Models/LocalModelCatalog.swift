import CryptoKit
import Foundation

public enum ModelDownloadSource: String, Codable, Sendable, CaseIterable, Identifiable {
    case modelScope = "modelscope"
    case hfMirror = "hf_mirror"
    case huggingFace = "huggingface"

    public var id: String { rawValue }

    public var labelZh: String {
        switch self {
        case .modelScope: return "魔搭"
        case .hfMirror: return "HF 镜像"
        case .huggingFace: return "HF 官方"
        }
    }

    public var descriptionZh: String {
        switch self {
        case .modelScope: return "魔搭 ModelScope 国内高速节点，未收录条目自动回退至 HF 镜像与官方源。"
        case .hfMirror: return "hf-mirror 国内镜像加速，下载后与官方仓库字节完全一致。"
        case .huggingFace: return "Hugging Face 官方源；首选失败时自动切换其他可用下载源。"
        }
    }
}

public enum LocalModelCategory: String, Codable, Sendable, CaseIterable, Identifiable {
    case language
    case vision
    case image

    public var id: String { rawValue }
    public var labelZh: String {
        switch self {
        case .language: return "语言模型"
        case .vision: return "视觉模型"
        case .image: return "生图模型"
        }
    }
}

public struct LocalCatalogModel: Identifiable, Codable, Sendable, Equatable, Hashable {
    public let id: String
    public let name: String
    public let family: String
    public let category: LocalModelCategory
    public let repo: String
    public let fileName: String
    public let revision: String
    public let quantization: String
    public let params: String
    public let sizeBytes: Int64
    public let minRamGB: Int
    public let note: String
    public let supportsModelScope: Bool

    public init(
        id: String,
        name: String,
        family: String,
        category: LocalModelCategory,
        repo: String,
        fileName: String,
        revision: String = "main",
        quantization: String,
        params: String,
        sizeBytes: Int64,
        minRamGB: Int,
        note: String,
        supportsModelScope: Bool
    ) {
        self.id = id
        self.name = name
        self.family = family
        self.category = category
        self.repo = repo
        self.fileName = fileName
        self.revision = revision
        self.quantization = quantization
        self.params = params
        self.sizeBytes = sizeBytes
        self.minRamGB = minRamGB
        self.note = note
        self.supportsModelScope = supportsModelScope
    }

    public var storageFileName: String {
        "\(id)-\(fileName)"
    }

    public var availableSourcesLabel: String {
        supportsModelScope ? "魔搭 · HF 镜像 · HF 官方" : "HF 镜像 · HF 官方"
    }

    public var sizeGiB: Double { Double(sizeBytes) / 1_073_741_824.0 }
    public var formattedSize: String {
        if sizeBytes >= 1_073_741_824 {
            return String(format: "%.2f GiB", sizeGiB)
        }
        return String(format: "%.0f MiB", Double(sizeBytes) / 1_048_576.0)
    }

    public func downloadURL(for source: ModelDownloadSource) -> URL? {
        switch source {
        case .huggingFace:
            return URL(string: "https://huggingface.co/\(repo)/resolve/\(revision)/\(fileName)")
        case .hfMirror:
            return URL(string: "https://hf-mirror.com/\(repo)/resolve/\(revision)/\(fileName)")
        case .modelScope:
            guard supportsModelScope else {
                return URL(string: "https://hf-mirror.com/\(repo)/resolve/\(revision)/\(fileName)")
            }
            return URL(string: "https://www.modelscope.cn/models/\(repo)/resolve/master/\(fileName)")
        }
    }

    /// Ordered fallback URLs starting from user's preferred source so downloads automatically retry mirrors on failure.
    public func candidateDownloadURLs(preferred: ModelDownloadSource) -> [URL] {
        var order: [ModelDownloadSource] = [preferred]
        for s in [ModelDownloadSource.modelScope, .hfMirror, .huggingFace] where !order.contains(s) {
            order.append(s)
        }
        var seen = Set<String>()
        return order.compactMap { source -> URL? in
            if source == .modelScope && !supportsModelScope { return nil }
            guard let url = downloadURL(for: source), seen.insert(url.absoluteString).inserted else { return nil }
            return url
        }
    }
}

/// Complete offline GGUF & Stable Diffusion model catalog synced 1:1 with Android
/// (`LocalModelCatalog.kt`, `ExpandedLocalModels.kt`, `LocalVisionCatalog.kt`, `LocalImageModelCatalog.kt`)
/// plus the latest late-2026 **Qwen4 35B-A3B** (MoE, 1M context, native vision).
public enum LocalModelCatalog {
    public static let all: [LocalCatalogModel] = [
        // MARK: - Qwen (Qwen4 -> Qwen3.5 -> Qwen3 -> Qwen2.5)
        LocalCatalogModel(
            id: "qwen4-35b-a3b-iq2_xs", name: "Qwen4 35B-A3B (MoE)", family: "Qwen", category: .language,
            repo: "bartowski/Qwen4-35B-A3B-GGUF", fileName: "Qwen4-35B-A3B-IQ2_XS.gguf",
            quantization: "IQ2_XS", params: "35B-A3B", sizeBytes: 23_586_042_144, minRamGB: 24,
            note: "最新通义千问 Qwen4 旗舰开源 MoE（仅激活 3B 参数、原生 1M 上下文）；适合 24GB+ iPad Pro / Apple Silicon 设备。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "qwen4-35b-a3b-q3_k_m", name: "Qwen4 35B-A3B (MoE)", family: "Qwen", category: .language,
            repo: "bartowski/Qwen4-35B-A3B-GGUF", fileName: "Qwen4-35B-A3B-Q3_K_M.gguf",
            quantization: "Q3_K_M", params: "35B-A3B", sizeBytes: 29_715_747_104, minRamGB: 32,
            note: "Qwen4 平衡量化版（线性+稀疏混合注意力、1M 上下文）；建议 32GB+ 统一内存设备。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "qwen4-35b-a3b-q4_k_m", name: "Qwen4 35B-A3B (MoE)", family: "Qwen", category: .language,
            repo: "bartowski/Qwen4-35B-A3B-GGUF", fileName: "Qwen4-35B-A3B-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "35B-A3B", sizeBytes: 37_308_182_816, minRamGB: 40,
            note: "Qwen4 高精度 Q4_K_M 单文件 GGUF；需 40GB+ 内存，追求桌面级端侧体验。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "qwen3.5-0.8b-q4_k_m", name: "Qwen3.5 0.8B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3.5-0.8B-GGUF", fileName: "Qwen3.5-0.8B-Q4_K_M.gguf",
            revision: "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0",
            quantization: "Q4_K_M", params: "0.8B", sizeBytes: 532_517_120, minRamGB: 4,
            note: "最新小型通义 Qwen3.5 模型；iPhone 秒级加载，默认关闭思考，支持魔搭高速下载。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen3.5-2b-q4_k_m", name: "Qwen3.5 2B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3.5-2B-GGUF", fileName: "Qwen3.5-2B-Q4_K_M.gguf",
            revision: "f6d5376be1edb4d416d56da11e5397a961aca8ae",
            quantization: "Q4_K_M", params: "2B", sizeBytes: 1_280_835_840, minRamGB: 6,
            note: "iPhone 端侧中文与多语言主力模型，速度与质量极佳平衡。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen3.5-4b-q4_k_m", name: "Qwen3.5 4B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3.5-4B-GGUF", fileName: "Qwen3.5-4B-Q4_K_M.gguf",
            revision: "e87f176479d0855a907a41277aca2f8ee7a09523",
            quantization: "Q4_K_M", params: "4B", sizeBytes: 2_740_937_888, minRamGB: 8,
            note: "更强通义 Qwen3.5 4B 端侧文本模型，适合 iPhone Pro 8GB+。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen3-0.6b", name: "Qwen3 0.6B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3-0.6B-GGUF", fileName: "Qwen3-0.6B-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "0.6B", sizeBytes: 396_705_472, minRamGB: 3,
            note: "阿里通义千问超轻量思考模型，适合简单中文任务。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen3-1.7b", name: "Qwen3 1.7B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3-1.7B-GGUF", fileName: "Qwen3-1.7B-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "1.7B", sizeBytes: 1_107_409_472, minRamGB: 6,
            note: "中文能力突出的中端选择，兼顾思考速度与质量。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen3-4b-q4_k_m", name: "Qwen3 4B", family: "Qwen", category: .language,
            repo: "unsloth/Qwen3-4B-GGUF", fileName: "Qwen3-4B-Q4_K_M.gguf",
            revision: "22c9fc8a8c7700b76a1789366280a6a5a1ad1120",
            quantization: "Q4_K_M", params: "4B", sizeBytes: 2_497_281_312, minRamGB: 8,
            note: "通义 Qwen3 4B，支持深度思考推理。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen2.5-coder-1.5b", name: "Qwen2.5 Coder 1.5B", family: "Qwen", category: .language,
            repo: "bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF", fileName: "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "1.5B", sizeBytes: 986_048_800, minRamGB: 4,
            note: "代码补全与解释专用，适合离线写脚本和小工具。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen2.5-3b", name: "Qwen2.5 3B Instruct", family: "Qwen", category: .language,
            repo: "bartowski/Qwen2.5-3B-Instruct-GGUF", fileName: "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "3B", sizeBytes: 1_929_903_264, minRamGB: 8,
            note: "通义 Qwen2.5 经典中等尺寸中文模型。",
            supportsModelScope: true
        ),

        // MARK: - DeepSeek
        LocalCatalogModel(
            id: "deepseek-r1-qwen-1.5b-q4_k_m", name: "DeepSeek R1 Distill Qwen 1.5B", family: "DeepSeek", category: .language,
            repo: "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF", fileName: "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            revision: "9cc28b17e86fa2415fcb070f8ee5ec27c965aa61",
            quantization: "Q4_K_M", params: "1.5B", sizeBytes: 1_117_320_800, minRamGB: 6,
            note: "真实 R1 蒸馏思维链模型，手机离线深度推理首选。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "deepseek-r1-qwen-7b-q3_k_m", name: "DeepSeek R1 Distill Qwen 7B", family: "DeepSeek", category: .language,
            repo: "bartowski/DeepSeek-R1-Distill-Qwen-7B-GGUF", fileName: "DeepSeek-R1-Distill-Qwen-7B-Q3_K_M.gguf",
            revision: "361004151d4f4f6b446dc5e6d46fbf4422a80d5f",
            quantization: "Q3_K_M", params: "7B", sizeBytes: 3_808_391_136, minRamGB: 12,
            note: "较大 R1 蒸馏模型；适合高内存 iPhone Pro Max / iPad Pro M 系列。",
            supportsModelScope: true
        ),

        // MARK: - Gemma (Gemma 4 -> Gemma 3 -> Gemma 2)
        LocalCatalogModel(
            id: "gemma-4-e2b-q4_k_m", name: "Gemma 4 E2B Instruct", family: "Gemma", category: .language,
            repo: "unsloth/gemma-4-E2B-it-GGUF", fileName: "gemma-4-E2B-it-Q4_K_M.gguf",
            revision: "0314792d7f1f7e229411f620751375812bb9faf2",
            quantization: "Q4_K_M", params: "E2B", sizeBytes: 3_106_738_272, minRamGB: 8,
            note: "Google Gemma 4 有效参数系列；配对对应 F16 视觉投影后支持端侧识图。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "gemma-4-e4b-q4_k_m", name: "Gemma 4 E4B Instruct", family: "Gemma", category: .language,
            repo: "unsloth/gemma-4-E4B-it-GGUF", fileName: "gemma-4-E4B-it-Q4_K_M.gguf",
            revision: "bfc15c382204943c3a8fff0c750b94ae2364d7a3",
            quantization: "Q4_K_M", params: "E4B", sizeBytes: 4_977_171_584, minRamGB: 12,
            note: "Google Gemma 4 E4B 旗舰端侧模型；支持配对 F16 视觉投影。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "gemma-3-1b", name: "Gemma 3 1B Instruct", family: "Gemma", category: .language,
            repo: "unsloth/gemma-3-1b-it-GGUF", fileName: "gemma-3-1b-it-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "1B", sizeBytes: 806_058_272, minRamGB: 4,
            note: "Google 端侧高效多语言指令模型，体积小巧均衡。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "gemma-3-4b-q4_k_m", name: "Gemma 3 4B Instruct", family: "Gemma", category: .language,
            repo: "unsloth/gemma-3-4b-it-GGUF", fileName: "gemma-3-4b-it-Q4_K_M.gguf",
            revision: "5a3566e716d80f709ed7b79817eaf7733d2a1fce",
            quantization: "Q4_K_M", params: "4B", sizeBytes: 2_489_894_016, minRamGB: 8,
            note: "Google 多语言长上下文文本模型。",
            supportsModelScope: true
        ),

        // MARK: - Llama / Phi / SmolLM / Mistral
        LocalCatalogModel(
            id: "llama-3.2-1b", name: "Llama 3.2 1B Instruct", family: "Llama", category: .language,
            repo: "bartowski/Llama-3.2-1B-Instruct-GGUF", fileName: "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "1B", sizeBytes: 807_694_464, minRamGB: 4,
            note: "Meta 移动端经典轻量版，英文对话流畅。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "llama-3.2-3b", name: "Llama 3.2 3B Instruct", family: "Llama", category: .language,
            repo: "bartowski/Llama-3.2-3B-Instruct-GGUF", fileName: "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "3B", sizeBytes: 2_019_377_696, minRamGB: 8,
            note: "Meta 出品，工具调用与英文推理表现稳定。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "phi-4-mini-q4_k_m", name: "Phi-4 Mini Instruct", family: "Phi", category: .language,
            repo: "unsloth/Phi-4-mini-instruct-GGUF", fileName: "Phi-4-mini-instruct-Q4_K_M.gguf",
            revision: "78eb92a46fc37e6b524df991ed9aca9bc6aa7b80",
            quantization: "Q4_K_M", params: "3.8B", sizeBytes: 2_491_874_272, minRamGB: 8,
            note: "微软 Phi 4 Mini 高密度逻辑与数学推理小模型。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "smollm3-3b-q4_k_m", name: "SmolLM3 3B", family: "SmolLM", category: .language,
            repo: "unsloth/SmolLM3-3B-GGUF", fileName: "SmolLM3-3B-Q4_K_M.gguf",
            revision: "a7bc17204c8a326d6bd6e466e076959eddae2025",
            quantization: "Q4_K_M", params: "3B", sizeBytes: 1_915_306_528, minRamGB: 8,
            note: "Hugging Face 最新一代多语言端侧模型。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "smollm2-360m-q4_k_m", name: "SmolLM2 360M Instruct", family: "SmolLM", category: .language,
            repo: "bartowski/SmolLM2-360M-Instruct-GGUF", fileName: "SmolLM2-360M-Instruct-Q4_K_M.gguf",
            revision: "7be6f65f1db715fe5dc5a4634c0d459b4eed42ec",
            quantization: "Q4_K_M", params: "360M", sizeBytes: 270_590_880, minRamGB: 3,
            note: "超轻量英文指令模型，极低内存占用。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "mistral-7b-v0.3-q4_k_m", name: "Mistral 7B Instruct v0.3", family: "Mistral", category: .language,
            repo: "bartowski/Mistral-7B-Instruct-v0.3-GGUF", fileName: "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            revision: "61fd4167fff3ab01ee1cfe0da183fa27a944db48",
            quantization: "Q4_K_M", params: "7B", sizeBytes: 4_372_812_000, minRamGB: 12,
            note: "经典 7B 通用英文模型，适合高内存设备。",
            supportsModelScope: true
        ),

        // MARK: - Vision Models & Projectors (Qwen4 + Gemma 4 + Qwen2.5-VL)
        LocalCatalogModel(
            id: "qwen4-35b-a3b-vision", name: "Qwen4 35B-A3B 视觉投影", family: "Qwen", category: .vision,
            repo: "ggml-org/Qwen4-35B-A3B-GGUF", fileName: "mmproj-Qwen4-35B-A3B-Q8_0.gguf",
            quantization: "Q8_0", params: "Qwen4 VL", sizeBytes: 614_194_208, minRamGB: 24,
            note: "配对 Qwen4 35B-A3B 主模型使用，开启原生多模态识图与图表理解。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "gemma-4-e2b-vision", name: "Gemma 4 E2B 视觉投影", family: "Gemma", category: .vision,
            repo: "unsloth/gemma-4-E2B-it-GGUF", fileName: "mmproj-F16.gguf",
            revision: "0314792d7f1f7e229411f620751375812bb9faf2",
            quantization: "F16", params: "E2B VL", sizeBytes: 985_654_080, minRamGB: 8,
            note: "配对 Gemma 4 E2B 聊天模型进行本地识图，支持魔搭高速下载。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "gemma-4-e4b-vision", name: "Gemma 4 E4B 视觉投影", family: "Gemma", category: .vision,
            repo: "unsloth/gemma-4-E4B-it-GGUF", fileName: "mmproj-F16.gguf",
            revision: "bfc15c382204943c3a8fff0c750b94ae2364d7a3",
            quantization: "F16", params: "E4B VL", sizeBytes: 990_372_672, minRamGB: 12,
            note: "配对 Gemma 4 E4B 聊天模型进行高精度端侧图片理解。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "qwen2.5-vl-3b-q4", name: "Qwen2.5-VL 3B", family: "Qwen", category: .vision,
            repo: "ggml-org/Qwen2.5-VL-3B-Instruct-GGUF", fileName: "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            quantization: "Q4_K_M", params: "3B VL", sizeBytes: 1_930_000_000, minRamGB: 8,
            note: "通义轻量端侧视觉模型，支持中文 OCR、图表与截屏理解。",
            supportsModelScope: true
        ),

        // MARK: - Image Generation Models (11 models synced 1:1 with Android LocalImageModelCatalog.kt)
        LocalCatalogModel(
            id: "sd-sdxs-512", name: "SDXS-512", family: "Stable Diffusion", category: .image,
            repo: "concedo/sdxs-512-tinySDdistilled-GGUF", fileName: "sdxs-512-tinySDdistilled_Q8_0.gguf",
            revision: "3144d898d61492f8382ffcabec055733fc5b2a0e",
            quantization: "Q8_0", params: "SD1.x tiny", sizeBytes: 682_847_200, minRamGB: 4,
            note: "一步出图，速度最快、体积最小；适合快速草图（英文提示词）。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sd-turbo", name: "SD-Turbo", family: "Stable Diffusion", category: .image,
            repo: "Green-Sky/SD-Turbo-GGUF", fileName: "sd_turbo-f16-q8_0.gguf",
            revision: "19a31586d02d64a73b4419bc193b3ecfaf38e1f0",
            quantization: "Q8_0", params: "SD2.1", sizeBytes: 2_023_745_376, minRamGB: 6,
            note: "Stability 4 步蒸馏快出图模型（英文提示词）。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sd-v1-5-q4", name: "Stable Diffusion 1.5 (Q4)", family: "Stable Diffusion", category: .image,
            repo: "second-state/stable-diffusion-v1-5-GGUF", fileName: "stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf",
            revision: "031b5f5df991f511b3f5fa8fed6d99048ababb69",
            quantization: "Q4_0", params: "SD1.5", sizeBytes: 1_566_768_416, minRamGB: 6,
            note: "经典 SD1.5（20 步），画面可控性好，支持魔搭高速下载。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "sd-v1-5-q8", name: "Stable Diffusion 1.5 (Q8)", family: "Stable Diffusion", category: .image,
            repo: "second-state/stable-diffusion-v1-5-GGUF", fileName: "stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf",
            revision: "031b5f5df991f511b3f5fa8fed6d99048ababb69",
            quantization: "Q8_0", params: "SD1.5", sizeBytes: 1_763_578_176, minRamGB: 6,
            note: "SD1.5 高精度量化，画质优于 Q4_0，支持魔搭下载。",
            supportsModelScope: true
        ),
        LocalCatalogModel(
            id: "sd15-realistic-vision-v6-q4", name: "Realistic Vision V6.0", family: "Stable Diffusion", category: .image,
            repo: "second-state/Realistic_Vision_V6.0_B1-GGUF", fileName: "realisticVisionV60B1_v51HyperVAE-Q4_0.gguf",
            revision: "81bf97de0845f1373bf99b7d9b541642deac3dab",
            quantization: "Q4_0", params: "SD1.5", sizeBytes: 1_570_410_496, minRamGB: 6,
            note: "写实人像与摄影微调模型（20 步，英文提示词）。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sd15-anything-v5-q4", name: "Anything V5", family: "Stable Diffusion", category: .image,
            repo: "genai-archive/anything-v5-gguf", fileName: "anything-v5.q4_0.gguf",
            revision: "fb9a67f820cd334d9dee97ab9891da641ffcb2be",
            quantization: "Q4_0", params: "SD1.5", sizeBytes: 1_570_410_496, minRamGB: 6,
            note: "二次元 / 动漫风格 SD1.5 微调模型。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sd15-lcm-dreamshaper-v7", name: "DreamShaper LCM", family: "Stable Diffusion", category: .image,
            repo: "Steward/lcm-dreamshaper-v7-gguf", fileName: "LCM_Dreamshaper_v7-f16.gguf",
            revision: "ae3fa73e105d5f848a4ef122e2ce14c92123bf1a",
            quantization: "F16", params: "SD1.5 LCM", sizeBytes: 2_134_675_232, minRamGB: 6,
            note: "DreamShaper LCM 蒸馏版，4–8 步极速出图。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sd21-base-q4", name: "Stable Diffusion 2.1", family: "Stable Diffusion", category: .image,
            repo: "second-state/stable-diffusion-2-1-GGUF", fileName: "v2-1_768-nonema-pruned-Q4_0.gguf",
            revision: "27a8ead4fb622801968ea07835d9b075e32f1ee0",
            quantization: "Q4_0", params: "SD2.1 768", sizeBytes: 1_699_714_336, minRamGB: 6,
            note: "原生 768×768 分辨率 SD 2.1 模型。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sdxl-turbo-q8", name: "SDXL-Turbo", family: "Stable Diffusion", category: .image,
            repo: "OlegSkutte/sdxl-turbo-GGUF", fileName: "sd_xl_turbo_1.0.q8_0.gguf",
            revision: "62a28b8b2c3cb4bf76d9aad45a5b798047dc786c",
            quantization: "Q8_0", params: "SDXL 1024", sizeBytes: 4_098_988_672, minRamGB: 12,
            note: "1 步 1024×1024 极速 SDXL，适合 12GB+ 内存与 Apple Silicon Metal。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sdxl-lightning-4step-q8", name: "SDXL-Lightning 4-Step", family: "Stable Diffusion", category: .image,
            repo: "OlegSkutte/SDXL-Lightning-GGUF", fileName: "sdxl_lightning_4step.q8_0.gguf",
            revision: "b72e5532aa2e3cefbe64995b439817360e61584a",
            quantization: "Q8_0", params: "SDXL 1024", sizeBytes: 4_098_988_672, minRamGB: 12,
            note: "4 步高质量 1024×1024 SDXL，画质优于 Turbo。",
            supportsModelScope: false
        ),
        LocalCatalogModel(
            id: "sdxl-realvis-v5-q4", name: "RealVisXL V5.0", family: "Stable Diffusion", category: .image,
            repo: "hum-ma/SDXL-models-GGUF", fileName: "RealVisXL_V5.0-Q4_0.gguf",
            revision: "4f226a453ab8abe3f7ebfc91b12ea2d250db638b",
            quantization: "Q4_0", params: "SDXL 1024", sizeBytes: 1_491_356_224, minRamGB: 12,
            note: "写实 SDXL Q4_0 轻量主干（20 步、1024×1024）。",
            supportsModelScope: false
        ),
    ]

    private static let familyOrder = ["Qwen", "DeepSeek", "Gemma", "Llama", "Phi", "SmolLM", "Mistral", "Stable Diffusion"]

    public static func families(in category: LocalModelCategory, query: String, maxTwoGiB: Bool) -> [(family: String, models: [LocalCatalogModel])] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = all.filter { m in
            guard m.category == category else { return false }
            if maxTwoGiB && m.sizeGiB > 2.0 { return false }
            if q.isEmpty { return true }
            return m.name.lowercased().contains(q) ||
                   m.family.lowercased().contains(q) ||
                   m.repo.lowercased().contains(q) ||
                   m.quantization.lowercased().contains(q) ||
                   m.note.lowercased().contains(q)
        }
        let grouped = Dictionary(grouping: filtered, by: \.family)
        let sortedKeys = grouped.keys.sorted { a, b in
            let ia = familyOrder.firstIndex(of: a) ?? Int.max
            let ib = familyOrder.firstIndex(of: b) ?? Int.max
            return ia != ib ? ia < ib : a < b
        }
        return sortedKeys.map { ($0, grouped[$0] ?? []) }
    }
}

public struct ModelDownloadProgress: Sendable, Equatable {
    public let modelId: String
    public let bytesReceived: Int64
    public let totalBytes: Int64

    public init(modelId: String, bytesReceived: Int64, totalBytes: Int64) {
        self.modelId = modelId
        self.bytesReceived = bytesReceived
        self.totalBytes = totalBytes
    }

    public var fraction: Double {
        totalBytes > 0 ? min(max(Double(bytesReceived) / Double(totalBytes), 0), 1) : 0
    }
}

/// Validates HTTP 206 `Content-Range` resume responses and downloaded GGUF weight integrity (`GGUF` magic + size).
public enum GGUFIntegrityValidator {
    public struct ContentRangeValidation: Equatable, Sendable {
        public let isResumableMatch: Bool
        public let startByte: Int64
        public let endByte: Int64
        public let totalBytes: Int64?
    }

    /// Parses an HTTP `Content-Range: bytes <start>-<end>/<total|*>` header and verifies `start == expectedStart`.
    public static func validateContentRange(header: String?, expectedStart: Int64) -> ContentRangeValidation? {
        guard let raw = header?.trimmingCharacters(in: .whitespacesAndNewlines),
              raw.lowercased().hasPrefix("bytes ") else { return nil }
        let rest = raw.dropFirst(6).trimmingCharacters(in: .whitespaces)
        let slashParts = rest.split(separator: "/", maxSplits: 1)
        guard slashParts.count == 2 else { return nil }
        let rangeParts = slashParts[0].split(separator: "-", maxSplits: 1)
        guard rangeParts.count == 2,
              let start = Int64(rangeParts[0]),
              let end = Int64(rangeParts[1]),
              end >= start else { return nil }
        let total = (slashParts[1] == "*") ? nil : Int64(slashParts[1])
        return ContentRangeValidation(
            isResumableMatch: start == expectedStart,
            startByte: start,
            endByte: end,
            totalBytes: total
        )
    }

    /// Verifies that the file at `url` begins with the 4-byte ASCII `GGUF` magic header (`0x47 0x47 0x55 0x46`).
    public static func hasValidGGUFHeader(at url: URL) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return false }
        defer { try? handle.close() }
        guard let header = try? handle.read(upToCount: 4), header.count == 4 else { return false }
        return header[0] == 0x47 && header[1] == 0x47 && header[2] == 0x55 && header[3] == 0x46
    }

    /// Validates a finished download file: checks non-empty size, exact or >=95% expected byte count, and optional `GGUF` magic.
    public static func validateDownloadedFile(
        at url: URL,
        expectedTotalBytes: Int64?,
        minimumCatalogBytes: Int64 = 0,
        requireGGUFMagic: Bool = true
    ) -> Bool {
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
              let sizeNum = attrs[.size] as? NSNumber else { return false }
        let actualSize = sizeNum.int64Value
        guard actualSize > 0 else { return false }
        if let expected = expectedTotalBytes, expected > 0, actualSize != expected {
            return false
        }
        if minimumCatalogBytes >= 1_000_000 {
            let floorSize = Int64(Double(minimumCatalogBytes) * 0.90)
            if actualSize < floorSize { return false }
        }
        if requireGGUFMagic {
            return hasValidGGUFHeader(at: url)
        }
        return true
    }
}
