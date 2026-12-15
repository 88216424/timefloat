import Foundation
import SwiftUI
import UIKit

/// 三路时钟总调度。主界面和画中画浮窗读同一份数据，显示永远一致。
///
/// 与 Android 端一致的三条规矩：
///  1) 一直显示的是"选中的那一路"，切源只在启动画中画之前做；
///  2) 没有成功校时过的源不显示数字（占位符），绝不拿本机墙钟冒充；
///  3) 常驻显示不确定度和三源互差，时间可不可信一眼看出来。
@MainActor
final class ClockHub: ObservableObject {
    static let shared = ClockHub()

    /// 主界面要显示的全部内容：一次算好、整体发布，每帧最多触发一次视图刷新
    @Published private(set) var state = ScreenState()
    @Published var selectedId: String = UserDefaults.standard.string(forKey: "floatSrc") ?? "taobao"

    let clocks: [ServerClock] = [ServerClock(BeijingSource()),
                                 ServerClock(TaobaoSource()),
                                 ServerClock(JdSource())]

    var taobao: ServerClock { clocks[1] }

    var selected: ServerClock { clocks.first { $0.id == selectedId } ?? taobao }

    private var timer: Timer?
    private var watchdog: Task<Void, Never>?
    /// 正在校时中的源（防止看门狗和主循环同时给同一个源发请求）
    private var inFlight: Set<String> = []
    /// 用户点"校时"后还没收工的路数
    private var refreshPending = 0
    private(set) var running = false

    private init() {}

