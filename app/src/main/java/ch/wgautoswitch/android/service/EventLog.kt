package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Reason
import ch.wgautoswitch.decide.Target
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Local ring log (A10): only state changes and errors, at most [CAPACITY] entries,
 * newest last. Stored as one line per entry in a small text file so it survives restarts.
 * Written only when something changes – never on a timer.
 *
 * No Android imports: unit-testable on the JVM.
 */
class EventLog(private val file: File?) {

    sealed interface Entry {
        val atMillis: Long

        /**
         * The applied state changed. [cause] is decide's reason or a user override; [nets]
         * are the networks that carried traffic at that moment (stays on the device).
         */
        data class State(
            override val atMillis: Long,
            val target: Target,
            val tunnel: String?,
            val cause: Cause,
            val nets: List<Net> = emptyList(),
        ) : Entry

        data class Error(override val atMillis: Long, val code: ErrorCode, val detail: String?) : Entry
    }

    /** A network as the log shows it: its kind and name (SSID; DNS domain for Ethernet), if known. */
    data class Net(val kind: Kind, val name: String?)

    /** Why a state was applied: decide's own reason, or a user action that overrides it. */
    sealed interface Cause {
        data class Decided(val reason: Reason) : Cause
        data object Paused : Cause
        data object Manual : Cause
        data object Starting : Cause
        data object Stopped : Cause
    }

    enum class ErrorCode {
        TUNNEL_START_FAILED,
        TUNNEL_UNREADABLE,
        RULES_INVALID,
        BLOCK_FAILED,
        VPN_REVOKED,
        VPN_NOT_PREPARED,
        /** Android hides SSID/BSSID from the background service: Wi-Fi counts as unknown. */
        WIFI_IDENTITY_HIDDEN,
    }

    private val entries = ArrayDeque<Entry>(CAPACITY)

    init {
        file?.takeIf { it.isFile }?.let { f ->
            try {
                f.readLines().mapNotNull(::decode).takeLast(CAPACITY).forEach { entries.addLast(it) }
            } catch (_: IOException) {
                // a damaged log is not worth failing for; start empty
            }
        }
    }

    @Synchronized
    fun all(): List<Entry> = entries.toList()

    @Synchronized
    fun add(e: Entry) {
        while (entries.size >= CAPACITY) entries.removeFirst()
        entries.addLast(e)
        persist()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        persist()
    }

    private fun persist() {
        val f = file ?: return
        val tmp = File(f.path + ".tmp")
        try {
            tmp.writeText(entries.joinToString("\n", transform = ::encode))
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: IOException) {
            tmp.delete()
            // logging must never break the service
        }
    }

    companion object {
        const val CAPACITY = 200

        // Line format: millis \t S \t target \t tunnel \t cause \t nets   or   millis \t E \t code \t detail
        // nets: KIND US name, joined by RS (ASCII unit/record separators; names are cleaned of
        // control characters). Lines without nets (written before nets existed) still decode.
        private const val US = '\u001F'
        private const val RS = '\u001E'

        internal fun encode(e: Entry): String = when (e) {
            is Entry.State -> listOf(
                e.atMillis, "S", e.target.name, e.tunnel.orEmpty(), causeName(e.cause),
                e.nets.joinToString(RS.toString()) { it.kind.name + US + clean(it.name.orEmpty()).take(MAX_NAME) },
            ).joinToString("\t")
            is Entry.Error -> listOf(e.atMillis, "E", e.code.name, clean(e.detail.orEmpty())).joinToString("\t")
        }

        internal fun decode(line: String): Entry? {
            val p = line.split('\t')
            val at = p.getOrNull(0)?.toLongOrNull() ?: return null
            return when (p.getOrNull(1)) {
                "S" -> if (p.size != 5 && p.size != 6) null else {
                    val target = Target.entries.firstOrNull { it.name == p[2] } ?: return null
                    val cause = causeOf(p[4]) ?: return null
                    Entry.State(at, target, p[3].ifEmpty { null }, cause, netsOf(p.getOrNull(5).orEmpty()))
                }
                "E" -> if (p.size != 4) null else {
                    val code = ErrorCode.entries.firstOrNull { it.name == p[2] } ?: return null
                    Entry.Error(at, code, p[3].ifEmpty { null })
                }
                else -> null
            }
        }

        private fun causeName(c: Cause): String = when (c) {
            is Cause.Decided -> "R:" + c.reason.name
            Cause.Paused -> "PAUSED"
            Cause.Manual -> "MANUAL"
            Cause.Starting -> "STARTING"
            Cause.Stopped -> "STOPPED"
        }

        private fun causeOf(s: String): Cause? = when {
            s.startsWith("R:") -> Reason.entries.firstOrNull { it.name == s.removePrefix("R:") }?.let { Cause.Decided(it) }
            s == "PAUSED" -> Cause.Paused
            s == "MANUAL" -> Cause.Manual
            s == "STARTING" -> Cause.Starting
            s == "STOPPED" -> Cause.Stopped
            else -> null
        }

        private fun netsOf(s: String): List<Net> =
            if (s.isEmpty()) emptyList() else s.split(RS).mapNotNull { part ->
                val kind = Kind.entries.firstOrNull { it.name == part.substringBefore(US) } ?: return@mapNotNull null
                Net(kind, part.substringAfter(US, "").ifEmpty { null })
            }

        /** An SSID has at most 32 bytes; a DNS domain is longer but only shown as a hint. */
        private const val MAX_NAME = 64

        /** Texts stay single-line and bounded; control characters (incl. the separators) become spaces. */
        private fun clean(s: String) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(200)
    }
}
