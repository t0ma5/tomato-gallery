package tomato.gallery.helpers

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.io.File
import java.security.SecureRandom

object InternalNonce {
    val value: Long = SecureRandom().nextLong()

    private const val PATH_TRUST_MS = 5 * 60 * 1000L
    private const val MAX_TRUSTED_PATHS = 20
    private val trustedPaths = LinkedHashMap<String, Long>()

    // Implicit intents (Open with, the system video player) can land in another app, so they must never carry the nonce.
    // The path is remembered here instead, and our own exported viewer trusts a matching REAL_FILE_PATH once.
    fun trustPathOnce(path: String) {
        synchronized(trustedPaths) {
            trustedPaths.remove(path)
            trustedPaths[path] = SystemClock.elapsedRealtime()
            while (trustedPaths.size > MAX_TRUSTED_PATHS) {
                trustedPaths.remove(trustedPaths.keys.first())
            }
        }
    }

    fun consumeTrustedPath(path: String?): Boolean {
        if (path.isNullOrEmpty()) {
            return false
        }
        synchronized(trustedPaths) {
            val added = trustedPaths.remove(path) ?: return false
            return SystemClock.elapsedRealtime() - added <= PATH_TRUST_MS
        }
    }
}

/** True for paths in the app's own storage (data dir, recycle bin, caches, Android/data, device-protected storage). */
fun Context.isInsideAppPrivateDirs(path: String): Boolean {
    if (path.isEmpty()) {
        return false
    }
    val target = try {
        File(path).canonicalPath
    } catch (_: Exception) {
        return true
    }
    val roots = ArrayList<String>()
    applicationInfo.dataDir?.let { roots.add(it) }
    filesDir?.parentFile?.let { roots.add(it.path) }
    cacheDir?.let { roots.add(it.path) }
    externalCacheDir?.parentFile?.let { roots.add(it.path) }
    getExternalFilesDir(null)?.parentFile?.let { roots.add(it.path) }
    createDeviceProtectedStorageContext().dataDir?.let { roots.add(it.path) }
    return roots.any { root ->
        val canonicalRoot = try {
            File(root).canonicalPath
        } catch (_: Exception) {
            root
        }.trimEnd('/')
        canonicalRoot.isNotEmpty() && (target == canonicalRoot || target.startsWith("$canonicalRoot/"))
    }
}

fun Intent.putInternalNonce(): Intent {
    putExtra(INTERNAL_NONCE, InternalNonce.value)
    return this
}

fun Intent.isTrustedInternal(): Boolean {
    return getLongExtra(INTERNAL_NONCE, 0L) == InternalNonce.value
}
