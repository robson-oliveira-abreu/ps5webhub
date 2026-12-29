# PS5 Web Hub — app nativo Mac (SwiftUI)

Versão nativa macOS do PS5 Web Hub. Varre a rede local, identifica o PS5
(por MAC Sony ou porta de homebrew), lista os painéis web rodando nele e abre
cada um no navegador padrão ao clicar.

## Requisitos

- macOS 13+
- Xcode 15+
- [xcodegen](https://github.com/yonsson/XcodeGen) (`brew install xcodegen`)

## Rodar

```bash
cd mac
xcodegen generate                 # gera PS5WebHub.xcodeproj a partir de project.yml
open PS5WebHub.xcodeproj           # e rode pelo Xcode (⌘R)
```

Ou pela linha de comando:

```bash
xcodegen generate
xcodebuild -scheme PS5WebHub -configuration Debug build
open ~/Library/Developer/Xcode/DerivedData/PS5WebHub-*/Build/Products/Debug/"PS5 Web Hub.app"
```

Na primeira varredura o macOS pode pedir permissão de **Rede Local** — aceite.

## Estrutura

```
project.yml            definição do projeto (xcodegen)
Sources/
  App.swift            entrada + paleta de cores
  ContentView.swift    UI (lista de PS5, painéis, renomear)
  HubModel.swift       estado + orquestração do scan
  Scanner.swift        fases do scan (hosts, deep scan, classificação)
  Net.swift            TCP connect, HTTP, ARP, interfaces
  Models.swift         Host / Service / Subnet / cache
  Config.swift         portas conhecidas, OUI Sony, extração de título
```

A lógica espelha a versão Node (branch `main`): detecção por porta-assinatura
+ MAC Sony, deep scan com HTTP e título, e portas não-web (elfldr) nunca
recebem requisição.
