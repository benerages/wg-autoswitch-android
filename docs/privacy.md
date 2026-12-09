---
title: WG-AutoSwitch – Privacy policy / Datenschutzerklärung
---

# WG-AutoSwitch for Android – Privacy policy

*Effective: 9 December 2026 · Developer: Cornel Ackermann (GitHub: benerages)*

**In short: WG-AutoSwitch collects no personal data, sends nothing to the developer
or to third parties, and contains no analytics, advertising or tracking.**

## What the app processes – only on your device

| Data | Why | Where it stays |
|---|---|---|
| WireGuard tunnel configurations (including private keys) | to set up the tunnels you imported | on the device, encrypted with AES-256-GCM, key in the Android Keystore; excluded from backups |
| Rules (network names, BSSIDs, gateway addresses, DNS domains) | to recognise trusted networks | on the device; excluded from backups |
| Name (SSID) and identifier (BSSID) of the connected Wi-Fi, security type, gateway, DNS domain | to decide whether a network is trusted | read when the network changes, kept in memory; written to a rule only when you save one, and the Wi-Fi name (not the BSSID) to the event log |
| Event log (state changes with the network name – Wi-Fi SSID or Ethernet DNS domain – and errors, at most 200 entries) | to show you what the app did and where | on the device; excluded from backups; can be cleared anytime in the Log tab or deleted with the app |

### Location permission

Android treats Wi-Fi names and identifiers as location data. The app asks for location
access (including "Allow all the time") **only** to read the SSID and BSSID of the
connected Wi-Fi in the background, so it can switch the tunnel off on your trusted
networks and on everywhere else. When you save a trusted Wi-Fi rule or actively run the
foreground access-point learning helper, the app also reads Android's cached nearby Wi-Fi
scan results locally on the device to detect additional bands or access points of that same
network. The app never determines your GPS position and never sends these details anywhere.

### Camera permission

The camera is used only while you scan a WireGuard QR code or the codes of a
phone-to-phone transfer. Images are processed on the
device to read the code and are neither stored nor transmitted.

### Full backup and screen lock

Only when you tap "Export everything" → "File with password", the app writes all tunnels (including private keys),
rules and settings into one file at a location **you** choose. Before that, Android asks for
your screen lock (fingerprint, face or PIN/pattern/password; the app only learns whether it
succeeded). The file is encrypted with AES-256-GCM using a key derived from a password you
choose (PBKDF2-HMAC-SHA256, 600 000 iterations); the developer cannot open it, and a lost
password cannot be recovered. What happens to the file afterwards (for example, copying it
to your new phone) is up to you.

"Export everything" → "QR code" transfers the same content directly to your new phone, also only after the
screen lock. The new phone shows a one-time key; the old phone encrypts everything for exactly
that key (ECDH P-256, AES-256-GCM) and shows the result as QR codes on its screen. Nothing is
sent over a network, no file is written, and only the new phone can decrypt the codes.

## Network connections

The app makes no connections to developer servers, analytics services, or third parties.
Network connections occur only for:
1. **Your WireGuard tunnels:** Your VPN traffic goes directly to the WireGuard servers **you**
   configured; the developer has no access to them.
2. **Optional local TLS certificate pinning:** Only if you explicitly configure a TLS pin on
   a rule (or tap "Pin router certificate"), the app opens a brief local TLS handshake to the
   router or host **you** entered to verify its certificate fingerprint (no HTTP data is sent).

The links to the project page on GitHub open your browser; GitHub's privacy policy
applies there.

Android may send its own connectivity checks and time synchronisation past the VPN;
an app cannot prevent this.

## Sharing, retention, deletion

No data is shared, sold or transferred. Everything is stored only on your device and is
deleted completely when you uninstall the app (a backup file you exported yourself stays
where you saved it). You can also clear the event log and delete
tunnels or rules in the app at any time.

## Children

The app is not directed at children and collects no data from anyone.

## Changes and contact

