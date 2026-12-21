<p align="center">
  <img src="docs/images/logo.svg" alt="WG-AutoSwitch logo" width="72" height="72" />
</p>

<h1 align="center">WG-AutoSwitch for Android</h1>

<p align="center">
  <strong>WireGuard® that switches itself: off on the networks you trust, on everywhere else.</strong><br />
  Embedded WireGuard · built-in kill switch · no pings or polling · no telemetry
</p>

<p align="center">
  <a href="https://github.com/benerages/wg-autoswitch-android/releases/latest">
    <img src="https://img.shields.io/github/v/release/benerages/wg-autoswitch-android?style=for-the-badge&label=Download&color=1D4ED8&labelColor=0f172a&logo=android&logoColor=ffffff" alt="Download latest release" />
  </a>
  <a href="https://github.com/benerages/wg-autoswitch-android/releases">
    <img src="https://img.shields.io/github/downloads/benerages/wg-autoswitch-android/total?style=for-the-badge&label=Downloads&color=5ec8a4&labelColor=0f172a&logo=github&logoColor=ffffff" alt="Downloads" />
  </a>
  <a href="#obtainium-automatic-updates">
    <img src="https://img.shields.io/badge/Obtainium-Get%20updates-8B5CF6?style=for-the-badge&logo=obtainium&logoColor=ffffff&labelColor=0f172a" alt="Install and update with Obtainium" />
  </a>
  <a href="https://play.google.com/apps/testing/ch.wgautoswitch.android">
    <img src="https://img.shields.io/badge/Google%20Play-Closed%20Beta-34A853?style=for-the-badge&logo=googleplay&logoColor=ffffff&labelColor=0f172a" alt="Google Play closed beta" />
  </a>
  <a href="https://buymeacoffee.com/benerages">
    <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdc00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=141212" alt="Buy Me a Coffee" />
  </a>
</p>

<p align="center">
  <a href="https://github.com/benerages/wg-autoswitch-android/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/benerages/wg-autoswitch-android/ci.yml?branch=main&label=build&labelColor=0f172a" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?labelColor=0f172a&logo=android&logoColor=ffffff" alt="Android 10 or newer" />
  <a href="LICENSE.txt"><img src="https://img.shields.io/github/license/benerages/wg-autoswitch-android?labelColor=0f172a&color=64748b" alt="MIT license" /></a>
</p>

<p align="center">
  <a href="#what-it-does">What it does</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#install">Install</a> ·
  <a href="#why-wg-autoswitch">Why</a> ·
  <a href="#security-and-privacy">Security</a> ·
  <a href="#building-from-source">Build</a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/trusted-dark.png" />
    <img src="docs/images/trusted-light.png" width="30%" alt="Status screen on a trusted Wi-Fi: protection active, tunnel off" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/protected-dark.png" />
    <img src="docs/images/protected-light.png" width="30%" alt="Status screen on mobile data: protected through the tunnel, with traffic counters" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/rules-dark.png" />
    <img src="docs/images/rules-light.png" width="30%" alt="Rule list: a trusted Wi-Fi, a trusted Ethernet network and the default for all other networks" />
  </picture>
</p>

## What it does

WG-AutoSwitch is a native Android app with WireGuard built in. It watches which network the phone is
on and switches the tunnel to your own WireGuard server by itself. You do not have to remember to
turn the VPN on when you leave the house.

| State | What happens | When |
|---|---|---|
| **Protected** (ON) | All traffic goes through the tunnel. | Mobile data, hotspots, open Wi-Fi and every network no rule trusts. |
| **Trusted network** (OFF) | No tunnel; traffic goes directly over the network. | *Every* connected network matches one of your trust rules. |
| **Blocked** (BLOCK) | All traffic is dropped. | While a network is being assessed, when the tunnel cannot start, and on a captive portal. |

More protection applies at once. Less protection applies only after a short wait (2.5 s by default)
and a positive check. Errors and unclear states never lead to "off".

Design guidelines, in this order: **secure → frugal (battery) → small → simple**.

### Features

- **Automatic switching** on Wi-Fi, mobile data and Ethernet (USB-C dock). It reacts to Android's
  network events instead of polling.
- **Kill switch built in.** Blocking, the tunnel and "off" come from one VPN service, so there is no
  gap between them.
- **Trust rules that are hard to fake.** A Wi-Fi is trusted by name *and* access point *and* a
  protected security type; Ethernet by DNS search domain *and* gateway. You can also pin your
  router's TLS certificate.
