import AppKit
import CoreImage
import ImageIO
import ScreenCaptureKit

// Positive lengths carry an AVC access unit or a compatibility JPEG. Zero is a keepalive.
enum ScreenState: Int32 {
    case unchanged = 0, waiting = -1, permission = -2, locked = -3
    case stopped = -4, error = -5
}

private final class Frames: NSObject, SCStreamOutput, SCStreamDelegate {
    private let lock = NSLock()
    private weak var owner: SCStream?
    private var pending: CVPixelBuffer?
    var invalid: (SCStream) -> Void = { _ in }

    func attach(_ stream: SCStream?) {
        lock.lock(); defer { lock.unlock() }
        owner = stream
        pending = nil
    }
    func take() -> CVPixelBuffer? {
        lock.lock(); defer { lock.unlock() }
        let image = pending
        pending = nil
        return image
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        DispatchQueue.main.async { self.invalid(stream) }
    }
    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen, sample.isValid,
              let info = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: false)
                    as? [[SCStreamFrameInfo: Any]],
              let code = info.first?[.status] as? Int,
              let status = SCFrameStatus(rawValue: code) else { return }
        if status == .blank || status == .suspended || status == .stopped {
            DispatchQueue.main.async { self.invalid(stream) }
            return
        }
        guard status == .complete, let image = sample.imageBuffer else { return }
        // Replace only unencoded samples. Retain at most one waiting IOSurface.
        lock.lock()
        if owner === stream { pending = image }
        lock.unlock()
    }
}

// Accessed on a single worker queue. Keeping this separate from the capture
// callback allows the latter to return an old IOSurface even when the link stalls.
private final class Compressor {
    private lazy var context = CIContext(options: [.cacheIntermediates: false])
    private let space = CGColorSpace(name: CGColorSpace.sRGB)!
    private var encoder: VideoEncoder?

    func packet(_ image: CVPixelBuffer, rate: Int) -> Data? {
        if rate > 0 {
            if encoder == nil {
                encoder = VideoEncoder(width: CVPixelBufferGetWidth(image),height: CVPixelBufferGetHeight(image))
            }
            return encoder?.encode(image,megabits:rate)
        }
        let rgb = CIImage(cvPixelBuffer: image)
        let quality = CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String)
        for factor in [0.88,0.6] {
            if let jpeg = context.jpegRepresentation(of:rgb,colorSpace:space,options:[quality:factor]),
               jpeg.count <= VideoEncoder.maxPayload { return jpeg }
        }
        return nil
    }
}

