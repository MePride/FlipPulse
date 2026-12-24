import SwiftUI

enum CoverTheme: String, CaseIterable, Codable, Identifiable {
    case nothing = "nothing"
    case crt = "crt"
    case eink = "eink"
    case glass = "glass"

    var id: String { rawValue }

    var chipLabel: String {
        switch self {
        case .nothing: return "C · DOT"
        case .crt: return "F · CRT"
        case .eink: return "G · E-INK"
        case .glass: return "B · GLASS"
        }
    }

    var displayName: String {
        switch self {
        case .nothing: return "Nothing Dot (C)"
        case .crt: return "CRT Terminal (F)"
        case .eink: return "1-Bit E-Ink (G)"
        case .glass: return "Apple Glass (B)"
        }
    }

    var next: CoverTheme {
        let all = Self.allCases
        guard let idx = all.firstIndex(of: self) else { return .nothing }
        return all[(idx + 1) % all.count]
    }

    var palette: ThemePalette {
        switch self {
        case .nothing:
            return ThemePalette(
                bg: Color.black,
                cardBg: Color(hex: 0x111318),
                selectedCardBg: Color(hex: 0x161920),
                border: Color(hex: 0x2B303A),
                selectedBorder: Color(hex: 0xF4F4F5),
                primaryText: Color(hex: 0xF4F4F5),
                mutedText: Color(hex: 0x8B929E),
                ramColor: Color(hex: 0xF4F4F5),
                cpuColor: Color(hex: 0xE11D2E),
                diskColor: Color(hex: 0x9CA3AF),
                accent: Color(hex: 0xE11D2E),
                dimTrack: Color(hex: 0x23262E),
                isLight: false,
                useSquareDots: false,
                cornerRadius: 16
            )
        case .crt:
            return ThemePalette(
                bg: Color(hex: 0x020603),
                cardBg: Color(hex: 0x041008),
                selectedCardBg: Color(hex: 0x092613),
                border: Color(hex: 0x28D663),
                selectedBorder: Color(hex: 0x39FF7A),
                primaryText: Color(hex: 0x39FF7A),
                mutedText: Color(hex: 0x1E8E45),
                ramColor: Color(hex: 0x39FF7A),
                cpuColor: Color(hex: 0x42F5B3),
                diskColor: Color(hex: 0x39FF7A),
                accent: Color(hex: 0x39FF7A),
                dimTrack: Color(hex: 0x0C2E17),
                isLight: false,
                useSquareDots: true,
                cornerRadius: 4
            )
        case .eink:
            return ThemePalette(
                bg: Color(hex: 0xEBE8DF),
                cardBg: Color(hex: 0xEBE8DF),
                selectedCardBg: Color(hex: 0x141414),
                border: Color(hex: 0x141414),
                selectedBorder: Color(hex: 0x141414),
                primaryText: Color(hex: 0x141414),
                mutedText: Color(hex: 0x5C5952),
                ramColor: Color(hex: 0x141414),
                cpuColor: Color(hex: 0xD93025),
                diskColor: Color(hex: 0x6E6B64),
                accent: Color(hex: 0xD93025),
                dimTrack: Color(hex: 0xCBC7BC),
                isLight: true,
                useSquareDots: true,
                cornerRadius: 12
            )
        case .glass:
            return ThemePalette(
                bg: Color.black,
                cardBg: Color(hex: 0x111724),
                selectedCardBg: Color(hex: 0x182334),
                border: Color(hex: 0x2B384E),
                selectedBorder: Color(hex: 0x60C5FF),
                primaryText: Color(hex: 0xF5F7FB),
                mutedText: Color(hex: 0x9AA5B8),
                ramColor: Color(hex: 0x60C5FF),
                cpuColor: Color(hex: 0x3EE0A0),
                diskColor: Color(hex: 0x9B8CFF),
                accent: Color(hex: 0x60C5FF),
                dimTrack: Color(hex: 0x202A3A),
                isLight: false,
                useSquareDots: false,
                cornerRadius: 20
            )
        }
    }
}

struct ThemePalette {
    let bg: Color
    let cardBg: Color
    let selectedCardBg: Color
    let border: Color
    let selectedBorder: Color
    let primaryText: Color
    let mutedText: Color
    let ramColor: Color
    let cpuColor: Color
    let diskColor: Color
    let accent: Color
    let dimTrack: Color
    let isLight: Bool
    let useSquareDots: Bool
    let cornerRadius: CGFloat
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}
