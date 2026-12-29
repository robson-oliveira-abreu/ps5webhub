package com.ps5webhub

// Fase 1: só as portas-assinatura bastam para detectar o PS5 (sem MAC).
suspend fun scanHostPanels(ip: String): List<Panel> {
    val results = mapConcurrent(SIGNATURE_PANELS, SIGNATURE_PANELS.size) { panel ->
        panel to checkPort(ip, panel.port, timeoutMs = 350)
    }
    return results.filter { it.second }.map { it.first }
}

// Sweep de portas num host. Concorrência moderada (200) e timeout 0.35s: mais
// que isso sobrecarrega o TCP do console e faz portas abertas sumirem.
suspend fun collectOpenPorts(ip: String, ports: List<Int>, limit: Int = 200): List<Int> {
    val results = mapConcurrent(ports, limit) { port ->
        port to checkPort(ip, port, timeoutMs = 350)
    }
    return results.filter { it.second }.map { it.first }.sorted()
}

// Testa HTTP em cada porta e classifica em painel web (link) ou serviço.
// Portas não-web conhecidas (elfldr etc.) nunca recebem requisição.
suspend fun classifyPorts(ip: String, ports: List<Int>): List<Service> {
    val services = mutableListOf<Service>()
    for (port in ports.sorted()) {
        val known = PANEL_BY_PORT[port]
        if (known != null && known.type != PanelType.WEB) {
            services.add(Service(port, known.label, known.type.name.lowercase(), known.signature, null, null, null))
            continue
        }
        val fp = httpFingerprint(ip, port)
        val isPanel = fp.ok && (fp.status < 400 || fp.title != null || fp.bytes >= 32)
        if (isPanel) {
            services.add(
                Service(port, known?.label ?: "Painel web", "web", known?.signature ?: false,
                    "http://$ip:$port/", fp.server, fp.title, fp.icon)
            )
        } else {
            val label = known?.label ?: if (fp.rp) "Remote Play" else "Porta $port"
            services.add(
                Service(port, label, known?.type?.name?.lowercase() ?: "tcp", known?.signature ?: false,
                    null, null, null)
            )
        }
    }
    return services
}

// Camada 1 (rápida): só as portas comuns.
suspend fun scanCommonPanels(ip: String): List<Service> {
    val open = collectOpenPorts(ip, COMMON_PANEL_PORTS, limit = COMMON_PANEL_PORTS.size)
    return classifyPorts(ip, open)
}

// Camada 2 (completa): sweep 1..DEEP_TO + portas conhecidas fora do alcance.
suspend fun buildPS5(ip: String): Host {
    val ports = collectOpenPorts(ip, (1..DEEP_TO).toList()).toMutableList()
    for (p in PANEL_BY_PORT.keys) {
        if (p > DEEP_TO && checkPort(ip, p)) ports.add(p)
    }
    val services = classifyPorts(ip, ports.distinct())
    return Host(ip, deep = true, services = services)
}
