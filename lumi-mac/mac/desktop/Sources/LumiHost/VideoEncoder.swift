import Foundation
import VideoToolbox
import CoreMedia
import CoreVideo

struct CaptureSize: Equatable {
    let width: Int
    let height: Int

    // Preserve aspect ratio, never invent pixels on a smaller display.
    init(width: Int, height: Int, scale: Double, video: Bool) {
        let long = Double(max(width, height, 1))
        let short = Double(max(min(width, height), 1))
        let k = min(scale, video ? min(3840 / long, 2160 / short) : 2048 / long)
        self.width = max(2, Int(Double(width) * k) / 2 * 2)
        self.height = max(2, Int(Double(height) * k) / 2 * 2)
    }
}

// One encoder per desktop visit. Inputs may be coalesced before encoding, but a
// dependent frame must never be skipped after VideoToolbox has produced it.
final class VideoEncoder {
    private let session: VTCompressionSession
    private let width: Int
    private let height: Int
    private var rate = 0
    private var number: Int64 = 0
    static let maxPayload = 3_000_000

    init?(width: Int, height: Int) {
        self.width = width
        self.height = height
        var candidate: VTCompressionSession?
        let spec = [kVTVideoEncoderSpecification_RequireHardwareAcceleratedVideoEncoder: true,
                    kVTVideoEncoderSpecification_EnableLowLatencyRateControl: true] as CFDictionary
        let status = VTCompressionSessionCreate(allocator: nil, width: Int32(width), height: Int32(height),
            codecType: kCMVideoCodecType_H264, encoderSpecification: spec, imageBufferAttributes: nil,
            compressedDataAllocator: nil, outputCallback: nil, refcon: nil, compressionSessionOut: &candidate)
        guard status == noErr, let live = candidate else { return nil }
        session = live
        let props: [CFString: Any] = [
            kVTCompressionPropertyKey_RealTime: true,
            kVTCompressionPropertyKey_AllowFrameReordering: false,
            kVTCompressionPropertyKey_ProfileLevel: kVTProfileLevel_H264_High_AutoLevel,
            kVTCompressionPropertyKey_ExpectedFrameRate: 30,
            kVTCompressionPropertyKey_MaxKeyFrameInterval: 60,
            kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration: 2
        ]
        guard VTSessionSetProperties(live, propertyDictionary: props as CFDictionary) == noErr else { return nil }
    }

    deinit { VTCompressionSessionInvalidate(session) }

    private final class Output {
        let done = DispatchSemaphore(value: 0)
        var sample: CMSampleBuffer?
    }

    // Called on the dedicated serial encode queue, never the app/UI thread.
    func encode(_ image: CVPixelBuffer, megabits: Int) -> Data? {
        guard CVPixelBufferGetWidth(image) == width, CVPixelBufferGetHeight(image) == height else { return nil }
        let target = min(max(5, megabits), max(9, width * height / 140_000))
        if target != rate {
            guard VTSessionSetProperty(session, key: kVTCompressionPropertyKey_AverageBitRate,
                    value: NSNumber(value: target * 1_000_000)) == noErr else { return nil }
            rate = target
        }
        let out = Output()
        let status = VTCompressionSessionEncodeFrame(session, imageBuffer: image,
            presentationTimeStamp: CMTime(value: number, timescale: 30), duration: CMTime(value: 1, timescale: 30),
            frameProperties: nil, infoFlagsOut: nil) { err, _, sample in
                if err == noErr { out.sample = sample }
                out.done.signal()
            }
        guard status == noErr, out.done.wait(timeout: .now() + 0.75) == .success,
              let sample = out.sample, let result = packet(sample) else { return nil }
        number += 1
        return result
    }

    // Big-endian L264, width, height, SPS and PPS sizes followed by Annex B.
    // Parameter sets include their start codes and are present on every IDR.
    private func packet(_ sample: CMSampleBuffer) -> Data? {
        guard let block = sample.dataBuffer, let desc = sample.formatDescription else { return nil }
        let size = CMBlockBufferGetDataLength(block)
        guard size > 4, size <= Self.maxPayload - 12 else { return nil }
        let attachments = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: false)
            as? [[String:Any]]
        let sync = attachments?.first?[kCMSampleAttachmentKey_NotSync as String] as? Bool != true
        guard sync || number > 0 else { return nil }
        var data = Data(capacity: size + 512)
        data.append(contentsOf: [0x4c,0x32,0x36,0x34])
        func word(_ n: Int) { data.append(UInt8(n >> 8)); data.append(UInt8(n & 255)) }
        word(width); word(height); word(0); word(0)
        if sync {
            for i in 0...1 {
                var ptr: UnsafePointer<UInt8>?
                var len = 0
                var prefix: Int32 = 0
                let result = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(desc, parameterSetIndex: i,
                    parameterSetPointerOut: &ptr, parameterSetSizeOut: &len, parameterSetCountOut: nil,
                    nalUnitHeaderLengthOut: &prefix)
                guard result == noErr, prefix == 4, let ptr, (1...4092).contains(len) else { return nil }
                data[8 + i*2] = UInt8((len+4) >> 8)
                data[9 + i*2] = UInt8((len+4) & 255)
                data.append(contentsOf: [0,0,0,1])
                data.append(ptr, count: len)
            }
        }
        let start = data.count
        guard start + size <= Self.maxPayload else { return nil }
        data.count = start + size
        let valid = data.withUnsafeMutableBytes { (buf: UnsafeMutableRawBufferPointer) -> Bool in
            guard let base = buf.baseAddress,
                  CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: size,
                      destination: base.advanced(by: start)) == noErr else { return false }
            var pos = start
            while pos < buf.count {
                guard pos <= buf.count - 5 else { return false }
                let len = Int(UInt32(bigEndian: buf.loadUnaligned(fromByteOffset: pos, as: UInt32.self)))
                guard len > 0, len <= buf.count - pos - 4 else { return false }
                buf[pos] = 0; buf[pos+1] = 0; buf[pos+2] = 0; buf[pos+3] = 1
                pos += 4 + len
            }
            return true
        }
        return valid ? data : nil
    }
}
