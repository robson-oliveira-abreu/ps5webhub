# PS5 Web Hub — app nativo Android (Kotlin + Jetpack Compose)

Versão Android do PS5 Web Hub. Varre a rede local, identifica o PS5 **pelas
portas de homebrew abertas** (no Android não dá para ler a tabela ARP sem root,
então não há detecção por MAC), lista os painéis web rodando nele e abre cada
um no navegador ao tocar.

## Requisitos

- Android Studio (recomendado) — já traz o SDK e o Gradle
- Dispositivo/emulador Android 8+ (minSdk 26), na **mesma rede WiFi do PS5**

## Rodar

1. Abra a pasta `android/` no Android Studio.
2. Deixe o Gradle sincronizar (baixa SDK e cria o wrapper automaticamente).
3. Conecte um celular (ou inicie um emulador) e clique em **Run ▶**.

Linha de comando (depois do wrapper criado pelo Studio ou por `gradle wrapper`):

```bash
cd android
./gradlew assembleDebug      # APK em app/build/outputs/apk/debug/
./gradlew installDebug       # instala no device conectado (adb)
```

## Estrutura

```
app/src/main/java/com/ps5webhub/
  MainActivity.kt   UI Compose (lista de PS5, painéis, renomear)
  HubViewModel.kt   estado + orquestração do scan + cache
  Scanner.kt        fases do scan (hosts, deep scan, classificação)
  Net.kt            TCP connect, HTTP, interfaces, concorrência
  Config.kt         portas conhecidas, portas comuns, extração de título
  Models.kt         Host / Service / Subnet / cache
```

A lógica espelha as versões Node (`main`) e Mac (`native-apps/mac`): scan em
duas camadas (portas comuns → sweep completo), classificação de painéis por
HTTP+título, e portas não-web (elfldr) nunca recebem requisição. Detecção de
PS5 é **só por porta-assinatura** (9021, 9090, 1337, etc.).

> Observação: diferente do Mac, este app não foi compilado no ambiente de
> desenvolvimento (sem SDK Android lá). Abra no Android Studio para buildar.
