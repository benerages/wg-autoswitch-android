package ch.wgautoswitch.android.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Suggestion
import ch.wgautoswitch.decide.Target

/*
 * Maps decide's language-neutral enums to string resources (English default, German in
 * values-de). Kept in one place so a new enum value fails to compile here, not at runtime.
 */

/**
 * Status bar and tile icon: the shield shape of the status card (dashed / outline, with a check
 * when trusted / bar / filled with check).
 */
@DrawableRes
internal fun stateIcon(target: Target?, trusted: Boolean = false): Int = when (target) {
    null -> R.drawable.ic_stat_shield_idle
    Target.OFF -> if (trusted) R.drawable.ic_stat_shield_trusted else R.drawable.ic_stat_shield
    Target.BLOCK -> R.drawable.ic_stat_shield_block
    Target.ON -> R.drawable.ic_stat_shield_on
}

@DrawableRes
internal fun stateIcon(s: Engine.Snapshot?): Int = stateIcon(s?.current, s?.isTrustedOff() == true)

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

/**
 * OFF because a rule trusts the network: protection is running and decided that no tunnel is
 * needed. Shown as "Trusted network", not "Off", which would read like "unprotected".
 */
internal fun isTrustedOff(target: Target?, cause: EventLog.Cause?): Boolean =
    target == Target.OFF && (cause as? EventLog.Cause.Decided)?.reason == Reason.TRUSTED

/**
 * The live state also needs the current decision to agree: if blocking failed after a move
 * to an untrusted network, [Engine.Snapshot.cause] still says TRUSTED from before.
 */
internal fun Engine.Snapshot.isTrustedOff(): Boolean =
    isTrustedOff(current, cause) && decision?.let { it.target == Target.OFF && it.reason == Reason.TRUSTED } == true

/** One-line state for notification, tile and status card, e.g. "Protected – wg-home". */
internal fun Context.stateTitle(s: Engine.Snapshot?): String = when (s?.current) {
    null -> getString(R.string.status_title_not_running)
    Target.OFF -> getString(if (s.isTrustedOff()) R.string.status_title_trusted else R.string.status_title_off)
    Target.BLOCK -> getString(R.string.status_title_block)
    Target.ON -> getString(R.string.status_title_on, s.tunnel.orEmpty())
}

@StringRes
internal fun causeText(c: EventLog.Cause): Int = when (c) {
    is EventLog.Cause.Decided -> when (c.reason) {
        Reason.TRUSTED -> R.string.reason_trusted
        Reason.UNTRUSTED -> R.string.reason_untrusted
        Reason.NO_NETWORK -> R.string.reason_no_network
        Reason.STATE_UNKNOWN -> R.string.reason_state_unknown
        Reason.CONFLICT -> R.string.reason_conflict
        Reason.NO_TUNNEL -> R.string.reason_no_tunnel
        Reason.CAPTIVE -> R.string.reason_captive
        Reason.CAPTIVE_LOGIN -> R.string.reason_captive_login
        Reason.STRICT_TRUSTED -> R.string.reason_strict_trusted
    }
    EventLog.Cause.Paused -> R.string.cause_paused
    EventLog.Cause.Manual -> R.string.cause_manual
    EventLog.Cause.Starting -> R.string.cause_starting
    EventLog.Cause.Stopped -> R.string.cause_stopped
}

@StringRes
internal fun EventLog.ErrorCode.label(): Int = when (this) {
    EventLog.ErrorCode.TUNNEL_START_FAILED -> R.string.error_tunnel_start
    EventLog.ErrorCode.TUNNEL_UNREADABLE -> R.string.error_tunnel_unreadable
    EventLog.ErrorCode.RULES_INVALID -> R.string.error_rules_invalid
    EventLog.ErrorCode.BLOCK_FAILED -> R.string.error_block_failed
    EventLog.ErrorCode.VPN_REVOKED -> R.string.error_vpn_revoked
    EventLog.ErrorCode.VPN_NOT_PREPARED -> R.string.error_vpn_not_prepared
    EventLog.ErrorCode.WIFI_IDENTITY_HIDDEN -> R.string.error_wifi_hidden
}

@StringRes
internal fun ch.wgautoswitch.android.store.TunnelImport.Failure.label(): Int = when (this) {
    ch.wgautoswitch.android.store.TunnelImport.Failure.EMPTY -> R.string.import_empty
    ch.wgautoswitch.android.store.TunnelImport.Failure.TOO_LARGE -> R.string.import_too_large
    ch.wgautoswitch.android.store.TunnelImport.Failure.NOT_TEXT -> R.string.import_not_text
    ch.wgautoswitch.android.store.TunnelImport.Failure.INVALID_CONFIG -> R.string.import_invalid
    ch.wgautoswitch.android.store.TunnelImport.Failure.NO_PEER -> R.string.import_no_peer
    ch.wgautoswitch.android.store.TunnelImport.Failure.READ_FAILED -> R.string.import_read_failed
}
