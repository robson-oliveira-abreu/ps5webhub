import Foundation
import Network
import Darwin

// Sobe o limite de file descriptors para o scan em paralelo não esbarrar nele.
func raiseFileLimit() {
    var lim = rlimit()
    if getrlimit(RLIMIT_NOFILE, &lim) == 0 {
        lim.rlim_cur = min(rlim_t(8192), lim.rlim_max)
        setrlimit(RLIMIT_NOFILE, &lim)
    }
}

// Executa `op` sobre os itens com concorrência limitada e devolve os resultados.
func mapConcurrent<T: Sendable, R: Sendable>(
    _ items: [T],
    limit: Int,
    _ op: @escaping @Sendable (T) async -> R
) async -> [R] {
    var out: [R] = []
    await withTaskGroup(of: R.self) { group in
        var i = 0
        let n = items.count
        let initial = min(limit, n)
        while i < initial { let item = items[i]; group.addTask { await op(item) }; i += 1 }
        while let r = await group.next() {
            out.append(r)
            if Task.isCancelled { group.cancelAll(); break }
            if i < n { let item = items[i]; group.addTask { await op(item) }; i += 1 }
        }
    }
    return out
}

extension Array {
    func chunked(into size: Int) -> [[Element]] {
        guard size > 0 else { return [self] }
        return stride(from: 0, to: count, by: size).map { Array(self[$0..<Swift.min($0 + size, count)]) }
    }
}

// TCP connect: aberto = conectou; recusado/filtrado/timeout = fechado.
func checkPort(_ host: String, _ port: UInt16, timeout: Double = 0.6) async -> Bool {
    await withCheckedContinuation { (cont: CheckedContinuation<Bool, Never>) in
        guard let nwPort = NWEndpoint.Port(rawValue: port) else {
            cont.resume(returning: false); return
        }
        let conn = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: .tcp)
        let q = DispatchQueue(label: "portcheck.\(host).\(port)")
        var resumed = false
        func finish(_ v: Bool) {
            if resumed { return }
            resumed = true
            conn.cancel()
            cont.resume(returning: v)
        }
        conn.stateUpdateHandler = { state in
            switch state {
            case .ready: finish(true)
            case .waiting, .failed, .cancelled: finish(false)
            default: break
            }
        }
        conn.start(queue: q)
        q.asyncAfter(deadline: .now() + timeout) { finish(false) }
    }
}

struct Fingerprint {
    let ok: Bool
    let status: Int
    let title: String?
    let server: String?
    let bytes: Int
    let rp: Bool
}

// GET / numa porta web. URLSession já descomprime gzip/deflate.
func httpFingerprint(_ ip: String, _ port: UInt16, timeout: Double = 1.5) async -> Fingerprint {
    guard let url = URL(string: "http://\(ip):\(port)/") else {
        return Fingerprint(ok: false, status: 0, title: nil, server: nil, bytes: 0, rp: false)
    }
    let cfg = URLSessionConfiguration.ephemeral
    cfg.timeoutIntervalForRequest = timeout
    cfg.timeoutIntervalForResource = timeout
    cfg.requestCachePolicy = .reloadIgnoringLocalAndRemoteCacheData
    let session = URLSession(configuration: cfg)
    var req = URLRequest(url: url)
    req.httpMethod = "GET"
    do {
        let (data, resp) = try await session.data(for: req)
        let http = resp as? HTTPURLResponse
        let status = http?.statusCode ?? 0
        let server = http?.value(forHTTPHeaderField: "Server")
        let rp = http?.value(forHTTPHeaderField: "RP-Version") != nil
        let html = String(data: data, encoding: .utf8) ?? ""
        let bytes = html.trimmingCharacters(in: .whitespacesAndNewlines).count
        return Fingerprint(ok: true, status: status, title: extractTitle(html),
                           server: server, bytes: bytes, rp: rp)
    } catch {
        return Fingerprint(ok: false, status: 0, title: nil, server: nil, bytes: 0, rp: false)
    }
}

// Lê a tabela ARP do sistema (ip -> MAC normalizado).
func readArpTable() -> [String: String] {
    let proc = Process()
    proc.executableURL = URL(fileURLWithPath: "/usr/sbin/arp")
    proc.arguments = ["-an"]
    let pipe = Pipe()
    proc.standardOutput = pipe
    proc.standardError = Pipe()
    do { try proc.run() } catch { return [:] }
    let data = pipe.fileHandleForReading.readDataToEndOfFile()
    proc.waitUntilExit()
    let out = String(data: data, encoding: .utf8) ?? ""

    let ipRe = try! NSRegularExpression(pattern: "\\((\\d{1,3}(?:\\.\\d{1,3}){3})\\)")
    let macRe = try! NSRegularExpression(pattern: "([0-9a-fA-F]{1,2}(?::[0-9a-fA-F]{1,2}){5})")
    var map: [String: String] = [:]
    for line in out.split(separator: "\n") {
        let s = String(line)
        let r = NSRange(s.startIndex..., in: s)
        guard let im = ipRe.firstMatch(in: s, range: r), let ipr = Range(im.range(at: 1), in: s),
              let mm = macRe.firstMatch(in: s, range: r), let mr = Range(mm.range(at: 1), in: s)
        else { continue }
        if let norm = normalizeMac(String(s[mr])) { map[String(s[ipr])] = norm }
    }
    return map
}

// Subnets IPv4 /24 das interfaces ativas.
func listSubnets() -> [Subnet] {
    var result: [Subnet] = []
    var ifaddr: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return [] }
    var ptr: UnsafeMutablePointer<ifaddrs>? = first
    while let p = ptr {
        defer { ptr = p.pointee.ifa_next }
        let flags = Int32(p.pointee.ifa_flags)
        guard let addr = p.pointee.ifa_addr,
              addr.pointee.sa_family == UInt8(AF_INET),
              (flags & IFF_UP) != 0, (flags & IFF_LOOPBACK) == 0 else { continue }
        var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
        getnameinfo(addr, socklen_t(addr.pointee.sa_len),
                    &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST)
        let ip = String(cString: host)
        guard ip.contains("."), !ip.hasPrefix("169.254") else { continue }
        let name = String(cString: p.pointee.ifa_name)
        let subnet = ip.split(separator: ".").prefix(3).joined(separator: ".")
        if !result.contains(where: { $0.subnet == subnet }) {
            result.append(Subnet(iface: name, address: ip, subnet: subnet))
        }
    }
    freeifaddrs(ifaddr)
    return result
}
