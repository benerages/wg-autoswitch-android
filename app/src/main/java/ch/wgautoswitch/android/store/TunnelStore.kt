package ch.wgautoswitch.android.store

import android.content.Context
import android.util.AtomicFile
import ch.wgautoswitch.decide.isValidTunnelName
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Tunnel configurations as encrypted wg-quick texts, one file per tunnel in
 * noBackupFilesDir/tunnels/<name>.wg.enc (never part of any backup).
 *
 * File names are tunnel names, which isValidTunnelName() restricts to [A-Za-z0-9_=+.-],
 * so a name can never escape the directory. Writes are atomic (AtomicFile).
 * All calls do file and Keystore I/O: call them off the main thread.
 */
class TunnelStore(context: Context) {
    private val dir = File(context.noBackupFilesDir, "tunnels")

    sealed interface Loaded {
        data class Ok(val config: Config) : Loaded
        data object Missing : Loaded
        /** Decryption or parsing failed (file damaged, key lost after a restore). */
        data object Unreadable : Loaded
    }

    /** Names of all stored tunnels, sorted (includes .bak left by an interrupted API 29 write). */
    fun names(): Set<String> = synchronized(lock) {
        dir.list()?.asSequence()
            ?.map { it.removeSuffix(BACKUP_SUFFIX) }
            ?.filter { it.endsWith(SUFFIX) }
            ?.map { it.removeSuffix(SUFFIX) }
            ?.filter { isValidTunnelName(it) }
            ?.toSortedSet()
            ?: sortedSetOf()
    }

    fun load(name: String): Loaded = synchronized(lock) {
        if (!isValidTunnelName(name)) return Loaded.Missing
        val file = fileFor(name)
        var plain: ByteArray? = null
        return try {
            plain = TunnelCrypto.decrypt(file.readFully(), aad(name))
            Loaded.Ok(Config.parse(ByteArrayInputStream(plain)))
        } catch (_: FileNotFoundException) {
            Loaded.Missing
        } catch (_: GeneralSecurityException) {
            Loaded.Unreadable
        } catch (_: BadConfigException) {
            Loaded.Unreadable
        } catch (_: IOException) {
            Loaded.Unreadable
        } finally {
            plain?.fill(0)
        }
    }

    /** Stores [config] under [name] in canonical wg-quick form (comments are dropped). */
    @Throws(IOException::class)
    fun save(name: String, config: Config) = synchronized(lock) {
        require(isValidTunnelName(name)) { "invalid tunnel name" }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create tunnel directory")
        val plain = config.toWgQuickString().toByteArray(Charsets.UTF_8)
        try {
            val blob = TunnelCrypto.encrypt(plain, aad(name))
            val file = fileFor(name)
            val out = file.startWrite()
            try {
                out.write(blob)
                file.finishWrite(out)
            } catch (e: IOException) {
                file.failWrite(out)
                throw e
            }
        } catch (e: GeneralSecurityException) {
            throw IOException("encryption failed", e)
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Atomically saves [config] under [newName] (and deletes [oldName] if renamed) while holding
     * the store lock. Returns false without modifying anything if [newName] already exists when
     * renaming.
     */
    @Throws(IOException::class)
    fun saveOrRename(oldName: String, newName: String, config: Config): Boolean = synchronized(lock) {
        require(isValidTunnelName(newName)) { "invalid tunnel name" }
        val renamed = newName != oldName
        if (renamed && newName in names()) return false
        save(newName, config)
        if (renamed) delete(oldName)
        true
    }

    fun delete(name: String) = synchronized(lock) {
        if (isValidTunnelName(name)) fileFor(name).delete()
    }

    private fun fileFor(name: String) = AtomicFile(File(dir, name + SUFFIX))

    /** Binds the ciphertext to the tunnel name: a renamed or swapped file fails to decrypt. */
    private fun aad(name: String) = "wgas-tunnel:$name".toByteArray(Charsets.UTF_8)

    private companion object {
        const val SUFFIX = ".wg.enc"
        const val BACKUP_SUFFIX = ".bak"
        val lock = Any()
    }
}
