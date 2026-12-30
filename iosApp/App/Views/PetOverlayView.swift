import DSHarnessCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Full-featured in-app companion pet matching Android `DshPetPackEngine` + `GoPluginVisuals`:
/// - Respects `slimMode` & `pluginSafeMode`
/// - Supports 7 states: typing, notification, celebrate, sleep (after 90s idle), happy (tap), drag, idle
/// - Supports BOTH pixel pack pets (Deepy / Whale Girl) AND non-pack `imageBase64` / DeepSeek Balance Whale widgets
/// - Edge-snapping & persisted screen coordinates + quick companion/balance popover
struct PetOverlayView: View {
    @Environment(AppStore.self) private var store
    @State private var offset: CGSize = .zero
    @State private var dragStart: CGSize = .zero
    @State private var isDragging = false
    @State private var tapped = false
    @State private var celebrating = false
    @State private var isSleeping = false
    @State private var showCompanionPopover = false
    @State private var lastActiveAt = Date()
    #if canImport(UIKit)
    @State private var cachedBase64PetImage: UIImage?
    @State private var cachedBase64Source: String?
    #endif

    private var activeSpriteName: String {
        if tapped || celebrating { return "happy" }
        if store.hasAnyPendingApproval { return "notification" }
        if store.isAnyConversationStreaming { return "typing" }
        if isSleeping { return "sleep" }
        return "idle"
    }

    var body: some View {
        if let petPlugin = store.activePetPlugin, let pet = petPlugin.pet {
            GeometryReader { geo in
                VStack(spacing: 6) {
                    if showCompanionPopover {
                        companionBubble(plugin: petPlugin, pet: pet)
                            .transition(.scale(scale: 0.85).combined(with: .opacity))
                    }
                    petSpriteBody(pet: pet)
                        .scaleEffect(isDragging ? 1.08 : 1.0)
                        .animation(.spring(response: 0.28, dampingFraction: 0.65), value: isDragging)
                }
                .position(
                    x: clamp(geo.size.width - 46 + offset.width, minVal: 42, maxVal: geo.size.width - 42),
                    y: clamp(geo.size.height - 170 + offset.height, minVal: 110, maxVal: geo.size.height - 120)
                )
                .gesture(
                    DragGesture()
                        .onChanged { value in
                            isDragging = true
                            lastActiveAt = Date()
                            isSleeping = false
                            offset = CGSize(
                                width: dragStart.width + value.translation.width,
                                height: dragStart.height + value.translation.height
                            )
                        }
                        .onEnded { _ in
                            isDragging = false
                            // Edge snap left or right
                            let currentX = geo.size.width - 46 + offset.width
                            let snappedX: CGFloat = currentX < geo.size.width / 2 ? -(geo.size.width - 92) : 0
                            withAnimation(DswGlassTokens.dragReturnSpring.swiftUIAnimation) {
                                offset.width = snappedX
                            }
                            dragStart = offset
                            UserDefaults.standard.set(Double(offset.width), forKey: "dsh.ios.petPosX")
                            UserDefaults.standard.set(Double(offset.height), forKey: "dsh.ios.petPosY")
                        }
                )
                .onTapGesture {
                    lastActiveAt = Date()
                    isSleeping = false
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.55)) {
                        tapped = true
                        showCompanionPopover.toggle()
                    }
                    if pet.showDeepSeekBalance == true && store.deepSeekBalance == nil {
                        Task { await store.refreshDeepSeekBalance() }
                    }
                    Task {
                        try? await Task.sleep(for: .seconds(1.6))
                        tapped = false
                    }
                }
                .onAppear {
                    let savedX = UserDefaults.standard.double(forKey: "dsh.ios.petPosX")
                    let savedY = UserDefaults.standard.double(forKey: "dsh.ios.petPosY")
                    offset = CGSize(width: savedX, height: savedY)
                    dragStart = offset
                }
                .onChange(of: store.isAnyConversationStreaming) { oldVal, newVal in
                    lastActiveAt = Date()
                    isSleeping = false
                    if oldVal && !newVal {
                        celebrating = true
                        Task {
                            try? await Task.sleep(for: .seconds(2.2))
                            celebrating = false
                        }
                    }
                }
                .task {
                    while !Task.isCancelled {
                        try? await Task.sleep(for: .seconds(15))
                        if !store.isAnyConversationStreaming && Date().timeIntervalSince(lastActiveAt) >= 90 {
                            isSleeping = true
                        }
                    }
                }
                .accessibilityLabel("桌宠伴侣")
                #if canImport(UIKit)
                .task(id: pet.imageBase64) {
                    guard pet.imageBase64 != cachedBase64Source else { return }
                    cachedBase64Source = pet.imageBase64
                    guard let b64 = pet.imageBase64, !b64.isEmpty else {
                        cachedBase64PetImage = nil
                        return
                    }
                    cachedBase64PetImage = await Task.detached(priority: .utility) {
                        guard let data = Data(base64Encoded: b64) else { return nil }
                        return UIImage(data: data)
                    }.value
                }
                #endif
            }
        }
    }

    @ViewBuilder
    private func petSpriteBody(pet: GoPet) -> some View {
        let size = CGFloat(min(84, max(48, pet.sizeDp ?? 64)))
        if let packAsset = pet.packAsset, !packAsset.isEmpty {
            PixelSpriteAnimatorView(packAsset: packAsset, spriteName: activeSpriteName, size: size)
                .padding(4)
        } else {
            #if canImport(UIKit)
            if let uiImg = cachedBase64PetImage {
                Image(uiImage: uiImg)
                    .resizable()
                    .interpolation(.none)
                    .scaledToFit()
                    .frame(width: size, height: size)
                    .padding(4)
            } else {
                Image("BrandDeepSeek")
                    .resizable()
                    .scaledToFit()
                    .frame(width: size * 0.72, height: size * 0.72)
                    .padding(10)
                    .dshGlass(in: Circle(), theme: store.visualTheme, intensity: store.glassIntensity)
            }
            #endif
        }
    }

    private func companionBubble(plugin: GoPlugin, pet: GoPet) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(plugin.name)
                .font(.caption2.weight(.bold))
            if pet.showDeepSeekBalance == true {
                if let bal = store.deepSeekBalance {
                    ForEach(bal.allBalances) { item in
                        Text("\(item.currency) \(item.totalBalance)")
                            .font(.caption.monospacedDigit().weight(.semibold))
                            .foregroundStyle(bal.isLowBalance ? .orange : .green)
                    }
                } else {
                    Text(store.isLoadingBalance ? "查询余额中…" : "点击工作台刷新官方余额")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            } else {
                Text(isSleeping ? "呼呼大睡中…" : (store.isAnyConversationStreaming ? "全力思考干活中…" : "摸摸头！随时待命"))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .dshGlassCard(cornerRadius: 14, theme: store.visualTheme, intensity: store.glassIntensity)
    }

    private func clamp(_ value: CGFloat, minVal: CGFloat, maxVal: CGFloat) -> CGFloat {
        min(max(value, minVal), maxVal)
    }
}
