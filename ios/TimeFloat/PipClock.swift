import AVFoundation
import AVKit
import CoreMedia
import UIKit
import SwiftUI

/// 苹果官方能力说明（查过 developer.apple.com）：
///  · iOS 不给第三方 App 提供"任意置顶悬浮窗"API，UIWindow.Level 只在本 App 的 scene 内生效；
///  · 唯一能浮在别的 App 之上的是画中画：
///    AVPictureInPictureController.ContentSource(sampleBufferDisplayLayer:playbackDelegate:)  (iOS 15.0+)
///    窗口由系统提供，可拖动，不属于任何 App 的界面层级；
///  · 需要音频后台模式（UIBackgroundModes = audio）+ active 的 AVAudioSession(.playback)。
///
/// 本类把**选中的那一路时间**画进 CVPixelBuffer，再用 CMSampleBuffer 喂给
/// AVSampleBufferDisplayLayer，15fps 刷新，浮窗里就是毫秒级时间。
final class PipClockRenderer: NSObject, ObservableObject {

    /// 画中画里文字若上下颠倒，把这里改成 false（不同 iOS 版本对 pixelBuffer 方向约定略有差异）
    static let flipVertically = true

    static var isSupported: Bool { AVPictureInPictureController.isPictureInPictureSupported() }

    let displayLayer = AVSampleBufferDisplayLayer()

    @Published var isActive = false
    /// 已经请求启动、但系统的过渡动画还没走完（iOS 从调用 startPictureInPicture() 到
    /// didStartPictureInPicture 回调有 0.3~1 秒）。这段时间界面必须显示"正在启动"，
    /// 否则用户会以为第一次点击只是"就绪"、又去点第二次。
    @Published var isStarting = false
    @Published var status = "未开启"

    private var pip: AVPictureInPictureController?
    private var timebase: CMTimebase?
    private var timer: Timer?
    private var pool: CVPixelBufferPool?
    private var frameIndex: Int64 = 0

    /// KVO 观察 isPictureInPicturePossible：它变 true 的那一刻自动开画面，
    /// 这样用户点一次就能起（以前要等系统异步置位，所以要点两次）
    private var possibleObs: NSKeyValueObservation?
    /// 用户已经点了"启动"、正在等系统就绪
    private var wantStart = false
    /// 已经发出 startPictureInPicture 请求的次数（用于"静默无效"时的自动补点）
    private var startAttempts = 0
    /// 帧计数：画中画没开时降频，只维持 App 内预览
    private var tickCount = 0

    private let renderSize = CGSize(width: 660, height: 240)
    private let fps: Int32 = 15

    /// 由外部提供当前要显示的时钟（选中的那一路）
    private let clockProvider: @MainActor () -> ServerClock

    init(clock: @escaping @MainActor () -> ServerClock) {
        self.clockProvider = clock
        super.init()
        displayLayer.videoGravity = .resizeAspect
        displayLayer.backgroundColor = UIColor.black.cgColor
    }

    // MARK: - 生命周期

    /// App 内的预览：进前台就先把时间基和帧循环准备好，让那个小预览框立刻显示时间
    /// （以前只在点「启动画中画」时才初始化，所以启动前预览是**全黑**的一块）
    @MainActor func preparePreview() {
        guard Self.isSupported else { return }
        if timebase == nil { configureTimebase() }
        renderFrame(force: true)
        if timer == nil { startFrameLoop() }
    }

