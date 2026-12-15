import SwiftUI
import Foundation

// MARK: - 源色光晕

/// 玻璃下面要有东西才显得出材质。三团柔光集中在下半屏（玻璃控件所在处）和右上角校时钮后面，
/// 时钟数字背后保持纯黑。移动极慢（26 秒一个来回），每 0.1 秒才重画一次，几乎不耗电。
struct Aura: View {
    let src: Color
    let accent: Color
    @State private var startedAt = Date()

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.1)) { timeline in
            GeometryReader { geo in
                let t = CGFloat(timeline.date.timeIntervalSince(startedAt))
                let p = (t.truncatingRemainder(dividingBy: 52)) / 26
                let lin: CGFloat = p > 1 ? 2 - p : p
                let e = lin * lin * (3 - 2 * lin)
                let dx = -14 + 30 * e
                let dy = 10 - 22 * e
                let w = geo.size.width
                let h = geo.size.height
                ZStack {
                    blob(src, 0.28, cx: w * 0.46 + dx, cy: h * 0.66 + dy, w: w * 440 / 390, h: h * 320 / 844)
                    blob(accent, 0.2, cx: w * 0.06 - dx, cy: h * 0.94 - dy, w: w * 320 / 390, h: h * 280 / 844)
                    blob(src, 0.16, cx: w * 0.94 + dx * 0.6, cy: h * 0.09 + dy * 0.6, w: w * 240 / 390, h: h * 220 / 844)
                }
            }
        }
        .allowsHitTesting(false)
    }

    private func blob(_ c: Color, _ a: Double, cx: CGFloat, cy: CGFloat, w: CGFloat, h: CGFloat) -> some View {
        Circle()
            .fill(RadialGradient(colors: [c.opacity(a), c.opacity(0)], center: .center, startRadius: 0, endRadius: w / 2))
            .frame(width: w, height: w)
            .scaleEffect(x: 1, y: h / w, anchor: .center)
            .position(x: cx, y: cy)
    }
}

// MARK: - 主时钟

/// 源名一行、时:分 小字、秒.毫秒 大字（毫秒用当前源的颜色）。时钟是内容层，不做玻璃。
/// 秒字号按屏宽收 —— 原型实测 "58.312" 的字宽是 3.276em：min(96, (屏宽 - 44) / 3.276)；
/// 高度不够时再收一点，保证整块都在可视区域里。
struct ClockSection: View {
    let name: String
    let srcColor: Color
    let dotColor: Color
    let hm: String
    let sec: String
    let ms: String
    let showMs: Bool
    let down: Bool
    let syncing: Bool

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            let want = min(96, (w + 36 - 44) / 3.276)
            let size = max(8, min(want, (h - 72) / 1.2))
            VStack(spacing: 0) {
                HStack(spacing: 7) {
                    Circle()
                        .fill(dotColor)
                        .frame(width: 8, height: 8)
                        .opacity(syncing ? 0.3 : 1)
                        .animation(.easeInOut(duration: 1).repeatForever(autoreverses: true), value: syncing)
                    Text(name)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(srcColor)
                }
                Text(hm)
                    .font(.system(size: 28, weight: .semibold, design: .monospaced))
                    .foregroundStyle(Palette.t2)
                    .padding(.top, 14)
                HStack(spacing: 0) {
                    Text(sec).foregroundStyle(Palette.t1)
                    if showMs {
                        Text(ms).foregroundStyle(srcColor)
                    }
                }
                .font(.system(size: size, weight: .bold, design: .monospaced))
                .padding(.top, 6)
                .opacity(down ? 0.45 : 1)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            // 换源时整块淡入一下，提示"换源了"
            .id(name)
            .transition(.opacity)
        }
    }
}

// MARK: - 选源胶囊

/// 三枚玻璃胶囊：只看 秒.毫秒，三路差多少一眼可比。
/// 选中的那一枚下面垫一块带源色的底：带弹簧滑到新位置、挤压一下，右上角落勾。
/// 运行中（锁定）不能换源，未选中的两枚变淡。
struct SourcePills: View {
    let pills: [ScreenState.Pill]
    let selected: Int
    let locked: Bool
    var onSelect: (Int) -> Void

