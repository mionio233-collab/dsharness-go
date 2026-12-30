import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Full Android-parity Theme & Liquid Glass Workshop (`DshThemeSettingsPage.kt` + `ThemePickerSheet.kt`):
/// 1. 3 Miniature Phone Appearance Cards (System / Light / Dark)
/// 2. Single-row 6 Official OKLCH Accents + Custom Color with expandable OKLCH Hue Slider
/// 3. 3 Feature Tile Icon Styles (扁平双色 / 极简几何 / 玻璃渐变)
/// 4. 4 Official Launcher Icons
/// 5. 2-Column Liquid Glass & Plugin Theme Gallery (5 Built-in + installed v2 plugins) + 3-Tier Glass Density + Slim Mode
struct ThemeSettingsView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.colorScheme) private var colorScheme
    @State private var customColor: Color = Color(hex: 0x4B67B4)
    @State private var customHue: Double = 225
    @State private var showHueSlider = false
    @State private var iconError: String?

    var body: some View {
        let dark = colorScheme == .dark
        let accentColor = Color(dsh: store.resolvedAccent(dark: dark).seedColor(dark: dark))

        ZStack {
            DshAuroraBackdrop(theme: store.visualTheme, accent: store.resolvedAccent(dark: dark), pluginBackground: store.activePluginBackground)

            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    appearanceSection(accentColor: accentColor)
                    accentColorSection(dark: dark, accentColor: accentColor)
                    featureIconSection(accentColor: accentColor)
                    appIconsSection(accentColor: accentColor)
                    themeGallerySection(dark: dark, accentColor: accentColor)
                    slimModeSection
                }
                .padding(16)
            }
        }
        .navigationTitle(store.t("主题与液态玻璃"))
        .navigationBarTitleDisplayMode(.inline)
    }

    @ViewBuilder
    private func appearanceSection(accentColor: Color) -> some View {
        sectionHeader(store.t("外观模式"))
        HStack(spacing: 10) {
            ForEach(AppColorSchemePreference.allCases) { mode in
                let selected = store.colorSchemePreference == mode
                Button {
                    withAnimation(.snappy) { store.setColorSchemePreference(mode) }
                } label: {
                    VStack(spacing: 8) {
                        miniPhonePreview(mode: mode, accent: accentColor)
                            .frame(height: 68)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .strokeBorder(selected ? accentColor : Color.primary.opacity(0.12), lineWidth: selected ? 2.2 : 0.8)
                            )
                        Text(store.t(mode.label))
                            .font(.caption.weight(selected ? .semibold : .regular))
                            .foregroundStyle(selected ? accentColor : .secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(9)
                    .dshGlassCard(cornerRadius: 16, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset, interactive: true)
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func accentColorSection(dark: Bool, accentColor: Color) -> some View {
        sectionHeader(store.t("主题配色（OKLCH 感知均匀色域）"))
        VStack(spacing: 14) {
            HStack(spacing: 0) {
                ForEach(DshAccent.presets) { preset in
                    let selected = store.accentId == preset.id && store.enabledPlugins.allSatisfy({ $0.theme == nil })
                    Button {
                        withAnimation(.snappy) {
                            showHueSlider = false
                            store.selectAccent(id: preset.id)
                        }
                    } label: {
                        VStack(spacing: 6) {
                            Circle()
                                .fill(Color(dsh: preset.seedColor(dark: dark)))
                                .frame(width: 34, height: 34)
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.white, lineWidth: selected ? 2.2 : 0)
                                        .padding(2)
                                )
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color(dsh: preset.seedColor(dark: dark)), lineWidth: selected ? 2 : 0)
                                        .padding(-3)
                                )
                            Text(preset.labelZh)
                                .font(.system(size: 11, weight: selected ? .semibold : .regular))
                                .foregroundStyle(selected ? accentColor : .primary)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    withAnimation(.snappy) { showHueSlider.toggle() }
                } label: {
                    VStack(spacing: 6) {
                        Circle()
                            .fill(AngularGradient(colors: [.red, .orange, .yellow, .green, .cyan, .blue, .purple, .red], center: .center))
                            .frame(width: 34, height: 34)
                            .overlay(
                                Circle()
                                    .fill(Color(dsh: store.customAccentRGB))
                                    .frame(width: 18, height: 18)
                            )
                            .overlay(
                                Circle()
                                    .strokeBorder(store.accentId == DshAccent.customId ? accentColor : .clear, lineWidth: 2)
                                    .padding(-3)
                            )
                        Text(store.t("自定义"))
                            .font(.system(size: 11, weight: store.accentId == DshAccent.customId ? .semibold : .regular))
                            .foregroundStyle(.primary)
                    }
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(.plain)
            }

            if showHueSlider {
                VStack(spacing: 10) {
                    HStack {
                        Text(store.t("OKLCH 色相微调"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Spacer()
                        ColorPicker("系统调色盘", selection: $customColor, supportsOpacity: false)
                            .labelsHidden()
                            .onChange(of: customColor) { _, next in
                                let resolved = next.resolve(in: EnvironmentValues())
                                store.setCustomAccent(DshRGB(r: Double(resolved.red), g: Double(resolved.green), b: Double(resolved.blue)))
                            }
                    }
                    Slider(value: $customHue, in: 0...360)
                        .tint(accentColor)
                        .onChange(of: customHue) { _, h in
                            let color = Color(hue: h / 360.0, saturation: 0.62, brightness: 0.72)
                            let resolved = color.resolve(in: EnvironmentValues())
                            store.setCustomAccent(DshRGB(r: Double(resolved.red), g: Double(resolved.green), b: Double(resolved.blue)))
                        }
                }
                .padding(.top, 4)
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset)
    }

    @ViewBuilder
    private func featureIconSection(accentColor: Color) -> some View {
        sectionHeader(store.t("功能图标风格"))
        HStack(spacing: 10) {
            ForEach(FeatureTileIconStyle.allCases) { style in
                let selected = store.featureTileIconStyle == style
                Button {
                    withAnimation(.snappy) { store.setFeatureTileIconStyle(style) }
                } label: {
                    VStack(spacing: 8) {
                        HStack(spacing: 6) {
                            miniTileGlyph("folder.fill", style: style, accent: accentColor)
                            miniTileGlyph("puzzlepiece.extension.fill", style: style, accent: .purple)
                        }
                        Text(style.labelZh)
                            .font(.caption.weight(selected ? .semibold : .regular))
                            .foregroundStyle(selected ? accentColor : .primary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .dshGlassCard(
                        cornerRadius: 16,
                        theme: store.visualTheme,
                        intensity: store.glassIntensity,
                        tint: selected ? accentColor : nil,
                        interactive: true
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(selected ? accentColor : .clear, lineWidth: 1.5)
                    )
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func appIconsSection(accentColor: Color) -> some View {
        sectionHeader(store.t("官方桌面图标"))
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: 4), spacing: 12) {
            ForEach(OfficialAppIcon.allCases) { icon in
                let selected = store.selectedAppIcon == icon
                Button {
                    applyAppIcon(icon)
                } label: {
                    VStack(spacing: 8) {
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(iconSwatch(icon))
                            .frame(width: 56, height: 56)
                            .overlay(
                                Image("BrandLogo")
                                    .resizable()
                                    .scaledToFit()
                                    .foregroundStyle(icon == .frost ? Color(hex: 0x2563EB) : .white)
                                    .padding(11)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 16, style: .continuous)
                                    .strokeBorder(selected ? accentColor : .clear, lineWidth: 2.5)
                            )
                        Text(icon.label)
                            .font(.caption2.weight(selected ? .semibold : .regular))
                            .foregroundStyle(selected ? accentColor : .primary)
                    }
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 20, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset)

        if let iconError {
            Text(iconError)
                .font(.caption)
                .foregroundStyle(.orange)
        }
    }

    @ViewBuilder
    private func themeGallerySection(dark: Bool, accentColor: Color) -> some View {
        sectionHeader("液态玻璃与主题插件")
        VStack(spacing: 14) {
            let themePlugins = store.installedPlugins.filter { $0.glassPreset != nil || $0.theme != nil }
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                ForEach(AppVisualTheme.allCases) { option in
                    let selected = store.visualTheme == option && store.activeGlassPreset == nil
                    Button {
                        withAnimation(DswGlassTokens.lensTravelSpring.swiftUIAnimation) {
                            store.setVisualTheme(option)
                            for p in themePlugins where p.glassPreset != nil && store.enabledPluginIds.contains(p.id) {
                                store.togglePlugin(p.id)
                            }
                        }
                    } label: {
                        themeGalleryCard(
                            title: option.displayName,
                            tag: option.tagLabel,
                            subtitle: option.subtitle,
                            previewColors: previewGradient(for: option, dark: dark),
                            isClassic: !option.isLiquidGlass,
                            selected: selected,
                            accent: accentColor,
                            isPlugin: false
                        )
                    }
                    .buttonStyle(.plain)
                }

                ForEach(themePlugins) { plugin in
                    let selected = store.enabledPluginIds.contains(plugin.id)
                    Button {
                        withAnimation(DswGlassTokens.lensTravelSpring.swiftUIAnimation) {
                            if !selected {
                                store.setVisualTheme(.liquidAurora)
                            }
                            store.togglePlugin(plugin.id)
                        }
                    } label: {
                        themeGalleryCard(
                            title: plugin.name,
                            tag: plugin.effectiveSchemaVersion >= 2 ? "插件 v2" : "主题插件",
                            subtitle: plugin.description ?? "自定义液态玻璃或主题插件",
                            previewColors: [Color(hex: 0x2563EB), Color(hex: 0x7C3AED)],
                            isClassic: false,
                            selected: selected,
                            accent: accentColor,
                            isPlugin: true
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            if store.visualTheme.isLiquidGlass {
                HStack(spacing: 8) {
                    ForEach(GlassIntensityPreference.allCases) { level in
                        let isSel = store.glassIntensity == level
                        Button {
                            withAnimation(.snappy) { store.setGlassIntensity(level) }
                        } label: {
                            Text(store.t(level.labelZh))
                                .font(.caption.weight(isSel ? .bold : .medium))
                                .foregroundStyle(isSel ? accentColor : .secondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .background(
                                    Capsule().fill(isSel ? accentColor.opacity(0.18) : Color.primary.opacity(0.06))
                                )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(14)
        .dshGlassCard(cornerRadius: 22, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset)
    }

    @ViewBuilder
    private var slimModeSection: some View {
        Toggle(isOn: Binding(get: { store.slimMode }, set: { store.setSlimMode($0) })) {
            VStack(alignment: .leading, spacing: 2) {
                Text(store.t("极简开发模式 · Slim Mode"))
                    .font(.subheadline.weight(.semibold))
                Text(store.t("隐藏桌宠、快捷胶囊与装饰元素，聚焦代码与省电"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(16)
        .dshGlassCard(cornerRadius: 18, theme: store.visualTheme, intensity: store.glassIntensity, pluginOverride: store.activeGlassPreset)
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 4)
    }

    private func miniPhonePreview(mode: AppColorSchemePreference, accent: Color) -> some View {
        GeometryReader { geo in
            ZStack {
                switch mode {
                case .light:
                    Color(hex: 0xF4F7FF)
                case .dark:
                    Color(hex: 0x0C1322)
                case .system:
                    HStack(spacing: 0) {
                        Color(hex: 0xF4F7FF)
                        Color(hex: 0x0C1322)
                    }
                }
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Spacer()
                        Capsule()
                            .fill(accent.opacity(0.85))
                            .frame(width: geo.size.width * 0.44, height: 10)
                    }
                    Capsule()
                        .fill(mode == .dark ? Color.white.opacity(0.24) : Color.black.opacity(0.16))
                        .frame(width: geo.size.width * 0.62, height: 8)
                    Capsule()
                        .fill(mode == .dark ? Color.white.opacity(0.16) : Color.black.opacity(0.10))
                        .frame(width: geo.size.width * 0.48, height: 8)
                    Spacer()
                    Capsule()
                        .fill(mode == .dark ? Color.white.opacity(0.14) : Color.white.opacity(0.88))
                        .frame(height: 12)
                }
                .padding(9)
            }
        }
    }

    private func miniTileGlyph(_ sys: String, style: FeatureTileIconStyle, accent: Color) -> some View {
        ZStack {
            switch style {
            case .flatDuotone:
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(accent.opacity(0.16))
                    .frame(width: 26, height: 26)
                Image(systemName: sys).font(.caption).foregroundStyle(accent)
            case .minimalGeometric:
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.25), lineWidth: 1.2)
                    .frame(width: 26, height: 26)
                Image(systemName: sys).font(.caption).foregroundStyle(.primary)
            case .glassGradient:
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(LinearGradient(colors: [accent, accent.opacity(0.55)], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(width: 26, height: 26)
                Image(systemName: sys).font(.caption).foregroundStyle(.white)
            }
        }
    }

    private func themeGalleryCard(
        title: String,
        tag: String,
        subtitle: String,
        previewColors: [Color],
        isClassic: Bool,
        selected: Bool,
        accent: Color,
        isPlugin: Bool
    ) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .topTrailing) {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(LinearGradient(colors: previewColors, startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(height: 62)
                    .overlay(
                        VStack(spacing: 6) {
                            Capsule()
                                .fill(Color.white.opacity(isClassic ? 0.14 : 0.24))
                                .overlay(Capsule().strokeBorder(Color.white.opacity(isClassic ? 0.1 : 0.5), lineWidth: 0.7))
                                .frame(height: 14)
                                .padding(.horizontal, 10)
                            HStack {
                                Spacer()
                                Capsule()
                                    .fill(accent.opacity(0.55))
                                    .overlay(Capsule().strokeBorder(Color.white.opacity(0.45), lineWidth: 0.7))
                                    .frame(width: 58, height: 14)
                            }
                            .padding(.horizontal, 10)
                        }
                    )
                if selected {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.white, accent)
                        .padding(6)
                } else if isPlugin {
                    Image(systemName: "puzzlepiece.extension.fill")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(5)
                        .background(Circle().fill(Color.black.opacity(0.32)))
                        .padding(5)
                }
            }
            Text(title)
                .font(.caption.weight(.bold))
                .foregroundStyle(.primary)
                .lineLimit(1)
            HStack(spacing: 5) {
                Text(tag)
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(accent)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(accent.opacity(0.14)))
                Text(subtitle)
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(selected ? accent.opacity(0.10) : Color.primary.opacity(0.04))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(selected ? accent : Color.primary.opacity(0.08), lineWidth: selected ? 1.8 : 0.7)
        )
    }

    private func previewGradient(for theme: AppVisualTheme, dark: Bool) -> [Color] {
        switch theme {
        case .liquidClear: return [Color(hex: 0x0F3D5E), Color(hex: 0x2563EB)]
        case .liquidAurora: return [Color(hex: 0x0EA5E9), Color(hex: 0x7C3AED)]
        case .obsidianOptical: return [Color(hex: 0x1F2430), Color(hex: 0x374151)]
        case .glacierFrosted: return [Color(hex: 0x1E3A5F), Color(hex: 0x3B82F6)]
        case .classicMinimal: return dark ? [Color(hex: 0x111318), Color(hex: 0x1E222B)] : [Color(hex: 0xD8DFEC), Color(hex: 0xEEF2F9)]
        }
    }

    private func iconSwatch(_ icon: OfficialAppIcon) -> LinearGradient {
        switch icon {
        case .mist: return LinearGradient(colors: [Color(hex: 0x4B67B4), Color(hex: 0x2563EB)], startPoint: .topLeading, endPoint: .bottomTrailing)
        case .night: return LinearGradient(colors: [Color(hex: 0x162747), Color(hex: 0x0B1222)], startPoint: .topLeading, endPoint: .bottomTrailing)
        case .ink: return LinearGradient(colors: [Color(hex: 0x2C2E32), Color(hex: 0x141619)], startPoint: .topLeading, endPoint: .bottomTrailing)
        case .frost: return LinearGradient(colors: [Color(hex: 0xEFF6FF), Color(hex: 0xCFE2FF)], startPoint: .topLeading, endPoint: .bottomTrailing)
        }
    }

    private func applyAppIcon(_ icon: OfficialAppIcon) {
        store.setAppIcon(icon)
        #if os(iOS)
        guard UIApplication.shared.supportsAlternateIcons else {
            iconError = "当前设备或模拟器暂不支持切换桌面图标。"
            return
        }
        Task { @MainActor in
            do {
                try await UIApplication.shared.setAlternateIconName(icon.alternateIconName)
                iconError = nil
            } catch {
                iconError = "切换图标失败：\(error.localizedDescription)"
            }
        }
        #endif
    }
}
