import Foundation

struct Subnet: Identifiable, Hashable, Sendable {
    var id: String { iface + address }
    let iface: String
    let address: String
    let subnet: String
}

struct Service: Identifiable, Sendable {
    let id = UUID()
    let port: UInt16
    let label: String
    let kind: String        // "web" | "ftp" | "tcp"
    let signature: Bool
    let url: String?        // definido quando é painel web navegável
    let server: String?
    let title: String?
}

struct Host: Identifiable, Sendable {
    var id: String { ip }
    let ip: String
    let mac: String?
    let vendor: String?
    let deep: Bool          // já passou pelo deep scan?
    let services: [Service]

    var ipLastOctet: Int { Int(ip.split(separator: ".").last ?? "0") ?? 0 }
    var webServices: [Service] { services.filter { $0.url != nil } }
    var otherServices: [Service] { services.filter { $0.url == nil } }
}

// Cache por porta (sem IP), persistido em UserDefaults.
struct PanelCacheEntry: Codable {
    var title: String?
    var label: String?
    var custom: String?
}
