import SwiftUI
import UIKit

/// 方案 C「一屏」的调色板：纯黑底、三路源色、玻璃用的白度。
/// 与 Android 端 ui/Palette.kt 一一对应；原型里散在 CSS 变量中的颜色都收在这里。
enum Palette {
    static let bg = Color.black
    static let t1 = Color.white
    static let t2 = Color(red: 0xA1 / 255.0, green: 0xA1 / 255.0, blue: 0xAA / 255.0)        // #A1A1AA
    static let t3 = Color(red: 0x6E / 255.0, green: 0x6E / 255.0, blue: 0x76 / 255.0)        // #6E6E76
    static let ok = Color(red: 0x30 / 255.0, green: 0xD1 / 255.0, blue: 0x58 / 255.0)        // #30D158
    static let warn = Color(red: 0xFF / 255.0, green: 0xD6 / 255.0, blue: 0x0A / 255.0)      // #FFD60A
    static let danger = Color(red: 0xFF / 255.0, green: 0x45 / 255.0, blue: 0x3A / 255.0)    // #FF453A

    // 三路源色：北京 / 淘宝 / 京东
    static let srcBj = Color(red: 0x34 / 255.0, green: 0xC7 / 255.0, blue: 0x59 / 255.0)     // #34C759
    static let srcTb = Color(red: 0xFF / 255.0, green: 0x8A / 255.0, blue: 0x45 / 255.0)     // #FF8A45
    static let srcJd = Color(red: 0xFF / 255.0, green: 0x6B / 255.0, blue: 0x61 / 255.0)     // #FF6B61

    // 光晕第二团用的陪衬色（每个源一种，冷暖搭配）
    static let accentBj = Color(red: 0x0A / 255.0, green: 0x84 / 255.0, blue: 0xFF / 255.0)  // #0A84FF
    static let accentTb = Color(red: 0xFF / 255.0, green: 0x2D / 255.0, blue: 0x92 / 255.0)  // #FF2D92
    static let accentJd = Color(red: 0xFF / 255.0, green: 0x9F / 255.0, blue: 0x0A / 255.0)  // #FF9F0A

    static func src(_ id: String) -> Color {
        switch id {
        case "bj": return srcBj
        case "taobao": return srcTb
        case "jd": return srcJd
        default: return t1
        }
    }

    static func accent(_ id: String) -> Color {
        switch id {
        case "bj": return accentBj
        case "taobao": return accentTb
        case "jd": return accentJd
        default: return t1
        }
    }

    /// 往白里混 t（0 = 原色，1 = 纯白）
    static func lighten(_ c: Color, _ t: Double) -> Color {
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        _ = UIColor(c).getRed(&r, green: &g, blue: &b, alpha: &a)
        let k = CGFloat(t)
        return Color(red: Double(r + (1 - r) * k), green: Double(g + (1 - g) * k), blue: Double(b + (1 - b) * k))
    }

    /// 往深底（#0B0B0D）里混 t（0 = 原色，1 = 深底）
    static func darken(_ c: Color, _ t: Double) -> Color {
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        _ = UIColor(c).getRed(&r, green: &g, blue: &b, alpha: &a)
        let k = CGFloat(t)
        let dr: CGFloat = 0x0B / 255.0
        let db: CGFloat = 0x0D / 255.0
        return Color(red: Double(r + (dr - r) * k), green: Double(g + (dr - g) * k), blue: Double(b + (db - b) * k))
    }
}

/// 可信度：决定文字和徽标的颜色
enum Tone: Equatable {
    case ok
    case warn
    case danger
    case muted

    var color: Color {
        switch self {
        case .ok: return Palette.ok
        case .warn: return Palette.warn
        case .danger: return Palette.danger
        case .muted: return Palette.t3
        }
    }

    /// 徽标里的符号
    var symbol: String {
        switch self {
        case .ok: return "checkmark"
        case .muted: return "ellipsis"
        default: return "exclamationmark"
        }
    }
}

extension View {
    /// 液态玻璃（iOS 15 没有 glassEffect）：材质模糊 + 渐变填充 + 左上亮、右下暗的高光描边。
    /// 浏览器原型里的位移折射原生没有对应物，这里保留材质感的那部分。
    func glass<S: Shape>(_ shape: S,
                         top: Color = Color.white.opacity(0.12),
                         bottom: Color = Color.white.opacity(0.04),
                         rim: Double = 0.34,
                         material: Bool = true) -> some View {
        background(
            ZStack {
                if material {
                    shape.fill(Material.ultraThinMaterial)
                }
                shape.fill(LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom))
            }
        )
        .overlay(
            shape.stroke(
                LinearGradient(colors: [Color.white.opacity(rim), Color.white.opacity(rim * 0.16),
                                       Color.white.opacity(rim * 0.06), Color.white.opacity(rim * 0.45)],
                               startPoint: .topLeading, endPoint: .bottomTrailing),
                lineWidth: 1)
        )
    }

}

struct TopRounded: Shape {
    let radius: CGFloat

    func path(in rect: CGRect) -> Path {
        Path(UIBezierPath(roundedRect: rect,
                          byRoundingCorners: [.topLeft, .topRight],
                          cornerRadii: CGSize(width: radius, height: radius)).cgPath)
    }
}

/// 把按钮的按下状态告诉外面（主按钮、胶囊、外观入口都要在按下去时缩一下）
struct PressStyle: ButtonStyle {
    var onPress: (Bool) -> Void

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { on in
                onPress(on)
            }
    }
}

/// 胶囊的按下反馈
struct PillPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.spring(response: 0.3, dampingFraction: 0.7), value: configuration.isPressed)
    }
}
