import SwiftUI

/// Crisp 5x7 dot-matrix / square-pixel text view rendered via SwiftUI Canvas.
/// Zero custom font files required — scales cleanly across iPhone Duo & StandBy widgets.
struct DotMatrixTextView: View {
    let text: String
    var pitch: CGFloat = 4.2
    var dotSize: CGFloat = 3.2
    var color: Color = Color(hex: 0xF4F4F5)
    var squarePixels: Bool = false

    private static let glyphs: [Character: [UInt8]] = [
        "0": [0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110],
        "1": [0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110],
        "2": [0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111],
        "3": [0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110],
        "4": [0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010],
        "5": [0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110],
        "6": [0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110],
        "7": [0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000],
        "8": [0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110],
        "9": [0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100],
        "A": [0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001],
        "B": [0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110],
        "C": [0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110],
        "D": [0b11100, 0b10010, 0b10001, 0b10001, 0b10001, 0b10010, 0b11100],
        "E": [0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111],
        "F": [0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000],
        "G": [0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01110],
        "H": [0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001],
        "I": [0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110],
        "J": [0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100],
        "K": [0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001],
        "L": [0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111],
        "M": [0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001],
        "N": [0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001],
        "O": [0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110],
        "P": [0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000],
        "Q": [0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101],
        "R": [0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001],
        "S": [0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110],
        "T": [0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100],
        "U": [0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110],
        "V": [0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100],
        "W": [0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001],
        "X": [0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001],
        "Y": [0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100],
        "Z": [0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111],
        ".": [0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b01100, 0b01100],
        ":": [0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000],
        "/": [0b00001, 0b00010, 0b00010, 0b00100, 0b01000, 0b01000, 0b10000],
        "%": [0b11001, 0b11010, 0b00010, 0b00100, 0b01000, 0b01011, 0b10011],
        "-": [0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000],
        ">": [0b10000, 0b01000, 0b00100, 0b00010, 0b00100, 0b01000, 0b10000],
        " ": [0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000],
    ]

    private func cols(for ch: Character) -> Int {
        switch ch {
        case " ", ".", ":": return 3
        default: return 5
        }
    }

    private var totalSize: CGSize {
        let chars = Array(text.uppercased())
        let gap = pitch * 1.35
        var w: CGFloat = 0
        for (i, ch) in chars.enumerated() {
            w += CGFloat(cols(for: ch)) * pitch
            if i < chars.count - 1 { w += gap }
        }
        let h = 6 * pitch + dotSize
        return CGSize(width: max(w, 1), height: max(h, 1))
    }

    var body: some View {
        let size = totalSize
        Canvas { ctx, _ in
            let chars = Array(text.uppercased())
            let gap = pitch * 1.35
            var cursorX: CGFloat = 0
            for ch in chars {
                let rows = Self.glyphs[ch] ?? Self.glyphs["-"]!
                let cCount = cols(for: ch)
                let colOffset = (cCount == 3) ? 1 : 0
                for r in 0..<7 {
                    let bits = rows[r]
                    for c in 0..<cCount {
                        let bitIdx = 4 - (c + colOffset)
                        if ((bits >> bitIdx) & 1) == 1 {
                            let rect = CGRect(
                                x: cursorX + CGFloat(c) * pitch,
                                y: CGFloat(r) * pitch,
                                width: dotSize,
                                height: dotSize
                            )
                            if squarePixels {
                                ctx.fill(Path(rect), with: .color(color))
                            } else {
                                ctx.fill(Path(ellipseIn: rect), with: .color(color))
                            }
                        }
                    }
                }
                cursorX += CGFloat(cCount) * pitch + gap
            }
        }
        .frame(width: size.width, height: size.height)
    }
}

/// 3-Layer Concentric Rounded-Square Telemetry Gauge supporting all 4 themes
/// (Nothing LED dots, CRT VFD blocks, 1-Bit E-Ink crisp strokes, Apple Glass smooth glowing rings).
struct SquircleTripleGauge: View, Animatable {
    var ramPct: Double
    var cpuPct: Double
    var diskPct: Double
    let theme: CoverTheme
    var centerLabel: String? = nil

    var animatableData: AnimatablePair<AnimatablePair<Double, Double>, Double> {
        get { AnimatablePair(AnimatablePair(ramPct, cpuPct), diskPct) }
        set {
            ramPct = newValue.first.first
            cpuPct = newValue.first.second
            diskPct = newValue.second
        }
    }

