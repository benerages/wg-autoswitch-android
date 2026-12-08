# WG-AutoSwitch for Android

Native app with embedded WireGuard that switches the tunnel on and off automatically
depending on the connected network, with its own kill switch.
Guidelines, in this order: **secure → frugal (battery) → small → simple**.

<p>
<img src="docs/images/status-protected.png" width="200" alt="Protected">
<img src="docs/images/tunnels.png" width="200" alt="Tunnels">
<img src="docs/images/rules.png" width="200" alt="Rules">
</p>


The Windows version lives in [benerages/wg-autoswitch](https://github.com/benerages/wg-autoswitch).
The decision rules are the same; `decide` is ported from its `src/decide.h`.

States: **OFF** (trusted network, no tunnel) · **BLOCK** (everything blocked while the network
is being assessed) · **ON** (tunnel active).
More protection applies at once; less protection only after debouncing and a positive classification.

App languages: English (default), German, French, Italian, Spanish, Dutch, Portuguese (Brazil), Polish, Japanese, Simplified Chinese, Hausa, Yoruba, Igbo.

## Google Play Closed Beta

Want to try WG-AutoSwitch via Google Play and help unlock the public release?

1. Join the Google Group: [wg-autoswitch-testers](https://groups.google.com/g/wg-autoswitch-testers)
2. Opt in and install from Google Play: [Join the test](https://play.google.com/apps/testing/ch.wgautoswitch.android)

Please keep the app installed for at least 14 days and open [an issue](https://github.com/benerages/wg-autoswitch-android/issues) if you spot anything.

## Layout

| Module | Contents |
|---|---|
| `:decide` | pure decision logic (Kotlin/JVM, no Android imports), ported from `decide.h` |
| `:app` | `store/` rules + encrypted tunnels, `net/` network callbacks, `ui/` Compose screens; `WgasVpnService` follows in milestone 3 |

Runtime dependencies: `com.wireguard.android:tunnel` (GoBackend, parser, `libwg-go.so`),
AndroidX Core/Activity, Compose Material 3.
No cloud, no telemetry, no analytics or crash-reporting SDKs.

## Building

Requirements: Android Studio (or JDK 17 + Android SDK 36).

```sh
./gradlew :decide:test          # test the decision logic (runs without the Android SDK)
./gradlew :app:lintRelease      # lint, warnings are errors
./gradlew :app:assembleRelease  # unsigned release APK (arm64-v8a only, R8)
```

The version lives only in `gradle.properties` (`wgas.version`).

**Dependency verification:** every dependency is pinned by SHA-256 in
`gradle/verification-metadata.xml`; the Gradle distribution by `distributionSha256Sum`. After changing
or bumping a dependency, regenerate and review the diff:

```sh
./gradlew --write-verification-metadata sha256 :decide:test :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

### Signing a release

The key is never in the repo. Locally:

```sh
export WGAS_KEYSTORE_PASSWORD=… WGAS_KEY_ALIAS=… WGAS_KEY_PASSWORD=…
./gradlew :app:assembleRelease -Pwgas.signing.store=/path/to/release.jks
sha256sum app/build/outputs/apk/release/*.apk
```

In GitHub Actions: secrets `WGAS_KEYSTORE_B64`, `WGAS_KEYSTORE_PASSWORD`, `WGAS_KEY_ALIAS`,
`WGAS_KEY_PASSWORD`; a tag `v<version>` creates a draft release with the APK and `SHA256SUMS.txt`.

## Testing on a device

Step-by-step guide incl. the milestone 1 spike checks: [docs/TESTING.md](docs/TESTING.md).
Every CI run offers the signed release APK under **Actions → run → Artifacts**
(`wg-autoswitch-release-…`). It installs as an update over the previous build.

## Security

Threat model, enforced checks, known limits and the leak test with OPNsense: [docs/SECURITY.md](docs/SECURITY.md).

## Verifying a download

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

## Device setup

1. Install the APK, grant the VPN permission.
2. Allow location "all the time" only if you use Wi-Fi rules.
3. Settings → Network → VPN → WG-AutoSwitch: turn **Always-on VPN** on and
   **Block connections without VPN** off (otherwise the app runs in strict mode and never switches OFF).

## Known limitations

- Android sends connectivity checks and NTP past the tunnel even while a VPN is active.
- Frugal mode: if the process dies, cleartext flows until Always-on restarts the service.

## Status

- [x] Scaffold, manifest hardening, design themes "A · Clear" / "B · Night", CI
- [x] `decide` ported from `decide.h`, 72 unit tests (including every case from the Windows `tests/test_decide.cpp`)
- [ ] Milestone 1: on-device spike (checks in docs/TESTING.md)
- [x] Milestone 3: `WgasVpnService` (BLOCK/ON from one instance), state machine, notification, Quick Settings tile, ring log
- [x] Milestone 2: rules store (`rules.json`), encrypted tunnel store (Keystore AES-GCM), tunnel import checks, "Current network" screen

## Privacy

No data collection, no analytics, no connections to developer or third-party servers (only your configured WireGuard endpoints and optional local router TLS pin checks):
[privacy policy](https://benerages.github.io/wg-autoswitch-android/privacy.html) ([source](docs/privacy.md)).

## Contributors

- [benerages](https://github.com/benerages) – author and maintainer

Like the app? [Buy me a coffee](https://buymeacoffee.com/benerages).

## License & Trademarks

MIT (see `LICENSE.txt`). Bundled libraries (Apache 2.0): WireGuard tunnel library (`com.wireguard.android:tunnel`), ZXing Android Embedded, AndroidX / Jetpack Compose.

WG-AutoSwitch is an independent project and is not affiliated with WireGuard. WireGuard is a registered trademark of Jason A. Donenfeld.