- **Learn access points.** Walk through the building once and the app collects the access points of
  your mesh for a rule.
- **Several tunnels.** Import from a QR code, a file or the clipboard. A rule can pick its own tunnel.
- **Captive portals** (hotel, train): sign in for at most 5 minutes, then protection returns.
- **Works with Android's Always-on VPN**, so protection starts again after a reboot.
- **Backup and move.** Everything can go to a new phone as a password-encrypted file or directly by
  QR code. The rules alone can be exported as JSON.
- **Quick Settings tile and notification** show the state with the same shield as the app.
- **Phones, tablets and foldables:** two columns from 840 dp. Light and dark look.
- **13 languages:** English, German, French, Italian, Spanish, Dutch, Portuguese (Brazil), Polish,
  Japanese, Simplified Chinese, Hausa, Yoruba, Igbo.

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/tunnels-dark.png" />
        <img src="docs/images/tunnels-light.png" alt="Tunnel list with the default tunnel running and its traffic counters" />
      </picture>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/log-dark.png" />
        <img src="docs/images/log-light.png" alt="Log grouped by day with one shield per state" />
      </picture>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.png" />
        <img src="docs/images/settings-light.png" alt="Settings: captive portals, Always-on VPN and battery status, backup and move" />
      </picture>
    </td>
  </tr>
  <tr>
    <td align="center"><b>Tunnels</b><br />Several tunnels, switched by the rules or by hand.</td>
    <td align="center"><b>Log</b><br />Every network change blocks first, then decides. The log stays on the device.</td>
    <td align="center"><b>Settings</b><br />Always-on VPN and battery status at a glance, encrypted backup.</td>
  </tr>
</table>

The screenshots follow GitHub's light or dark theme. They show made-up example data and are rendered
by the project's screenshot tests, so they match the current release.

## Install

### From GitHub