    @State private var squash: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            let gap: CGFloat = 8
            let w = (geo.size.width - gap * 2) / 3
            let selColor = selected >= 0 && selected < pills.count ? pills[selected].color : Palette.t1
            ZStack(alignment: .topLeading) {
                // 选源底：实色（源色 + 深底），垫在玻璃胶囊下面
                RoundedRectangle(cornerRadius: 30, style: .continuous)
                    .fill(Palette.darken(selColor, 0.7))
                    .shadow(color: selColor.opacity(0.3), radius: 12, x: 0, y: 8)
                    .frame(width: w, height: 60)
                    .scaleEffect(x: 1 + 0.07 * squash, y: 1 - 0.07 * squash)
                    .overlay(alignment: .topTrailing) {
                        ZStack {
                            Circle().fill(selColor)
                            Image(systemName: "checkmark")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(.black)
                        }
                        .frame(width: 18, height: 18)
                        .offset(x: 7, y: -7)
                    }
                    .offset(x: CGFloat(selected) * (w + gap))
                    .animation(.spring(response: 0.45, dampingFraction: 0.62), value: selected)

                HStack(spacing: gap) {
                    ForEach(pills.indices, id: \.self) { i in
                        let pill = pills[i]
                        Button {
                            onSelect(i)
                        } label: {
                            VStack(spacing: 3) {
                                Text(pill.name)
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(i == selected ? Palette.lighten(pill.color, 0.55)
                                                                  : Color.white.opacity(0.78))
                                Text(pill.sec)
                                    .font(.system(size: 15, weight: .medium, design: .monospaced))
                                    .foregroundStyle(.white)
                            }
                            .frame(maxWidth: .infinity)
                            .frame(height: 60)
                            .glass(Capsule(), rim: 0.34)
                            .opacity(locked && i != selected ? 0.4 : 1)
                        }
                        .buttonStyle(PillPressStyle())
                    }
                }
            }
        }
        .frame(height: 60)
        .onChange(of: selected) { _ in
            withAnimation(.easeOut(duration: 0.2)) { squash = 1 }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                withAnimation(.easeOut(duration: 0.3)) { squash = 0 }
            }
        }
    }
}

// MARK: - 可信度卡

/// 一张烟色玻璃，两行：三源互差、本机墙钟偏差。每行左边一枚小圆徽，文字和徽都按可信度着色。
struct TrustCard: View {
    let crossText: String
    let crossTone: Tone
    let skewText: String
    let skewTone: Tone

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            row(crossText, crossTone)
            row(skewText, skewTone)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 13)
        .frame(maxWidth: .infinity, alignment: .leading)
        .glass(RoundedRectangle(cornerRadius: 22, style: .continuous),
               top: Color(red: 48 / 255.0, green: 48 / 255.0, blue: 52 / 255.0).opacity(0.62),
               bottom: Color(red: 24 / 255.0, green: 24 / 255.0, blue: 26 / 255.0).opacity(0.62),
               rim: 0.28)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(crossText + "；" + skewText)
    }

    private func row(_ text: String, _ tone: Tone) -> some View {
        HStack(spacing: 9) {
            ZStack {
                Circle()
                    .fill(tone == .muted ? Color.white.opacity(0.12) : tone.color.opacity(0.22))
                Image(systemName: tone.symbol)
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(tone.color)
            }
            .frame(width: 18, height: 18)
            Text(text)
                .font(.system(size: 13))
                .foregroundStyle(tone.color)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
        }
        .frame(height: 18)
    }
}

// MARK: - 主按钮

/// 一个按钮两种状态。
///  · 启动 = 带源色的玻璃胶囊，点一下就启动；
///  · 滑动收起 = 玻璃轨道 + 红色玻璃珠，要滑到 88% 以上才收 —— 轻点、拖到一半松手、往回拖都只是弹回。
///    抢购时手滑不能把浮窗收掉，所以只看距离，不看速度。
struct MainButton: View {
    enum Mode: Equatable {
        case start
        case slide
    }

