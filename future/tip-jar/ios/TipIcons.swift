import SwiftUI

/// One of the Tip Jar's four little characters, drawn on a 64-point grid: a
/// takeaway cup, a mug, a burger and a heart, each with a face that blinks.
///
/// The geometry and timing are the same numbers as the Android app's
/// TipIcons.kt, so both apps draw the same icons. Change one, change both.
///
/// These are the only things in the app that move on their own, and only on
/// the Tip Jar screen, never beside health data (see Motion). With Reduce
/// Motion on they are drawn still.
struct TipIcon: View {
    let productId: String

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: reduceMotion)) { context in
            Canvas { ctx, size in
                // Every icon reads the same clock, so they stay in step. 3276 s is a whole
                // number of every animation's period, so the wrap is seamless.
                let t = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3276)
                TipArt.draw(productId, in: ctx, size: size, t: t, animated: !reduceMotion)
            }
        }
        .accessibilityHidden(true)
    }
}

/// The drawing behind TipIcon. Each function mirrors the one with the same
/// name in TipIcons.kt.
private enum TipArt {
    typealias C = Palette.TipArt

    static func draw(_ productId: String, in ctx: GraphicsContext, size: CGSize, t: Double, animated: Bool) {
        var g = ctx
        let k = min(size.width, size.height) / 64
        g.translateBy(x: (size.width - 64 * k) / 2, y: (size.height - 64 * k) / 2)
        g.scaleBy(x: k, y: k)
        switch productId {
        case "tip_small": smallCoffee(g, t, animated)
        case "tip_coffee": coffee(g, t, animated)
        case "tip_lunch": lunch(g, t, animated)
        case "tip_big": bigThanks(g, t, animated)
        default: break
        }
    }

    // MARK: timing

    static func pulse(_ p: Double, _ start: Double, _ dur: Double) -> Double {
        (p >= start && p <= start + dur) ? sin(.pi * (p - start) / dur) : 0
    }

    static func frac(_ x: Double) -> Double { x - floor(x) }

    /// Eye openness, 1 = open. A quick blink every 3.6 s.
    static func blink(_ t: Double, _ offset: Double, _ animated: Bool) -> Double {
        guard animated else { return 1 }
        let p = frac((t + offset) / 3.6)
        return 1 - 0.85 * pulse(p, 0, 0.05)
    }

    // MARK: primitives

    static func oval(_ cx: Double, _ cy: Double, _ rx: Double, _ ry: Double) -> Path {
        Path(ellipseIn: CGRect(x: cx - rx, y: cy - ry, width: rx * 2, height: ry * 2))
    }

    /// An oval turned by `radians` about its own centre.
    static func tiltedOval(_ cx: Double, _ cy: Double, _ rx: Double, _ ry: Double, _ radians: Double) -> Path {
        oval(cx, cy, rx, ry).applying(
            CGAffineTransform(translationX: cx, y: cy).rotated(by: radians).translatedBy(x: -cx, y: -cy)
        )
    }

