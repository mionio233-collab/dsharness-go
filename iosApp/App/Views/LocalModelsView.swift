import DSHarnessCore
import SwiftUI
import UniformTypeIdentifiers

/// Local Offline Models screen aligned with Android `LocalModelScreen.kt` + honest iOS Jetsam memory protection:
/// - Storage & Cache management sheet (shows `.gguf` size, `.part` cache size, free space & 1-tap cleanup)
/// - Honest status notice about iOS Metal inference engine roadmap + `os_proc_available_memory()` Jetsam warnings
/// - Custom imported GGUF section, pause/resume HTTP Range downloads with automatic mirror fallback, repo & source badges!
struct LocalModelsView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var selectedCategory: LocalModelCategory = .language
    @State private var searchQuery = ""
    @State private var onlyUnderTwoGiB = false
    @State private var showImportGGUF = false
    @State private var showStorageSheet = false
    @State private var expandedFamilies: Set<String> = ["Qwen", "DeepSeek", "Gemma"]

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))
        let families = LocalModelCatalog.families(in: selectedCategory, query: searchQuery, maxTwoGiB: onlyUnderTwoGiB)
        let customImportedKeys = store.downloadedModelFiles.keys
            .filter { key in !LocalModelCatalog.all.contains(where: { $0.id == key }) }
            .sorted()

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    // Top Action Pills: Import GGUF & Storage/Downloads Manager
                    HStack(spacing: 10) {
                        Button {
                            showImportGGUF = true
                        } label: {
                            Label(store.t("导入本地 GGUF"), systemImage: "square.and.arrow.down")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                        }
                        .buttonStyle(.plain)

                        Button {
                            store.scanDownloadedLocalModels()
                            showStorageSheet = true
                        } label: {
                            Label("存储与任务 (\(store.downloadedModelFiles.count))", systemImage: "internaldrive")
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .dshGlassCapsule(theme: store.visualTheme, intensity: store.glassIntensity)
                        }
                        .buttonStyle(.plain)
                    }

                    // Honest iOS Metal Inference & Jetsam Memory Headroom Card
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 8) {
                            Image(systemName: "memorychip.fill").foregroundStyle(accentColor)
                            Text("本地权重管理（本机 \(store.deviceMemoryGB)GB · 可用约 \(String(format: "%.1f", store.availableAppMemoryGB))GB）")
                                .font(.subheadline.weight(.bold))
                        }
                        Text(store.t("支持 GGUF 权重多源断点下载、本地导入与存储空间管理（可一键清理缓存或导出配合电脑端使用）；手机端日常对话请使用云端 API 供应商或连接电脑端工作区。"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Divider()
                        HStack {
                            Text("已选对话权重：\(selectedName(store.activeLocalChatModelId))")
                                .font(.caption.weight(.medium))
                            Spacer()
                            if !store.activeDownloads.isEmpty {
                                Text("下载中 \(store.activeDownloads.count)")
                                    .font(.caption2.weight(.bold))
                                    .foregroundStyle(accentColor)
                            }
                        }
                    }
                    .padding(14)
                    .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity)

                    // Custom Imported GGUF Files Section
                    if !customImportedKeys.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(store.t("已导入的自定义 GGUF 模型"))
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(.secondary)
                            ForEach(customImportedKeys, id: \.self) { key in
                                HStack {
                                    Image(systemName: "doc.fill").foregroundStyle(accentColor)
                                    Text(key).font(.caption.weight(.semibold)).lineLimit(1)
                                    Spacer()
                                    Button(store.activeLocalChatModelId == key ? "已选用" : "选用") {
                                        store.selectLocalChatModel(key)
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .tint(store.activeLocalChatModelId == key ? .green : accentColor)
                                    .controlSize(.mini)
                                    Button(role: .destructive) {
                                        store.deleteDownloadedModel(key)
                                    } label: {
                                        Image(systemName: "trash").font(.caption)
                                    }
                                    .buttonStyle(.plain)
                                    .foregroundStyle(.red)
                                }
                                .padding(12)
                                .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
                            }
                        }
                    }

                    // Mirror Source Switcher: 魔搭 / HF 镜像 / HF 官方
                    VStack(alignment: .leading, spacing: 8) {
                        Text(store.t("首选下载源（失败时自动按序回退其他源）"))
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Picker("下载源", selection: Binding(get: { store.localModelSource }, set: { store.setLocalModelSource($0) })) {
                            ForEach(ModelDownloadSource.allCases) { src in
                                Text(src.labelZh).tag(src)
                            }
                        }
                        .pickerStyle(.segmented)
                        Text(store.localModelSource.descriptionZh)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }

                    // Category Tabs: 语言模型 / 视觉模型 / 生图模型
                    Picker("模型分类", selection: $selectedCategory) {
                        ForEach(LocalModelCategory.allCases) { cat in
                            Text(cat.labelZh).tag(cat)
                        }
                    }
                    .pickerStyle(.segmented)

                    // Search & <= 2 GiB Filter
                    HStack(spacing: 10) {
                        TextField("搜索模型 / 仓库 / 量化（如 Qwen4、Gemma）", text: $searchQuery)
                            .font(.subheadline)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)

                        Button {
                            withAnimation(.snappy) { onlyUnderTwoGiB.toggle() }
                        } label: {
                            Text("≤ 2 GiB")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(onlyUnderTwoGiB ? .white : .primary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 9)
                                .background(Capsule().fill(onlyUnderTwoGiB ? accentColor : Color.primary.opacity(0.08)))
                        }
                        .buttonStyle(.plain)
                    }

                    // Model Family Cards
                    ForEach(families, id: \.family) { group in
                        let expanded = expandedFamilies.contains(group.family)
                        VStack(alignment: .leading, spacing: 0) {
                            Button {
                                withAnimation(.snappy) {
                                    if expanded { expandedFamilies.remove(group.family) } else { expandedFamilies.insert(group.family) }
                                }
                            } label: {
                                HStack(spacing: 12) {
                                    VendorIconView(brand: ModelVendorBrand.detect(modelId: group.family, providerName: group.family), size: 22)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(group.family)
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(.primary)
                                        Text("\(group.models.count) 个推荐量化版本")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(14)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            if expanded {
                                ForEach(group.models) { model in
                                    Divider().padding(.horizontal, 14)
                                    modelRow(model, accentColor: accentColor)
                                }
                            }
                        }
                        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity)
                    }
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("本地模型"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showStorageSheet) {
            storageAndTasksSheet(accentColor: accentColor)
        }
        .fileImporter(isPresented: $showImportGGUF, allowedContentTypes: [.data]) { result in
            if case let .success(url) = result {
                Task {
                    await store.importLocalGGUFAsync(url: url)
                }
            }
        }
    }

    private func modelRow(_ model: LocalCatalogModel, accentColor: Color) -> some View {
        let isDownloaded = store.downloadedModelFiles[model.id] != nil
        let isSelected = store.activeLocalChatModelId == model.id || store.activeLocalImageModelId == model.id
        let progress = store.activeDownloads[model.id]
        let exceedsMemory = Double(model.minRamGB) > Double(store.deviceMemoryGB) || model.sizeGiB > store.availableAppMemoryGB * 1.15

        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(model.name)
                            .font(.subheadline.weight(.semibold))
                        if exceedsMemory {
                            Text(store.t("超出本机内存"))
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.red)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(Color.red.opacity(0.14)))
                        }
                    }
                    Text("\(model.quantization) · \(model.formattedSize) · 建议 \(model.minRamGB)GB+ 内存")
                        .font(.caption2)
                        .foregroundStyle(exceedsMemory ? .red : .secondary)
                    Text("\(model.repo)  ·  \(model.availableSourcesLabel)")
                        .font(.caption2.monospaced())
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                    Text(model.note)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)

                if let progress {
                    VStack(alignment: .trailing, spacing: 4) {
                        Text("\(Int(progress.fraction * 100))%")
                            .font(.caption.monospacedDigit().weight(.bold))
                            .foregroundStyle(accentColor)
                        Button(store.t("暂停")) { store.cancelDownloadLocalModel(model.id) }
                            .font(.caption2)
                            .foregroundStyle(.orange)
                    }
                } else if isDownloaded {
                    HStack(spacing: 6) {
                        Button(isSelected ? "使用中" : "选用") {
                            if model.category == .image { store.selectLocalImageModel(model.id) }
                            else { store.selectLocalChatModel(model.id) }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(isSelected ? .green : accentColor)
                        .controlSize(.small)

                        Button(role: .destructive) {
                            store.deleteDownloadedModel(model.id)
                        } label: {
                            Image(systemName: "trash").font(.caption)
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                    }
                } else {
                    Button(store.t("下载")) {
                        store.startDownloadLocalModel(model)
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
            }

            if let progress {
                ProgressView(value: progress.fraction)
                    .tint(accentColor)
            }
        }
        .padding(14)
    }

    private func storageAndTasksSheet(accentColor: Color) -> some View {
        let stats = store.localModelStorageSummary()
        return NavigationStack {
            List {
                Section(store.t("存储空间统计")) {
                    LabeledContent("已下载模型占用", value: ByteCountFormatter.string(fromByteCount: stats.modelsBytes, countStyle: .file))
                    LabeledContent("未完成断点缓存 (.part)", value: ByteCountFormatter.string(fromByteCount: stats.cacheBytes, countStyle: .file))
                    LabeledContent("设备剩余可用空间", value: ByteCountFormatter.string(fromByteCount: stats.freeBytes, countStyle: .file))
                    Button(store.t("清理未完成断点缓存"), role: .destructive) {
                        store.clearIncompleteModelCaches()
                    }
                    .disabled(stats.cacheBytes == 0)
                }
                Section("活跃下载任务（\(store.activeDownloads.count)）") {
                    if store.activeDownloads.isEmpty {
                        Text(store.t("当前没有正在下载的任务")).foregroundStyle(.secondary)
                    } else {
                        ForEach(Array(store.activeDownloads.values), id: \.modelId) { prog in
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(selectedName(prog.modelId)).font(.subheadline.weight(.semibold))
                                    Spacer()
                                    Text("\(Int(prog.fraction * 100))%").font(.caption.monospacedDigit())
                                    Button(store.t("暂停")) { store.cancelDownloadLocalModel(prog.modelId) }
                                        .font(.caption)
                                        .foregroundStyle(.orange)
                                }
                                ProgressView(value: prog.fraction).tint(accentColor)
                            }
                        }
                    }
                }
            }
            .navigationTitle(store.t("下载任务与存储"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { Button(store.t("完成")) { showStorageSheet = false } }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func selectedName(_ id: String?) -> String {
        guard let id else { return "未选择" }
        return LocalModelCatalog.all.first(where: { $0.id == id })?.name ?? id
    }
}