    @MainActor func start() {
        guard Self.isSupported else {
            status = "此设备不支持画中画"
            return
        }

        // 关键：先把第一帧画出来。系统要求 displayLayer 里已经有内容，
        // isPictureInPicturePossible 才会变 true。
        configureAudioSessionIfNeeded()
        // ★ 时间基必须在第一帧之前建好：否则首帧 PTS 走的是 frameIndex 兜底值，
        //   与后续帧（走 timebase）不同基准 → PTS 倒退 → 启动瞬间黑一下。
        if timebase == nil { configureTimebase() }
        renderFrame(force: true)
        armStartTimeout()

        // 已经建过控制器：直接请求启动；此刻还没就绪就交给 KVO 补上
        if let p = pip {
            if p.isPictureInPicturePossible {
                requestStart(p)
            } else {
                wantStart = true
                status = "正在启动画中画…"
            }
            return
        }

        startFrameLoop()

        let source = AVPictureInPictureController.ContentSource(
            sampleBufferDisplayLayer: displayLayer,
            playbackDelegate: self
        )
        let controller = AVPictureInPictureController(contentSource: source)
        controller.delegate = self
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        controller.requiresLinearPlayback = false

        // ★ 系统就绪的瞬间自动开，用户不用点第二次
        possibleObs = controller.observe(\.isPictureInPicturePossible, options: [.new]) { [weak self] c, _ in
            guard let self = self else { return }
            if c.isPictureInPicturePossible && self.wantStart {
                self.requestStart(c)
            }
        }

        pip = controller
        if controller.isPictureInPicturePossible {
            requestStart(controller)
        } else {
            wantStart = true
            status = "正在启动画中画…"
        }
    }

    /// 统一的"请求启动"入口。
    ///
    /// 为什么要延迟一帧 + 连续重试：iOS 上**第一次**调用 `startPictureInPicture()`
    /// 经常"静默无效"——既不走 `didStartPictureInPicture`，也不走 failed 回调，
    /// 界面就停在"正在启动/已就绪"不动。常见原因是音频会话刚 `setActive(true)`
    /// 还没稳定、或控制器刚创建还没走完一次 runloop。
    /// 用户体感就是"点一次没反应，必须点第二次"，而第二次能成正是因为环境已经就绪。
    ///
    /// 这里改成：下一帧再请求 + 最多 4 次（0 / 0.3 / 0.6 / 1.0 秒）补点，
    /// 等价于帮用户把"第二次点击"自动做掉。
    private func requestStart(_ controller: AVPictureInPictureController) {
        wantStart = false
        isStarting = true
        status = "正在启动画中画…"
        startAttempts = 0
        tryStart(controller)
    }

