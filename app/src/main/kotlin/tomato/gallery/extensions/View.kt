package tomato.gallery.extensions

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.simplemobiletools.commons.extensions.getFormattedDuration
import tomato.gallery.R

fun View.sendFakeClick(x: Float, y: Float) {
    val uptime = SystemClock.uptimeMillis()
    val event = MotionEvent.obtain(uptime, uptime, MotionEvent.ACTION_DOWN, x, y, 0)
    dispatchTouchEvent(event)
    event.action = MotionEvent.ACTION_UP
    dispatchTouchEvent(event)
}

// TalkBack: keep reading the view's text, but announce what a tap does ("double-tap to skip back")
fun View.setClickActionLabel(label: CharSequence) {
    ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_CLICK, label, null)
}

// TalkBack: "double-tap and hold to select" instead of the generic long press hint, null puts the default back
fun View.setLongClickActionLabel(label: CharSequence?) {
    ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_LONG_CLICK, label, null)
}

// TalkBack: a video seek bar reads "1:02 of 3:40" instead of a bare percentage
fun SeekBar.setTimeStateDescription(currentSeconds: Int, durationSeconds: Int) {
    ViewCompat.setStateDescription(
        this, context.getString(R.string.a11y_time_of_duration, currentSeconds.getFormattedDuration(), durationSeconds.getFormattedDuration())
    )
}
