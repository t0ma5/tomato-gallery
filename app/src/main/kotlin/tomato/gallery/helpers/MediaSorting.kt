package tomato.gallery.helpers

import com.simplemobiletools.commons.extensions.normalizeString
import com.simplemobiletools.commons.helpers.AlphanumericComparator
import com.simplemobiletools.commons.helpers.SORT_BY_DATE_MODIFIED
import com.simplemobiletools.commons.helpers.SORT_BY_NAME
import com.simplemobiletools.commons.helpers.SORT_BY_PATH
import com.simplemobiletools.commons.helpers.SORT_BY_RANDOM
import com.simplemobiletools.commons.helpers.SORT_BY_SIZE
import com.simplemobiletools.commons.helpers.SORT_DESCENDING
import com.simplemobiletools.commons.helpers.SORT_USE_NUMERIC_VALUE
import tomato.gallery.models.Medium
import java.util.IdentityHashMap

/** Order of the media grid. No Context, so it can be unit tested. */
object MediaSorting {
    private const val GROUP_BY_DATE = GROUP_BY_LAST_MODIFIED_DAILY or GROUP_BY_LAST_MODIFIED_MONTHLY or
        GROUP_BY_DATE_TAKEN_DAILY or GROUP_BY_DATE_TAKEN_MONTHLY

    fun sort(media: ArrayList<Medium>, sorting: Int) {
        if (sorting and SORT_BY_RANDOM != 0) {
            media.shuffle()
            return
        }

        val numeric = sorting and SORT_USE_NUMERIC_VALUE != 0
        val ascending: Comparator<Medium> = when {
            sorting and SORT_BY_NAME != 0 -> byText(media, numeric) { it.name.normalizeString().lowercase() }
            sorting and SORT_BY_PATH != 0 -> byText(media, numeric) { it.path.lowercase() }
            sorting and SORT_BY_SIZE != 0 -> compareBy<Medium> { it.size }
            sorting and SORT_BY_DATE_MODIFIED != 0 -> compareBy<Medium> { it.modified }
            else -> compareBy<Medium> { it.taken }
        }

        // swapped arguments, not a reversed list: files that compare equal keep their order
        media.sortWith(if (sorting and SORT_DESCENDING != 0) Comparator { o1, o2 -> ascending.compare(o2, o1) } else ascending)
    }

    /** Splits [media] into sections, ordered by section key; files keep their order inside a section. */
    fun group(media: List<Medium>, grouping: Int): LinkedHashMap<String, ArrayList<Medium>> {
        val groups = media.groupByTo(LinkedHashMap<String, MutableList<Medium>>()) { it.getGroupingKey(grouping) }
        val ascending: Comparator<String> = if (grouping and GROUP_BY_DATE != 0) {
            compareBy { it.toLongOrNull() ?: 0L }
        } else {
            naturalOrder()
        }

        val keys = groups.keys.sortedWith(if (grouping and GROUP_DESCENDING != 0) ascending.reversed() else ascending)
        return keys.associateWithTo(LinkedHashMap<String, ArrayList<Medium>>()) { ArrayList(groups.getValue(it)) }
    }

    // normalizeString() is slow (NFD + regex), so compute each key once instead of inside every compare
    private fun byText(media: List<Medium>, numeric: Boolean, key: (Medium) -> String): Comparator<Medium> {
        val keys = IdentityHashMap<Medium, String>(media.size)
        media.forEach { keys[it] = key(it) }
        val alphanumeric = AlphanumericComparator()
        return Comparator { o1, o2 ->
            val key1 = keys.getValue(o1)
            val key2 = keys.getValue(o2)
            if (numeric) alphanumeric.compare(key1, key2) else key1.compareTo(key2)
        }
    }
}