    let mode: Mode
    let color: Color
    let startText: String
    let slideText: String
    var onStart: () -> Void
    var onStop: () -> Void
    var onHint: () -> Void

    @State private var knobX: CGFloat = 0
    @State private var knobAtDown: CGFloat = 0
    @State private var decided = false
    @State private var dragging = false
    @State private var moved = false
    @State private var done = false
    @State private var pressed = false
    @State private var hintOn = false

    private let knob: CGFloat = 42
    private let pad: CGFloat = 8
    private let end: CGFloat = 0.88

    private let beadTop = Color(red: 1.0, green: 0.506, blue: 0.467)     // #FF8177
    private let beadBottom = Color(red: 0.898, green: 0.2, blue: 0.165)  // #E5332A
    private let doneTop = Color(red: 1.0, green: 0.4, blue: 0.357)       // #FF665B

    var body: some View {
        GeometryReader { geo in
            let full = geo.size.width
            let h = geo.size.height
            let maxX = max(0, full - knob - pad * 2)
            let p = maxX > 0 ? min(max(knobX / maxX, 0), 1) : 0
            let w = done ? h : full

            ZStack {
                if done {
                    Capsule()
                        .fill(LinearGradient(colors: [doneTop, beadBottom], startPoint: .top, endPoint: .bottom))
                        .overlay(Capsule().stroke(Color.white.opacity(0.14), lineWidth: 1))
                        .shadow(color: Palette.danger.opacity(0.5), radius: 14, x: 0, y: 10)
                } else if mode == .start {
                    Capsule()
                        .fill(LinearGradient(colors: [Palette.lighten(color, 0.04), color.opacity(0.72)],
                                             startPoint: .top, endPoint: .bottom))
                        .overlay(Capsule().stroke(rim(0.9), lineWidth: 1))
                        .shadow(color: color.opacity(0.34), radius: 17, x: 0, y: 14)
                } else {
                    ZStack(alignment: .leading) {
                        Capsule().fill(Material.ultraThinMaterial)
                        Capsule().fill(LinearGradient(colors: [Color.white.opacity(0.13), Color.white.opacity(0.04)],
                                                      startPoint: .top, endPoint: .bottom))
                        // 红色填充：跟着停止钮走
                        if knobX > 0 {
                            Capsule()
                                .fill(LinearGradient(colors: [Palette.danger.opacity(0.55), Palette.danger.opacity(0.26)],
                                                     startPoint: .leading, endPoint: .trailing))
                                .frame(width: pad + knob + knobX)
                        }
                    }
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(rim(0.45), lineWidth: 1))
                    .shadow(color: .black.opacity(0.45), radius: 16, x: 0, y: 12)
                }

                // 停止钮：红色玻璃珠
                if mode == .slide && !done {
                    ZStack {
                        Circle().fill(LinearGradient(colors: [beadTop, beadBottom], startPoint: .top, endPoint: .bottom))
                        Circle().stroke(rim(0.95), lineWidth: 1)
                        Image(systemName: "stop.fill")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(.white)
                    }
                    .frame(width: knob, height: knob)
                    .shadow(color: Palette.danger.opacity(0.5), radius: 7, x: 0, y: 4)
                    .scaleEffect(dragging ? 0.94 : 1)
                    .offset(x: -full / 2 + pad + knob / 2 + knobX)
                }

                // 收拢后的勾
                if done {
                    Image(systemName: "checkmark")
                        .font(.system(size: 24, weight: .bold))
                        .foregroundStyle(.white)
                }

                // 文案
                if !done {
                    if mode == .start {
                        HStack(spacing: 8) {
                            Image(systemName: "rectangle.inset.bottomright.filled")
                                .font(.system(size: 17, weight: .medium))
                            Text(startText)
                        }
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(Color(red: 0.04, green: 0.04, blue: 0.04))
                    } else {
                        HStack(spacing: 3) {
                            Text(slideText)
                            ForEach(0..<3, id: \.self) { i in
                                if dragging {
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 13, weight: .bold))
                                        .opacity(Double(min(max(0.35 + p * 2 - CGFloat(i) * 0.38, 0.2), 1)))
                                } else {
                                    // 空闲：三个箭头依次亮起
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 13, weight: .bold))
                                        .opacity(hintOn ? 1 : 0.2)
                                        .animation(.easeInOut(duration: 1.6).repeatForever(autoreverses: true)
                                            .delay(Double(i) * 0.16), value: hintOn)
                                }
                            }
                        }
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(Color(red: 0.96, green: 0.96, blue: 0.97))
                        // 滑动提示：在滑块到达前完全淡出
                        .opacity(Double(min(max(1 - p * 4.5, 0), 1)))
                    }
                }
            }
            .frame(width: w, height: h)
            .frame(width: full, height: h)
            .scaleEffect(mode == .start && pressed ? 0.97 : 1)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in changed(v, maxX: maxX) }
                    .onEnded { _ in ended(maxX: maxX) }
            )
            .animation(.spring(response: 0.45, dampingFraction: 0.68), value: mode)
            .animation(.spring(response: 0.4, dampingFraction: 0.75), value: done)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(mode == .start ? startText : slideText)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction {
                if mode == .start {
                    onStart()
                } else if !done {
                    confirm(maxX: maxX)
                }
            }
        }
        .frame(height: 58)
        .onAppear { hintOn = true }
        .onChange(of: mode) { _ in
            knobX = 0
            done = false
        }
    }

    /// 高光描边：左上最亮，中段几乎消失，右下再亮一点
    private func rim(_ a: Double) -> LinearGradient {
        LinearGradient(colors: [Color.white.opacity(a), Color.white.opacity(a * 0.16),
                                Color.white.opacity(a * 0.06), Color.white.opacity(a * 0.45)],
                       startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    private func changed(_ v: DragGesture.Value, maxX: CGFloat) {
        if done { return }
        if mode == .start {
            if !pressed {
                withAnimation(.easeOut(duration: 0.05)) { pressed = true }
            }
            if abs(v.translation.width) > 12 { moved = true }
            return
        }
        if !decided {
            decided = true
            if v.startLocation.x <= pad + knob + knobX + 8 {
                dragging = true
                knobAtDown = knobX
            }
        }
        if dragging {
            let x = knobAtDown + v.translation.width
            if abs(x - knobX) > 3 { moved = true }
            if x < 0 {
                knobX = x * 0.35
            } else if x > maxX {
                // 橡皮筋：拉过之后越拉越费劲
                knobX = maxX + CGFloat(1 - exp(-Double(x - maxX) / 20)) * 20
            } else {
                knobX = x
            }
        } else if abs(v.translation.width) > 12 {
            moved = true
        }
    }

    private func ended(maxX: CGFloat) {
        if dragging {
            dragging = false
            if knobX >= maxX * end {
                confirm(maxX: maxX)
            } else {
                withAnimation(.spring(response: 0.45, dampingFraction: 0.62)) { knobX = 0 }
            }
        } else if !moved && !done {
            if mode == .start {
                onStart()
            } else {
                onHint()
            }
        }
        withAnimation(.easeOut(duration: 0.25)) { pressed = false }
        decided = false
        moved = false
    }

    /// 滑到底：整条收成一个红圆，打勾；0.9 秒后通知外面收起
    private func confirm(maxX: CGFloat) {
        withAnimation(.spring(response: 0.4, dampingFraction: 0.75)) {
            knobX = maxX
            done = true
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) {
            onStop()
            withAnimation(.spring(response: 0.45, dampingFraction: 0.7)) {
                done = false
                knobX = 0
            }
        }
    }
}

// MARK: - 校时钮与下拉指示

/// 右上角的校时钮：一枚小玻璃圆钮，里面是会转的刷新箭头。
/// 空闲 = 灰；校时中 = 源色并旋转；校时完成 = 绿。下拉发起校时期间它变淡（正忙）。
struct SyncMiniButton: View {
    enum Phase: Equatable {
        case idle
        case loading
        case done
    }

    let state: Phase
    let busy: Bool
    let color: Color
    var onTap: () -> Void

    @State private var spin = false
    @State private var pressed = false

    var body: some View {
        Button {
            onTap()
        } label: {
            Image(systemName: "arrow.clockwise")
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(tint)
                .rotationEffect(.degrees(spin ? 360 : 0))
                .animation(state == .loading
                            ? .linear(duration: 0.7).repeatForever(autoreverses: false)
                            : .default, value: spin)
                .frame(width: 36, height: 36)
                .glass(Circle(), rim: 0.34)
                .opacity(busy ? 0.45 : 1)
                .scaleEffect(pressed ? 0.88 : 1)
        }
        .buttonStyle(PressStyle { on in pressed = on })
        .onChange(of: state) { s in
            if s == .loading {
                spin = false
                DispatchQueue.main.async { spin = true }
            } else {
                spin = false
            }
        }
        .accessibilityLabel("立即校时")
    }

    private var tint: Color {
        switch state {
        case .loading: return color
        case .done: return Palette.ok
        case .idle: return Palette.t2
        }
    }
}

/// 下拉校时的指示：一枚小玻璃圆钮，藏在内容下移后露出的空隙里。
/// 随下拉距离出现并转到位；拉过阈值箭头变源色（松手就校时）；校时中一直转。
struct PullIndicator: View {
    let pull: CGFloat
    let loading: Bool
    let color: Color

    @State private var spin = false

    var body: some View {
        let p = min(max(pull / 56, 0), 1)
        let o = min(max(pull / 30, 0), 1)
        let ready = pull > 45
        Image(systemName: "arrow.clockwise")
            .font(.system(size: 17, weight: .medium))
            .foregroundStyle(ready || loading ? color : Palette.t1)
            .rotationEffect(.degrees(loading ? (spin ? 360 : 0) : Double((p - 0.8) * 270)))
            .animation(loading ? .linear(duration: 0.8).repeatForever(autoreverses: false) : nil, value: spin)
            .frame(width: 36, height: 36)
            .glass(Circle(), rim: 0.42)
            .opacity(loading ? 1 : Double(o))
            .scaleEffect(loading ? 1 : 0.6 + 0.4 * o)
            .onChange(of: loading) { on in
                if on {
                    spin = false
                    DispatchQueue.main.async { spin = true }
                } else {
                    spin = false
                }
            }
            .allowsHitTesting(false)
    }
}

// MARK: - 外观入口

struct LookEntry: View {
    let title: String
    let summary: String
    var onTap: () -> Void

    @State private var pressed = false

    var body: some View {
        Button {
            onTap()
        } label: {
            HStack(spacing: 10) {
                Text(title)
                    .font(.system(size: 14))
                    .foregroundStyle(Palette.t1)
                Spacer(minLength: 0)
                Text(summary)
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundStyle(Palette.t3)
                    .multilineTextAlignment(.trailing)
                    .lineLimit(2)
            }
            .padding(.horizontal, 16)
            .frame(height: 52)
            .glass(Capsule(), rim: 0.3)
            .scaleEffect(pressed ? 0.985 : 1)
        }
        .buttonStyle(PressStyle { on in pressed = on })
    }
}

// MARK: - 档位滑块

/// 五档（字号 70/85/100/120/140，不透明度 60/70/80/90/100）。拖动时滑块变宽；松手停在最近的一档。
struct NotchSlider: View {
    let labels: [Int]
    @Binding var index: Int
    let tint: Color

    @State private var dragging = false

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let step = (w - 40) / CGFloat(max(labels.count - 1, 1))
            let x = 20 + CGFloat(index) * step
            VStack(spacing: 0) {
                // 档位标签：当前档用源色加粗并上移 2
                ZStack {
                    ForEach(labels.indices, id: \.self) { i in
                        Text("\(labels[i])")
                            .font(.system(size: 12, weight: i == index ? .bold : .regular, design: .monospaced))
                            .foregroundStyle(i == index ? tint : Palette.t3)
                            .offset(y: i == index ? -2 : 0)
                            .position(x: 20 + CGFloat(i) * step, y: 12)
                    }
                }
                .frame(height: 24)

                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.14))
                    // 已选部分：原型是 28% 的橙色调（压在灰轨上发棕），这里用更鲜明的源色渐变
                    Capsule()
                        .fill(LinearGradient(colors: [tint.opacity(0.85), tint.opacity(0.5)],
                                             startPoint: .leading, endPoint: .trailing))
                        .frame(width: x + 17)
                    ForEach(labels.indices, id: \.self) { i in
                        Circle()
                            .fill(Palette.t2.opacity(0.55))
                            .frame(width: 4, height: 4)
                            .offset(x: 20 + CGFloat(i) * step - 2)
                    }
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(Color.white)
                        .frame(width: dragging ? 44 : 34, height: 28)
                        .shadow(color: .black.opacity(0.5), radius: 8, x: 0, y: 4)
                        .scaleEffect(dragging ? 0.96 : 1)
                        .offset(x: x - (dragging ? 22 : 17))
                        .animation(.spring(response: 0.4, dampingFraction: 0.7), value: index)
                        .animation(.spring(response: 0.3, dampingFraction: 0.7), value: dragging)
                }
                .frame(height: 34)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { v in
                            if !dragging { dragging = true }
                            pick(v.location.x, step: step)
                        }
                        .onEnded { _ in dragging = false }
                )
            }
        }
        .frame(height: 58)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("档位")
        .accessibilityValue(labels[min(max(index, 0), labels.count - 1)].description + "%")
        .accessibilityAdjustableAction { dir in
            switch dir {
            case .increment: index = min(index + 1, labels.count - 1)
            case .decrement: index = max(index - 1, 0)
            @unknown default: break
            }
        }
    }

    private func pick(_ px: CGFloat, step: CGFloat) {
        let raw = (px - 20) / step
        // 过了中点再多一点才换档，拖到边界时不会来回抖
        guard abs(raw - CGFloat(index)) > 0.6 else { return }
        let next = Int(raw.rounded())
        index = min(max(next, 0), labels.count - 1)
    }
}

