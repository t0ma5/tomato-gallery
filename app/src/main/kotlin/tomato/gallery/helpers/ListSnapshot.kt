package tomato.gallery.helpers

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListUpdateCallback
import androidx.recyclerview.widget.RecyclerView

/**
 * Remembers what a grid shows, so a refresh redraws only the tiles that changed.
 * It keeps keys and content hashes, not the items: these are often edited in place, and then the old and
 * the new list hold the same objects.
 */
class ListSnapshot<T : Any>(items: List<T>, private val keyOf: (T) -> Any, private val contentOf: (T) -> Int) {
    private var keys: List<Any> = emptyList()
    private var contents = IntArray(0)
    private var redrawAll = false

    init {
        reset(items)
    }

    /** Call when the adapter was already told about [items] some other way. */
    fun reset(items: List<T>) {
        keys = items.map(keyOf)
        contents = IntArray(items.size) { contentOf(items[it]) }
        redrawAll = false
    }

    /** The next [update] redraws everything, for changes that the items don't carry. */
    fun invalidate() {
        redrawAll = true
    }

    /** Tells [adapter] how to get from the last list to [items]. Returns false if nothing changed. */
    fun update(items: List<T>, recyclerView: RecyclerView, adapter: RecyclerView.Adapter<*>): Boolean {
        val oldKeys = keys
        val oldContents = contents
        val wasInvalidated = redrawAll
        reset(items)
        if (wasInvalidated) {
            adapter.notifyDataSetChanged()
            return true
        }

        val range = changedRange(oldKeys, oldContents, keys, contents) ?: return false
        if (range.oldCount > MAX_DIFF_ITEMS || range.newCount > MAX_DIFF_ITEMS) {
            adapter.notifyDataSetChanged()
            return true
        }

        val start = range.start
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = range.oldCount
            override fun getNewListSize() = range.newCount
            override fun areItemsTheSame(oldPosition: Int, newPosition: Int) = oldKeys[start + oldPosition] == keys[start + newPosition]
            override fun areContentsTheSame(oldPosition: Int, newPosition: Int) =
                oldContents[start + oldPosition] == contents[start + newPosition]
        }, false)

        // the list anchors on the first visible tile, which would leave a new first photo above the screen
        val wasAtStart = !recyclerView.canScrollVertically(-1) && !recyclerView.canScrollHorizontally(-1)
        diff.dispatchUpdatesTo(object : ListUpdateCallback {
            override fun onInserted(position: Int, count: Int) = adapter.notifyItemRangeInserted(start + position, count)
            override fun onRemoved(position: Int, count: Int) = adapter.notifyItemRangeRemoved(start + position, count)
            override fun onMoved(fromPosition: Int, toPosition: Int) = adapter.notifyItemMoved(start + fromPosition, start + toPosition)
            override fun onChanged(position: Int, count: Int, payload: Any?) = adapter.notifyItemRangeChanged(start + position, count, payload)
        })
        // tiles that only moved to another column need new spacing
        recyclerView.invalidateItemDecorations()
        if (wasAtStart) {
            recyclerView.scrollToPosition(0)
        }
        return true
    }

    class Range(val start: Int, val oldCount: Int, val newCount: Int)

    companion object {
        // DiffUtil runs on the UI thread and is quadratic when most items differ
        private const val MAX_DIFF_ITEMS = 500

        /** The part between the common start and the common end, or null if both lists are the same. */
        fun changedRange(oldKeys: List<Any>, oldContents: IntArray, newKeys: List<Any>, newContents: IntArray): Range? {
            fun same(old: Int, new: Int) = oldContents[old] == newContents[new] && oldKeys[old] == newKeys[new]

            val shorter = minOf(oldKeys.size, newKeys.size)
            var start = 0
            while (start < shorter && same(start, start)) {
                start++
            }
            if (start == oldKeys.size && start == newKeys.size) {
                return null
            }

            var end = 0
            while (end < shorter - start && same(oldKeys.size - 1 - end, newKeys.size - 1 - end)) {
                end++
            }
            return Range(start, oldKeys.size - start - end, newKeys.size - start - end)
        }
    }
}
