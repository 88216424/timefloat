import SwiftUI

/// 应用内悬浮卡片（只显示选中的那一路，可拖动）。外观跟主界面的玻璃控件是一套。
struct FloatingClockOverlay: View {
    @ObservedObject var hub: ClockHub
    @AppStorage("inAppFloating") private var enabled = false
    @AppStorage("floatX") private var savedX = 20.0
    @AppStorage("floatY") private var savedY = 180.0
    @AppStorage("floatScale") private var scalePct = 100
    @AppStorage("floatAlpha") private var alphaPct = 90
    @AppStorage("floatMs") private var showMs = true
    @AppStorage("floatLock") private var locked = false
    @State private var drag = CGSize.zero

    var body: some View {
        GeometryReader { geo in
            if enabled {
                let s = hub.state
                let scale = CGFloat(scalePct) / 100
                // 夹取范围要防"反过来"：窄屏/分屏时 geo.width - 90 可能小于 90
                let halfW: CGFloat = 90
                let halfH: CGFloat = 50
                let xMax = max(halfW, geo.size.width - halfW)
                let yMax = max(halfH, geo.size.height - halfH)
                let curX = min(max(CGFloat(savedX) + drag.width, halfW), xMax)
                let curY = min(max(CGFloat(savedY) + drag.height, halfH), yMax)

                VStack(spacing: 2) {
                    HStack(spacing: 7) {
                        Circle().fill(s.dot).frame(width: 8, height: 8)
                        Text(s.name)
                            .font(.system(size: 13 * scale, weight: .semibold))
                            .foregroundStyle(s.srcColor)
                    }
                    // 只显示源名 + 时间，别的都不放
                    HStack(spacing: 0) {
                        Text(s.hm + ":" + s.sec)
                            .foregroundStyle(s.down ? Palette.warn : Palette.t1)
                        if showMs {
                            Text(s.ms)
                                .foregroundStyle(s.down ? Palette.warn : s.srcColor)
                        }
                    }
                    .font(.system(size: 40 * scale, weight: .bold, design: .monospaced))
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                }
                .padding(.horizontal, 18)
                .padding(.top, 12)
                .padding(.bottom, 8)
                .frame(maxWidth: geo.size.width - 36)
                .glass(RoundedRectangle(cornerRadius: 26, style: .continuous),
                       top: Color(red: 40 / 255.0, green: 40 / 255.0, blue: 44 / 255.0).opacity(0.74),
                       bottom: Color(red: 18 / 255.0, green: 18 / 255.0, blue: 20 / 255.0).opacity(0.7),
                       rim: 0.5)
                .shadow(color: .black.opacity(0.6), radius: 20, x: 0, y: 16)
                .opacity(Double(alphaPct) / 100)
                .position(x: curX, y: curY)
                .gesture(
                    DragGesture()
                        .onChanged { v in
                            if !locked { drag = v.translation }
                        }
                        .onEnded { _ in
                            guard !locked else { return }
                            savedX = Double(min(max(CGFloat(savedX) + drag.width, halfW), xMax))
                            savedY = Double(min(max(CGFloat(savedY) + drag.height, halfH), yMax))
                            drag = .zero
                        }
                )
            }
        }
        .allowsHitTesting(enabled)
    }
}
