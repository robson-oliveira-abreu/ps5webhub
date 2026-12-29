import SwiftUI
import AppKit

// Troca o ponteiro para a mãozinha no hover (indica que é clicável).
struct PointerOnHover: ViewModifier {
    func body(content: Content) -> some View {
        content.onHover { inside in
            if inside { NSCursor.pointingHand.push() } else { NSCursor.pop() }
        }
    }
}

extension View {
    func pointerCursor() -> some View { modifier(PointerOnHover()) }
}

struct ContentView: View {
    @StateObject private var model = HubModel()
    @State private var renamePort: UInt16?
    @State private var renameText = ""

    var body: some View {
        VStack(spacing: 0) {
            toolbar
            ProgressView(value: model.progress)
                .progressViewStyle(.linear)
                .tint(Palette.accent)
                .padding(.horizontal, 20)
                .padding(.bottom, 8)
            content
        }
        .background(Palette.bg)
        .foregroundStyle(Palette.txt)
        .task { model.autoScanOnce() }
        .alert("Renomear porta \(renamePort.map(String.init) ?? "")", isPresented: renameBinding) {
            TextField("Nome (vazio = usar o título)", text: $renameText)
            Button("Salvar") {
                if let p = renamePort { model.setCustomName(port: p, name: renameText) }
                renamePort = nil
            }
            Button("Cancelar", role: .cancel) { renamePort = nil }
        }
    }

    private var renameBinding: Binding<Bool> {
        Binding(get: { renamePort != nil }, set: { if !$0 { renamePort = nil } })
    }

    // MARK: - Barra superior

    private var toolbar: some View {
        HStack(spacing: 10) {
            Text("PS5 Web Hub").font(.system(size: 17, weight: .bold))
            if !model.subnets.isEmpty {
                Picker("", selection: $model.selectedSubnet) {
                    ForEach(model.subnets) { s in
                        Text("\(s.subnet).0/24").tag(s.subnet)
                    }
                }
                .labelsHidden()
                .frame(width: 150)
            }
            Button(model.scanning ? "Varrendo…" : "Varrer rede") { model.startScan() }
                .disabled(model.scanning)
                .buttonStyle(.borderedProminent)
            if model.scanning {
                Button("Parar") { model.stop() }
            }
            Button("Limpar cache") { model.clearCache() }
            Spacer()
            if model.scanning {
                ProgressView().controlSize(.small).scaleEffect(0.7)
            }
            Text(model.status).font(.system(size: 12)).foregroundStyle(Palette.muted)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
    }

    // MARK: - Lista

    private var content: some View {
        Group {
            if model.hosts.isEmpty {
                VStack(spacing: 16) {
                    Spacer()
                    if model.scanning {
                        ProgressView().controlSize(.large)
                        Text(model.status).foregroundStyle(Palette.muted)
                    } else {
                        Text("Clique em “Varrer rede” para listar os PS5 da sua rede.")
                            .foregroundStyle(Palette.muted)
                    }
                    Spacer()
                }
                .frame(maxWidth: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 14) {
                        ForEach(model.hosts) { host in
                            HostCard(host: host, model: model) { port in
                                renameText = model.cache[String(port)]?.custom ?? ""
                                renamePort = port
                            }
                        }
                    }
                    .padding(20)
                }
            }
        }
    }
}

// MARK: - Card de um PS5

struct HostCard: View {
    let host: Host
    @ObservedObject var model: HubModel
    var onRename: (UInt16) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Text(host.ip).font(.system(size: 18, weight: .bold)).monospacedDigit()
                Text("PS5")
                    .font(.system(size: 11, weight: .bold))
                    .padding(.horizontal, 8).padding(.vertical, 2)
                    .background(Palette.ok.opacity(0.18))
                    .foregroundStyle(Palette.ok)
                    .clipShape(Capsule())
            }
            if let mac = host.mac {
                Text("MAC \(mac)" + (host.vendor.map { " · \($0)" } ?? ""))
                    .font(.system(size: 12)).foregroundStyle(Palette.muted)
            }

            HStack(spacing: 6) {
                section("Páginas rodando (\(host.webServices.count))")
                if !host.deep {
                    ProgressView().controlSize(.small).scaleEffect(0.6)
                }
            }
            if host.webServices.isEmpty {
                HStack(spacing: 6) {
                    if !host.deep { ProgressView().controlSize(.small).scaleEffect(0.6) }
                    Text(host.deep ? "nenhuma página web ativa" : "procurando painéis…")
                        .font(.system(size: 13)).foregroundStyle(Palette.muted)
                }
            } else {
                ForEach(host.webServices) { s in
                    ServiceRow(service: s, model: model, isLink: true, onRename: onRename)
                }
            }

            if !host.otherServices.isEmpty {
                section("Outros serviços")
                ForEach(host.otherServices) { s in
                    ServiceRow(service: s, model: model, isLink: false, onRename: onRename)
                }
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel)
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Palette.ok.opacity(0.25), lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private func section(_ t: String) -> some View {
        Text(t.uppercased())
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(Palette.muted)
            .padding(.top, 12).padding(.bottom, 2)
    }
}

// MARK: - Linha de serviço

struct ServiceRow: View {
    let service: Service
    @ObservedObject var model: HubModel
    let isLink: Bool
    var onRename: (UInt16) -> Void

    var body: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                if isLink {
                    Button {
                        if let u = service.url, let url = URL(string: u) { NSWorkspace.shared.open(url) }
                    } label: {
                        Text(model.displayName(service) + "  ↗")
                            .foregroundStyle(Palette.accent)
                    }
                    .buttonStyle(.plain)
                    .pointerCursor()
                } else {
                    Text(model.displayName(service))
                }
                if let sub = subtitle {
                    Text(sub).font(.system(size: 11)).foregroundStyle(Palette.muted)
                }
            }
            Spacer()
            Text(":\(String(service.port))").font(.system(size: 12)).monospacedDigit()
                .foregroundStyle(Palette.muted)
            Button { onRename(service.port) } label: { Image(systemName: "pencil") }
                .buttonStyle(.plain)
                .foregroundStyle(Palette.muted)
                .pointerCursor()
        }
        .padding(.horizontal, 12).padding(.vertical, 9)
        .background(Palette.panel2)
        .clipShape(RoundedRectangle(cornerRadius: 9))
    }

    private var subtitle: String? {
        var bits: [String] = []
        if let srv = service.server { bits.append(srv) }
        if model.isFromCache(service) { bits.append("cache") }
        if !isLink { bits.append(service.kind) }
        return bits.isEmpty ? nil : bits.joined(separator: " · ")
    }
}
