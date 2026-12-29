import Foundation

// Até que porta varrer em cada PS5 confirmado (deep scan).
let DEEP_TO: UInt16 = 10240

enum PanelType: String, Sendable {
    case web, ftp, tcp
}

struct Panel: Sendable {
    let port: UInt16
    let label: String
    let type: PanelType
    let signature: Bool
}

// Portas conhecidas: identificam o PS5 e rotulam serviços. Portas `.web`
// conhecidas e as desconhecidas são testadas por HTTP; portas não-web
// (elfldr, FTP, klog) NUNCA recebem requisição.
let PANELS: [Panel] = [
    Panel(port: 9090, label: "etaHEN Toolbox", type: .web, signature: true),
    Panel(port: 8080, label: "payload websrv / Web UI", type: .web, signature: true),
    Panel(port: 3000, label: "itemzflow / Web UI", type: .web, signature: true),
    Panel(port: 80, label: "HTTP (80)", type: .web, signature: false),
    Panel(port: 1337, label: "FTP (etaHEN)", type: .ftp, signature: true),
    Panel(port: 2121, label: "FTP", type: .ftp, signature: true),
    Panel(port: 3232, label: "klog (kernel log)", type: .tcp, signature: true),
    Panel(port: 9021, label: "elfldr / payload injector", type: .tcp, signature: true),
    Panel(port: 9020, label: "payload port", type: .tcp, signature: true),
    Panel(port: 9295, label: "Remote Play", type: .tcp, signature: false),
]

// Portas comuns de homebrew/painéis — varridas primeiro (resultado rápido);
// o sweep completo depois cobre o resto.
let COMMON_PANEL_PORTS: [UInt16] = [
    80, 1337, 2121, 3000, 3232, 5000,
    7070, 8000, 8080, 8081, 8084, 8181, 8888,
    9000, 9020, 9021, 9090, 9095, 9295,
    10000, 10001, 10101,
]

let PANEL_BY_PORT: [UInt16: Panel] = {
    var m: [UInt16: Panel] = [:]
    for p in PANELS { m[p.port] = p }
    return m
}()

// Prefixos OUI (3 primeiros octetos) de consoles Sony/PlayStation.
let SONY_OUI: [String: String] = [
    "00:04:1F": "Sony (SCEI)",
    "00:13:15": "Sony (SCE)",
    "00:15:C1": "Sony (SCE)",
    "00:19:C5": "Sony (SCE)",
    "00:1D:0D": "Sony (SCE)",
    "00:1F:A7": "Sony (SCE)",
    "00:24:8D": "Sony (PlayStation)",
    "D4:F7:D5": "Sony (PlayStation)",
    "00:D9:D1": "Sony Interactive",
    "28:0D:FC": "Sony Interactive (PlayStation)",
    "A8:E3:EE": "Sony Interactive",
    "BC:60:A7": "Sony Interactive",
    "FC:0F:E6": "Sony Interactive (PlayStation)",
]

func normalizeMac(_ mac: String) -> String? {
    let parts = mac.split(whereSeparator: { $0 == ":" || $0 == "-" }).map(String.init)
    guard parts.count == 6 else { return nil }
    return parts.map { ($0.count == 1 ? "0" + $0 : $0).uppercased() }.joined(separator: ":")
}

func vendor(forMac mac: String) -> String? {
    let prefix = mac.split(separator: ":").prefix(3).joined(separator: ":")
    return SONY_OUI[prefix]
}

func extractTitle(_ html: String) -> String? {
    func match(_ pattern: String) -> String? {
        guard let re = try? NSRegularExpression(
            pattern: pattern, options: [.caseInsensitive, .dotMatchesLineSeparators]) else { return nil }
        let range = NSRange(html.startIndex..., in: html)
        guard let m = re.firstMatch(in: html, range: range),
              m.numberOfRanges > 1,
              let r = Range(m.range(at: 1), in: html) else { return nil }
        return String(html[r])
    }
    let raw = match("<title[^>]*>(.*?)</title>")
        ?? match("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']")
        ?? match("<h1[^>]*>(.*?)</h1>")
    guard var t = raw else { return nil }
    t = t.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
    t = t.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
        .trimmingCharacters(in: .whitespacesAndNewlines)
    return t.isEmpty ? nil : String(t.prefix(120))
}
