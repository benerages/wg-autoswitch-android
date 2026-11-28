# WG-AutoSwitch für Android

Native App mit eingebautem WireGuard, die den Tunnel je nach verbundenem Netz automatisch
ein- und ausschaltet und einen eigenen Kill-Switch hat. Leitlinien: **sicher → sparsam → klein → einfach**.

Die Windows-Version liegt in [benerages/wg-autoswitch](https://github.com/benerages/wg-autoswitch); die Entscheidungsregeln sind dieselben, `decide` ist aus deren `src/decide.h` portiert.

Zustände: **OFF** (vertrautes Netz, kein Tunnel) · **BLOCK** (alles gesperrt, Netz wird geprüft) · **ON** (Tunnel aktiv).
Mehr Schutz greift sofort, weniger Schutz erst nach Entprellung und positiver Einstufung.

## Aufbau

| Modul | Inhalt |
|---|---|
| `:decide` | reine Entscheidungslogik (Kotlin/JVM, keine Android-Importe), portiert aus `decide.h` |
| `:app` | Dienst `WgasVpnService`, Netz-Callbacks, Tunnel, Speicher, Compose-UI |

Laufzeit-Abhängigkeiten: `com.wireguard.android:tunnel` (GoBackend, Parser, `libwg-go.so`), AndroidX Core/Activity, Compose Material 3.
Keine Cloud, keine Telemetrie, keine Analyse- oder Crash-SDKs.

## Bauen

Voraussetzung: Android Studio (oder JDK 17 + Android SDK 36).

```sh
./gradlew :decide:test          # Entscheidungslogik testen (läuft ohne Android-SDK)
./gradlew :app:lintRelease      # Lint, Warnungen sind Fehler
./gradlew :app:assembleRelease  # unsignierte Release-APK (nur arm64-v8a, R8)
```

Version steht ausschliesslich in `gradle.properties` (`wgas.version`).

### Release signieren

Schlüssel liegt nie im Repo. Lokal:

```sh
export WGAS_KEYSTORE_PASSWORD=… WGAS_KEY_ALIAS=… WGAS_KEY_PASSWORD=…
./gradlew :app:assembleRelease -Pwgas.signing.store=/pfad/zu/release.jks
sha256sum app/build/outputs/apk/release/*.apk
```

In GitHub Actions: Secrets `WGAS_KEYSTORE_B64`, `WGAS_KEYSTORE_PASSWORD`, `WGAS_KEY_ALIAS`, `WGAS_KEY_PASSWORD`;
ein Tag `v<version>` erzeugt einen Release-Entwurf mit APK und `SHA256SUMS.txt`.

## Einrichtung auf dem Gerät

1. APK installieren, VPN-Berechtigung erteilen.
2. Standort «immer erlauben» nur, wenn WLAN-Regeln genutzt werden.
3. Einstellungen → Netzwerk → VPN → WG-AutoSwitch: **Durchgehend aktives VPN** an,
   **Verbindungen ohne VPN blockieren** aus (sonst Modus «strikt», nie OFF).

## Bekannte Grenzen

- Android sendet Konnektivitätsprüfungen und NTP auch bei aktivem VPN am Tunnel vorbei.
- Modus «sparsam»: Stirbt der Prozess, fliesst Klartext, bis Always-on den Dienst neu startet.

## Stand

- [x] Gerüst, Manifest-Härtung, Design-Thema «A · Klar», CI
- [ ] Meilenstein 1: Spike auf dem Gerät
- [x] `decide` portiert aus `decide.h`, 72 Unit-Tests (inkl. aller Fälle aus tests/test_decide.cpp der Windows-Version)
- [ ] Meilenstein 2: Speicher, Bildschirm «Aktuelles Netz»

## Lizenz

MIT (siehe `LICENSE.txt`). Eingebunden: WireGuard-Tunnel-Bibliothek (Apache 2.0).
