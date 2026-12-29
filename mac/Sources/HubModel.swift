import Foundation
import SwiftUI

@MainActor
final class HubModel: ObservableObject {
    @Published var subnets: [Subnet] = []
    @Published var selectedSubnet: String = ""
    @Published var hosts: [Host] = []
    @Published var scanning = false
    @Published var status = "pronto"
    @Published var progress = 0.0
    @Published var cache: [String: PanelCacheEntry] = [:]   // chave: "\(port)"

    private var task: Task<Void, Never>?
    private var didAutoScan = false
    private let cacheKey = "ps5hub.panels"

    init() {
        subnets = listSubnets()
        selectedSubnet = subnets.first?.subnet ?? ""
        loadCache()
    }

    // MARK: - Scan

    func startScan() {
        task?.cancel()
        task = Task { await run() }
    }

    // Dispara a primeira varredura automaticamente ao abrir (só uma vez).
    func autoScanOnce() {
        guard !didAutoScan else { return }
        didAutoScan = true
        if !selectedSubnet.isEmpty { startScan() }
    }

    func stop() {
        task?.cancel()
        scanning = false
        status = "parado"
    }

    private func run() async {
        guard !selectedSubnet.isEmpty else { status = "nenhuma rede detectada"; return }
        scanning = true
        hosts = []
        progress = 0
        status = "varrendo rede…"
        let subnet = selectedSubnet
        let ips = (1...254).map { "\(subnet).\($0)" }

        // Fase 1: acha hosts com portas conhecidas abertas.
        var liveOpen: [String: [Panel]] = [:]
        var done = 0
        for chunk in ips.chunked(into: 64) {
            if Task.isCancelled { scanning = false; status = "parado"; return }
            let results = await mapConcurrent(chunk, limit: 160) { ip in
                (ip, await scanHostPanels(ip))
            }
            for (ip, open) in results where !open.isEmpty { liveOpen[ip] = open }
            done += chunk.count
            progress = Double(done) / Double(ips.count)
            status = "varrendo rede… \(done)/\(ips.count)"
        }

        // Identifica PS5: porta-assinatura aberta OU MAC Sony na tabela ARP.
        let arp = readArpTable()
        var ps5 = Set<String>()
        for (ip, open) in liveOpen where open.contains(where: { $0.signature }) { ps5.insert(ip) }
        for (ip, mac) in arp where ip.hasPrefix(subnet + ".") && vendor(forMac: mac) != nil {
            ps5.insert(ip)
        }

        status = ps5.isEmpty ? "concluído · nenhum PS5 encontrado"
                             : "procurando painéis em \(ps5.count) PS5…"

        // Fase 2: deep scan de cada PS5.
        for ip in ps5.sorted(by: { lastOctet($0) < lastOctet($1) }) {
            if Task.isCancelled { break }
            let mac = arp[ip]
            let ven = mac.flatMap { vendor(forMac: $0) }
            let prelim = (liveOpen[ip] ?? []).map { p in
                Service(port: p.port, label: p.label, kind: p.type.rawValue, signature: p.signature,
                        url: p.type == .web ? "http://\(ip):\(p.port)/" : nil, server: nil, title: nil)
            }
            upsert(Host(ip: ip, mac: mac, vendor: ven, deep: false, services: prelim))
            // Camada 1: portas comuns → painéis aparecem rápido.
            let common = await scanCommonPanels(ip: ip)
            if !common.isEmpty {
                rememberServices(common)
                upsert(Host(ip: ip, mac: mac, vendor: ven, deep: false, services: common))
            }
            // Camada 2: sweep completo substitui pelo resultado final.
            let rec = await buildPS5(ip: ip, mac: mac, vendor: ven)
            rememberServices(rec.services)
            upsert(rec)
        }

        scanning = false
        progress = 1
        status = "concluído · \(hosts.count) PS5"
    }

    private func upsert(_ h: Host) {
        if let i = hosts.firstIndex(where: { $0.ip == h.ip }) { hosts[i] = h }
        else { hosts.append(h) }
        hosts.sort { $0.ipLastOctet < $1.ipLastOctet }
    }

    private func lastOctet(_ ip: String) -> Int { Int(ip.split(separator: ".").last ?? "0") ?? 0 }

    // MARK: - Nome exibido / cache

    func displayName(_ s: Service) -> String {
        let c = cache[String(s.port)]
        return c?.custom ?? s.title ?? c?.title ?? s.label
    }

    func isFromCache(_ s: Service) -> Bool {
        let c = cache[String(s.port)]
        if s.title != nil { return false }
        return c?.custom != nil || c?.title != nil
    }

    private func rememberServices(_ services: [Service]) {
        var changed = false
        for s in services where s.url != nil && s.title != nil {
            let key = String(s.port)
            var e = cache[key] ?? PanelCacheEntry()
            if e.title != s.title {
                e.title = s.title
                e.label = s.label
                cache[key] = e
                changed = true
            }
        }
        if changed { saveCache() }
    }

    func setCustomName(port: UInt16, name: String) {
        let key = String(port)
        var e = cache[key] ?? PanelCacheEntry()
        let t = name.trimmingCharacters(in: .whitespacesAndNewlines)
        e.custom = t.isEmpty ? nil : t
        cache[key] = e
        saveCache()
    }

    func clearCache() {
        cache = [:]
        saveCache()
    }

    private func loadCache() {
        guard let data = UserDefaults.standard.data(forKey: cacheKey),
              let decoded = try? JSONDecoder().decode([String: PanelCacheEntry].self, from: data)
        else { return }
        cache = decoded
    }

    private func saveCache() {
        if let data = try? JSONEncoder().encode(cache) {
            UserDefaults.standard.set(data, forKey: cacheKey)
        }
    }
}