Changes to this policy are published on this page with a new date.
Questions: [github.com/benerages/wg-autoswitch-android/issues](https://github.com/benerages/wg-autoswitch-android/issues)

---

# WG-AutoSwitch für Android – Datenschutzerklärung

*Gültig ab: 9. Dezember 2026 · Entwickler: Cornel Ackermann (GitHub: benerages)*

**Kurz: WG-AutoSwitch erhebt keine personenbezogenen Daten, sendet nichts an den
Entwickler oder an Dritte und enthält weder Analyse noch Werbung noch Tracking.**

## Was die App verarbeitet – nur auf deinem Gerät

| Daten | Wozu | Wo sie bleiben |
|---|---|---|
| WireGuard-Tunnelkonfigurationen (inkl. privater Schlüssel) | um die importierten Tunnel aufzubauen | auf dem Gerät, verschlüsselt mit AES-256-GCM, Schlüssel im Android Keystore; von Sicherungen ausgenommen |
| Regeln (Netznamen, BSSIDs, Gateway-Adressen, DNS-Domänen) | um vertraute Netze zu erkennen | auf dem Gerät; von Sicherungen ausgenommen |
| Name (SSID) und Kennung (BSSID) des verbundenen WLANs, Sicherheitstyp, Gateway, DNS-Domäne | um zu entscheiden, ob ein Netz vertraut ist | bei einem Netzwechsel gelesen, im Arbeitsspeicher; in eine Regel nur, wenn du sie speicherst, und der WLAN-Name (nicht die BSSID) ins Ereignisprotokoll |
| Ereignisprotokoll (Zustandswechsel mit Netzname – WLAN-SSID oder DNS-Domäne bei Ethernet – und Fehler, höchstens 200 Einträge) | um dir zu zeigen, was die App wo getan hat | auf dem Gerät; von Sicherungen ausgenommen; jederzeit im Protokoll-Tab oder mit der App löschbar |

### Standortberechtigung

Android behandelt WLAN-Namen und -Kennungen als Standortdaten. Die App fragt nach dem
Standort (auch «Immer zulassen») **nur**, um SSID und BSSID des verbundenen WLANs im
Hintergrund zu lesen. So schaltet sie den Tunnel in deinen vertrauten Netzen aus und
überall sonst ein. Wenn du eine vertraute WLAN-Regel speicherst oder im Vordergrund aktiv
die Access-Point-Lernfunktion startest, liest die App ausserdem lokal die von Android
zwischengespeicherten WLAN-Scan-Ergebnisse, um weitere Bänder oder Access Points desselben
Netzes zu erkennen. Die App ermittelt nie deine GPS-Position und überträgt diese Angaben
nirgendwohin.

### Kameraberechtigung

Die Kamera wird nur verwendet, während du einen WireGuard-QR-Code oder die Codes einer
Übertragung von Handy zu Handy scannst. Die Bilder
werden auf dem Gerät ausgewertet und weder gespeichert noch übertragen.

### Vollständige Sicherung und Displaysperre

Nur wenn du auf „Alles exportieren“ → „Datei mit Passwort“ tippst, schreibt die App alle Tunnel (inkl. privater
Schlüssel), Regeln und Einstellungen in eine Datei an einem Ort, den **du** wählst. Vorher
fragt Android nach deiner Displaysperre (Fingerabdruck, Gesicht oder PIN/Muster/Passwort; die
App erfährt nur, ob sie erfolgreich war). Die Datei ist mit AES-256-GCM verschlüsselt, mit
einem Schlüssel aus einem Passwort deiner Wahl (PBKDF2-HMAC-SHA256, 600 000 Durchläufe); der
Entwickler kann sie nicht öffnen, und ein vergessenes Passwort lässt sich nicht
wiederherstellen. Was danach mit der Datei geschieht (etwa das Kopieren auf dein neues
Handy), bestimmst du.

„Alles exportieren“ → „QR-Code“ überträgt denselben Inhalt direkt auf dein neues Handy, ebenfalls erst
nach der Displaysperre. Das neue Handy zeigt einen Einmal-Schlüssel; das alte verschlüsselt
alles genau für diesen Schlüssel (ECDH P-256, AES-256-GCM) und zeigt das Ergebnis als QR-Codes
auf dem Bildschirm. Es wird nichts über ein Netzwerk gesendet, keine Datei geschrieben, und nur
das neue Handy kann die Codes entschlüsseln.

## Netzverbindungen

Die App baut keine Verbindungen zu Servern des Entwicklers, zu Analysediensten oder zu
Dritten auf. Netzverbindungen entstehen ausschliesslich für:
1. **Deine WireGuard-Tunnel:** Dein VPN-Verkehr läuft direkt zu den von **dir**
   eingerichteten WireGuard-Servern; der Entwickler hat keinen Zugriff darauf.
2. **Optionales lokales TLS-Zertifikat-Pinning:** Nur wenn du bei einer Regel ausdrücklich
   einen TLS-Pin einrichtest (oder «Router-Zertifikat anheften» antippst), führt die App
   einen kurzen lokalen TLS-Handshake mit dem von **dir** angegebenen Router/Host durch, um
   dessen Zertifikats-Fingerabdruck zu prüfen (ohne HTTP-Daten zu senden).

Die Links zur Projektseite auf GitHub öffnen deinen Browser; dort gilt die
Datenschutzerklärung von GitHub.

Android kann eigene Konnektivitätsprüfungen und die Zeitsynchronisation am VPN vorbei
senden; das kann keine App verhindern.

## Weitergabe, Aufbewahrung, Löschung

Es werden keine Daten weitergegeben, verkauft oder übertragen. Alles liegt nur auf deinem
Gerät und wird beim Deinstallieren vollständig gelöscht (eine von dir selbst exportierte
Sicherungsdatei bleibt dort, wo du sie gespeichert hast). Ereignisprotokoll, Tunnel und
Regeln kannst du jederzeit auch in der App löschen.

## Kinder

Die App richtet sich nicht an Kinder und erhebt von niemandem Daten.

## Änderungen und Kontakt

Änderungen dieser Erklärung werden auf dieser Seite mit neuem Datum veröffentlicht.
Fragen: [github.com/benerages/wg-autoswitch-android/issues](https://github.com/benerages/wg-autoswitch-android/issues)
