#!/usr/bin/env python3
"""Unit tests for scripts/check_apk.py (manifest & APK security gate)."""
import importlib.util
import os
import tempfile
import unittest
import zipfile

SCRIPT_PATH = os.path.join(os.path.dirname(__file__), "check_apk.py")
spec = importlib.util.spec_from_file_location("check_apk", SCRIPT_PATH)
check_apk = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(check_apk)

VALID_MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <application
        android:allowBackup="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:dataExtractionRules="@xml/data_extraction_rules">
        <activity android:name=".MainActivity" android:exported="true" />
        <service
            android:name=".service.WgasVpnService"
            android:exported="false"
            android:permission="android.permission.BIND_VPN_SERVICE" />
        <service
            android:name=".tile.WgasTileService"
            android:exported="true"
            android:permission="android.permission.BIND_QUICK_SETTINGS_TILE" />
    </application>
</manifest>
"""


class CheckApkTest(unittest.TestCase):
    def setUp(self) -> None:
        check_apk.errors.clear()
        check_apk.notes.clear()

    def _write_manifest(self, xml: str) -> str:
        fd, path = tempfile.mkstemp(suffix=".xml")
        os.close(fd)
        with open(path, "w", encoding="utf-8") as f:
            f.write(xml)
        self.addCleanup(lambda: os.path.exists(path) and os.remove(path))
        return path

    def _write_apk(self, entries: list[tuple[str, bytes, int]]) -> str:
        fd, path = tempfile.mkstemp(suffix=".apk")
        os.close(fd)
        with zipfile.ZipFile(path, "w") as z:
            for name, data, comp in entries:
                info = zipfile.ZipInfo(name)
                info.compress_type = comp
                z.writestr(info, data)
        self.addCleanup(lambda: os.path.exists(path) and os.remove(path))
        return path

    def test_valid_manifest_passes(self) -> None:
        check_apk.check_manifest(self._write_manifest(VALID_MANIFEST))
        self.assertEqual([], check_apk.errors)

    def test_rejects_allow_backup_and_cleartext_and_debuggable(self) -> None:
        bad = VALID_MANIFEST.replace(
            'android:allowBackup="false"',
            'android:allowBackup="true" android:debuggable="true" android:usesCleartextTraffic="true"',
        )
        check_apk.check_manifest(self._write_manifest(bad))
        joined = "\n".join(check_apk.errors)
        self.assertIn("allowBackup", joined)
        self.assertIn("debuggable", joined)
        self.assertIn("cleartext", joined)

    def test_rejects_unexpected_permission_and_exported_component(self) -> None:
        bad = VALID_MANIFEST.replace(
            '<uses-permission android:name="android.permission.INTERNET" />',
            '<uses-permission android:name="android.permission.READ_CONTACTS" />',
        ).replace(
            '<activity android:name=".MainActivity" android:exported="true" />',
            '<activity android:name=".MainActivity" android:exported="true" />\n'
            '<receiver android:name=".EvilReceiver" android:exported="true" />',
        )
        check_apk.check_manifest(self._write_manifest(bad))
        joined = "\n".join(check_apk.errors)
        self.assertIn("READ_CONTACTS", joined)
        self.assertIn("EvilReceiver", joined)

    def test_rejects_unguarded_tile_and_gobackend_service(self) -> None:
        bad = VALID_MANIFEST.replace(
            'android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"',
            "",
        ).replace(
            "</application>",
            '<service android:name="com.wireguard.android.backend.GoBackend$VpnService" android:exported="false" /></application>',
        )
        check_apk.check_manifest(self._write_manifest(bad))
        joined = "\n".join(check_apk.errors)
        self.assertIn("BIND_QUICK_SETTINGS_TILE", joined)
        self.assertIn("GoBackend$VpnService", joined)

    def test_valid_apk_passes(self) -> None:
        apk = self._write_apk([
            ("classes.dex", b"dex", zipfile.ZIP_DEFLATED),
            ("lib/arm64-v8a/libwg-go.so", b"\x7fELF", zipfile.ZIP_STORED),
        ])
        check_apk.check_apk(apk)
        self.assertEqual([], check_apk.errors)

    def test_rejects_compressed_so_forbidden_binaries_and_keystore(self) -> None:
        apk = self._write_apk([
            ("lib/arm64-v8a/libwg-go.so", b"\x7fELF", zipfile.ZIP_DEFLATED),
            ("lib/arm64-v8a/libwg.so", b"\x7fELF", zipfile.ZIP_STORED),
            ("lib/armeabi-v7a/libwg-go.so", b"\x7fELF", zipfile.ZIP_STORED),
            ("secret.keystore", b"key", zipfile.ZIP_DEFLATED),
        ])
        check_apk.check_apk(apk)
        joined = "\n".join(check_apk.errors)
        self.assertIn("native ABIs", joined)
        self.assertIn("libwg.so", joined)
        self.assertIn("compressed", joined)
        self.assertIn("secret.keystore", joined)


if __name__ == "__main__":
    unittest.main()