    static func roundRect(_ x: Double, _ y: Double, _ w: Double, _ h: Double, _ r: Double) -> Path {
        Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: r, style: .circular)
    }

    static func fill(_ g: GraphicsContext, _ path: Path, _ color: Color, alpha: Double = 1) {
        var g = g
        g.opacity = alpha
        g.fill(path, with: .color(color))
    }

    static func face(_ g: GraphicsContext, _ cx: Double, _ cy: Double, _ spacing: Double, _ open: Double, _ cheek: Color) {
        for s in [-1.0, 1.0] { fill(g, oval(cx + s * (spacing / 2 + 3.6), cy + 3, 1.9, 1.15), cheek, alpha: 0.55) }
        for s in [-1.0, 1.0] { fill(g, oval(cx + s * spacing / 2, cy, 1.65, 1.65 * open), C.ink) }
        if open > 0.6 {
            for s in [-1.0, 1.0] { fill(g, oval(cx + s * spacing / 2 + 0.55, cy - 0.6, 0.5, 0.5), C.shine) }
        }
        var smile = Path()
        smile.move(to: CGPoint(x: cx - 2.2, y: cy + 2.6))
        smile.addQuadCurve(to: CGPoint(x: cx + 2.2, y: cy + 2.6), control: CGPoint(x: cx, y: cy + 5))
        g.stroke(smile, with: .color(C.ink), style: StrokeStyle(lineWidth: 1.4, lineCap: .round))
    }

    /// One curl of steam rising from (x, y). `p` in 0...1 is its progress through a rise.
    static func steam(_ g: GraphicsContext, _ x: Double, _ y: Double, _ p: Double) {
        let rise = 5 * p
        let sway = 1.0 * sin(2 * .pi * p)
        let alpha = 0.85 * sin(.pi * p)
        guard alpha > 0.01 else { return }
        var curl = Path()
        curl.move(to: CGPoint(x: x, y: y))
        curl.addCurve(to: CGPoint(x: x, y: y - 8), control1: CGPoint(x: x - 3, y: y - 2.5), control2: CGPoint(x: x + 3, y: y - 5.5))
        var g = g
        g.translateBy(x: sway, y: -rise)
        g.opacity = alpha
        g.stroke(curl, with: .color(C.steam), style: StrokeStyle(lineWidth: 2.2, lineCap: .round))
    }

    // MARK: the four characters

    static func smallCoffee(_ ctx: GraphicsContext, _ t: Double, _ animated: Bool) {
        let bob: Double = animated ? -1.5 * sin(2 * Double.pi * t / 2.0) : 0
        steam(ctx, 32, 14, animated ? frac(t / 2.0) : 0.45)
        var g = ctx
        g.translateBy(x: 0, y: bob)
        // body: a tapered paper cup
        var body = Path()
        body.move(to: CGPoint(x: 19, y: 24))
        body.addLine(to: CGPoint(x: 45, y: 24))
        body.addLine(to: CGPoint(x: 41.5, y: 50))
        body.addQuadCurve(to: CGPoint(x: 39.2, y: 52), control: CGPoint(x: 41.2, y: 52))
        body.addLine(to: CGPoint(x: 24.8, y: 52))
        body.addQuadCurve(to: CGPoint(x: 22.5, y: 50), control: CGPoint(x: 22.8, y: 52))
        body.closeSubpath()
        fill(g, body, C.cupBody)
        // sleeve, following the taper
        func xl(_ y: Double) -> Double { 19 + (y - 24) * (3.5 / 26) }
        func xr(_ y: Double) -> Double { 45 - (y - 24) * (3.5 / 26) }
        var sleeve = Path()
        sleeve.move(to: CGPoint(x: xl(39), y: 39))
        sleeve.addLine(to: CGPoint(x: xr(39), y: 39))
        sleeve.addLine(to: CGPoint(x: xr(47), y: 47))
        sleeve.addLine(to: CGPoint(x: xl(47), y: 47))
        sleeve.closeSubpath()
        fill(g, sleeve, C.cupSleeve)
        // lid
        fill(g, roundRect(16, 19, 32, 6, 3), C.cupLid)
        fill(g, roundRect(22, 15.5, 20, 4.5, 2), C.cupLid)
        face(g, 32, 30.5, 8, blink(t, 0, animated), C.cheek)
    }

    static func coffee(_ ctx: GraphicsContext, _ t: Double, _ animated: Bool) {
        steam(ctx, 22, 16, animated ? frac(t / 2.4) : 0.35)
        steam(ctx, 31, 15, animated ? frac(t / 2.4 + 0.5) : 0.7)
        var g = ctx
        let angle: Double = animated ? (4 * Double.pi / 180) * sin(2 * Double.pi * t / 2.6) : 0
        g.translateBy(x: 28, y: 50)
        g.rotate(by: .radians(angle))
        g.translateBy(x: -28, y: -50)
        // handle
        g.stroke(oval(42, 35, 7, 8), with: .color(C.mugBody), lineWidth: 4.5)
        // body
        var body = Path()
        body.move(to: CGPoint(x: 12, y: 22))
        body.addLine(to: CGPoint(x: 42, y: 22))
        body.addLine(to: CGPoint(x: 42, y: 42))
        body.addQuadCurve(to: CGPoint(x: 34, y: 50), control: CGPoint(x: 42, y: 50))
        body.addLine(to: CGPoint(x: 20, y: 50))
        body.addQuadCurve(to: CGPoint(x: 12, y: 42), control: CGPoint(x: 12, y: 50))
        body.closeSubpath()
        fill(g, body, C.mugBody)
        // rim and coffee
        fill(g, oval(27, 22, 15, 3.6), C.mugRim)
        fill(g, oval(27, 22.5, 12.5, 2.5), C.coffee)
        face(g, 27, 33, 10, blink(t, 1.1, animated), C.cheek)
    }

    static func lunch(_ ctx: GraphicsContext, _ t: Double, _ animated: Bool) {
        var hop = 0.0, sx = 1.0, sy = 1.0
        if animated {
            let p = frac(t / 1.4)
            hop = 5 * pulse(p, 0, 0.45)
            let land = pulse(p, 0.45, 0.15), wind = pulse(p, 0.88, 0.12)
            sy = 1 - 0.08 * land - 0.04 * wind
            sx = 1 + 0.06 * land + 0.03 * wind
        }
        // ground shadow shrinks as it rises
        fill(ctx, oval(32, 52, 17 * (1 - 0.04 * hop), 2.2), C.ground)
        var g = ctx
        g.translateBy(x: 32, y: 50 - hop)
        g.scaleBy(x: sx, y: sy)
        g.translateBy(x: -32, y: -50)
        fill(g, roundRect(14, 42, 36, 7.5, 3.5), C.bunBottom)
        fill(g, roundRect(13, 36.5, 38, 6, 3), C.patty)
        var cheese = Path()
        cheese.move(to: CGPoint(x: 13, y: 34.5))
        for (x, y) in [(51, 34.5), (51, 37), (44, 37), (41, 40.5), (38, 37), (24, 37), (21, 40), (18, 37), (13, 37)] as [(Double, Double)] {
            cheese.addLine(to: CGPoint(x: x, y: y))
        }
        cheese.closeSubpath()
        fill(g, cheese, C.cheese)
        fill(g, roundRect(14, 31.5, 36, 3.5, 1.5), C.tomato)
        // lettuce: straight top, scalloped bottom
        var lettuce = Path()
        lettuce.move(to: CGPoint(x: 12.5, y: 28.5))
        lettuce.addLine(to: CGPoint(x: 51.5, y: 28.5))
        lettuce.addLine(to: CGPoint(x: 51.5, y: 31))
        var x = 51.5
        while x > 12.6 {
            lettuce.addQuadCurve(to: CGPoint(x: x - 4.875, y: 31), control: CGPoint(x: x - 2.4375, y: 34))
            x -= 4.875
        }
        lettuce.closeSubpath()
        fill(g, lettuce, C.lettuce)
        // top bun
        var bun = Path()
        bun.move(to: CGPoint(x: 14, y: 30))
        bun.addCurve(to: CGPoint(x: 50, y: 30), control1: CGPoint(x: 14, y: 12), control2: CGPoint(x: 50, y: 12))
        bun.closeSubpath()
        fill(g, bun, C.bunTop)
        fill(g, tiltedOval(25, 20.5, 1.3, 0.8, -0.35), C.seed)
        fill(g, tiltedOval(32, 18.6, 1.3, 0.8, 0), C.seed)
        fill(g, tiltedOval(39, 20.5, 1.3, 0.8, 0.35), C.seed)
        face(g, 32, 24, 8, blink(t, 2.2, animated), C.cheek)
    }

    static func sparkle(_ g: GraphicsContext, _ cx: Double, _ cy: Double, _ s: Double) {
        guard s > 0.01 else { return }
        var star = Path()
        star.move(to: CGPoint(x: cx, y: cy - s))
        star.addQuadCurve(to: CGPoint(x: cx + s, y: cy), control: CGPoint(x: cx, y: cy))
        star.addQuadCurve(to: CGPoint(x: cx, y: cy + s), control: CGPoint(x: cx, y: cy))
        star.addQuadCurve(to: CGPoint(x: cx - s, y: cy), control: CGPoint(x: cx, y: cy))
        star.addQuadCurve(to: CGPoint(x: cx, y: cy - s), control: CGPoint(x: cx, y: cy))
        star.closeSubpath()
        fill(g, star, C.sparkle)
    }

    static let sparkles: [(x: Double, y: Double, r: Double, offset: Double)] = [
        (11, 18, 5, 0), (53, 14, 4, 0.33), (53, 46, 3.5, 0.66), (10, 45, 3, 0.5),
    ]

    static func bigThanks(_ ctx: GraphicsContext, _ t: Double, _ animated: Bool) {
        for s in sparkles {
            let scale = animated ? pulse(frac(t / 1.8 + s.offset), 0, 0.55) : 0.8
            sparkle(ctx, s.x, s.y, s.r * scale)
        }
        var beat = 1.0
        if animated {
            let p = frac(t / 1.3)
            beat = 1 + 0.09 * pulse(p, 0, 0.16) + 0.05 * pulse(p, 0.2, 0.14)
        }
        var g = ctx
        g.translateBy(x: 32, y: 34)
        g.scaleBy(x: beat, y: beat)
        g.translateBy(x: -32, y: -34)
        var heart = Path()
        heart.move(to: CGPoint(x: 32, y: 50))
        heart.addCurve(to: CGPoint(x: 18, y: 20), control1: CGPoint(x: 14, y: 38), control2: CGPoint(x: 10, y: 26))
        heart.addCurve(to: CGPoint(x: 32, y: 22.5), control1: CGPoint(x: 24, y: 15.5), control2: CGPoint(x: 30, y: 18))
        heart.addCurve(to: CGPoint(x: 46, y: 20), control1: CGPoint(x: 34, y: 18), control2: CGPoint(x: 40, y: 15.5))
        heart.addCurve(to: CGPoint(x: 32, y: 50), control1: CGPoint(x: 54, y: 26), control2: CGPoint(x: 50, y: 38))
        heart.closeSubpath()
        fill(g, heart, C.heart)
        fill(g, tiltedOval(21.5, 24.5, 3, 1.9, -0.6), C.heartShine, alpha: 0.8)
        face(g, 32, 31.5, 9, blink(t, 0.6, animated), C.heartCheek)
    }
}
