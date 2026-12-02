// Draws the Quod app icons: the flat pixel Q from Quod's 5×7 Pixel face, with only its colored
// diagonal tail built from 3D voxel cubes (matching the Quod wordmark). One icon set per
// selectable accent, so the icon follows the app's color.
//
// Usage: swift scripts/make-icon.swift <Assets.xcassets>
// Writes AppIcon.appiconset (tangerine, the primary icon) and AppIcon-<Tint>.appiconset for the others,
// each with the any, dark and tinted (grayscale) appearances.
import AppKit

let glyph = [".###.", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"]
let tail: Set<[Int]> = [[3, 2], [4, 3], [5, 4]]

struct Faces { let front: UInt32; let top: UInt32; let right: UInt32 }
let ivoryFront: UInt32 = 0xF7F1E6

/// Keep in step with `Tint.voxel` in Packages/QuodKit/Sources/QuodCore/Theme.swift.
let tails: [(set: String, faces: Faces)] = [
    ("AppIcon", Faces(front: 0xF58A35, top: 0xFFC089, right: 0xB8520F)),
    ("AppIcon-Ocean", Faces(front: 0x3B8EF0, top: 0x9CCBFF, right: 0x1A56A8)),
    ("AppIcon-Iris", Faces(front: 0x7F6AF0, top: 0xC2B7FF, right: 0x4A37A8)),
    ("AppIcon-Rose", Faces(front: 0xF0588C, top: 0xFFB0CB, right: 0x9C2F66)),
    ("AppIcon-Graphite", Faces(front: 0x8E8E96, top: 0xD0D0D6, right: 0x4A4A52)),
]

func color(_ hex: UInt32, gray: Bool = false) -> CGColor {
    var r = CGFloat((hex >> 16) & 0xFF) / 255, g = CGFloat((hex >> 8) & 0xFF) / 255, b = CGFloat(hex & 0xFF) / 255
    if gray { let l = 0.2126 * r + 0.7152 * g + 0.0722 * b; r = l; g = l; b = l }
    return CGColor(srgbRed: r, green: g, blue: b, alpha: 1)
}

func draw(tail tailFaces: Faces, gray: Bool, to url: URL) {
    let S: CGFloat = 1024
    let ctx = CGContext(data: nil, width: Int(S), height: Int(S), bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpace(name: CGColorSpace.sRGB)!,
                        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    ctx.translateBy(x: 0, y: S)
    ctx.scaleBy(x: 1, y: -1)

    // Ground: near-black with a faint lift toward the top left.
    let ground = CGGradient(colorsSpace: nil, colors: [color(0x26272C, gray: gray), color(0x0B0B0D, gray: gray)] as CFArray, locations: [0, 1])!
    ctx.drawLinearGradient(ground, start: CGPoint(x: 0, y: 0), end: CGPoint(x: S * 0.3, y: S), options: [.drawsAfterEndLocation])

    let cols = glyph[0].count, rows = glyph.count
    let s: CGFloat = 106, depth: CGFloat = 0.42
    let dx = depth * s * 0.75, dy = -depth * s * 0.75
    let ox = 512 - (CGFloat(cols) * s + dx * 0.35) / 2
    let oy = 512 - (CGFloat(rows) * s) / 2

    // A soft shadow cast on the ground: the ellipse itself is drawn off-canvas and only its blur lands.
    ctx.saveGState()
    let shadowRect = CGRect(x: ox + CGFloat(cols) * s / 2 - CGFloat(cols) * s * 0.46,
                            y: oy + CGFloat(rows) * s + 44 - 36, width: CGFloat(cols) * s * 0.92, height: 72)
    ctx.setShadow(offset: CGSize(width: 0, height: -4000), blur: 44, color: CGColor(gray: 0, alpha: 0.7))
    ctx.setFillColor(CGColor(gray: 0, alpha: 1))
    ctx.fillEllipse(in: shadowRect.offsetBy(dx: 0, dy: -4000))
    ctx.restoreGState()

    func filled(_ r: Int, _ c: Int) -> Bool {
        r >= 0 && r < rows && c >= 0 && c < cols && Array(glyph[r])[c] == "#"
    }
    func poly(_ pts: [CGPoint], _ fill: CGColor) {
        ctx.beginPath(); ctx.addLines(between: pts); ctx.closePath(); ctx.setFillColor(fill); ctx.fillPath()
    }

    // 1. Receding 3D top & side faces for the colored accent tail cubes only.
    for r in 0..<rows { for c in 0..<cols where tail.contains([r, c]) {
        let x = ox + CGFloat(c) * s, y = oy + CGFloat(r) * s
        if !tail.contains([r - 1, c]) {
            poly([CGPoint(x: x, y: y), CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + dx, y: y + dy)], color(tailFaces.top, gray: gray))
        }
        if !tail.contains([r, c + 1]) {
            poly([CGPoint(x: x + s, y: y), CGPoint(x: x + s + dx, y: y + dy), CGPoint(x: x + s + dx, y: y + s + dy), CGPoint(x: x + s, y: y + s)], color(tailFaces.right, gray: gray))
        }
    }}

    // 2. Flat pixel Q body (receding tail sides tuck cleanly behind it, matching QuodWordmark).
    ctx.setFillColor(color(ivoryFront, gray: gray))
    for r in 0..<rows { for c in 0..<cols where filled(r, c) && !tail.contains([r, c]) {
        ctx.fill(CGRect(x: ox + CGFloat(c) * s - 0.5, y: oy + CGFloat(r) * s - 0.5, width: s + 1, height: s + 1))
    }}

    // 3. Front faces of the 3D colored tail cubes.
    ctx.setFillColor(color(tailFaces.front, gray: gray))
    for r in 0..<rows { for c in 0..<cols where tail.contains([r, c]) {
        ctx.fill(CGRect(x: ox + CGFloat(c) * s - 0.5, y: oy + CGFloat(r) * s - 0.5, width: s + 1, height: s + 1))
    }}

    let rep = NSBitmapImageRep(cgImage: ctx.makeImage()!)
    try! rep.representation(using: .png, properties: [:])!.write(to: url)
}

let catalog = URL(fileURLWithPath: CommandLine.arguments[1])
for (name, faces) in tails {
    let dir = catalog.appendingPathComponent("\(name).appiconset")
    try! FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    draw(tail: faces, gray: false, to: dir.appendingPathComponent("\(name).png"))
    draw(tail: faces, gray: false, to: dir.appendingPathComponent("\(name)-Dark.png"))
    draw(tail: faces, gray: true, to: dir.appendingPathComponent("\(name)-Tinted.png"))
    let contents = """
    {
      "images" : [
        { "filename" : "\(name).png", "idiom" : "universal", "platform" : "ios", "size" : "1024x1024" },
        { "appearances" : [ { "appearance" : "luminosity", "value" : "dark" } ], "filename" : "\(name)-Dark.png", "idiom" : "universal", "platform" : "ios", "size" : "1024x1024" },
        { "appearances" : [ { "appearance" : "luminosity", "value" : "tinted" } ], "filename" : "\(name)-Tinted.png", "idiom" : "universal", "platform" : "ios", "size" : "1024x1024" }
      ],
      "info" : { "author" : "xcode", "version" : 1 }
    }

    """
    try! contents.write(to: dir.appendingPathComponent("Contents.json"), atomically: true, encoding: .utf8)
}
