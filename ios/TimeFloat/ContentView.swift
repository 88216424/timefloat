import SwiftUI

/// 主界面（方案 C「一屏」）：看三路时间、**在启动画中画之前**选好要显示哪一路，然后启动画中画。
/// 画中画起来之后不再提供切换入口，避免抢购时手滑点错源；外观收进底部抽屉。
@MainActor
struct ContentView: View {
    @EnvironmentObject private var hub: ClockHub
    @StateObject private var pip = PipClockRenderer(clock: { ClockHub.shared.selected })

    @AppStorage("floatScale") private var scalePct = 100
    @AppStorage("floatAlpha") private var alphaPct = 90
    @AppStorage("floatMs") private var showMs = true
    @AppStorage("floatLock") private var locked = false
    @AppStorage("inAppFloating") private var inAppFloating = false

    @State private var sheetOpen = false
    @State private var toast: ToastItem?
    @State private var pull: CGFloat = 0
    @State private var pullLoading = false
    @State private var syncing = false
    @State private var syncSource = 0
    @State private var syncStartedAt = Date()
    @State private var syncDone = false
    @State private var mainFrame: CGRect = .zero

    private let scaleSteps = [70, 85, 100, 120, 140]
    private let alphaSteps = [60, 70, 80, 90, 100]

    private var s: ScreenState { hub.state }
    private var running: Bool { pip.isActive || pip.isStarting }
    private var selectedIndex: Int { hub.clocks.firstIndex { $0.id == hub.selectedId } ?? 1 }

    var body: some View {
        GeometryReader { geo in
            let landscape = geo.size.width > geo.size.height
            ZStack(alignment: .top) {
                Color.black.ignoresSafeArea()
                Aura(src: s.srcColor, accent: Palette.accent(hub.selectedId)).ignoresSafeArea()

                screen(landscape)
                    .offset(y: pull)
                    .coordinateSpace(name: "screen")
                    .gesture(pullGesture, including: (landscape || sheetOpen) ? .subviews : .all)
                    .allowsHitTesting(!sheetOpen)

                PullIndicator(pull: pull, loading: pullLoading, color: s.srcColor)
                    .padding(.top, 5)

                FloatingClockOverlay(hub: hub)

                // 画中画的渲染层要一直挂在视图树里（不可见），否则启动时系统拿不到内容
                PipLayerHost(renderer: pip)
                    .frame(width: 264, height: 96)
                    .opacity(0.01)
                    .allowsHitTesting(false)

                Color.black.opacity(0.5)
                    .ignoresSafeArea()
                    .opacity(sheetOpen ? 1 : 0)
                    .animation(.easeInOut(duration: 0.3), value: sheetOpen)
                    .allowsHitTesting(sheetOpen)
                    .onTapGesture { closeSheet() }

                VStack {
                    Spacer(minLength: 0)
                    sheet.frame(maxHeight: geo.size.height).offset(y: sheetOpen ? 0 : 700)
                }
                .allowsHitTesting(sheetOpen)

                toastLayer
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            normalizeLook()
            hub.start()
            // 进前台就把渲染层准备好：系统要求画面里已经有内容，画中画才起得来
            pip.preparePreview()
        }
        .onChange(of: hub.state) { state in
            if syncing && !state.syncing { finishSync() }
        }
    }

    // MARK: - 一屏

    @ViewBuilder
    private func screen(_ landscape: Bool) -> some View {
        let inner = VStack(spacing: 0) {
            header

            ClockSection(name: s.name, srcColor: s.srcColor, dotColor: s.dot,
                         hm: s.hm, sec: s.sec, ms: s.ms, showMs: showMs,
                         down: s.down, syncing: syncing)
                .frame(minHeight: 150)

            SourcePills(pills: s.pills, selected: selectedIndex, locked: running) { i in
                pickSource(i)
            }

            TrustCard(crossText: s.crossText, crossTone: s.crossTone,
                      skewText: s.skewText, skewTone: s.skewTone)
                .padding(.top, 12)

            MainButton(mode: running ? .slide : .start,
                       color: s.srcColor,
                       startText: "启动画中画",
                       slideText: "右滑收起画中画",
                       onStart: { startPip() },
                       onStop: { stopPip() },
                       onHint: { showToast("向右滑动到底才能收起", .hint) })
                .padding(.top, 14)
                .background(
                    GeometryReader { g in
                        Color.clear
                            .onAppear { mainFrame = g.frame(in: .named("screen")) }
                            .onChange(of: g.frame(in: .named("screen"))) { mainFrame = $0 }
                    }
                )

            LookEntry(title: "悬浮卡片外观", summary: lookSummary) { openSheet() }
                .padding(.top, 10)

            Text("下拉整屏重新校时")
                .font(.system(size: 11))
                .foregroundStyle(Palette.t3)
                .frame(maxWidth: .infinity)
                .padding(.top, 10)
        }
        .padding(.horizontal, 18)
        .padding(.top, 6)
        .padding(.bottom, 30)

        // 竖屏：一屏看完，不滚动（才能把下拉手势留给校时）；横屏装不下：允许滚动
        if landscape {
            ScrollView { inner }
        } else {
            inner.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private var header: some View {
        HStack {
            Text("三源对时")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Palette.t1)
            Spacer(minLength: 0)
            SyncMiniButton(state: syncButtonState, busy: syncing && syncSource == 2, color: s.srcColor) {
                startSync(source: 1)
            }
            .padding(.trailing, -6)
        }
        .frame(height: 36)
    }

    private var syncButtonState: SyncMiniButton.Phase {
        if syncing && syncSource == 1 { return .loading }
        return syncDone ? .done : .idle
    }

    private var lookSummary: String {
        let ms = showMs ? "毫秒" : "无毫秒"
        let lock = locked ? "已锁定" : "未锁定"
        return "\(alphaPct)% · \(scalePct)% · \(ms) · \(lock)"
    }

    // MARK: - 下拉校时

    private var pullGesture: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { v in
                guard !pullLoading, !sheetOpen, !mainFrame.contains(v.startLocation) else { return }
                let raw = v.translation.height
                if raw <= 0 {
                    pull = raw * 0.35
                } else if raw > 46 {
                    // 橡皮筋：超过 46 之后越拉越费劲
                    pull = 46 + CGFloat(1 - exp(-Double(raw - 46) / 22)) * 22
                } else {
                    pull = raw
                }
            }
            .onEnded { v in
                guard !pullLoading else { return }
                // 只看距离（45 以上），或者 28 以上且甩得够快
                if pull > 45 || (pull > 28 && v.velocity.height > 420) {
                    startSync(source: 2)
                } else {
                    withAnimation(.spring(response: 0.45, dampingFraction: 0.7)) { pull = 0 }
                }
            }
    }

    // MARK: - 交互

    /// 选画中画显示哪一路 —— 只在启动之前有意义
    private func pickSource(_ index: Int) {
        guard index >= 0, index < hub.clocks.count else { return }
        if running {
            showToast("画中画运行中，先收起再换源", .error)
            return
        }
        let id = hub.clocks[index].id
        guard id != hub.selectedId else { return }
        withAnimation(.easeOut(duration: 0.26)) {
            hub.select(id)
        }
    }

    private func startPip() {
        pip.start()
        if pip.isStarting || pip.isActive {
            showToast("画中画已启动，显示：" + hub.selected.label, .ok)
        } else if !pip.status.contains("正在启动") {
            // 系统还没就绪时 status 是"正在启动…"：就绪的瞬间会自动开，不算错误
            showToast(pip.status, .error)
        }
    }

    private func stopPip() {
        pip.stop()
        showToast("画中画已收起", .ok)
    }

    private func startSync(source: Int) {
        guard !syncing else { return }
        syncing = true
        syncSource = source
        syncStartedAt = Date()
        syncDone = false
        if source == 2 {
            pullLoading = true
            withAnimation(.spring(response: 0.45, dampingFraction: 0.7)) { pull = 44 }
        }
        hub.refreshAll()
        // 兜底：万一某一路一直不收工，30 秒后也照样收尾，界面不会卡在"校时中"
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) {
            if syncing { finishSync() }
        }
    }

