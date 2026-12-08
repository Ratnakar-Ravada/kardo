import AppKit

// Renders Kardo's own vector mark and store artwork. Run from the repository root.
let output = URL(fileURLWithPath: "docs/store-assets", isDirectory: true)
let navy = NSColor(srgbRed: 10/255, green: 20/255, blue: 34/255, alpha: 1)
let teal = NSColor(srgbRed: 143/255, green: 228/255, blue: 210/255, alpha: 1)
let white = NSColor(srgbRed: 235/255, green: 242/255, blue: 253/255, alpha: 1)
let muted = NSColor(srgbRed: 156/255, green: 178/255, blue: 201/255, alpha: 1)
var canvasHeight: CGFloat = 0
func rect(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat) -> NSRect {
    NSRect(x: x, y: canvasHeight-y-h, width: w, height: h)
}
func box(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ radius: CGFloat, _ fill: NSColor) {
    fill.setFill(); NSBezierPath(roundedRect: rect(x,y,w,h), xRadius: radius, yRadius: radius).fill()
}
func text(_ value: String, _ x: CGFloat, _ y: CGFloat, _ size: CGFloat, _ color: NSColor, _ weight: NSFont.Weight = .regular) {
    let attrs: [NSAttributedString.Key: Any] = [.font: NSFont.systemFont(ofSize: size, weight: weight), .foregroundColor: color]
    let s = NSAttributedString(string: value, attributes: attrs)
    s.draw(at: NSPoint(x: x, y: canvasHeight-y-s.size().height))
}
func mark(_ x: CGFloat, _ y: CGFloat, _ size: CGFloat) {
    let s=size/64
    teal.setFill()
    NSBezierPath(rect: rect(x+15*s, y+14*s, 9*s, 36*s)).fill()
    let p = NSBezierPath()
    let pts: [(CGFloat,CGFloat)] = [(29,31),(43,14),(54,14),(39,32),(55,50),(43,50)]
    p.move(to: NSPoint(x:x+pts[0].0*s, y:canvasHeight-y-pts[0].1*s))
    for t in pts.dropFirst() { p.line(to: NSPoint(x:x+t.0*s, y:canvasHeight-y-t.1*s)) }
    p.close(); p.fill()
}
func render(_ name: String, _ width: Int, _ height: Int, draw: () -> Void) throws {
    canvasHeight=CGFloat(height)
    let context=CGContext(data:nil,width:width,height:height,bitsPerComponent:8,bytesPerRow:width*4,space:CGColorSpace(name:CGColorSpace.sRGB)!,bitmapInfo:CGImageAlphaInfo.noneSkipLast.rawValue)!
    let old=NSGraphicsContext.current
    NSGraphicsContext.current=NSGraphicsContext(cgContext:context,flipped:false)
    NSGraphicsContext.current?.imageInterpolation = .high
    draw()
    NSGraphicsContext.current=old
    let bitmap=NSBitmapImageRep(cgImage:context.makeImage()!)
    let data=bitmap.representation(using:.png,properties:[:])!
    try data.write(to:output.appendingPathComponent(name),options:.atomic)
}
try render("icon-512.png",512,512) {
    navy.setFill(); NSBezierPath(rect:rect(0,0,512,512)).fill()
    mark(0,0,512)
}
try render("feature-graphic-1024x500.png",1024,500) {
    navy.setFill(); NSBezierPath(rect:rect(0,0,1024,500)).fill()
    let glow = NSBezierPath(ovalIn:rect(554,-80,650,650))
    NSGradient(starting:NSColor(srgbRed:0.12,green:0.25,blue:0.34,alpha:1),ending:navy)!.draw(in:glow,relativeCenterPosition:NSPoint(x:0.1,y:0))
    mark(49,43,52)
    text("kardo",116,47,34,white,.semibold)
    text("Your cards.",64,151,56,white,.bold)
    text("Within reach.",64,213,56,white,.bold)
    text("Scan · search · copy",67,310,24,muted,.medium)
    box(64,382,190,42,21,NSColor(srgbRed:0.08,green:0.19,blue:0.23,alpha:1))
    text("Offline by design",83,392,18,teal,.semibold)
    // Abstract records are Kardo artwork, with no bank or network branding.
    box(647,110,297,188,24,NSColor(srgbRed:0.16,green:0.27,blue:0.39,alpha:1))
    box(626,139,297,188,24,NSColor(srgbRed:0.12,green:0.31,blue:0.37,alpha:1))
    let card = NSBezierPath(roundedRect:rect(602,171,310,197),xRadius:24,yRadius:24)
    NSGradient(starting:NSColor(srgbRed:0.10,green:0.27,blue:0.34,alpha:1),ending:NSColor(srgbRed:0.06,green:0.13,blue:0.23,alpha:1))!.draw(in:card,angle:0)
    NSColor(srgbRed:0.27,green:0.46,blue:0.53,alpha:1).setStroke(); card.lineWidth=1; card.stroke()
    mark(617,185,46)
    text("Personal card",629,247,23,white,.semibold)
    text("••••   ••••   ••••   4242",629,296,20,teal,.medium)
    text("LOCAL CARD VAULT",629,337,12,muted,.medium)
    box(840,341,94,60,21,teal)
    navy.setStroke()
    let lock=NSBezierPath(roundedRect:rect(874,367,25,20),xRadius:4,yRadius:4); lock.lineWidth=2.6; lock.stroke()
    let shackle=NSBezierPath(); shackle.move(to:NSPoint(x:879,y:canvasHeight-367)); shackle.line(to:NSPoint(x:879,y:canvasHeight-360)); shackle.curve(to:NSPoint(x:894,y:canvasHeight-360),controlPoint1:NSPoint(x:879,y:canvasHeight-349),controlPoint2:NSPoint(x:894,y:canvasHeight-349)); shackle.line(to:NSPoint(x:894,y:canvasHeight-367)); shackle.lineWidth=2.6; shackle.stroke()
}
