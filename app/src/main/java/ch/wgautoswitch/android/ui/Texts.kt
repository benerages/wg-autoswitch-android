package ch.wgautoswitch.android.ui

import androidx.annotation.StringRes
import ch.wgautoswitch.android.R
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Suggestion

/*
 * Maps decide's language-neutral enums to string resources (English default, German in
 * values-de). Kept in one place so a new enum value fails to compile here, not at runtime.
 */

@StringRes
internal fun Kind.label(): Int = when (this) {
    Kind.WIFI -> R.string.kind_wifi
    Kind.ETHERNET -> R.string.kind_ethernet
    Kind.MOBILE -> R.string.kind_mobile
    Kind.OTHER -> R.string.kind_other
}

@StringRes
internal fun Security.label(): Int = when (this) {
    Security.OPEN -> R.string.security_open
    Security.OWE -> R.string.security_owe
    Security.WEP -> R.string.security_wep
    Security.WPA2 -> R.string.security_wpa2
    Security.WPA3 -> R.string.security_wpa3
    Security.ENTERPRISE -> R.string.security_enterprise
    Security.UNKNOWN -> R.string.security_unknown
}

@StringRes
internal fun Suggestion.Why.label(): Int = when (this) {
    Suggestion.Why.NEVER_TRUSTED_KIND -> R.string.why_never_trusted_kind
    Suggestion.Why.UNPROTECTED_WIFI -> R.string.why_unprotected_wifi
    Suggestion.Why.METERED_WIFI -> R.string.why_metered_wifi
    Suggestion.Why.WIFI_IDENTITY_MISSING -> R.string.why_wifi_identity_missing
    Suggestion.Why.DOMAIN_MISSING -> R.string.why_domain_missing
    Suggestion.Why.GATEWAY_MISSING -> R.string.why_gateway_missing
}
