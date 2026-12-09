#!/usr/bin/env python3
"""
Release gate for WG-AutoSwitch (milestone 4): checks the merged release manifest and
the release APK against the project's security and size rules. Exits non-zero on any
violation, so CI fails before an APK is published.

Usage: scripts/check_apk.py <app module dir>     (default: app)
Only the Python standard library is used.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET
import zipfile

A = "{http://schemas.android.com/apk/res/android}"
PKG = "ch.wgautoswitch.android"

# Every permission the app may hold. Anything else (e.g. pulled in by a library) fails.
ALLOWED_PERMISSIONS = {
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.INTERNET",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.CAMERA",
    "android.permission.USE_BIOMETRIC",
    # Added by AndroidX for dynamic receivers; signature-level, only usable by this app itself
    PKG + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}

# The only components other apps (here: the launcher and System UI) may reach.
ALLOWED_EXPORTED = {
    ("activity", PKG + ".MainActivity"),
    ("service", PKG + ".tile.WgasTileService"),
}

# Required guard permission per exported or system-bound component.
REQUIRED_GUARDS = {
    PKG + ".tile.WgasTileService": "android.permission.BIND_QUICK_SETTINGS_TILE",
    PKG + ".service.WgasVpnService": "android.permission.BIND_VPN_SERVICE",
}

APK_HARD_LIMIT = 15 * 1024 * 1024   # project brief: upper bound
APK_TARGET = 8 * 1024 * 1024        # project brief: target

errors: list[str] = []
notes: list[str] = []


def fail(msg: str) -> None:
    errors.append(msg)


def full_name(name: str) -> str:
    return PKG + name if name.startswith(".") else name


def check_manifest(path: str) -> None:
    root = ET.parse(path).getroot()
    app = root.find("application")
    if app is None:
        fail("manifest: no <application>")
        return

    if app.get(A + "allowBackup") != "false":
        fail("manifest: android:allowBackup must be false")
    if app.get(A + "debuggable") == "true":
        fail("manifest: release build is debuggable")
    if app.get(A + "usesCleartextTraffic") == "true":
        fail("manifest: cleartext traffic allowed")
    if not app.get(A + "networkSecurityConfig"):
        fail("manifest: networkSecurityConfig missing")
    if not app.get(A + "dataExtractionRules"):
        fail("manifest: dataExtractionRules missing")

    perms = {p.get(A + "name") for p in root.findall("uses-permission")}
    extra = perms - ALLOWED_PERMISSIONS
    if extra:
        fail("manifest: unexpected permissions " + ", ".join(sorted(extra)))
    notes.append(f"permissions: {len(perms)} (all on the allowlist)" if not extra else "")

    exported = set()
    for kind in ("activity", "activity-alias", "service", "receiver", "provider"):
        for c in app.findall(kind):
            name = full_name(c.get(A + "name", ""))
            exp = c.get(A + "exported")
            if exp is None and c.find("intent-filter") is not None:
                fail(f"manifest: {kind} {name} has an intent-filter but no explicit android:exported")
            if exp == "true":
                exported.add((kind, name))
            guard = REQUIRED_GUARDS.get(name)
            if guard and c.get(A + "permission") != guard:
                fail(f"manifest: {name} must be guarded by {guard}")
    unexpected = exported - ALLOWED_EXPORTED
    if unexpected:
        fail("manifest: unexpectedly exported " + ", ".join(f"{k} {n}" for k, n in sorted(unexpected)))
    notes.append("exported: " + ", ".join(n.rsplit(".", 1)[-1] for _, n in sorted(exported)))

    # The library's own VPN service must stay removed: WgasVpnService replaces it.
    for s in app.findall("service"):
        if s.get(A + "name", "").endswith("GoBackend$VpnService"):
            fail("manifest: GoBackend$VpnService is present (must be removed)")


def check_apk(path: str) -> None:
    size = os.path.getsize(path)
    mb = size / 1024 / 1024
    if size > APK_HARD_LIMIT:
        fail(f"apk: {mb:.1f} MB exceeds the 15 MB limit")
    notes.append(f"apk size: {mb:.1f} MB" + (" (above the 8 MB target)" if size > APK_TARGET else " (within the 8 MB target)"))

    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        abis = {n.split("/")[1] for n in names if n.startswith("lib/") and n.count("/") >= 2}
        if abis != {"arm64-v8a"}:
            fail("apk: native ABIs must be exactly arm64-v8a, found " + (", ".join(sorted(abis)) or "none"))
        libs = [n for n in names if n.startswith("lib/")]
        if not any(n.endswith("libwg-go.so") for n in libs):
            fail("apk: libwg-go.so missing")
        for forbidden in ("libwg.so", "libwg-quick.so"):
            if any(n.endswith("/" + forbidden) for n in libs):
                fail(f"apk: {forbidden} (root tools, GPL) must not be shipped")
        for info in z.infolist():
            if info.filename.startswith("lib/") and info.compress_type != zipfile.ZIP_STORED:
                fail(f"apk: {info.filename} is compressed (must be stored, page-aligned)")
        for n in names:
            if n.endswith((".jks", ".keystore", ".conf")) or n.startswith("META-INF/maven"):
                fail(f"apk: unexpected file {n}")
    notes.append("native libs: " + ", ".join(os.path.basename(n) for n in libs))


def main() -> int:
    module = sys.argv[1] if len(sys.argv) > 1 else "app"
    manifests = glob.glob(os.path.join(module, "build/intermediates/merged_manifest/release/**/AndroidManifest.xml"), recursive=True)
    apks = glob.glob(os.path.join(module, "build/outputs/apk/release/*.apk"))
    if not manifests:
        print("no merged release manifest – run :app:assembleRelease first", file=sys.stderr)
        return 2
    if not apks:
        print("no release APK – run :app:assembleRelease first", file=sys.stderr)
        return 2
    check_manifest(manifests[0])
    for apk in apks:
        check_apk(apk)

    for n in filter(None, notes):
        print("ok   " + n)
    for e in errors:
        print("FAIL " + e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
