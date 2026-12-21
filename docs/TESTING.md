# Testing on a device

Written for a Pixel (tested target: Pixel 10 Pro XL), works the same on other Android 12+ phones.
Milestone 1 (spike) and milestone 3 (service) are checked together with this guide.

## 1. Prepare the phone (once)

1. **Developer options:** Settings → About phone → tap **Build number** seven times.
2. **USB debugging** (only needed for options B and C below):
   Settings → System → Developer options → **USB debugging** on.
3. Have a WireGuard configuration ready, e.g. a peer export from OPNsense
   (VPN → WireGuard → Peers → download / QR). Prefer an **IP address** as endpoint and
   `PersistentKeepalive` unset or 0.

## 2. Install the app

Pick one of three ways.

### A – APK from GitHub, no computer tools needed

1. Open the latest successful run under **Actions** in this repository
   (signed in to GitHub), scroll to **Artifacts**, download `wg-autoswitch-release-…`.
2. The download is a ZIP. Unpack it (on the phone: Files app → tap the ZIP → Extract).
3. Tap `wg-autoswitch-<version>-<commit>.apk`, allow "Install unknown apps" for the Files
   app when asked, install.

Every CI build is signed with the same release key and gets a higher version code, so a
newer build installs as an **update** and keeps tunnels and rules. Only when switching from
a build signed with another key (e.g. an old `app-debug.apk`) uninstall once first.

### B – APK with adb from the computer

```sh
sudo apt install adb                      # Debian/Ubuntu; or Android SDK platform-tools
adb devices                               # confirm the prompt on the phone
adb install -r app-debug.apk              # -r keeps data if the signature matches
```

### C – Android Studio (best for repeated testing)

Clone the repo, open it in Android Studio, connect the phone via USB, press **Run ▶**.
Your local debug key stays the same, so updates keep tunnels and rules.

## 3. First start

1. Open **WG-AutoSwitch**.
2. **Tunnels → Import file** (or copy the config and tap **From clipboard**; the clipboard is cleared
   right after). The first tunnel becomes the default tunnel. Read the warnings shown.
3. Scroll to **Current network**. For Wi-Fi tap **Allow location** – otherwise name and access point
   stay hidden and every Wi-Fi counts as unknown.
   After saving a Wi-Fi rule, the status area asks for **"Allow all the time"**: the service runs
   in the background, and only with this setting does Android show it the Wi-Fi name. Without it
   your home Wi-Fi counts as unknown and the tunnel stays on (safe, but not what you want).
4. At home: tap **Save as trusted** on your home Wi-Fi.
5. Tap **Start protection** → confirm the VPN dialog → allow notifications.
6. Optional, for start after reboot: Settings → Network & internet → VPN → ⚙ next to WG-AutoSwitch →
   **Always-on VPN** on, **Block connections without VPN** off.
   (With "Block connections without VPN" on, the app switches to strict mode and never turns off.)
7. Add the tile: swipe down twice → ✎ edit → drag **WG-AutoSwitch** into the tiles.

## 4. Spike checks (milestone 1)

These decide whether the design holds. Note the result of each.

| # | Check | How | Expected |
|---|---|---|---|
| S1 | Wi-Fi properties while the tunnel runs | Be on an untrusted network so the state is **Protected**, open the app | Current network shows SSID, BSSID and security type (not "hidden") |
| S2 | Wi-Fi properties after coming home | Walk in at home while **Protected** | Within ~3 s the state turns **Off**, reason "Trusted network" |
| S3 | Service survives ON → OFF | Toggle Wi-Fi off/on at home a few times (mobile ↔ home) | Notification stays, log shows Blocked/Protected/Off, no "Protection off" |
| S4 | Foreground type | `adb shell dumpsys activity services ch.wgautoswitch.android \| grep -i foreground` | `systemExempted` (or `specialUse` – both fine, tell me which) |
| S5 | Gapless switch | Start a long download or a video call on mobile data, then let the app switch BLOCK → ON | No traffic outside the tunnel; best checked with tcpdump on the router (see §6) |
| S6 | OPNsense config | Import your real `.conf` | Imports; only expected warnings |

