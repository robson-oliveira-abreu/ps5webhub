import Foundation

// Testa as portas conhecidas num host; devolve as que estão abertas.
func scanHostPanels(_ ip: String) async -> [Panel] {
    let results = await mapConcurrent(PANELS, limit: PANELS.count) { panel in
        (panel, await checkPort(ip, panel.port))
    }
    return results.filter { $0.1 }.map { $0.0 }
}

// Sweep de portas num único host (deep scan).
func collectOpenPorts(_ ip: String, upTo: UInt16) async -> [UInt16] {
    let ports = (1...Int(upTo)).map { UInt16($0) }
    let results = await mapConcurrent(ports, limit: 200) { port in
        (port, await checkPort(ip, port, timeout: 0.35))
    }
    return results.filter { $0.1 }.map { $0.0 }.sorted()
}

// Monta o registro completo de um PS5: acha portas, testa HTTP em cada uma e
// transforma páginas navegáveis em links. Portas não-web conhecidas (elfldr
// etc.) nunca recebem requisição.
func buildPS5(ip: String, mac: String?, vendor: String?) async -> Host {
    var ports = await collectOpenPorts(ip, upTo: DEEP_TO)
    for p in PANEL_BY_PORT.keys where p > DEEP_TO {
        if await checkPort(ip, p) { ports.append(p) }
    }
    ports = Array(Set(ports)).sorted()

    var services: [Service] = []
    for port in ports {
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
    return Host(ip: ip, mac: mac, vendor: vendor, deep: true, services: services)
}