    var body: some View {
        let pal = theme.palette
        GeometryReader { geo in
            let side = min(geo.size.width, geo.size.height)
            ZStack {
                Canvas { ctx, size in
                    let cx = size.width / 2
                    let cy = size.height / 2
                    let outerHalf = side * 0.44
                    let midHalf = side * 0.325
                    let innerHalf = side * 0.21

                    switch theme {
                    case .nothing:
                        drawDotRing(&ctx, cx: cx, cy: cy, half: outerHalf, corner: outerHalf * 0.34, count: 44, pct: ramPct, active: pal.ramColor, dim: pal.dimTrack, dotR: side * 0.024, square: false)
                        drawDotRing(&ctx, cx: cx, cy: cy, half: midHalf, corner: midHalf * 0.32, count: 34, pct: cpuPct, active: pal.cpuColor, dim: pal.dimTrack, dotR: side * 0.023, square: false)
                        drawDotRing(&ctx, cx: cx, cy: cy, half: innerHalf, corner: innerHalf * 0.28, count: 24, pct: diskPct, active: pal.diskColor, dim: pal.dimTrack, dotR: side * 0.021, square: false)

                    case .crt:
                        drawDotRing(&ctx, cx: cx, cy: cy, half: outerHalf, corner: outerHalf * 0.34, count: 36, pct: ramPct, active: pal.ramColor, dim: pal.dimTrack, dotR: side * 0.026, square: true)
                        drawDotRing(&ctx, cx: cx, cy: cy, half: midHalf, corner: midHalf * 0.32, count: 28, pct: cpuPct, active: pal.cpuColor, dim: pal.dimTrack, dotR: side * 0.024, square: true)
                        drawDotRing(&ctx, cx: cx, cy: cy, half: innerHalf, corner: innerHalf * 0.28, count: 20, pct: diskPct, active: pal.diskColor, dim: pal.dimTrack, dotR: side * 0.022, square: true)

                    case .eink:
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: outerHalf, corner: outerHalf * 0.32, pct: ramPct, active: pal.ramColor, track: pal.border, width: side * 0.065, dashedTrack: true, dashedActive: false)
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: midHalf, corner: midHalf * 0.30, pct: cpuPct, active: pal.cpuColor, track: pal.border, width: side * 0.055, dashedTrack: true, dashedActive: false)
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: innerHalf, corner: innerHalf * 0.28, pct: diskPct, active: pal.diskColor, track: pal.border, width: side * 0.055, dashedTrack: true, dashedActive: true)

                    case .glass:
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: outerHalf, corner: outerHalf * 0.36, pct: ramPct, active: pal.ramColor, track: pal.ramColor.opacity(0.18), width: side * 0.065, dashedTrack: false, dashedActive: false)
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: midHalf, corner: midHalf * 0.34, pct: cpuPct, active: pal.cpuColor, track: pal.cpuColor.opacity(0.18), width: side * 0.065, dashedTrack: false, dashedActive: false)
                        drawSolidRing(&ctx, cx: cx, cy: cy, half: innerHalf, corner: innerHalf * 0.30, pct: diskPct, active: pal.diskColor, track: pal.diskColor.opacity(0.18), width: side * 0.065, dashedTrack: false, dashedActive: false)
                    }
                }

                if let centerLabel {
                    DotMatrixTextView(
                        text: centerLabel,
                        pitch: max(2.8, side * 0.021),
                        dotSize: max(2.2, side * 0.017),
                        color: pal.primaryText,
                        squarePixels: pal.useSquareDots
                    )
                }
            }
        }
    }

    private func roundedSquarePoints(cx: CGFloat, cy: CGFloat, half: CGFloat, corner: CGFloat, count: Int) -> [CGPoint] {
        let r = min(corner, half - 1)
        let straight = max(0, (half - r) * 2)
        let arcLen = CGFloat.pi * 0.5 * r
        let total = 4 * straight + 4 * arcLen

        func pointAt(_ dRaw: CGFloat) -> CGPoint {
            var d = dRaw.truncatingRemainder(dividingBy: total)
            if d < 0 { d += total }

            // Start top-center, clockwise
            let halfS = straight / 2
            if d < halfS { return CGPoint(x: cx + d, y: cy - half) }
            d -= halfS
            if d < arcLen {
                let a = -CGFloat.pi / 2 + (d / r)
                return CGPoint(x: cx + half - r + cos(a) * r, y: cy - half + r + sin(a) * r)
            }
            d -= arcLen
            if d < straight { return CGPoint(x: cx + half, y: cy - half + r + d) }
            d -= straight
            if d < arcLen {
                let a = d / r
                return CGPoint(x: cx + half - r + cos(a) * r, y: cy + half - r + sin(a) * r)
            }
            d -= arcLen
            if d < straight { return CGPoint(x: cx + half - r - d, y: cy + half) }
            d -= straight
            if d < arcLen {
                let a = CGFloat.pi / 2 + (d / r)
                return CGPoint(x: cx - half + r + cos(a) * r, y: cy + half - r + sin(a) * r)
            }
            d -= arcLen
            if d < straight { return CGPoint(x: cx - half, y: cy + half - r - d) }
            d -= straight
            if d < arcLen {
                let a = CGFloat.pi + (d / r)
                return CGPoint(x: cx - half + r + cos(a) * r, y: cy - half + r + sin(a) * r)
            }
            d -= arcLen
            return CGPoint(x: cx - half + r + d, y: cy - half)
        }

        return (0..<count).map { i in
            pointAt((CGFloat(i) / CGFloat(count)) * total)
        }
    }

    private func drawDotRing(
        _ ctx: inout GraphicsContext,
        cx: CGFloat,
        cy: CGFloat,
        half: CGFloat,
        corner: CGFloat,
        count: Int,
        pct: Double,
        active: Color,
        dim: Color,
        dotR: CGFloat,
        square: Bool
    ) {
        let pts = roundedSquarePoints(cx: cx, cy: cy, half: half, corner: corner, count: count)
        let lit = Int((pct.clamped(to: 0...100) / 100.0 * Double(count)).rounded())
        for (i, pt) in pts.enumerated() {
            let rect = CGRect(x: pt.x - dotR, y: pt.y - dotR, width: dotR * 2, height: dotR * 2)
            let col = i < lit ? active : dim
            if square {
                ctx.fill(Path(roundedRect: rect, cornerRadius: 1.5), with: .color(col))
            } else {
                ctx.fill(Path(ellipseIn: rect), with: .color(col))
            }
        }
    }

    private func roundedSquarePath(cx: CGFloat, cy: CGFloat, half: CGFloat, corner: CGFloat) -> Path {
        let r = min(corner, half - 1)
        let l = cx - half, t = cy - half, ri = cx + half, b = cy + half
        var p = Path()
        p.move(to: CGPoint(x: cx, y: t))
        p.addLine(to: CGPoint(x: ri - r, y: t))
        p.addArc(center: CGPoint(x: ri - r, y: t + r), radius: r, startAngle: .degrees(-90), endAngle: .degrees(0), clockwise: false)
        p.addLine(to: CGPoint(x: ri, y: b - r))
        p.addArc(center: CGPoint(x: ri - r, y: b - r), radius: r, startAngle: .degrees(0), endAngle: .degrees(90), clockwise: false)
        p.addLine(to: CGPoint(x: l + r, y: b))
        p.addArc(center: CGPoint(x: l + r, y: b - r), radius: r, startAngle: .degrees(90), endAngle: .degrees(180), clockwise: false)
        p.addLine(to: CGPoint(x: l, y: t + r))
        p.addArc(center: CGPoint(x: l + r, y: t + r), radius: r, startAngle: .degrees(180), endAngle: .degrees(270), clockwise: false)
        p.closeSubpath()
        return p
    }

    private func drawSolidRing(
        _ ctx: inout GraphicsContext,
        cx: CGFloat,
        cy: CGFloat,
        half: CGFloat,
        corner: CGFloat,
        pct: Double,
        active: Color,
        track: Color,
        width: CGFloat,
        dashedTrack: Bool,
        dashedActive: Bool
    ) {
        let full = roundedSquarePath(cx: cx, cy: cy, half: half, corner: corner)
        let trackStyle = StrokeStyle(
            lineWidth: dashedTrack ? 1.5 : width,
            lineCap: .round,
            lineJoin: .round,
            dash: dashedTrack ? [2.5, 4.5] : []
        )
        ctx.stroke(full, with: .color(track), style: trackStyle)

        let frac = CGFloat(pct.clamped(to: 0...100) / 100.0)
        guard frac > 0.005 else { return }
        let trimmed = full.trimmedPath(from: 0, to: frac)
        let activeStyle = StrokeStyle(
            lineWidth: width,
            lineCap: dashedActive ? .butt : .round,
            lineJoin: .round,
            dash: dashedActive ? [2.0, 2.0] : []
        )
        ctx.stroke(trimmed, with: .color(active), style: activeStyle)
    }
}

