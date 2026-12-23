package tomato.gallery.helpers

import tomato.gallery.extensions.logQuietly
import java.util.concurrent.Executors

/**
 * Writes the folder and media cache one job at a time. SQLite has a single writer anyway, and a scan of
 * 500 folders used to start 500 threads. Not the common background thread, which the scan itself blocks.
 */
object CacheWriter {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "cache-writer") }

    fun run(job: () -> Unit) {
        executor.execute {
            try {
                job()
            } catch (e: Exception) {
                e.logQuietly()
            }
        }
    }
}