    private func finishSync() {
        // 至少转满 0.5 秒，别一闪而过
        let wait = max(0, 0.5 - Date().timeIntervalSince(syncStartedAt))
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) {
            guard syncing else { return }
            syncing = false
            if pullLoading {
                pullLoading = false
                withAnimation(.spring(response: 0.45, dampingFraction: 0.7)) { pull = 0 }
            }
            syncDone = true
            // 有源没校上时不能报"已重新校时"：界面上还挂着占位符
            let missing = hub.clocks.filter { $0.utcMsOrNil() == nil }.count
            if missing == 0 {
                showToast("三路已重新校时", .ok)
            } else {
                showToast("校时结束，还有 \(missing) 路没校上", .error)
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.7) { syncDone = false }
        }
    }

    private func showToast(_ text: String, _ kind: ToastItem.Kind) {
        withAnimation(.spring(response: 0.4, dampingFraction: 0.7)) {
            toast = ToastItem(text: text, kind: kind)
        }
    }

    // MARK: - 轻提示

    @ViewBuilder
    private var toastLayer: some View {
        if let item = toast {
            GlassToast(text: item.text, kind: item.kind, tone: s.srcColor)
                .id(item.id)
                .padding(.top, 52)
                .transition(.move(edge: .top).combined(with: .opacity))
                .onTapGesture {
                    withAnimation(.easeIn(duration: 0.2)) { toast = nil }
                }
                .onAppear {
                    let id = item.id
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) {
                        withAnimation(.easeIn(duration: 0.2)) {
                            if toast?.id == id { toast = nil }
                        }
                    }
                }
        }
    }

    // MARK: - 外观抽屉

    private func openSheet() {
        withAnimation(.timingCurve(0.32, 0.72, 0, 1, duration: 0.32)) { sheetOpen = true }
    }

    private func closeSheet() {
        withAnimation(.timingCurve(0.32, 0.72, 0, 1, duration: 0.32)) { sheetOpen = false }
    }

    private var scaleIndex: Binding<Int> {
        Binding(get: { scaleSteps.firstIndex(of: scalePct) ?? 2 },
                set: { scalePct = scaleSteps[$0] })
    }

    private var alphaIndex: Binding<Int> {
        Binding(get: { alphaSteps.firstIndex(of: alphaPct) ?? 3 },
                set: { alphaPct = alphaSteps[$0] })
    }

    /// 旧版本存的值不在五档里：先对齐到最近的一档
    private func normalizeLook() {
        if !scaleSteps.contains(scalePct) {
            scalePct = scaleSteps.min(by: { abs($0 - scalePct) < abs($1 - scalePct) }) ?? 100
        }
        if !alphaSteps.contains(alphaPct) {
            alphaPct = alphaSteps.min(by: { abs($0 - alphaPct) < abs($1 - alphaPct) }) ?? 90
        }
    }

    private var sheet: some View {
        ScrollView {
        VStack(spacing: 0) {
            Capsule()
                .fill(Color.white.opacity(0.22))
                .frame(width: 36, height: 5)
                .padding(.bottom, 8)

            HStack {
                Text("悬浮卡片外观")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Palette.t1)
                Spacer(minLength: 0)
                Button {
                    closeSheet()
                } label: {
                    Text("完成")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(s.srcColor)
                        .frame(minWidth: 44, minHeight: 36)
                }
                .buttonStyle(.plain)
            }
            .frame(height: 36)

            Text("画中画窗口的大小和位置由系统控制；不透明度与锁定只对应用内悬浮卡片生效")
                .font(.system(size: 11))
                .foregroundStyle(Palette.t3)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 6)

            // 预览
            ZStack {
                RadialGradient(colors: [Color(red: 43 / 255.0, green: 49 / 255.0, blue: 64 / 255.0),
                                       Color(red: 23 / 255.0, green: 26 / 255.0, blue: 34 / 255.0),
                                       Color(red: 13 / 255.0, green: 15 / 255.0, blue: 20 / 255.0)],
                               center: UnitPoint(x: 0.2, y: 0), startRadius: 0, endRadius: 260)
                PipCardPreview(name: s.name, srcColor: s.srcColor, dotColor: s.dot,
                               hm: s.hm, sec: s.sec, ms: s.ms, down: s.down,
                               scale: CGFloat(scalePct) / 100, showMs: showMs)
            }
            .frame(maxWidth: .infinity)
            .frame(minHeight: 128)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .padding(.top, 8)

            field("字号", value: scalePct) {
                NotchSlider(labels: scaleSteps, index: scaleIndex, tint: s.srcColor)
            }
            field("不透明度", value: alphaPct) {
                NotchSlider(labels: alphaSteps, index: alphaIndex, tint: s.srcColor)
            }

            VStack(spacing: 0) {
                Rectangle().fill(Color.white.opacity(0.1)).frame(height: 1).padding(.top, 6)
                SwitchRow(title: "显示毫秒", isOn: $showMs, tint: s.srcColor)
                Rectangle().fill(Color.white.opacity(0.1)).frame(height: 1)
                SwitchRow(title: "应用内悬浮卡片（仅本 App 前台可见，可拖动）", isOn: $inAppFloating, tint: s.srcColor)
                Rectangle().fill(Color.white.opacity(0.1)).frame(height: 1)
                SwitchRow(title: "锁定位置（防止误拖）", isOn: $locked, tint: s.srcColor, enabled: inAppFloating)
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 8)
        .padding(.bottom, 34)
        .frame(maxWidth: .infinity)
        }
        .glass(TopRounded(radius: 28),
               top: Color(red: 66 / 255.0, green: 66 / 255.0, blue: 72 / 255.0),
               bottom: Color(red: 30 / 255.0, green: 30 / 255.0, blue: 33 / 255.0),
               rim: 0.4, material: false)
    }

    /// 抽屉里的一项：左边名字，右边当前值，下面是控件
    @ViewBuilder
    private func field<C: View>(_ title: String, value: Int, @ViewBuilder control: () -> C) -> some View {
        VStack(spacing: 0) {
            HStack {
                Text(title)
                    .font(.system(size: 14))
                    .foregroundStyle(Palette.t2)
                Spacer(minLength: 0)
                Text("\(value)%")
                    .font(.system(size: 13, weight: .semibold, design: .monospaced))
                    .foregroundStyle(Palette.t1)
            }
            .padding(.top, 12)
            control()
        }
    }
}
