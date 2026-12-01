---
title: WG-AutoSwitch – Privacy policy / Datenschutzerklärung
---

# WG-AutoSwitch for Android – Privacy policy

*Effective: 29 November 2026 · Developer: Cornel Ackermann (GitHub: benerages)*

**In short: WG-AutoSwitch collects no personal data, sends nothing to the developer
or to third parties, and contains no analytics, advertising or tracking.**

## What the app processes – only on your device

| Data | Why | Where it stays |
|---|---|---|
| WireGuard tunnel configurations (including private keys) | to set up the tunnels you imported | on the device, encrypted with AES-256-GCM, key in the Android Keystore; excluded from backups |
| Rules (network names, BSSIDs, gateway addresses, DNS domains) | to recognise trusted networks | on the device; excluded from backups |
| Name (SSID) and identifier (BSSID) of the connected Wi-Fi, security type, gateway, DNS domain | to decide whether a network is trusted | read when the network changes, kept in memory; written to a rule only when you save one, and the Wi-Fi name (not the BSSID) to the event log |
| Event log (state changes with the network name – Wi-Fi SSID or Ethernet DNS domain – and errors, at most 200 entries) | to show you what the app did and where | on the device; excluded from backups; deleted with the app |

### Location permission

Android treats Wi-Fi names and identifiers as location data. The app asks for location
access (including "Allow all the time") **only** to read the SSID and BSSID of the
connected Wi-Fi in the background, so it can switch the tunnel off on your trusted
networks and on everywhere else. The app never determines your position (no GPS, no
Wi-Fi scans, no location requests) and never sends these details anywhere.

### Camera permission

The camera is used only while you scan a WireGuard QR code. Images are processed on the
device to read the code and are neither stored nor transmitted.

## Network connections

The app itself makes no network connections. Your VPN traffic goes through the WireGuard
tunnels you configured to servers **you** chose; the developer has no access to them.
The links "Source code on GitHub" and "Buy me a coffee" open your browser; the privacy
policies of those websites apply there.

Android may send its own connectivity checks and time synchronisation past the VPN;
an app cannot prevent this.

## Sharing, retention, deletion

No data is shared, sold or transferred. Everything is stored only on your device and is
deleted completely when you uninstall the app. You can also delete tunnels and rules in
the app at any time.

## Children

The app is not directed at children and collects no data from anyone.

## Changes and contact

Changes to this policy are published on this page with a new date.
Questions: [github.com/benerages/wg-autoswitch-android/issues](https://github.com/benerages/wg-autoswitch-android/issues)

---

# WG-AutoSwitch für Android – Datenschutzerklärung

*Gültig ab: 29. November 2026 · Entwickler: Cornel Ackermann (GitHub: benerages)*

**Kurz: WG-AutoSwitch erhebt keine personenbezogenen Daten, sendet nichts an den
Entwickler oder an Dritte und enthält weder Analyse noch Werbung noch Tracking.**

## Was die App verarbeitet – nur auf deinem Gerät

| Daten | Wozu | Wo sie bleiben |
|---|---|---|
| WireGuard-Tunnelkonfigurationen (inkl. privater Schlüssel) | um die importierten Tunnel aufzubauen | auf dem Gerät, verschlüsselt mit AES-256-GCM, Schlüssel im Android Keystore; von Sicherungen ausgenommen |
| Regeln (Netznamen, BSSIDs, Gateway-Adressen, DNS-Domänen) | um vertraute Netze zu erkennen | auf dem Gerät; von Sicherungen ausgenommen |
| Name (SSID) und Kennung (BSSID) des verbundenen WLANs, Sicherheitstyp, Gateway, DNS-Domäne | um zu entscheiden, ob ein Netz vertraut ist | bei einem Netzwechsel gelesen, im Arbeitsspeicher; in eine Regel nur, wenn du sie speicherst, und der WLAN-Name (nicht die BSSID) ins Ereignisprotokoll |
| Ereignisprotokoll (Zustandswechsel mit Netzname – WLAN-SSID oder DNS-Domäne bei Ethernet – und Fehler, höchstens 200 Einträge) | um dir zu zeigen, was die App wo getan hat | auf dem Gerät; von Sicherungen ausgenommen; wird mit der App gelöscht |

### Standortberechtigung

Android behandelt WLAN-Namen und -Kennungen als Standortdaten. Die App fragt nach dem
Standort (auch «Immer zulassen») **nur**, um SSID und BSSID des verbundenen WLANs im
Hintergrund zu lesen. So schaltet sie den Tunnel in deinen vertrauten Netzen aus und
überall sonst ein. Die App ermittelt nie deine Position (kein GPS, keine WLAN-Suche,
keine Standortabfragen) und überträgt diese Angaben nirgendwohin.

### Kameraberechtigung

Die Kamera wird nur verwendet, während du einen WireGuard-QR-Code scannst. Die Bilder
werden auf dem Gerät ausgewertet und weder gespeichert noch übertragen.

## Netzverbindungen

Die App selbst baut keine Netzverbindungen auf. Dein VPN-Verkehr läuft durch die von dir
eingerichteten WireGuard-Tunnel zu Servern, die **du** gewählt hast; der Entwickler hat
keinen Zugriff darauf. Die Links «Quellcode auf GitHub» und «Buy me a coffee» öffnen
deinen Browser; dort gelten die Datenschutzbestimmungen dieser Websites.

Android kann eigene Konnektivitätsprüfungen und die Zeitsynchronisation am VPN vorbei
senden; das kann keine App verhindern.

## Weitergabe, Aufbewahrung, Löschung

Es werden keine Daten weitergegeben, verkauft oder übertragen. Alles liegt nur auf deinem
Gerät und wird beim Deinstallieren vollständig gelöscht. Tunnel und Regeln kannst du
jederzeit auch in der App löschen.

## Kinder

Die App richtet sich nicht an Kinder und erhebt von niemandem Daten.

## Änderungen und Kontakt

Änderungen dieser Erklärung werden auf dieser Seite mit neuem Datum veröffentlicht.
Fragen: [github.com/benerages/wg-autoswitch-android/issues](https://github.com/benerages/wg-autoswitch-android/issues)
