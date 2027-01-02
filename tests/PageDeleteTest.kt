package com.bishalaryal.xscanner

/** Page delete / undo index-logic tests (v0.7.3, JVM, no Android). */
object PageDeleteTest {
    private var passed = 0; private var failed = 0
    private fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name $detail") }
    }

    @JvmStatic fun main(args: Array<String>) {
        // Delete the selected middle page: neighbour (next) selected.
        run {
            val pages = mutableListOf("A", "B", "C")
            val d = PageDeleteLogic.deleteAt(pages, 1, 1)
            check("delete selected middle removes it", pages == listOf("A", "C"))
            check("delete selected middle selects next neighbour",
                d?.newSelected == 1 && pages[d.newSelected] == "C")
            check("deleted record keeps page/index/prev selection",
                d?.page == "B" && d.index == 1 && d.previousSelected == 1)
            // Undo restores same index and pre-delete selection.
            val sel = d?.let { PageDeleteLogic.undo(pages, it) }
            check("undo restores page at same index", pages == listOf("A", "B", "C"))
            check("undo restores previous selection", sel == 1)
        }
        // Delete selected last page: previous neighbour selected.
        run {
            val pages = mutableListOf("A", "B", "C")
            val d = PageDeleteLogic.deleteAt(pages, 2, 2)
            check("delete selected last selects previous",
                pages == listOf("A", "B") && d?.newSelected == 1)
            val sel = d?.let { PageDeleteLogic.undo(pages, it) }
            check("undo last page back at end, selected",
                pages == listOf("A", "B", "C") && sel == 2)
        }
        // Delete the only page: empty list, selection 0; undo revives it.
        run {
            val pages = mutableListOf("A")
            val d = PageDeleteLogic.deleteAt(pages, 0, 0)
            check("delete only page empties list, selection 0",
                pages.isEmpty() && d?.newSelected == 0)
            val sel = d?.let { PageDeleteLogic.undo(pages, it) }
            check("undo only page restores it", pages == listOf("A") && sel == 0)
        }
        // Delete before the selected page: same page stays selected.
        run {
            val pages = mutableListOf("A", "B", "C")
            val d = PageDeleteLogic.deleteAt(pages, 0, 2)
            check("delete before selected shifts selection down",
                d?.newSelected == 1 && pages[d.newSelected] == "C")
            val sel = d?.let { PageDeleteLogic.undo(pages, it) }
            check("undo before-selected restores order + selection",
                pages == listOf("A", "B", "C") && sel == 2)
        }
        // Delete after the selected page: selection unchanged.
        run {
            val pages = mutableListOf("A", "B", "C")
            val d = PageDeleteLogic.deleteAt(pages, 2, 0)
            check("delete after selected keeps selection",
                d?.newSelected == 0 && pages[d.newSelected] == "A")
        }
        // Delete first page while it is selected: next becomes selected.
        run {
            val pages = mutableListOf("A", "B")
            val d = PageDeleteLogic.deleteAt(pages, 0, 0)
            check("delete selected first selects new first",
                pages == listOf("B") && d?.newSelected == 0)
        }
        // Out-of-range deletes change nothing.
        run {
            val pages = mutableListOf("A", "B")
            check("delete negative index is null, list intact",
                PageDeleteLogic.deleteAt(pages, -1, 0) == null &&
                    pages == listOf("A", "B"))
            check("delete past-end index is null, list intact",
                PageDeleteLogic.deleteAt(pages, 2, 0) == null &&
                    pages == listOf("A", "B"))
            check("delete from empty list is null",
                PageDeleteLogic.deleteAt(mutableListOf<String>(), 0, 0) == null)
        }
        // Undo after a page was added meanwhile: index clamped, page back.
        run {
            val pages = mutableListOf("A", "B")
            val d = PageDeleteLogic.deleteAt(pages, 1, 0)!!
            pages.add("X") // user added a page during the Undo window
            val sel = PageDeleteLogic.undo(pages, d)
            check("undo with added page re-inserts at old index",
                pages == listOf("A", "B", "X") && sel == 0)
        }
        // Undo restores the exact same object (edits/source intact).
        run {
            val edited = StringBuilder("page-with-edits")
            val pages = mutableListOf(StringBuilder("a"), edited)
            val d = PageDeleteLogic.deleteAt(pages, 1, 1)!!
            PageDeleteLogic.undo(pages, d)
            check("undo re-inserts the same page object", pages[1] === edited)
        }
        // File cleanup gate: duplicates share one file path.
        check("file deleted when no page references it",
            PageDeleteLogic.shouldDeleteFile("/s/page_1.jpg",
                listOf("/s/page_2.jpg")))
        check("file kept while a duplicate references it",
            !PageDeleteLogic.shouldDeleteFile("/s/page_1.jpg",
                listOf("/s/page_1.jpg", "/s/page_2.jpg")))
        check("blank file path never deleted",
            !PageDeleteLogic.shouldDeleteFile("", emptyList()))

        println("PageDelete tests: $passed passed, $failed failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}
