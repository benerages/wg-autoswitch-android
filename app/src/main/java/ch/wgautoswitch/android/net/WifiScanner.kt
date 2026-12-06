package ch.wgautoswitch.android.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.VisibleAp
import ch.wgautoswitch.decide.parseScanCapabilities

/**
 * Foreground-only reader for visible Wi-Fi access points. Uses cached system scan results
 * (no background scanning, no polling, no extra permissions beyond ACCESS_WIFI_STATE and
 * ACCESS_FINE_LOCATION which the app already requests for Wi-Fi rules).
 */
internal object WifiScanner {

    fun read(context: Context): List<VisibleAp> {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return emptyList()
        val results = try {
            wm.scanResults.orEmpty()
        } catch (_: SecurityException) {
            return emptyList()
        }
        return results.mapNotNull { sr ->
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                sr.wifiSsid?.bytes?.let { b -> if (b.isEmpty()) null else String(b, Charsets.UTF_8) }
            } else {
                @Suppress("DEPRECATION")
                sr.SSID?.takeIf { it.isNotEmpty() }
            } ?: return@mapNotNull null
            val bssid = sr.BSSID?.let { Mac.parse(it) } ?: return@mapNotNull null
            VisibleAp(
                bssid = bssid,
                ssid = ssid,
                securities = parseScanCapabilities(sr.capabilities.orEmpty()),
                frequencyMhz = sr.frequency,
                levelDbm = sr.level,
            )
        }
    }
}
