package com.bishalaryal.xscanner

/**
 * Pure page delete / undo index logic (v0.7.3), kept free of Android
 * types so it is unit-testable on the JVM (tests/PageDeleteTest.kt).
 *
 * The UI layer owns the side effects: it keeps the deleted page (and
 * its file) alive while the Undo bar is showing, and only deletes the
 * file once the bar expires or another page is deleted.
 */
object PageDeleteLogic {

    /** A page removed by [deleteAt], with everything Undo needs to
     *  put it back exactly as it was. */
    data class Deleted<T>(
        val page: T,
        /** Index the page occupied before deletion. */
        val index: Int,
        /** Selection before deletion, restored by [undo]. */
        val previousSelected: Int,
        /** Selection to show while the page is deleted. */
        val newSelected: Int
    )

    /**
     * Remove the page at [index] from [pages] and work out the new
     * selection:
     * - deleting the selected page selects its neighbour (the next
     *   page, or the previous one when the last page was deleted);
     * - deleting a page before the selected one shifts the selection
     *   down so the same page stays selected;
     * - deleting a page after the selected one changes nothing;
     * - deleting the only page leaves selection 0 (empty state).
     * Returns null (and changes nothing) for an out-of-range index.
     */
    fun <T> deleteAt(pages: MutableList<T>, index: Int, selected: Int): Deleted<T>? {
        if (index !in pages.indices) return null
        val sel = if (pages.isEmpty()) 0 else selected.coerceIn(0, pages.lastIndex)
        val page = pages.removeAt(index)
        val newSelected = when {
            pages.isEmpty() -> 0
            index < sel -> sel - 1
            index == sel -> index.coerceAtMost(pages.lastIndex)
            else -> sel
        }
        return Deleted(page, index, sel, newSelected)
    }

    /**
     * Put a [Deleted] page back at its original index (clamped to the
     * current list, in case pages were added meanwhile) and return
     * the selection to restore: the pre-delete selection, so the
     * screen returns to exactly how it looked before the delete.
     * The same page object is re-inserted, so its edits and source
     * file are intact.
     */
    fun <T> undo(pages: MutableList<T>, deleted: Deleted<T>): Int {
        pages.add(deleted.index.coerceIn(0, pages.size), deleted.page)
        return if (pages.isEmpty()) 0
            else deleted.previousSelected.coerceIn(0, pages.lastIndex)
    }

    /**
     * Whether the deleted page's file may be removed from disk once
     * Undo is no longer possible. A duplicated page shares the same
     * file path as its original, so the file must survive while any
     * remaining page still references it.
     */
    fun shouldDeleteFile(file: String, remainingFiles: Collection<String>): Boolean =
        file.isNotBlank() && file !in remainingFiles
}