// MARK: - 墨水开关

/// 打开时源色从滑块处晕开，滑块挤一下，三滴墨溅出去。尺寸按原型的 em 换算（1em = 6.6）。
struct InkSwitch: View {
    @Binding var isOn: Bool
    let tint: Color

    @State private var splash: CGFloat = 0
    @State private var splashOn = false

    private let em: CGFloat = 6.6

    var body: some View {
        let w = 8.4 * em
        let h = 4.6 * em
        ZStack {
            Capsule().fill(Color.white.opacity(0.14))

            // 源色填充：一个以滑块处为圆心的圆，从轨道里"晕"出来
            Circle()
                .fill(tint)
                .frame(width: (isOn ? 16 : 0.02) * em)
                .offset(x: (isOn ? 6.1 : 2.3) * em - w / 2)
                .mask(Capsule())

            // 三滴飞溅的墨
            if splashOn {
                ForEach(0..<3, id: \.self) { i in
                    let a = Double(-60 + i * 60) * Double.pi / 180
                    let r = CGFloat(2.2 + Double(i) * 0.4)
                    Circle()
                        .fill(tint)
                        .frame(width: 0.5 * em, height: 0.5 * em)
                        .scaleEffect(1 - 0.99 * splash)
                        .offset(x: -1.9 * em + CGFloat(cos(a)) * r * em * splash,
                                y: CGFloat(sin(a)) * 1.4 * em * splash)
                }
            }

            // 滑块 + 里面的墨滴
            Circle()
                .fill(Color.white)
                .frame(width: 3.6 * em, height: 3.6 * em)
                .shadow(color: .black.opacity(0.45), radius: 5, x: 0, y: 3)
                .overlay(
                    Circle()
                        .fill(tint)
                        .frame(width: 1.2 * em, height: 1.2 * em)
                        .scaleEffect(isOn ? 0.01 : 1)
                )
                .offset(x: (isOn ? 3.8 : 0) * em - (w - 3.6 * em) / 2)
        }
        .frame(width: w, height: h)
        .animation(.spring(response: 0.42, dampingFraction: 0.62), value: isOn)
        .onChange(of: isOn) { on in
            if !on {
                splashOn = false
                return
            }
            var t = Transaction()
            t.animation = nil
            withTransaction(t) {
                splash = 0
                splashOn = true
            }
            withAnimation(.easeOut(duration: 0.46)) { splash = 1 }
        }
    }
}

