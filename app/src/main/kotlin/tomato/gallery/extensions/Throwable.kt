package tomato.gallery.extensions

import android.util.Log
import tomato.gallery.BuildConfig

/** For errors the app survives on purpose: invisible in a release build, but not lost while debugging. */
fun Throwable.logQuietly() {
    if (BuildConfig.DEBUG) {
        Log.w("Gallery", "Ignored", this)
    }
}