    private func tryStart(_ controller: AVPictureInPictureController) {
        let delays: [Double] = [0, 0.3, 0.6, 1.0]
        guard startAttempts < delays.count else {
            isStarting = false
            status = "启动超时，请再点一次"
            return
        }
        let delay = delays[startAttempts]
        startAttempts += 1
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self, weak controller] in
            guard let self = self, let c = controller else { return }
            // 已经成功（didStart 回调会置 isActive）或被用户取消，就别再点了
            guard self.isStarting, !self.isActive else { return }
            if c.isPictureInPictureActive {
                self.isStarting = false
                self.isActive = true
                return
            }
            if c.isPictureInPicturePossible {
                c.startPictureInPicture()
            }
            self.tryStart(c)   // 排下一次（次数用完会在开头给出超时提示）
        }
    }

    /// 关闭：如果正在画中画，交给 delegate 收尾（不要在这里 invalidate 定时器，
    /// 否则画面会在关闭动画期间变黑）
    func stop() {
        wantStart = false
        isStarting = false
        if let p = pip, p.isPictureInPictureActive {
            p.stopPictureInPicture()
            status = "正在关闭…"
        } else {
            finishStop()
        }
    }

    private func finishStop() {
        timer?.invalidate()
        timer = nil
        possibleObs?.invalidate()
        possibleObs = nil
        pip = nil
        isActive = false
        isStarting = false
        status = "点一下启动画中画"
    }

    /// 兜底提示：正常情况 KVO 会在几百毫秒内把画中画拉起来，
    /// 3 秒还没动就说明这次没成，直接告诉用户（免得又出现"点了没反应"）
    private func armStartTimeout() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
            guard let self = self else { return }
            // 两种没成的形态都要兜住：
            //   ① 还在等系统就绪（wantStart）② 已经请求了 startPictureInPicture()
            //   但系统既没回调 didStart 也没回调 failed（isStarting 卡住）
            //   否则按钮会一直停在"正在启动…"且被禁用，用户彻底没法操作。
            if !self.isActive && (self.wantStart || self.isStarting) {
                self.wantStart = false
                self.isStarting = false
                self.status = "启动超时，请再点一次"
            }
        }
    }

    private var audioConfigured = false

    private func configureAudioSessionIfNeeded() {
        guard !audioConfigured else { return }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .moviePlayback, options: [])
            try session.setActive(true)
            audioConfigured = true
        } catch {
            status = "音频会话设置失败：\(error.localizedDescription)"
        }
    }

    private func configureTimebase() {
        var tb: CMTimebase?
        CMTimebaseCreateWithSourceClock(allocator: kCFAllocatorDefault,
                                        sourceClock: CMClockGetHostTimeClock(),
                                        timebaseOut: &tb)
        guard let tb = tb else { return }
        CMTimebaseSetTime(tb, time: .zero)
        CMTimebaseSetRate(tb, rate: 1)
        timebase = tb
        displayLayer.controlTimebase = tb
    }

    private func startFrameLoop() {
        timer?.invalidate()
        let t = Timer(timeInterval: 1.0 / Double(fps), repeats: true) { [weak self] _ in
            Task { @MainActor in self?.renderFrame() }
        }
        RunLoop.main.add(t, forMode: .common)
        timer = t
    }

    // MARK: - 逐帧绘制

    @MainActor private func renderFrame(force: Bool = false) {
        frameIndex += 1
        tickCount += 1
        // 画中画开着时 15fps；没开时降频，只维持 App 内那个小预览（省电，不空转）
        let pipActive = pip?.isPictureInPictureActive ?? false
        if !force && !pipActive && tickCount % 8 != 1 { return }
        // 退到后台又没开画中画：预览根本看不见，别画了
        if !pipActive && UIApplication.shared.applicationState == .background { return }
        guard let pixelBuffer = makePixelBuffer() else { return }

        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }

        let w = CGFloat(CVPixelBufferGetWidth(pixelBuffer))
        let h = CGFloat(CVPixelBufferGetHeight(pixelBuffer))
        guard let ctx = CGContext(data: CVPixelBufferGetBaseAddress(pixelBuffer),
                                  width: Int(w), height: Int(h),
                                  bitsPerComponent: 8,
                                  bytesPerRow: CVPixelBufferGetBytesPerRow(pixelBuffer),
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue
                                      | CGBitmapInfo.byteOrder32Little.rawValue) else { return }

        // 背景：纯黑（方案 C 的画中画卡片不透明）
        ctx.setFillColor(UIColor.black.cgColor)
        ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))

        if Self.flipVertically {
            ctx.translateBy(x: 0, y: h)
            ctx.scaleBy(x: 1, y: -1)
        }
        UIGraphicsPushContext(ctx)
        draw(in: CGRect(x: 0, y: 0, width: w, height: h))
        UIGraphicsPopContext()

        enqueue(pixelBuffer)
    }

    /// 方案 C 的画中画卡片：状态点 + 源名（源色）一行，时间一行（毫秒用源色），两行都居中。
    /// 画布 660×240 相当于 264×96 的卡片放大 2.5 倍。
    @MainActor private func draw(in rect: CGRect) {
        let clock = clockProvider()
        let defaults = UserDefaults.standard
        let scale = CGFloat(defaults.object(forKey: "floatScale") as? Int ?? 100) / 100
        let showMs = defaults.object(forKey: "floatMs") as? Bool ?? true
        let src = UIColor(Palette.src(clock.id))
        let t = clock.utcMsOrNil()

        // 源名一行
        let name = (clock.label + "服务器时间") as NSString
        let nameFont = UIFont.systemFont(ofSize: 32.5 * scale, weight: .semibold)
        let nameSize = name.size(withAttributes: [.font: nameFont])
        let dot = 20 * scale
        let gap = 17.5 * scale
        let rowX = (rect.width - (dot + gap + nameSize.width)) / 2

        // 时间：没校上时用占位符，不拿墙钟冒充
        let base: String
        let frac: String
        if let t = t {
            let s = Fmt.hms(t)
            base = String(s.prefix(8))
            frac = String(s.suffix(4))
        } else {
            base = "--:--:--"
            frac = ".---"
        }
        let full = showMs ? base + frac : base
        let maxWidth = rect.width - 40
        var fontSize: CGFloat = 80 * scale
        var timeFont = UIFont.monospacedDigitSystemFont(ofSize: fontSize, weight: .bold)
        var timeSize = (full as NSString).size(withAttributes: [.font: timeFont])
        // 自适应：超出画布可用宽度就等比缩小，保证毫秒三位永远完整
        if timeSize.width > maxWidth && timeSize.width > 0 {
            fontSize = max(40, fontSize * maxWidth / timeSize.width)
            timeFont = UIFont.monospacedDigitSystemFont(ofSize: fontSize, weight: .bold)
            timeSize = (full as NSString).size(withAttributes: [.font: timeFont])
        }

        // 两行整体垂直居中
        let gapY = 5 * scale
        let top = (rect.height - (nameSize.height + gapY + timeSize.height)) / 2
        let timeY = top + nameSize.height + gapY
        let timeX = (rect.width - timeSize.width) / 2

        UIColor(clock.statusColor).setFill()
        UIBezierPath(ovalIn: CGRect(x: rowX, y: top + (nameSize.height - dot) / 2,
                                    width: dot, height: dot)).fill()
        name.draw(at: CGPoint(x: rowX + dot + gap, y: top),
                  withAttributes: [.font: nameFont, .foregroundColor: src])

        let mainColor = t == nil ? UIColor(Palette.warn) : UIColor.white
        let baseSize = (base as NSString).size(withAttributes: [.font: timeFont])
        (base as NSString).draw(at: CGPoint(x: timeX, y: timeY),
                                withAttributes: [.font: timeFont, .foregroundColor: mainColor])
        if showMs {
            (frac as NSString).draw(at: CGPoint(x: timeX + baseSize.width, y: timeY),
                                    withAttributes: [.font: timeFont, .foregroundColor: t == nil ? UIColor(Palette.warn) : src])
        }
    }

    private func makePixelBuffer() -> CVPixelBuffer? {
        if pool == nil {
            let attrs: [String: Any] = [
                kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
                kCVPixelBufferWidthKey as String: Int(renderSize.width),
                kCVPixelBufferHeightKey as String: Int(renderSize.height),
                kCVPixelBufferIOSurfacePropertiesKey as String: [:] as CFDictionary,
                kCVPixelBufferCGImageCompatibilityKey as String: true,
                kCVPixelBufferCGBitmapContextCompatibilityKey as String: true
            ]
            var p: CVPixelBufferPool?
            CVPixelBufferPoolCreate(kCFAllocatorDefault, nil, attrs as CFDictionary, &p)
            pool = p
        }
        guard let pool = pool else { return nil }
        var pb: CVPixelBuffer?
        CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pb)
        return pb
    }

    private func enqueue(_ pixelBuffer: CVPixelBuffer) {
        // ★ 消费端跟不上就直接丢掉这一帧（时钟只要最新一帧，丢帧天然是正确的），
        //   否则 CMSampleBuffer 会在图层里堆积 → 内存上涨，flush 那一瞬间画面闪一下。
        guard displayLayer.isReadyForMoreMediaData else { return }

        var format: CMFormatDescription?
        CMVideoFormatDescriptionCreateForImageBuffer(allocator: kCFAllocatorDefault,
                                                     imageBuffer: pixelBuffer,
                                                     formatDescriptionOut: &format)
        guard let formatDesc = format else { return }

        let pts = timebase.map { CMTimebaseGetTime($0) } ?? CMTime(value: frameIndex, timescale: fps)
        var timing = CMSampleTimingInfo(duration: CMTime(value: 1, timescale: fps),
                                        presentationTimeStamp: pts,
                                        decodeTimeStamp: .invalid)
        var sampleBuffer: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(allocator: kCFAllocatorDefault,
                                                imageBuffer: pixelBuffer,
                                                formatDescription: formatDesc,
                                                sampleTiming: &timing,
                                                sampleBufferOut: &sampleBuffer)
        guard let sb = sampleBuffer else { return }
        // ★ 标记「立即显示」：不设这个，displayLayer 会按 PTS 排队显示，
        //   毫秒时钟会出现约一帧的滞后和偶发丢帧（浮窗上看就是"顿一下"）。
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: true),
           CFArrayGetCount(attachments) > 0 {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(dict,
                                 Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                                 Unmanaged.passUnretained(kCFBooleanTrue).toOpaque())
        }
        if displayLayer.status == .failed { displayLayer.flush() }
        displayLayer.enqueue(sb)
    }
}

