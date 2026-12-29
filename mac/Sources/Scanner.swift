import Foundation

// Fase 1: só as portas-assinatura bastam para detectar o PS5 e popular o ARP
// (o MAC é resolvido mesmo que a porta esteja fechada).
private let SIGNATURE_PANELS = PANELS.filter { $0.signature }

func scanHostPanels(_ ip: String) async -> [Panel] {
    let results = await mapConcurrent(SIGNATURE_PANELS, limit: SIGNATURE_PANELS.count) { panel in
        (panel, await checkPort(ip, panel.port, timeout: 0.35))
    }
    return results.filter { $0.1 }.map { $0.0 }
}

// Sweep de portas num único host. Concorrência moderada (200) e timeout 0.35s:
// mais que isso sobrecarrega o TCP do console e faz portas abertas sumirem.
func collectOpenPorts(_ ip: String, _ ports: [UInt16], limit: Int = 200) async -> [UInt16] {
    let results = await mapConcurrent(ports, limit: limit) { port in
        (port, await checkPort(ip, port, timeout: 0.35))
    }
    return results.filter { $0.1 }.map { $0.0 }.sorted()
}

// Testa HTTP em cada porta e classifica em painel web (link) ou serviço.
// Portas não-web conhecidas (elfldr etc.) nunca recebem requisição.
func classifyPorts(ip: String, ports: [UInt16]) async -> [Service] {
    var services: [Service] = []
    for port in ports.sorted() {
        let known = PANEL_BY_PORT[port]
        if let k = known, k.type != .web {
            services.append(Service(port: port, label: k.label, kind: k.type.rawValue,
                                    signature: k.signature, url: nil, server: nil, title: nil))
            continue
        }
        let fp = await httpFingerprint(ip, port)
        let isPanel = fp.ok && (fp.status < 400 || fp.title != nil || fp.bytes >= 32)
        if isPanel {
            services.append(Service(port: port, label: known?.label ?? "Painel web", kind: "web",
                                    signature: known?.signature ?? false,
                                    url: "http://\(ip):\(port)/", server: fp.server, title: fp.title))
        } else {
            let label = known?.label ?? (fp.rp ? "Remote Play" : "Porta \(port)")
            services.append(Service(port: port, label: label, kind: known?.type.rawValue ?? "tcp",
                                    signature: known?.signature ?? false,
                                    url: nil, server: nil, title: nil))
        }
    }
    return services
}

// Camada 1 (rápida): só as portas comuns de homebrew.
func scanCommonPanels(ip: String) async -> [Service] {
    let open = await collectOpenPorts(ip, COMMON_PANEL_PORTS, limit: COMMON_PANEL_PORTS.count)
    return await classifyPorts(ip: ip, ports: open)
}

// Camada 2 (completa): sweep 1…DEEP_TO + portas conhecidas fora do alcance.
func buildPS5(ip: String, mac: String?, vendor: String?) async -> Host {
    let range = (1...Int(DEEP_TO)).map { UInt16($0) }
    var ports = await collectOpenPorts(ip, range)
    for p in PANEL_BY_PORT.keys where p > DEEP_TO {
        if await checkPort(ip, p) { ports.append(p) }
    }
    let services = await classifyPorts(ip: ip, ports: Array(Set(ports)))
    return Host(ip: ip, mac: mac, vendor: vendor, deep: true, services: services)
}
