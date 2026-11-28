package ch.wgautoswitch.android.store

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException

/**
 * rules.json in the app-private files directory. The file is tiny (a few KiB at most),
 * reading it on the main thread is acceptable; writes are atomic (AtomicFile).
 *
 * A damaged file is never overwritten silently: load() reports the error and the
 * service then decides with stateKnown = false (fail-safe).
 */
class RulesStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "rules.json"))

    /** A missing file is a valid, empty configuration. */
    fun load(): RulesCodec.Result {
        if (!file.baseFile.exists()) return RulesCodec.Result.Ok(RulesCodec.RulesFile())
        return try {
            RulesCodec.decode(String(file.readFully(), Charsets.UTF_8))
        } catch (_: IOException) {
            RulesCodec.Result.Failed(RulesCodec.Code.NOT_JSON, "")
        }
    }

    @Throws(IOException::class)
    fun save(rules: RulesCodec.RulesFile) {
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
}
