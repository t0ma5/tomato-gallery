package tomato.gallery.helpers

import com.simplemobiletools.commons.helpers.SORT_BY_DATE_MODIFIED
import com.simplemobiletools.commons.helpers.SORT_BY_DATE_TAKEN
import com.simplemobiletools.commons.helpers.SORT_BY_NAME
import com.simplemobiletools.commons.helpers.SORT_BY_PATH
import com.simplemobiletools.commons.helpers.SORT_BY_SIZE
import com.simplemobiletools.commons.helpers.SORT_DESCENDING
import com.simplemobiletools.commons.helpers.SORT_USE_NUMERIC_VALUE
import org.junit.Assert.assertEquals
import org.junit.Test
import tomato.gallery.models.Medium

class MediaSortingTest {
    private fun medium(name: String, modified: Long = 0L, taken: Long = 0L, size: Long = 0L, parent: String = "/sd") =
        Medium(null, name, "$parent/$name", parent, modified, taken, size, TYPE_IMAGES, 0, false, 0L, 0L)

    private fun sorted(sorting: Int, vararg media: Medium): List<String> {
        val list = arrayListOf(*media)
        MediaSorting.sort(list, sorting)
        return list.map { it.name }
    }

    @Test
    fun nameSortIgnoresCaseAndAccents() {
        val media = arrayOf(medium("Zoo.jpg"), medium("éclair.jpg"), medium("Dog.jpg"), medium("fig.jpg"))
        assertEquals(listOf("Dog.jpg", "éclair.jpg", "fig.jpg", "Zoo.jpg"), sorted(SORT_BY_NAME, *media))
    }

    @Test
    fun numericSortPutsFiveBeforeTen() {
        val media = arrayOf(medium("IMG_10.jpg"), medium("IMG_5.jpg"))
        assertEquals(listOf("IMG_10.jpg", "IMG_5.jpg"), sorted(SORT_BY_NAME, *media))
        assertEquals(listOf("IMG_5.jpg", "IMG_10.jpg"), sorted(SORT_BY_NAME or SORT_USE_NUMERIC_VALUE, *media))
    }

    @Test
    fun sortsByPathSizeAndDates() {
        val a = medium("a.jpg", modified = 3, taken = 1, size = 2, parent = "/sd/z")
        val b = medium("b.jpg", modified = 1, taken = 2, size = 3, parent = "/sd/y")
        val c = medium("c.jpg", modified = 2, taken = 3, size = 1, parent = "/sd/x")
        assertEquals(listOf("c.jpg", "b.jpg", "a.jpg"), sorted(SORT_BY_PATH, a, b, c))
        assertEquals(listOf("c.jpg", "a.jpg", "b.jpg"), sorted(SORT_BY_SIZE, a, b, c))
        assertEquals(listOf("b.jpg", "c.jpg", "a.jpg"), sorted(SORT_BY_DATE_MODIFIED, a, b, c))
        assertEquals(listOf("c.jpg", "b.jpg", "a.jpg"), sorted(SORT_BY_DATE_TAKEN or SORT_DESCENDING, a, b, c))
    }

    @Test
    fun equalFilesKeepTheirOrderInBothDirections() {
        val media = arrayOf(medium("b.jpg"), medium("a.jpg"), medium("c.jpg"))
        val order = listOf("b.jpg", "a.jpg", "c.jpg")
        assertEquals(order, sorted(SORT_BY_DATE_TAKEN, *media))
        assertEquals(order, sorted(SORT_BY_DATE_TAKEN or SORT_DESCENDING, *media))
    }

    @Test
    fun dateGroupsAreOrderedByTimeNotAsText() {
        val day = 24 * 60 * 60 * 1000L
        // timestamps with a different number of digits, so a text sort would swap them
        val old = medium("old.jpg", taken = 20 * day)
        val new = medium("new.jpg", taken = 200 * day)
        val ascending = MediaSorting.group(listOf(new, old), GROUP_BY_DATE_TAKEN_DAILY)
        assertEquals(listOf("old.jpg", "new.jpg"), ascending.values.flatten().map { it.name })
        val descending = MediaSorting.group(listOf(old, new), GROUP_BY_DATE_TAKEN_DAILY or GROUP_DESCENDING)
        assertEquals(listOf("new.jpg", "old.jpg"), descending.values.flatten().map { it.name })
    }

    @Test
    fun extensionGroupsIgnoreCaseAndKeepFileOrder() {
        val media = listOf(medium("2.PNG"), medium("b.jpg"), medium("1.png"), medium("a.JPG"))
        val groups = MediaSorting.group(media, GROUP_BY_EXTENSION)
        assertEquals(listOf("jpg", "png"), groups.keys.toList())
        assertEquals(listOf("2.PNG", "1.png"), groups.getValue("png").map { it.name })
    }
}