    func start() {
        guard !running else { return }
        running = true
        // ★ 必须加进 .common 模式：Timer.scheduledTimer 只注册 .default，
        //   而用户拖动列表/滚动时主 run loop 会切到 UITracking 模式 →
        //   tick() 停摆 → App 内三行时间和浮卡全都"冻住"，松手才恢复。
        let t = Timer(timeInterval: Cfg.uiTickInterval, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        RunLoop.main.add(t, forMode: .common)
        timer = t
        for c in clocks {
            _ = Task { [weak self] in await self?.syncLoop(c) }
        }
        watchdog = Task { [weak self] in
            while true {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self, self.running else { return }
                self.checkStuck()
            }
        }
    }

    func refreshAll() {
        // ★ 走 syncLoopOnce 而不是自己 new Task：它会登记 inFlight，
        //   否则手动刷新和看门狗自愈可能同时对同一个源发两轮请求，
        //   两个结果乱序写回同一个时钟。
        // 立刻给界面反馈；"进行中"由 tick() 按 refreshPending 刷新，三路都收工才算完。
        refreshPending = clocks.count
        if !state.syncing { state.syncing = true }
        for c in clocks {
            Task { [weak self] in await self?.syncLoopOnce(c) }
        }
    }

    func select(_ id: String) {
        selectedId = id
        UserDefaults.standard.set(id, forKey: "floatSrc")
        tick()
    }

    /// 三源互差；level: -1 = 可用源不足 / 0 一致 / 1 略有差异 / 2 差异偏大
    func crossCheck() -> (spread: Int64, level: Int, text: String) {
        let live = clocks.compactMap { $0.utcMsOrNil() }
        guard live.count >= 2 else { return (-1, -1, "可用源不足，等待校时") }
        let spread = (live.max() ?? 0) - (live.min() ?? 0)
        let level = spread <= Cfg.crossOkMs ? 0 : (spread <= Cfg.crossWarnMs ? 1 : 2)
        return (spread, level, "三源互差 \(spread)ms")
    }

    /// 看门狗：卡死处理 + **调度自愈**（超过 90 秒没开始过校时就直接补一次，
    /// 保证自动校时永远不会因为某条链断掉而彻底停住）
    private func checkStuck() {
        let now = monoMs()
        for c in clocks {
            if c.syncingSinceMono > 0 && now - c.syncingSinceMono > Cfg.stuckMs {
                c.markFail("校时超时，已自动重排")
            }
            if !inFlight.contains(c.id) {
                let since = c.lastAttemptMonoMs
                if since == 0 || now - since > Cfg.selfHealMs {
                    Task { [weak self] in await self?.syncLoopOnce(c) }
                }
            }
        }
    }

    @discardableResult
    private func syncLoopOnce(_ clock: ServerClock) async -> Bool {
        guard !inFlight.contains(clock.id) else { return false }
        inFlight.insert(clock.id)
        defer {
            inFlight.remove(clock.id)
            refreshPending = max(0, refreshPending - 1)
        }
        clock.markSyncing()
        var held = false
        do {
            let s = try await Sampler.run(clock.source)
            held = clock.apply(s) == .heldSuspicious
        } catch {
            clock.markFail(error.localizedDescription)
        }
        tick()
        return held
    }

    private func syncLoop(_ clock: ServerClock) async {
        while running {
            let held = await syncLoopOnce(clock)
            guard running else { break }
            let delay: UInt64
            if held {
                // 被"暂缓采纳"时要尽快来第二轮确认，别等 60 秒
                delay = Cfg.retryOnFailMs
            } else if clock.state == .ok {
                delay = clock.preciseMs ? Cfg.resyncPreciseMs : Cfg.resyncCoarseMs
            } else {
                delay = Cfg.retryOnFailMs
            }
            try? await Task.sleep(nanoseconds: delay * 1_000_000)
        }
    }

    // MARK: - 每秒 20 次的界面刷新

    private func tick() {
        // 退到后台就不用刷 App 内界面了 —— 浮窗是 PipClock 自己按帧画的，不依赖这个 tick。
        // 但**校时循环照常跑**：后台正是"用别的 App 时浮窗要准"的主场景。
        // 这样既省掉后台 20fps 的字符串格式化，又不会让浮窗数据变旧。
        if UIApplication.shared.applicationState == .background { return }

        // ★ 先算成局部值，**只有真的变了才赋值给 @Published**。
        //   这个函数每帧都在跑（20fps），@Published 每次赋值都会让 SwiftUI
        //   重建整棵视图树 —— 不守卫的话界面 24 小时都在空转重绘（耗电 + 掉帧）。
        var next = ScreenState()
        let showMs = UserDefaults.standard.object(forKey: "floatMs") as? Bool ?? true

        // 三枚胶囊上只看 秒.毫秒
        next.pills = clocks.map { c in
            ScreenState.Pill(id: c.id, name: c.label, sec: secText(c, showMs: showMs), color: Palette.src(c.id))
        }

        // 主时钟：时:分 小字，秒.毫秒 大字
        let sel = selected
        if let t = sel.utcMsOrNil() {
            let text = Fmt.hms(t)
            next.hm = String(text.prefix(5))
            next.sec = String(text.dropFirst(6).prefix(2))
            next.ms = String(text.suffix(4))
            next.down = false
        }
        next.name = sel.label + "服务器时间"
        next.srcColor = Palette.src(sel.id)
        next.dot = sel.statusColor
        next.syncing = refreshPending > 0

        // ★ 本机墙钟 vs「当前选中的那一路服务器」——不是写死北京时间
        if sel.utcMsOrNil() == nil {
            next.skewText = "本机墙钟：\(sel.label)服务器还没校上，暂时比不出来"
            next.skewTone = .warn
        } else {
            let fast = sel.localWallFastMs()
            next.skewText = fast >= 0
                ? "本机墙钟比\(sel.label)服务器快 \(fast)ms"
                : "本机墙钟比\(sel.label)服务器慢 \(-fast)ms"
            if abs(fast) <= 50 {
                next.skewTone = .ok
            } else if abs(fast) <= 200 {
                next.skewTone = .warn
            } else {
                next.skewTone = .danger
            }
        }

        let cross = crossCheck()
        switch cross.level {
        case 0:
            next.crossText = "\(cross.text) · 一致（可信）"
            next.crossTone = .ok
        case 1:
            next.crossText = "\(cross.text) · 略有差异"
            next.crossTone = .warn
        case 2...:
            next.crossText = "\(cross.text) · 差异偏大，注意核对"
            next.crossTone = .danger
        default:
            next.crossText = cross.text          // 可用源不足，别硬拼"略有差异"
            next.crossTone = .muted
        }

        if next != state { state = next }
    }

    private func secText(_ c: ServerClock, showMs: Bool) -> String {
        guard let t = c.utcMsOrNil() else { return "--.---" }
        let text = Fmt.hms(t)
        let sec = text.dropFirst(6).prefix(2)
        return showMs ? String(sec + text.suffix(4)) : String(sec)
    }
}

/// 主界面要显示的全部内容。Equatable 是给 ClockHub.tick() 做"值没变就不发布"用的
/// （省掉每帧无意义的整树重绘）。
struct ScreenState: Equatable {
    /// 选源胶囊上的一枚
    struct Pill: Equatable, Identifiable {
        let id: String
        let name: String
        let sec: String
        let color: Color
    }

    var pills: [Pill] = []
    /// 选中源的完整名字
    var name = ""
    var srcColor: Color = Palette.srcTb
    /// 状态点：绿 = 新鲜，黄 = 偏旧 / 正在校时 / 上轮失败，红 = 从未校上
    var dot: Color = Palette.warn
    var hm = "--:--"
    var sec = "--"
    var ms = ".---"
    /// 选中的那一路还没校上：只给占位符
    var down = true
    var crossText = "可用源不足，等待校时"
    var crossTone: Tone = .muted
    var skewText = "本机墙钟：正在校时…"
    var skewTone: Tone = .warn
    /// 用户发起的校时是否还在进行
    var syncing = false
}
