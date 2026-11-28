package ch.wgautoswitch.android.net

import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import androidx.annotation.RequiresApi
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Security
import java.net.Inet4Address

/**
 * Turns what Android reports about one network into decide's [Iface].
 * Only local properties are read: no scans, no lookups, no traffic (guideline: frugal).
 */
internal object IfaceReader {

    /** Placeholders Android returns when the location permission is missing. */
    private const val REDACTED_SSID = "<unknown ssid>"
    private const val REDACTED_BSSID = "02:00:00:00:00:00"

    /**
     * @param wifi WifiInfo for a Wi-Fi network: on Android 12+ from the capabilities'
     *             transport info, on Android 10/11 from WifiManager (see NetworkWatcher)
     * @return null for our own VPN (A7) – it is never a network to assess
     */
    fun read(network: Network, caps: NetworkCapabilities, lp: LinkProperties?, wifi: WifiInfo?): Iface? {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Kind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Kind.ETHERNET
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Kind.MOBILE
            else -> Kind.OTHER
        }
        val isWifi = kind == Kind.WIFI
        return Iface(
            handle = network.networkHandle,
            kind = kind,
            carriesTraffic = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED),
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            captive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            metered = isWifi && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            ssid = if (isWifi) ssidOf(wifi) else null,
            bssid = if (isWifi) bssidOf(wifi) else null,
            security = if (!isWifi) null else securityOf(wifi),
            dnsDomains = lp?.domains?.split(' ', ',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            gatewayIp = lp?.let { gatewayOf(it) },
            dhcpServer = lp?.let { dhcpOf(it) },
        )
    }

    private fun ssidOf(w: WifiInfo?): String? {
        val s = w?.ssid ?: return null
        if (s == REDACTED_SSID || s.isEmpty()) return null
        // Android wraps UTF-8 SSIDs in quotes; unquoted values are hex and not usable as names
        return if (s.length >= 2 && s.startsWith('"') && s.endsWith('"')) s.substring(1, s.length - 1) else null
    }

    private fun bssidOf(w: WifiInfo?): Mac? {
        val b = w?.bssid ?: return null
        if (b.equals(REDACTED_BSSID, ignoreCase = true)) return null
        return Mac.parse(b)
    }

    /** The security type can only be read on Android 12+; before that it stays unknown (never trusted). */
    private fun securityOf(w: WifiInfo?): Security =
        if (w != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) securityOf31(w) else Security.UNKNOWN

    @RequiresApi(Build.VERSION_CODES.S)
    private fun securityOf31(w: WifiInfo): Security = when (w.currentSecurityType) {
        WifiInfo.SECURITY_TYPE_OPEN -> Security.OPEN
        WifiInfo.SECURITY_TYPE_OWE -> Security.OWE
        WifiInfo.SECURITY_TYPE_WEP -> Security.WEP
        WifiInfo.SECURITY_TYPE_PSK -> Security.WPA2
        WifiInfo.SECURITY_TYPE_SAE -> Security.WPA3
        WifiInfo.SECURITY_TYPE_EAP,
        WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
        WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> Security.ENTERPRISE
        else -> Security.UNKNOWN
    }

    /** Gateway of the default route; IPv4 preferred (stable, what users recognise). */
    private fun gatewayOf(lp: LinkProperties): String? {
        val gws = lp.routes.filter { it.isDefaultRoute && it.hasGateway() }.mapNotNull { it.gateway }
        val gw = gws.firstOrNull { it is Inet4Address } ?: gws.firstOrNull()
        return gw?.hostAddress?.substringBefore('%')
    }

    private fun dhcpOf(lp: LinkProperties): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) lp.dhcpServerAddress?.hostAddress else null
}