1. Download the APK from the [latest release](https://github.com/benerages/wg-autoswitch-android/releases/latest).
2. Optional but recommended: [verify the download](#verify-a-download).
3. Open the APK on the phone and allow the installation.

Requirements: Android 10 or newer, 64-bit ARM (`arm64-v8a`). Trusting a Wi-Fi needs Android 12 or
newer, because older versions do not report the security type.

### Obtainium (automatic updates)

WG-AutoSwitch has no updater of its own. [Obtainium](https://github.com/ImranR98/Obtainium) is an open-source
app that installs apps straight from their GitHub releases and tells you when a new version is out.

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest).
2. In Obtainium, tap **Add app** and paste this address as the **App source URL**:

   ```
   https://github.com/benerages/wg-autoswitch-android
   ```

3. Tap **Add**, then install WG-AutoSwitch. The default options are fine.

You get the same signed APK as from the release page. After the first install, Android accepts only updates
signed with the same key.

### Google Play closed beta

Want to install through Google Play and help unlock the public release?

1. Join the Google Group: [wg-autoswitch-testers](https://groups.google.com/g/wg-autoswitch-testers)
2. Opt in and install from Google Play: [Join the test](https://play.google.com/apps/testing/ch.wgautoswitch.android)

Please keep the app installed for at least 14 days, and open
[an issue](https://github.com/benerages/wg-autoswitch-android/issues) if you spot anything.

### Set up the device

1. Start the app and grant the VPN permission.
2. Import a tunnel (QR code, file or clipboard).
3. Allow location "all the time" only if you want Wi-Fi rules. Android hides the Wi-Fi name and
   access point otherwise.
4. On your home Wi-Fi, open **Status → Current network** and save it as trusted.
5. In Android's settings under Network → VPN → WG-AutoSwitch, turn **Always-on VPN** on and leave
   **Block connections without VPN** off.

About step 5:

- **Always-on VPN** restarts protection after a reboot or an app update.
- **Block connections without VPN** puts the app into strict mode: the tunnel then never switches
  off, not even on trusted networks. The app has its own kill switch, so you do not need this option.
- With Always-on VPN, Android shows the VPN key icon on trusted networks too. The app keeps a VPN
  interface there that routes nothing. Without it, Android would warn all the time that the
  always-on VPN is not connected.

### Verify a download

Every APK is signed with the project key. Its certificate fingerprint (SHA-256):

```
58:EF:49:35:C2:A7:C2:88:17:05:77:77:B3:78:55:40:D8:D3:3E:0F:A1:08:65:A5:20:B3:9F:3E:89:BE:1A:AC
```

Check an APK before installing it:

```sh
apksigner verify --print-certs wg-autoswitch-*.apk | grep "SHA-256"
# expected: 58ef4935c2a7c28817057777b3785540d8d33e0fa10865a520b39f3e89be1aac
sha256sum -c SHA256SUMS.txt     # file hashes, published with every release
```

## Why WG-AutoSwitch?

There are good WireGuard apps for Android already. The most popular auto-switching client,
[WG Tunnel](https://github.com/wgtunnel/android), has far more features: AmneziaWG, multihop, a local
proxy mode, split DNS and control by other apps through intents. WG-AutoSwitch does not try to compete
on features. It does one thing – deciding when your own WireGuard server should carry your traffic –
and is built to be hard to fool and to fail safe.

- **Hard to fool with a fake network.** Anyone can name a Wi-Fi network like yours. A rule that turns
  the tunnel *off* needs at least two properties, one of which is more than a name: for Wi-Fi the SSID
  plus the access point (BSSID) plus a protected security type; for Ethernet the DNS search domain plus
  the gateway IP; optionally a pinned TLS certificate of your router. Open, WEP, metered Wi-Fi
  (hotspots) and mobile data are never trusted.
- **Every network counts.** With Wi-Fi and Ethernet connected at the same time, the tunnel only goes off
  if *every* connected network is trusted – not just the highest-priority one.
- **Never drops protection by mistake.** OFF, BLOCK and ON come from a single VPN service. The kill
  switch is part of the design, not a separate mode you have to remember to turn on.
- **Strict mode follows Android.** If Android's own "Block connections without VPN" is on, the app
  detects it and switches to strict mode by itself.
- **Frugal.** No pings and no periodic polling: the app reacts to Android's network events. The only
  check is one look at the tunnel's traffic counters 20 s after the tunnel comes up, to catch a tunnel
  that is up but blocked.
- **Small attack surface.** Other apps cannot control it (no exported intents), and there is no proxy,
  root or Shizuku support. No analytics, no crash reporting, no connections to the developer.
- **Same rules as on Windows.** The decision logic is ported from
  [WG-AutoSwitch for Windows](https://github.com/benerages/wg-autoswitch), so both behave the same.

**Who it is for:** homelab and self-hosting users with their own WireGuard server (for example on
OPNsense, a router or a VPS) who want the tunnel on everywhere except at home – without having to trust
a Wi-Fi name. If you need AmneziaWG, multihop or a proxy mode, WG Tunnel is the better choice.

### Compared with other options

| | WG-AutoSwitch | [WG Tunnel](https://github.com/wgtunnel/android) | Add-on apps (WG Auto Connect, WGControl on [F-Droid](https://f-droid.org)) | Official WireGuard app | Commercial VPN apps |
|---|---|---|---|---|---|
| Works with your own WireGuard server | ✅ | ✅ | ✅ (via the official app) | ✅ | ❌ own servers only |
| Switches automatically by network | ✅ | ✅ | ✅ | ❌ (Tasker needed) | ✅ trusted-network list |
| Trusts a Wi-Fi network by | SSID **+** BSSID **+** protected security (or TLS pin) | SSID **or** BSSID (wildcards) | one preselected network | – | network name |
| Several networks connected at once | tunnel off only if **all** are trusted | highest-priority network decides | – | – | – |
| Kill switch | built in, always on | separate "Lockdown" mode | none of their own | Android setting | varies |
| Periodic pings / polling | none | ping monitor (default every 30 s) | – | – | – |
| Controllable by other apps | no | yes (intents) | they *are* the controller | yes (`CONTROL_TUNNELS`) | – |
| Captive portal (hotel, train) | timed sign-in, max. 5 min | not documented | not documented | – | varies |

*Based on each project's public documentation, December 2026. Corrections are welcome – please open an
issue.*

## Security and privacy

- **Security:** threat model, the checks CI enforces, known limits and a leak test with OPNsense are
  in [docs/SECURITY.md](docs/SECURITY.md).
- **Privacy:** no data collection, no analytics, and no connections to the developer or to third
  parties. The app only connects to the WireGuard endpoints you configure, and to your router if you
  set up a TLS pin. See the
  [privacy policy](https://benerages.github.io/wg-autoswitch-android/privacy.html)
  ([source](docs/privacy.md)).
- **Keys:** private keys are encrypted with a key in the Android Keystore and are left out of
  Android's backups.

### Known limitations

- Android sends its own connectivity checks and NTP past any VPN. They carry no user data.
- In the default (frugal) mode, if Android kills the process, traffic flows without the tunnel until
  Always-on VPN restarts the service.
- Trusting a Wi-Fi needs the location permission "all the time" and Android 12 or newer. Without
  them a Wi-Fi counts as unknown, so the tunnel is on.

## Building from source

Requirements: JDK 17 or newer and the Android SDK (compile SDK 37). CI builds with JDK 25.

```sh
./gradlew :decide:test                        # decision logic (runs without the Android SDK)
./gradlew :app:testDebugUnitTest              # app unit tests
./gradlew :app:lintRelease                    # lint, warnings are errors
./gradlew :app:validateDebugScreenshotTest    # compare the screens with the reference images
./gradlew :app:assembleRelease                # unsigned release APK (arm64-v8a only, R8)
```

| Module | Contents |
|---|---|
| `:decide` | The decision logic in pure Kotlin/JVM without Android imports, ported from the Windows version's `decide.h`. |
| `:app` | `service/` VPN service and state machine, `net/` network callbacks, `store/` rules and encrypted tunnels, `ui/` Compose screens, `tile/` Quick Settings tile. |

Runtime dependencies: `com.wireguard.android:tunnel` (GoBackend, parser, `libwg-go.so`),
ZXing Android Embedded, AndroidX Core/Activity and Compose Material 3.
The version lives only in `gradle.properties` (`wgas.version`).

<details>
<summary><b>Dependency verification</b></summary>

Every dependency is pinned by SHA-256 in `gradle/verification-metadata.xml`, the Gradle distribution
by `distributionSha256Sum`. After changing or bumping a dependency, regenerate the file and review
the diff:

```sh
./gradlew --write-verification-metadata sha256 :decide:test :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

</details>

<details>
<summary><b>Signing a release</b></summary>

The key is never in the repository. Locally:

```sh
export WGAS_KEYSTORE_PASSWORD=… WGAS_KEY_ALIAS=… WGAS_KEY_PASSWORD=…
./gradlew :app:assembleRelease -Pwgas.signing.store=/path/to/release.jks
sha256sum app/build/outputs/apk/release/*.apk
```

In GitHub Actions the secrets are `WGAS_KEYSTORE_B64`, `WGAS_KEYSTORE_PASSWORD`, `WGAS_KEY_ALIAS` and
`WGAS_KEY_PASSWORD`. A tag `v<version>` creates a draft release with the APK, the App Bundle and
`SHA256SUMS.txt`.

</details>

<details>
<summary><b>Screenshots</b></summary>

The screens are rendered on the JVM, without a device. The reference images live in
`app/src/screenshotTestDebug/reference`. After an intended UI change, renew them with
`./gradlew :app:updateDebugScreenshotTest`, or take the rendered images from the CI run's
`screenshot-diffs` artifact.

The README images come from `ReadmeScreenshots.kt` (made-up data only).
`scripts/readme-screenshots.sh` puts them into the phone frame and writes them to `docs/images`.

</details>

### Testing on a device

A step-by-step guide is in [docs/TESTING.md](docs/TESTING.md). Every CI run offers the signed release
APK under **Actions → run → Artifacts** (`wg-autoswitch-release-…`). It installs as an update over the
previous build.

## Related

The Windows version lives in [benerages/wg-autoswitch](https://github.com/benerages/wg-autoswitch).
The decision rules are the same.

## Contributors

- [benerages](https://github.com/benerages) – author and maintainer

Bug reports and corrections are welcome as
[issues](https://github.com/benerages/wg-autoswitch-android/issues).

## Support

If WG-AutoSwitch is useful to you, you can support its maintenance:

<a href="https://buymeacoffee.com/benerages">
  <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdc00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=141212" alt="Buy Me a Coffee" />
</a>

## License & Trademarks

MIT (see [LICENSE.txt](LICENSE.txt)). Bundled libraries (Apache 2.0): WireGuard tunnel library
(`com.wireguard.android:tunnel`), ZXing Android Embedded, AndroidX / Jetpack Compose.

WG-AutoSwitch is an independent project and is not affiliated with WireGuard. WireGuard is a
registered trademark of Jason A. Donenfeld.
