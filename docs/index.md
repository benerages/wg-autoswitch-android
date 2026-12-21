---
title: WG-AutoSwitch for Android
---

# WG-AutoSwitch for Android

**Your WireGuard® tunnel, switched for you: off on your trusted networks, on everywhere
else – with its own kill switch.** No account, no cloud, no ads, no tracking.

<style>
.shots{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:24px;margin:24px 0}
.shots figure{margin:0}
.shots img{width:100%;height:auto}
.shots figcaption{font-size:14px;line-height:1.45;margin-top:8px}
</style>

<div class="shots">
<figure>
<img src="images/protected-light.png" alt="Status screen on mobile data: protected through the tunnel, with received and sent data and the last handshake">
<figcaption><b>Protected on the move.</b> On mobile data, hotspots or unknown Wi-Fi the tunnel is on – with live traffic and handshake.</figcaption>
</figure>
<figure>
<img src="images/trusted-light.png" alt="Status screen on a trusted Wi-Fi: protection active, tunnel off, with a button to switch it on anyway">
<figcaption><b>No detour at home.</b> On your trusted Wi-Fi the tunnel stays off. One tap switches it on anyway, until the next network change.</figcaption>
</figure>
<figure>
<img src="images/rules-light.png" alt="Rule list: Wi-Fi rule with SSID, access point prefix for all bands, security WPA3 and gateway, and an Ethernet rule">
<figcaption><b>Strict trust rules.</b> A Wi-Fi is trusted only by name, access point and protected security type – all bands of an access point in one rule.</figcaption>
</figure>
<figure>
<img src="images/tunnels-light.png" alt="Tunnel list with the default tunnel running and its traffic counters">
<figcaption><b>Several tunnels, one tap.</b> Import from a QR code, a file or the clipboard; switch any tunnel by hand.</figcaption>
</figure>
<figure>
<img src="images/log-light.png" alt="Log grouped by day with one shield per state: trusted network and protected">
<figcaption><b>Kill switch on record.</b> Every network change blocks traffic first, then decides. The local log shows each step – nothing leaves the device.</figcaption>
</figure>
<figure>
<img src="images/settings-light.png" alt="Settings with captive portals, Always-on VPN and battery status, and backup">
<figcaption><b>Set up once.</b> Always-on VPN and battery status at a glance; move everything to a new phone as an encrypted file or by QR code.</figcaption>
</figure>
</div>

The screenshots show made-up example data.

## Install and stay up to date

- **GitHub:** download the signed APK from the [latest release](https://github.com/benerages/wg-autoswitch-android/releases/latest).
- **Obtainium:** [add WG-AutoSwitch to Obtainium](obtainium://add/https://github.com/benerages/wg-autoswitch-android) and get every new release from GitHub. The link needs [Obtainium](https://github.com/ImranR98/Obtainium) on the phone.

## Google Play Closed Beta

Help test WG-AutoSwitch on Android and unlock the public Play Store release:

1. Join the tester Google Group: [wg-autoswitch-testers](https://groups.google.com/g/wg-autoswitch-testers)
2. Opt in and install via Google Play: [Join the test](https://play.google.com/apps/testing/ch.wgautoswitch.android)

Feedback and bug reports are very welcome on [GitHub Issues](https://github.com/benerages/wg-autoswitch-android/issues).

## Features

- Automatic switching on Wi-Fi, mobile data and Ethernet (USB-C dock), event-driven – no polling, no wake-ups
- Kill switch: more protection at once, less protection only after a short, positive check
- Captive portals (hotel, train): allow sign-in for 5 minutes, then protected again
- Official WireGuard implementation; private keys encrypted in the Android Keystore
- Works with Android's Always-on VPN, so protection starts again after a reboot
- Encrypted backup, and moving to a new phone by QR code
- Phones, tablets and foldables; light and dark look
- 13 languages (English, German, French, Italian, Spanish, Dutch, Portuguese (Brazil), Polish, Japanese, Simplified Chinese, Hausa, Yoruba, Igbo)
- Open source under the MIT licence

## About

WG-AutoSwitch started as a small Windows tool that switches WireGuard on and off by network.
The Android app brings the same decision rules to the phone, rebuilt from scratch as a native
Kotlin app: secure first, then frugal with the battery, then small, then simple.

The app has no account, no cloud and no telemetry, and it makes no network connection of its own –
only the WireGuard tunnel you configure. Rules, tunnels and the log stay on your device.
The source code is open under the MIT licence; every release is signed with the project key and
published with SHA-256 checksums.

### Contributors

- [benerages](https://github.com/benerages) – author and maintainer

## Links

- [Source code and releases](https://github.com/benerages/wg-autoswitch-android)
- [Privacy policy / Datenschutzerklärung](privacy.html)
- [Buy me a coffee](https://buymeacoffee.com/benerages)

<small>WireGuard is a registered trademark of Jason A. Donenfeld. WG-AutoSwitch is an independent project.</small>
