import AppKit
import CoreGraphics

let size = 1024
let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: size, pixelsHigh: size, bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
let ctx = NSGraphicsContext.current!.cgContext

// Background rounded square
let rect = CGRect(x: 0, y: 0, width: size, height: size)
let path = CGPath(roundedRect: rect.insetBy(dx: 40, dy: 40), cornerWidth: 210, cornerHeight: 210, transform: nil)
ctx.setFillColor(CGColor(red: 0.078, green: 0.173, blue: 0.243, alpha: 1))
ctx.addPath(path)
ctx.fillPath()

// Amber accent bar at bottom
let bar = CGPath(roundedRect: CGRect(x: 80, y: 80, width: size - 160, height: 120), cornerWidth: 60, cornerHeight: 60, transform: nil)
ctx.setFillColor(CGColor(red: 0.78, green: 0.42, blue: 0.07, alpha: 1))
ctx.addPath(bar)
ctx.fillPath()

// Letters FF
let paragraph = NSMutableParagraphStyle()
paragraph.alignment = .center
let attrs: [NSAttributedString.Key: Any] = [
    .font: NSFont.systemFont(ofSize: 500, weight: .heavy),
    .foregroundColor: NSColor(calibratedRed: 0.96, green: 0.95, blue: 0.91, alpha: 1),
    .paragraphStyle: paragraph,
    .kern: -26
]
let str = NSAttributedString(string: "FF", attributes: attrs)
let strSize = str.size()
str.draw(in: CGRect(x: (CGFloat(size) - strSize.width) / 2, y: (CGFloat(size) - strSize.height) / 2 + 55, width: strSize.width, height: strSize.height))

NSGraphicsContext.restoreGraphicsState()
let png = rep.representation(using: .png, properties: [:])!
try! png.write(to: URL(fileURLWithPath: "assets/icon_1024.png"))
