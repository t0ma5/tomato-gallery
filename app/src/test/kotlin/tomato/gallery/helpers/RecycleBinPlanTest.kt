package tomato.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecycleBinPlanTest {
    private val originals = listOf("/sd/a.jpg", "/sd/b.jpg", "/sd/c.jpg")
    private val copies = listOf("/bin/sd/a.jpg", "/bin/sd/b.jpg", "/bin/sd/c.jpg")

    @Test
    fun deletedFilesCanBeUndone() {
        val plan = RecycleBinPlan.of(originals, copies) { false }
        assertTrue(plan.rollBack.isEmpty())
        assertEquals(copies, plan.undoable)
    }

    @Test
    fun fileThatWasNotDeletedIsRolledBackAndNotOfferedForUndo() {
        val plan = RecycleBinPlan.of(originals, copies) { it == "/sd/b.jpg" }
        assertEquals(listOf("/sd/b.jpg"), plan.rollBack)
        assertEquals(listOf("/bin/sd/a.jpg", "/bin/sd/c.jpg"), plan.undoable)
    }

    @Test
    fun missingCopyIsNotOfferedForUndo() {
        val plan = RecycleBinPlan.of(originals, copies.take(1)) { false }
        assertEquals(listOf("/bin/sd/a.jpg"), plan.undoable)
    }
}