/// Crisp custom vector AI brand emblems (Antigravity, Codex, Claude, Rex).
struct BrandEmblemView: View {
    let brand: String
    var color: Color
    var size: CGFloat = 24

    var body: some View {
        Canvas { ctx, s in
            let w = s.width
            let h = s.height
            let cx = w / 2
            let cy = h / 2
            let key = brand.lowercased()

            if key.contains("anti") || key.contains("agy") {
                // Antigravity 4-point spark star
                var p = Path()
                p.move(to: CGPoint(x: cx, y: h * 0.08))
                p.addQuadCurve(to: CGPoint(x: w * 0.92, y: cy), control: CGPoint(x: cx + w * 0.08, y: cy - h * 0.08))
                p.addQuadCurve(to: CGPoint(x: cx, y: h * 0.92), control: CGPoint(x: cx + w * 0.08, y: cy + h * 0.08))
                p.addQuadCurve(to: CGPoint(x: w * 0.08, y: cy), control: CGPoint(x: cx - w * 0.08, y: cy + h * 0.08))
                p.addQuadCurve(to: CGPoint(x: cx, y: h * 0.08), control: CGPoint(x: cx - w * 0.08, y: cy - h * 0.08))
                p.closeSubpath()
                ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: max(1.6, w * 0.075), lineJoin: .round))
            } else if key.contains("codex") {
                // Codex Hexagon + >_
                let r = min(w, h) * 0.44
                var hex = Path()
                for i in 0..<6 {
                    let a = CGFloat(i) * .pi / 3 - .pi / 2
                    let pt = CGPoint(x: cx + cos(a) * r, y: cy + sin(a) * r)
                    if i == 0 { hex.move(to: pt) } else { hex.addLine(to: pt) }
                }
                hex.closeSubpath()
                ctx.stroke(hex, with: .color(color), style: StrokeStyle(lineWidth: max(1.6, w * 0.075), lineJoin: .round))

                var prompt = Path()
                prompt.move(to: CGPoint(x: cx - r * 0.42, y: cy - r * 0.22))
                prompt.addLine(to: CGPoint(x: cx - r * 0.10, y: cy))
                prompt.addLine(to: CGPoint(x: cx - r * 0.42, y: cy + r * 0.22))
                prompt.move(to: CGPoint(x: cx + r * 0.05, y: cy + r * 0.24))
                prompt.addLine(to: CGPoint(x: cx + r * 0.42, y: cy + r * 0.24))
                ctx.stroke(prompt, with: .color(color), style: StrokeStyle(lineWidth: max(1.6, w * 0.075), lineCap: .round, lineJoin: .round))
            } else if key.contains("claude") {
                // Claude 10-ray sunburst
                let innerR = min(w, h) * 0.14
                let outerR = min(w, h) * 0.44
                for i in 0..<10 {
                    let a = CGFloat(i) * (.pi * 2 / 10)
                    var ray = Path()
                    ray.move(to: CGPoint(x: cx + cos(a) * innerR, y: cy + sin(a) * innerR))
                    ray.addLine(to: CGPoint(x: cx + cos(a) * outerR, y: cy + sin(a) * outerR))
                    ctx.stroke(ray, with: .color(color), style: StrokeStyle(lineWidth: max(1.6, w * 0.08), lineCap: .round))
                }
            } else {
                // Terminal / Rex box
                let rect = CGRect(x: w * 0.12, y: h * 0.18, width: w * 0.76, height: h * 0.64)
                ctx.stroke(Path(roundedRect: rect, cornerRadius: w * 0.12), with: .color(color), style: StrokeStyle(lineWidth: max(1.5, w * 0.075)))
                var p = Path()
                p.move(to: CGPoint(x: w * 0.28, y: h * 0.38))
                p.addLine(to: CGPoint(x: w * 0.44, y: h * 0.50))
                p.addLine(to: CGPoint(x: w * 0.28, y: h * 0.62))
                p.move(to: CGPoint(x: w * 0.50, y: h * 0.62))
                p.addLine(to: CGPoint(x: w * 0.70, y: h * 0.62))
                ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: max(1.5, w * 0.075), lineCap: .round, lineJoin: .round))
            }
        }
        .frame(width: size, height: size)
    }
}
