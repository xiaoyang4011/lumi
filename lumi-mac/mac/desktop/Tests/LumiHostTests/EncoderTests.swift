import XCTest
import CoreImage
import ImageIO
import CoreText
import VideoToolbox
@testable import LumiHost

final class EncoderTests: XCTestCase {
    func testNativeLimits() {
        for (width,height,scale,video,w,h) in [(1728,1117,2.0,true,3340,2160),
                (1728,1117,2.0,false,2048,1322), (1920,1080,1.0,true,1920,1080),
                (2560,1440,2.0,true,3840,2160), (1440,2560,2.0,true,2160,3840)] {
            let size = CaptureSize(width: width, height: height, scale: scale, video: video)
            XCTAssertEqual(size.width,w); XCTAssertEqual(size.height,h)
        }
    }

    // Only painted text and shapes. This test does not use the display, microphone or network.
    private func makeImage(_ w: Int, _ h: Int, _ n: Int) throws -> CVPixelBuffer {
        var value: CVPixelBuffer?
        let attrs = [kCVPixelBufferIOSurfacePropertiesKey: [:] as NSDictionary] as CFDictionary
        CVPixelBufferCreate(nil,w,h,kCVPixelFormatType_32BGRA,attrs,&value)
        let image = try XCTUnwrap(value)
        CVPixelBufferLockBaseAddress(image,[])
        defer { CVPixelBufferUnlockBaseAddress(image,[]) }
        let ctx = try XCTUnwrap(CGContext(data: CVPixelBufferGetBaseAddress(image), width: w,height: h,
            bitsPerComponent: 8,bytesPerRow: CVPixelBufferGetBytesPerRow(image),space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue))
        ctx.scaleBy(x: CGFloat(w)/1728, y: CGFloat(h)/1117)
        ctx.setFillColor(CGColor(gray: 0.98, alpha: 1)); ctx.fill(CGRect(x:0,y:0,width:1728,height:1117))
        ctx.setFillColor(CGColor(gray:0.91,alpha:1)); ctx.fill(CGRect(x:0,y:0,width:278,height:1117))
        let font = CTFontCreateWithName("Menlo" as CFString,16,nil)
        func line(_ text: String, _ x: Int, _ y: Int, _ color: CGColor) {
            let value = NSAttributedString(string: text, attributes: [
                NSAttributedString.Key(kCTFontAttributeName as String):font,
                NSAttributedString.Key(kCTForegroundColorAttributeName as String):color])
            ctx.textPosition = CGPoint(x:x,y:y)
            CTLineDraw(CTLineCreateWithAttributedString(value),ctx)
        }
        let dark=CGColor(gray:0.1,alpha:1), blue=CGColor(red:0.05,green:0.3,blue:0.75,alpha:1)
        for i in 0..<34 { line("Lumi   /   Report  \(i)",24,1082 - 32*i,i%4==0 ? blue:dark) }
        let y = (n / 24) * 48
        for i in 0..<48 {
            line("\(120+i)   Build summary   /   TV desktop  ·  完成第 \(i) 项检查   0123456789     ✓    [ready]    Status: connected",
                 316,1090-i*26+y,i%5==0 ? blue:dark)
        }
        ctx.setFillColor(blue)
        ctx.fill(CGRect(x:321+(n%60)*18,y:110,width:136,height:7))
        line("Frame \(n)",1380,110,blue)
        return image
    }

    func testNativeCapturePixelFormat() throws {
        // ScreenCaptureKit provides 420v. Validate both a full-height Retina picture
        // and the unchanged resolution of a second 1080p display.
        var session: VTPixelTransferSession?
        XCTAssertEqual(VTPixelTransferSessionCreate(allocator:nil,pixelTransferSessionOut:&session),noErr)
        let converter = try XCTUnwrap(session)
        defer {VTPixelTransferSessionInvalidate(converter)}
        for (width,height) in [(3340,2160),(1920,1080),(3840,2160)] {
            guard let encoder = VideoEncoder(width:width,height:height) else {
                throw XCTSkip("Hardware AVC unavailable")
            }
            let attrs = [kCVPixelBufferIOSurfacePropertiesKey: [:] as NSDictionary] as CFDictionary
            var result: CVPixelBuffer?
            XCTAssertEqual(CVPixelBufferCreate(nil,width,height,kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                                               attrs,&result),kCVReturnSuccess)
            let destination = try XCTUnwrap(result)
            for n in 0..<12 {
                let source=try makeImage(width,height,n)
                XCTAssertEqual(VTPixelTransferSessionTransferImage(converter,from:source,to:destination),noErr)
                let data=try XCTUnwrap(encoder.encode(destination,megabits:30))
                XCTAssertEqual(Int(data[4])*256+Int(data[5]),width)
                XCTAssertEqual(Int(data[6])*256+Int(data[7]),height)
            }
        }
    }

    func testHardwarePackets() throws {
        let size=CaptureSize(width:1728,height:1117,scale:2,video:true)
        guard let encoder=VideoEncoder(width:size.width,height:size.height) else {
            throw XCTSkip("Hardware AVC unavailable")
        }
        for i in 0..<3 {
            try autoreleasepool {
                let image=try makeImage(size.width,size.height,i)
                let packet=try XCTUnwrap(encoder.encode(image,megabits:30))
                XCTAssertEqual(packet.prefix(4), Data("L264".utf8))
                if i==0 {
                    XCTAssertGreaterThan(packet[9],0)
                    XCTAssertGreaterThan(packet[11],0)
                }
            }
        }
    }

    func testJpegFrame() throws {
        let size=CaptureSize(width:1728,height:1117,scale:2,video:false)
        let image=try makeImage(size.width,size.height,0)
        let quality=CIImageRepresentationOption(rawValue:kCGImageDestinationLossyCompressionQuality as String)
        let ci=CIContext(options:[.cacheIntermediates:false])
        let space=try XCTUnwrap(CGColorSpace(name:CGColorSpace.sRGB))
        let packet=try XCTUnwrap(ci.jpegRepresentation(of:CIImage(cvPixelBuffer:image),
                                                       colorSpace:space,options:[quality:0.88]))
        XCTAssertEqual(packet.prefix(2),Data([0xff,0xd8]))
        XCTAssertLessThanOrEqual(packet.count,VideoEncoder.maxPayload)
    }
}
