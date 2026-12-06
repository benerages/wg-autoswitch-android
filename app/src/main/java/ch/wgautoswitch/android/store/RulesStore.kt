package ch.wgautoswitch.android.store

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * rules.json in the app-private files directory. The file is tiny (a few KiB at most),
 * reading it on the main thread is acceptable; writes are atomic (AtomicFile) and
 * serialized across callers in the process.
 *
 * A damaged file is never overwritten silently: load() reports the error and the
 * service then decides with stateKnown = false (fail-safe).
 */
class RulesStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "rules.json"))

    /** A missing file is a valid, empty configuration. Uses readFully() so AtomicFile recovers .bak on API 29. */
    fun load(): RulesCodec.Result = synchronized(LOCK) {
        try {
            RulesCodec.decode(String(file.readFully(), Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            RulesCodec.Result.Ok(RulesCodec.RulesFile())
        } catch (_: IOException) {
            RulesCodec.Result.Failed(RulesCodec.Code.NOT_JSON, "")
        }
    }

    @Throws(IOException::class)
    fun save(rules: RulesCodec.RulesFile) = synchronized(LOCK) {
        val bytes = RulesCodec.encode(rules).toByteArray(Charsets.UTF_8)
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    /** Atomic load-modify-save under the process lock; never overwrites a damaged file. */
    @Throws(IOException::class)
    fun update(transform: (RulesCodec.RulesFile) -> RulesCodec.RulesFile?): Boolean = synchronized(LOCK) {
        val loaded = load() as? RulesCodec.Result.Ok ?: return false
        val updated = transform(loaded.file) ?: return false
        save(updated)
        true
    }

    private companion object {
        val LOCK = Any()
    }
}