## 5. Scenario checks (milestone 3)

| Scenario | Do | Expected |
|---|---|---|
| Home → mobile | Leave home Wi-Fi | **Blocked** at once, **Protected** after ~3 s |
| Mobile → home | Come home | stays **Protected** until ~3 s of quiet, then **Off** |
| Roaming | Walk between two access points of the same Wi-Fi | no change in the log, also with a pinned router certificate |
| Hotspot | Connect to another phone's hotspot | **Protected**; "Save as trusted" refuses |
| Captive portal | Hotel/train Wi-Fi with sign-in page | **Blocked**, notification offers "Allow portal sign-in (5 min)"; after sign-in **Protected** (~8 s) |
| Pause | Tap 15 min | **Off**, reason "Paused by you"; afterwards back to protection |
| Manual | Tile tap while Protected | **Off** until the next real network change |
| Tunnel fails | Import a config with a wrong endpoint, make it default, go untrusted | stays **Blocked**, log: "tunnel could not start", retries after 30 s, 2 min, 10 min |
| Tunnel fails after its interface is up | Set a `ListenPort` in the config that another app already uses, go untrusted | **Blocked** and the VPN key stays (or returns at once); a browser has no internet |
| Reboot | Restart the phone with Always-on set | notification appears, first **Blocked**, then the right state |
| Revoke | Settings → VPN → disconnect | log: "VPN was switched off…", protection stops; notification "Protection off", gone after starting protection again |
| Strict | Turn on "Block connections without VPN" | status shows strict mode; never **Off** |
| Strict on a trusted network | With Always-on set and "Trusted network" shown, turn on "Block connections without VPN" | Android 16: **Protected** after ~3 s without opening the app; older versions: at the latest after opening the app. Turn it off again: back to "Trusted network" |
| Process killed while Blocked | Let the tunnel fail (see above), then `adb shell am crash ch.wgautoswitch.android` | notification returns, first **Blocked**, then the right state |

## 6. Leak check with the router (advanced)

On OPNsense: Interfaces → Diagnostics → Packet Capture on the LAN/Wi-Fi interface, filter on the
phone's IP. During network changes and failed tunnel starts only these may appear outside the
tunnel: WireGuard UDP to the endpoint, DNS lookup of the endpoint (if it is a hostname), and
Android's own connectivity checks and NTP (a known platform limit).

## 6a. Small screen and large text

No device needed beyond your own: emulate a small, low-resolution phone with adb and
turn the text up. Reset afterwards with `adb shell wm size reset && adb shell wm density reset`.

```sh
adb shell wm size 720x1280      # small, low-resolution screen
adb shell wm density 360        # ≈ 320 dp wide, the narrowest Android supports
adb shell settings put system font_scale 2.0   # largest font size (Android 14+); reset: 1.0
```

Check in English **and** German (German labels are longer), light and dark:

- [ ] No text cut off mid-word, no label or value squeezed to an empty column (rule and network details, tunnel counters)
- [ ] Button rows (pause 15 min / 1 h / 8 h, appearance, import, rule editor) move buttons to the next line instead of breaking words
- [ ] Tunnel name and "Default tunnel" chip both visible
- [ ] Tab labels stay on one line (shortened with "…" if needed), icons visible
- [ ] Location disclosure and confirm dialogs: whole text readable by scrolling, both buttons visible
- [ ] Rule editor with keyboard open: every field and "Save" reachable by scrolling
- [ ] Landscape: nothing under the camera cutout or the navigation bar

## 7. What to send back

- Results of S1–S6 (works / does not work, what you saw)
- Screenshots of the status and the log section
- If something fails: `adb logcat -d -s WireGuard/GoBackend AndroidRuntime > wgas-log.txt`
  and the output of the S4 command

The app itself sends nothing anywhere; logs stay on the phone until you share them.
