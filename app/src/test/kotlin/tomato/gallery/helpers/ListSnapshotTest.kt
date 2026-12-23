package tomato.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListSnapshotTest {
    // "a1" has the key "a" and the content "1"
    private fun range(old: String, new: String): Triple<Int, Int, Int>? {
        fun keys(list: String) = list.split(" ").filter { it.isNotEmpty() }.map { it.take(1) }
        fun contents(list: String) = list.split(" ").filter { it.isNotEmpty() }.map { it.drop(1).toInt() }.toIntArray()
        return ListSnapshot.changedRange(keys(old), contents(old), keys(new), contents(new))?.let { Triple(it.start, it.oldCount, it.newCount) }
    }

    @Test
    fun sameListHasNoRange() {
        assertNull(range("a1 b1 c1", "a1 b1 c1"))
        assertNull(range("", ""))
    }

    @Test
    fun findsInsertedRemovedAndChangedItems() {
        assertEquals(Triple(0, 0, 1), range("a1 b1", "x1 a1 b1"))
        assertEquals(Triple(2, 0, 1), range("a1 b1", "a1 b1 x1"))
        assertEquals(Triple(1, 1, 0), range("a1 b1 c1", "a1 c1"))
        assertEquals(Triple(1, 1, 1), range("a1 b1 c1", "a1 b2 c1"))
    }

    @Test
    fun startAndEndNeverOverlap() {
        assertEquals(Triple(1, 1, 0), range("a1 a1", "a1"))
        assertEquals(Triple(1, 0, 1), range("a1", "a1 a1"))
        assertEquals(Triple(0, 0, 2), range("", "a1 b1"))
    }
}