final class Display {
    private let source = Frames()
    private let capture = DispatchQueue(label: "home.tvvoice.Lumi.capture", qos: .userInitiated)
    private let encode = DispatchQueue(label: "home.tvvoice.Lumi.encode", qos: .userInitiated)
    private var compressor = Compressor()
    private var stream: SCStream?
    private var starting = false
    private var generation = 0
    private var key = ""
    private var deniedKey = ""
    private var index = 0
    private var video = false
    private(set) var size = ""
    private(set) var mode = ""
    private(set) var bytesSent = 0
    private var began = 0.0
    private var ping = 0.0
    private var failed = false
    var onChange: () -> Void = {}
    private(set) var count = 1
    private(set) var framesSent = 0
    private(set) var privacy = false
    var active: Bool { stream != nil || starting }
    var permitted: Bool { CGPreflightScreenCaptureAccess() }
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }

    init() {
        source.invalid = { [weak self] sender in
            guard let self, self.stream === sender else { return }
            self.stopCurrent()
        }
        let nc = NSWorkspace.shared.notificationCenter
        for name in [NSWorkspace.screensDidSleepNotification,NSWorkspace.willSleepNotification,
                     NSWorkspace.sessionDidResignActiveNotification] {
            nc.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in self?.stopCurrent() }
        }
        DistributedNotificationCenter.default().addObserver(
            forName: Notification.Name("com.apple.screenIsLocked"), object: nil, queue: .main
        ) { [weak self] _ in self?.stopCurrent() }
    }
    var locked: Bool {
        guard let session = CGSessionCopyCurrentDictionary() as? [String:Any] else { return true }
        return (session["CGSSessionScreenIsLocked"] as? Bool == true)
            || (session["kCGSSessionOnConsoleKey"] as? Bool == false)
            || CGDisplayIsAsleep(CGMainDisplayID()) != 0
    }

    func pause(_ flag: Bool) {
        privacy = flag
        if flag { stopCurrent() }
        onChange()
    }
    func stopCurrent() {
        if !key.isEmpty { deniedKey = key }
        reset()
    }
    func reset() {
        generation += 1
        let old = stream
        stream = nil
        key = ""
        source.attach(nil)
        let oldCompressor = compressor
        compressor = Compressor()
        encode.async { withExtendedLifetime(oldCompressor) {} }
        failed = false
        starting = false
        count = 1
        old?.stopCapture(completionHandler: { _ in })
        onChange()
    }
    func tick() {
        if active && (now - ping > 2.5 || locked) { stopCurrent() }
    }

    private func open() {
        starting = true
        began = now
        let stamp = generation
        onChange()
        SCShareableContent.getExcludingDesktopWindows(false, onScreenWindowsOnly: true) { [weak self] content, _ in
            DispatchQueue.main.async {
                guard let self, self.generation == stamp else { return }
                guard let content, !content.displays.isEmpty, !self.locked else {
                    self.starting = false
                    self.failed = true
                    self.onChange()
                    return
                }
                let primary = CGMainDisplayID()
                let screens = content.displays.sorted {
                    ($0.displayID == primary ? 0 : $0.displayID) < ($1.displayID == primary ? 0 : $1.displayID)
                }
                self.count = screens.count
                let display = screens[self.index % screens.count]
                let filter = SCContentFilter(display: display, excludingWindows: [])
                let config = SCStreamConfiguration()
                let size = CaptureSize(width:display.width,height:display.height,
                                       scale:Double(filter.pointPixelScale),video:self.video)
                config.width = size.width
                config.height = size.height
                self.size = "\(size.width) × \(size.height)"
                self.mode = self.video ? "H.264" : "JPEG"
                config.queueDepth = 4
                config.minimumFrameInterval = CMTime(value:1,timescale:self.video ? 30 : 12)
                config.showsCursor = true
                config.capturesAudio = false
                config.pixelFormat = self.video ? kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange : kCVPixelFormatType_32BGRA
                if self.video { config.colorMatrix = kCVImageBufferYCbCrMatrix_ITU_R_709_2 }
                let live = SCStream(filter: filter, configuration: config, delegate: self.source)
                do {
                    try live.addStreamOutput(self.source, type: .screen, sampleHandlerQueue: self.capture)
                    self.stream = live
                    self.source.attach(live)
                    live.startCapture { [weak self] error in
                        DispatchQueue.main.async {
                            guard let self, self.generation == stamp else { return }
                            self.starting = false
                            if error != nil { self.source.attach(nil); self.stream = nil; self.failed = true }
                            self.onChange()
                        }
                    }
                } catch {
                    self.starting = false; self.failed = true; self.onChange()
                }
            }
        }
    }

    // The private pipe allows exactly one request at a time. Always answer,
    // including when a lock, a pause or an expired page cancels an in-flight encode.
    func pull(id: String, screen: Int, rate: Int, reply: @escaping (Int32,Data?) -> Void) {
        ping = now
        if locked { stopCurrent(); deniedKey = id; reply(ScreenState.locked.rawValue,nil); return }
        if privacy || deniedKey == id { reply(ScreenState.stopped.rawValue,nil); return }
        if key != id || index != screen || video != (rate > 0) {
            reset()
            guard permitted else { reply(ScreenState.permission.rawValue,nil); return }
            key = id
            index = screen
            video = rate > 0
            framesSent = 0
            bytesSent = 0
            size = ""
            mode = ""
            open()
        }
        if failed || (framesSent == 0 && now - began > 10) {
            reset()
            reply(ScreenState.error.rawValue,nil)
            return
        }
        guard let image = source.take() else {
            reply((framesSent == 0 ? ScreenState.waiting : .unchanged).rawValue,nil)
            return
        }
        let stamp = generation
        encode.async { [compressor] in
            let packet = autoreleasepool { compressor.packet(image,rate:rate) }
            DispatchQueue.main.async {
                guard self.generation == stamp, self.key == id, !self.privacy else {
                    reply(ScreenState.stopped.rawValue,nil)
                    return
                }
                guard !self.locked else {
                    self.stopCurrent()
                    reply(ScreenState.locked.rawValue,nil)
                    return
                }
                guard let packet else {
                    self.reset()
                    reply(ScreenState.error.rawValue,nil)
                    return
                }
                self.framesSent += 1
                self.bytesSent += packet.count
                reply(Int32(packet.count),packet)
            }
        }
    }
}
