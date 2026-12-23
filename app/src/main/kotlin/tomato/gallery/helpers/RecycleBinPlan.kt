package tomato.gallery.helpers

/** What to do with the bin copies once the originals were (or were not) deleted. */
class RecycleBinPlan private constructor(
    /** Originals that are still on disk, their bin copy has to go. */
    val rollBack: List<String>,
    /** Bin copies whose original is gone, so Undo can restore them. */
    val undoable: ArrayList<String>
) {
    companion object {
        /** [originals] and [binPaths] are index-aligned. */
        fun of(originals: List<String>, binPaths: List<String>, exists: (path: String) -> Boolean): RecycleBinPlan {
            val rollBack = ArrayList<String>()
            val undoable = ArrayList<String>()
            originals.forEachIndexed { index, original ->
                if (exists(original)) {
                    rollBack.add(original)
                } else {
                    binPaths.getOrNull(index)?.let { undoable.add(it) }
                }
            }
            return RecycleBinPlan(rollBack, undoable)
        }
    }
}
