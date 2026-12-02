// Draws the app icon: a 3×3 grid of soft tiles, one lit in tangerine.
// Usage: swift scripts/make-icon.swift <output-dir>
import AppKit

func draw(dark: Bool, to url: URL) {
    let size = 1024.0
    // Opaque RGB: App Store icons must not carry an alpha channel.
    let cg = CGContext(data: nil, width: Int(size), height: Int(size), bitsPerComponent: 8, bytesPerRow: 0,
                       space: CGColorSpace(name: CGColorSpace.sRGB)!,
                       bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(cgContext: cg, flipped: false)
    let ctx = NSGraphicsContext.current!.cgContext
    let bgTop = dark ? NSColor(white: 0.09, alpha: 1) : NSColor(red: 0.105, green: 0.102, blue: 0.11, alpha: 1)
    let bgBottom = dark ? NSColor(white: 0.02, alpha: 1) : NSColor(red: 0.03, green: 0.03, blue: 0.035, alpha: 1)
    let gradient = NSGradient(starting: bgTop, ending: bgBottom)!
    gradient.draw(in: NSRect(x: 0, y: 0, width: size, height: size), angle: -90)

    let inset = 212.0, gap = 30.0
    let tile = (size - inset * 2 - gap * 2) / 3
    let lit = (row: 1, col: 2)
    for row in 0..<3 {
        for col in 0..<3 {
            let x = inset + Double(col) * (tile + gap)
            let y = size - inset - Double(row + 1) * tile - Double(row) * gap
            let rect = NSRect(x: x, y: y, width: tile, height: tile)
            let path = NSBezierPath(roundedRect: rect, xRadius: 38, yRadius: 38)
            if row == lit.row && col == lit.col {
                ctx.saveGState()
                ctx.setShadow(offset: .zero, blur: 60, color: NSColor(red: 1, green: 0.55, blue: 0.2, alpha: 0.55).cgColor)
                NSGradient(starting: NSColor(red: 1.0, green: 0.66, blue: 0.33, alpha: 1),
                           ending: NSColor(red: 0.94, green: 0.44, blue: 0.14, alpha: 1))!.draw(in: path, angle: -60)
                ctx.restoreGState()
            } else {
                NSColor(white: 1, alpha: (row + col) % 2 == 0 ? 0.13 : 0.08).setFill()
                path.fill()
            }
        }
    }
    NSGraphicsContext.restoreGraphicsState()
    let rep = NSBitmapImageRep(cgImage: cg.makeImage()!)
    let png = rep.representation(using: .png, properties: [:])!
    try! png.write(to: url)
}

let out = URL(fileURLWithPath: CommandLine.arguments[1])
draw(dark: false, to: out.appendingPathComponent("AppIcon.png"))
draw(dark: true, to: out.appendingPathComponent("AppIcon-Dark.png"))
