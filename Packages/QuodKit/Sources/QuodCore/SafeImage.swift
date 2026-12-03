import CoreGraphics
import Foundation
import ImageIO

/// Decodes images without ever allocating a full-size bitmap.
///
/// Avatars come from other players. A 190 KB PNG can claim 40000×40000 pixels, about 6 GB once
/// decoded, and `UIImage(data:)` would try. This reads the pixel size from the header first,
/// refuses anything larger than `sourceLimit` on a side, and asks ImageIO for a thumbnail no
/// larger than `maxPixelSize`, with the orientation applied.
public enum SafeImage {
    /// The pixel size the header claims, without decoding. Nil when the data is not an image.
    public static func pixelSize(of data: Data) -> (width: Int, height: Int)? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0 else { return nil }
        return (width, height)
    }

    /// A decoded image no larger than `maxPixelSize` on its longer side, or nil when the data is
    /// not an image or claims more than `sourceLimit` pixels on a side.
    public static func cgImage(from data: Data, maxPixelSize: Int, sourceLimit: Int) -> CGImage? {
        guard let size = pixelSize(of: data), size.width <= sourceLimit, size.height <= sourceLimit,
              let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary)
        else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}