/// 开关行：整行可点
struct SwitchRow: View {
    let title: String
    @Binding var isOn: Bool
    let tint: Color
    var enabled: Bool = true

    var body: some View {
        HStack {
            Text(title)
                .font(.system(size: 14))
                .foregroundStyle(Palette.t2)
            Spacer(minLength: 12)
            InkSwitch(isOn: $isOn, tint: tint)
        }
        .frame(minHeight: 48)
        .contentShape(Rectangle())
        .onTapGesture {
            withAnimation(.spring(response: 0.42, dampingFraction: 0.62)) { isOn.toggle() }
        }
        .opacity(enabled ? 1 : 0.4)
        .allowsHitTesting(enabled)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityValue(isOn ? "开" : "关")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { isOn.toggle() }
    }
}

// MARK: - 轻提示

/// 一枚玻璃胶囊，出现在屏幕上方空白处（不压底部主按钮）
struct GlassToast: View {
    let text: String
    let kind: ToastItem.Kind
    let tone: Color

    var body: some View {
        HStack(spacing: 10) {
            ZStack {
                Circle().fill(tint.opacity(0.24))
                Circle().stroke(tint.opacity(0.55), lineWidth: 1)
                Image(systemName: symbol)
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(tint)
            }
            .frame(width: 30, height: 30)
            Text(text)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Palette.t1)
                .lineLimit(1)
        }
        .padding(.leading, 8)
        .padding(.trailing, 18)
        .frame(height: 46)
        .glass(Capsule(), top: Color.white.opacity(0.2), bottom: Color.white.opacity(0.08), rim: 0.6)
        .shadow(color: .black.opacity(0.55), radius: 22, x: 0, y: 18)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
    }

    private var tint: Color {
        switch kind {
        case .ok: return Palette.ok
        case .hint: return tone
        case .error: return Palette.danger
        }
    }

    private var symbol: String {
        switch kind {
        case .ok: return "checkmark"
        case .hint: return "arrow.right"
        case .error: return "exclamationmark"
        }
    }
}

