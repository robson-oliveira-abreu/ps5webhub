# PS5 Web Hub

App leve que encontra o **PS5 jailbroken na sua rede local** e lista
automaticamente os **painéis web rodando nele** (Payload Manager, Web File
Manager, etaHEN, itemzflow, etc.) como links clicáveis — abrir qualquer painel
em 2 cliques: *Varrer rede* → clicar no painel.

É um **executável único** (sem instalar nada): ao abrir, ele sobe um servidor
local e abre a interface no seu navegador. Funciona em **Windows, macOS e
Linux** (inclusive Raspberry Pi). Sem Electron/Chromium — cada binário tem ~50–70 MB.

> ⚠️ O app precisa rodar numa máquina **na mesma rede do PS5**. Ele não vai para
> a nuvem: a varredura é feita localmente (TCP + ARP). Mantenha só na sua LAN —
> os painéis do PS5 não têm autenticação.

## Instalar (usuário final)

Baixe o executável do seu sistema na página de **[Releases](../../releases)** e abra:

| Sistema            | Arquivo                        |
|--------------------|--------------------------------|
| Windows            | `ps5webhub-win-x64.exe`        |
| macOS (Intel)      | `ps5webhub-macos-x64`          |
| macOS (Apple Silicon) | `ps5webhub-macos-arm64`     |
| Linux              | `ps5webhub-linux-x64`          |
| Raspberry Pi (64b) | `ps5webhub-linux-arm64`        |

No macOS/Linux, dê permissão de execução (`chmod +x ps5webhub-*`) na primeira vez.
Abra, clique em **Varrer rede** e clique no painel que quiser.

## Rodar a partir do código

Requer [Node.js](https://nodejs.org) 18+.

```bash
npm start        # modo servidor:  http://localhost:7000
npm run app      # abre direto no navegador (porta automática)
```

Direto do GitHub, sem clonar:

```bash
npx github:SEU_USUARIO/ps5webhub
```

Para um Raspberry Pi/NAS 24/7, use `node server.js` (modo servidor, sem abrir navegador).

## Gerar os binários

```bash
npm install
npm run build    # gera os executáveis de todos os SOs em dist/
```

Ou faça push de uma tag — o GitHub Actions compila e publica tudo na Release:

```bash
git tag v1.0.0
git push --tags
```

## Configuração (opcional)

- `panels.json` — portas conhecidas usadas para **identificar** o PS5 e rotular
  serviços (etaHEN, elfldr, FTP, klog, Remote Play…). Portas `type: "web"`
  conhecidas e qualquer porta desconhecida são testadas por HTTP para achar
  painéis; portas `type` não-web (ex.: elfldr) **nunca** recebem requisição.
- `oui.json` — prefixos de MAC Sony/PlayStation para marcar um host como PS5.

No app instalado, esses arquivos ficam na pasta de dados do app (editáveis).

### Variáveis de ambiente (modo servidor)

| var           | padrão | descrição                               |
|---------------|--------|-----------------------------------------|
| `PORT`        | 7000   | porta do servidor                       |
| `TIMEOUT`     | 600    | timeout (ms) por sonda TCP              |
| `CONCURRENCY` | 64     | hosts varridos em paralelo              |
| `DEEP_TO`     | 10240  | até que porta varrer em cada PS5        |

## Como funciona

1. Varre o `/24` da sua rede e lê a tabela ARP.
2. Marca como **PS5** quem tem MAC Sony **ou** porta de homebrew aberta.
3. Em cada PS5, faz um sweep de portas e testa HTTP em cada uma — toda página
   navegável vira link, com o título detectado.
4. Painéis ficam em cache no navegador por porta+título (sem IP), então
   continuam reconhecidos quando o IP do PS5 muda.