// MARK: - AVPictureInPictureSampleBufferPlaybackDelegate（iOS 15.0+，官方要求的 6 个方法）

extension PipClockRenderer: AVPictureInPictureSampleBufferPlaybackDelegate {

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    setPlaying playing: Bool) {}

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    didTransitionToRenderSize newRenderSize: CMVideoDimensions) {}

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    skipByInterval skipInterval: CMTime,
                                    completion completionHandler: @escaping () -> Void) {
        completionHandler()
    }

    func pictureInPictureControllerTimeRangeForPlayback(_ controller: AVPictureInPictureController) -> CMTimeRange {
        CMTimeRange(start: .negativeInfinity, duration: .positiveInfinity)
    }

    func pictureInPictureControllerIsPlaybackPaused(_ controller: AVPictureInPictureController) -> Bool {
        false
    }

    func pictureInPictureControllerShouldProhibitBackgroundAudioPlayback(_ controller: AVPictureInPictureController) -> Bool {
        // ★ 必须是 false。本 App 在后台还能继续走，靠的就是 active 的 audio session +
        //   UIBackgroundModes=[audio]；返回 true（= 禁止后台音频播放）有被系统判成
        //   "播放已暂停"的风险 → 时间基 rate 归零 → 切到别的 App 后浮窗时间停在最后一帧。
        //   我们本来就没有任何音频需要"禁止"，false 是零成本且方向安全的选择。
        false
    }
}