struct ToastItem: Identifiable, Equatable {
    enum Kind: Equatable {
        case ok
        case hint
        case error
    }

    let id = UUID()
    let text: String
    let kind: Kind
}

// MARK: - 抽屉里的预览

/// 画中画卡片的样子：不透明黑底、状态点 + 源名（源色）、时间（毫秒用源色）
struct PipCardPreview: View {
    let name: String
    let srcColor: Color
    let dotColor: Color
    let hm: String
    let sec: String
    let ms: String
    let down: Bool
    let scale: CGFloat
    let showMs: Bool

    var body: some View {
        VStack(spacing: 2) {
            HStack(spacing: 7) {
                Circle().fill(dotColor).frame(width: 8, height: 8)
                Text(name)
                    .font(.system(size: 13 * scale, weight: .semibold))
                    .foregroundStyle(srcColor)
            }
            HStack(spacing: 0) {
                Text(hm + ":" + sec)
                    .foregroundStyle(down ? Palette.warn : Palette.t1)
                if showMs {
                    Text(ms)
                        .foregroundStyle(down ? Palette.warn : srcColor)
                }
            }
            .font(.system(size: 32 * scale, weight: .bold, design: .monospaced))
            .lineLimit(1)
            .minimumScaleFactor(0.5)
        }
        .padding(.horizontal, 16)
        .frame(width: 264, height: 96)
        .background(
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .fill(Color.black)
                .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .stroke(Color.white.opacity(0.16), lineWidth: 1))
        )
    }
}
