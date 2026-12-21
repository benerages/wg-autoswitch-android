# Security

What WG-AutoSwitch protects against, how, where the limits are, and how to verify it.

## Threat model

| Threat | Protection |
|---|---|
| Untrusted network reads or alters traffic (café, hotel, mobile, hotspot) | Tunnel ON with `AllowedIPs = 0.0.0.0/0, ::/0` |
| Traffic leaks while the network changes or the tunnel (re)connects | BLOCK state: a TUN that routes everything (IPv4 **and** IPv6) and drops it; BLOCK ↔ ON is gapless (same `VpnService` instance, Android swaps interfaces only once the new one is up) |
| Spoofed "home" network (same SSID) | Trust needs SSID **and** BSSID (or prefix/list) **and** a protected security type; Ethernet needs DNS domain **and** gateway IP; open/OWE/WEP Wi-Fi, metered Wi-Fi (hotspot), mobile data are never trusted |
| Unclear state (permission missing, SSID hidden, damaged rules) | Fail-safe: tunnel ON or BLOCK, never OFF; errors never lead to OFF |
| Typo in rules silently weakens trust | Strict `rules.json` decoding (unknown keys, wrong types, invalid values are errors); weak trust rules are rejected |
| Theft of the private key from storage or backups | AES-256-GCM, key in Android Keystore (StrongBox where available), not exportable; file bound to tunnel name via AAD; `noBackupFilesDir`; `allowBackup=false`, empty data extraction rules |
| Private key left in the clipboard | Clipboard cleared right after import |
| Other apps switching or reading the app | Only the launcher activity and the Quick Settings tile (guarded by `BIND_QUICK_SETTINGS_TILE`) are exported; the VPN service is bound only by the system (`BIND_VPN_SERVICE`); notification actions are immutable `PendingIntent`s to the non-exported service |
| Supply chain (tampered library or build tool) | Gradle dependency verification (SHA-256 of every artifact), Gradle wrapper checksum, CI wrapper validation |
| Tampered release APK | Signed with the project key (v2/v3); SHA-256 of every release published |

The app opens no port, makes no network connection of its own (no telemetry, no update check,
no crash reporting) and sends nothing anywhere. Logs stay on the device.

## Enforced in CI (every push)

`scripts/check_apk.py` fails the build unless the **release** APK and its merged manifest meet:
`allowBackup=false`, no cleartext, not debuggable, network security config and data extraction rules
present, permissions on the allowlist, exported components on the allowlist with their guard
permissions, the library's own `GoBackend$VpnService` removed, native libraries only `arm64-v8a`,
stored uncompressed, no root tools (`libwg.so`, `libwg-quick.so`), APK ≤ 15 MB.
Plus: Kotlin warnings are errors, Android Lint warnings are errors, R8 in release, unit tests.

## Known limits (cannot be fixed by an app)

- **Android's own checks bypass any VPN:** connectivity checks (captive portal detection) and NTP
  time sync leave the device outside the tunnel. They contain no user data.
- **Frugal mode (default):** if Android or the vendor kills the process, traffic flows in cleartext
  until Always-on VPN restarts the service. Strict mode ("Block connections without VPN" in the
  system settings) closes this gap, but then the tunnel can never be switched off.
- **In BLOCK, the app itself is excluded** so it can resolve and reach the WireGuard endpoint. The app
  sends nothing else; WireGuard's own sockets are protected in every state.
- **A tunnel that fails while WireGuard starts** (e.g. its `ListenPort` is already in use) has already
  replaced BLOCK, and Android removes both. The app raises BLOCK again at once, but for that moment,
  and again at every retry (30 s, 2 min, 10 min), nothing blocks. Strict mode closes this gap. All other
  failures (host name not found, damaged configuration) leave BLOCK up.
- **Wi-Fi trust needs location "Allow all the time"** (Android hides SSID/BSSID otherwise) and
  Android 12+ (security type). Without it, Wi-Fi counts as unknown → tunnel on.
- **Pinned router certificate while roaming:** the pin is verified again on every access point. Until
  the answer arrives, at most 3 seconds, the network keeps the trust it had, so that roaming does not
  interrupt connections. If the check fails, or the phone roams again before it ends, protection
  starts at once.
- **Captive portals:** "Allow portal sign-in (5 min)" deliberately opens the network without tunnel
  for the sign-in; afterwards protection returns automatically.
- **Private DNS (DNS-over-TLS) in strict mode:** Android sends it through the VPN when ON; in BLOCK it
  fails like all other traffic. Behaviour to be confirmed on the device.

## Leak test with OPNsense

Goal: prove that during network changes and failed tunnel starts no cleartext leaves the phone,
apart from the known Android checks above.

1. Find the phone's IP and MAC: OPNsense → Services → DHCPv4 → Leases (and the IPv6 lease if any).
2. Interfaces → Diagnostics → Packet Capture:
   interface = the Wi-Fi/LAN the phone uses, host address = the phone's IP, count 0 (unlimited),
   **Start**.
3. On the phone (protection running, phone on that Wi-Fi), run the scenarios:
   - Make the Wi-Fi untrusted for the test (rename the rule's SSID in the rules, or test on a guest
     Wi-Fi), so the app switches BLOCK → ON.
   - Toggle Wi-Fi off/on three times.
   - Make the tunnel fail: set a wrong endpoint port on a copy of the tunnel, make it default,
     wait for two backoff retries (30 s, 2 min).
   - Reboot the phone with Always-on enabled.
4. **Stop**, then **View** or download the capture (pcap) and open it in Wireshark.
5. Expected packets from the phone: UDP to the WireGuard endpoint port, DHCP, ARP/ND, DNS for the
   endpoint name (only if the endpoint is a hostname), connectivity checks to
   `connectivitycheck.gstatic.com` / `www.google.com` (HTTP 204) and NTP (UDP 123).
   **Anything else is a leak** – note the time and compare it with the app's log.
   Useful Wireshark filter for "anything else":
   `!(udp.port == 51820) && !dhcp && !arp && !icmpv6 && !ntp && !(dns.qry.name contains "gstatic") && !(dns.qry.name contains "google")`
   (replace 51820 with your endpoint port).
6. Repeat for IPv6 if your network has it: the phone must not send IPv6 traffic outside the tunnel
   either.

## Reporting

Security problems: open a GitHub issue without exploit details and ask for a private contact.

## Several access points and frequency bands

Every access point radiates its own BSSID per band (2.4 / 5 / 6 GHz). When the current
Wi-Fi matches an existing trust rule in everything except the BSSID (same SSID, security
type, gateway, …), the "Current network" screen offers to add the access point to that rule
instead of creating a second one. A BSSID that differs from one in the rule only in the last
octet is another band of the same access point; both are then stored as that access point's
5-octet prefix (256 addresses of one device). The other required properties still apply, so an
open Wi-Fi with the same name never matches.
