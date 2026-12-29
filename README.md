# PS5 Web Hub

Varre a rede local, encontra o PS5 (jailbroken) e lista os **painéis web ativos**
dele — toque/clique e abre no navegador. Apps **nativos** para **Android** e **Mac**.

> A antiga versão web/Node foi descontinuada. O histórico continua no git.

## Downloads

- **Página:** https://robson-oliveira-abreu.github.io/ps5webhub/
- **Android (APK):** [última versão](https://github.com/robson-oliveira-abreu/ps5webhub/releases/latest/download/PS5WebHub.apk) — Android 8+ (API 26)
- **Mac (DMG):** [última versão](https://github.com/robson-oliveira-abreu/ps5webhub/releases/latest/download/PS5WebHub-mac.dmg) — macOS 13+
- **Todas as releases:** https://github.com/robson-oliveira-abreu/ps5webhub/releases

O app Mac não é assinado: na 1ª vez, botão direito → **Abrir**
(ou `xattr -dr com.apple.quarantine "PS5 Web Hub.app"`).

## Como funciona

- Varredura TCP da sub-rede /24, detecção do PS5 por **portas-assinatura**
  (sem precisar de root nem de MAC).
- Resultado rápido pelas portas comuns e **sweep completo em segundo plano**.
- Painéis web conhecidos são rotulados; títulos e ícones das páginas são
  cacheados por porta (sem IP, que pode mudar).

## Desenvolvimento

- **Android** (`android/`): Kotlin + Jetpack Compose. Abra no Android Studio ou
  rode `./gradlew assembleDebug`.
- **Mac** (`mac/`): SwiftUI. Gere o projeto com `xcodegen generate` e abra o
  `.xcodeproj`, ou veja o `mac/README.md`.

## Releases (CI)

O workflow `.github/workflows/release.yml` builda APK + DMG e publica a release:

- **Actions → Release → Run workflow**, informe a versão (ex.: `0.0.13`); ou
- `git tag v0.0.13 && git push --tags`.

## Licença

MIT — veja [LICENSE](LICENSE).