// MARK: - AVPictureInPictureControllerDelegate

extension PipClockRenderer: AVPictureInPictureControllerDelegate {

    func pictureInPictureControllerDidStartPictureInPicture(_ controller: AVPictureInPictureController) {
        wantStart = false
        isStarting = false
        isActive = true
        status = "悬浮中（画中画窗口）"
    }

    /// ★ 苹果文档明确要求：这里必须尽快回调 completionHandler(true)，
    /// 否则系统要等约 1 秒超时才会真正收起浮窗 —— 这就是"关闭要转圈一秒"的原因。
    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void) {
        completionHandler(true)
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) {
        isActive = false
        isStarting = false
        status = "画中画已收起，点一下重新启动"
        // 用户点浮窗上的 X 也会走到这里；定时器留着继续给 App 内预览降频重绘
    }

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    failedToStartPictureInPictureWithError error: Error) {
        wantStart = false
        isStarting = false
        isActive = false
        status = "画中画启动失败：\(error.localizedDescription)"
    }
}

/// 把 AVSampleBufferDisplayLayer 挂到 SwiftUI 的宿主 UIView。
/// 界面上不显示预览，它只是让渲染层待在视图树里（见 ContentView 里 0 透明度的用法）。
final class SampleBufferHostView: UIView {
    let displayLayer: AVSampleBufferDisplayLayer

    init(displayLayer: AVSampleBufferDisplayLayer) {
        self.displayLayer = displayLayer
        super.init(frame: .zero)
        layer.addSublayer(displayLayer)
        backgroundColor = .black
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        displayLayer.frame = bounds
        CATransaction.commit()
    }
}

struct PipLayerHost: UIViewRepresentable {
    let renderer: PipClockRenderer

    func makeUIView(context: Context) -> SampleBufferHostView {
        SampleBufferHostView(displayLayer: renderer.displayLayer)
    }

    func updateUIView(_ uiView: SampleBufferHostView, context: Context) {}
}
