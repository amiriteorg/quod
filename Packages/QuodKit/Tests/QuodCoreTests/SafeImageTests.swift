import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import QuodCore

/// Avatars come from other players, so decoding must never allocate what the header claims.
@Suite struct SafeImageTests {
    /// A real PNG of the given size, drawn and encoded with ImageIO.
    private func png(width: Int, height: Int) throws -> Data {
        let context = try #require(CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                             space: CGColorSpaceCreateDeviceRGB(),
                                             bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
        context.setFillColor(CGColor(red: 0.94, green: 0.47, blue: 0.16, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let image = try #require(context.makeImage())
        let data = NSMutableData()
        let destination = try #require(CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil))
        CGImageDestinationAddImage(destination, image, nil)
        #expect(CGImageDestinationFinalize(destination))
        return data as Data
    }

    @Test func aNormalImageComesBackNoLargerThanAsked() throws {
        let image = try #require(SafeImage.cgImage(from: try png(width: 900, height: 600), maxPixelSize: 300, sourceLimit: 2048))
        #expect(max(image.width, image.height) <= 300)
    }

    /// Over the limit, the header alone decides: refused without decoding. (A real bomb is the same
    /// file at 40000 px; 3000 keeps the test light.) Under a higher limit, it decodes, scaled down.
    @Test func anImageOverTheSourceLimitIsRefused() throws {
        let big = try png(width: 3000, height: 3000)
        #expect(SafeImage.pixelSize(of: big)?.width == 3000)
        #expect(SafeImage.cgImage(from: big, maxPixelSize: 480, sourceLimit: 2048) == nil)
        let allowed = try #require(SafeImage.cgImage(from: big, maxPixelSize: 480, sourceLimit: 4096))
        #expect(max(allowed.width, allowed.height) <= 480)
    }

    @Test func notAnImageIsNil() {
        #expect(SafeImage.cgImage(from: Data("hello".utf8), maxPixelSize: 100, sourceLimit: 100) == nil)
    }
}
