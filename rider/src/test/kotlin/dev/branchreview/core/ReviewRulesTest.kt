package dev.branchreview.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReviewRulesTest {
    private fun file(path: String, blob: String) =
        ChangedFile(path, null, ChangeKind.MODIFIED, "old", blob, 1, 0, false)

    @Test
    fun `review of the checked out branch is current`() {
        assertTrue(isCurrentBranch("feature/x", "feature/x"))
    }

    @Test
    fun `review of another branch is not current`() {
        assertFalse(isCurrentBranch("feature/x", "main"))
    }

    @Test
    fun `nothing is current on a detached HEAD`() {
        assertFalse(isCurrentBranch("feature/x", null))
    }

    @Test
    fun `visibleFiles keeps everything unless hiding reviewed`() {
        val a = file("a", "a1")
        val b = file("b", "b1")
        val c = file("c", "c2")
        val marks = setOf(a.mark, Mark("c", "c1"))
        assertEquals(listOf(a, b, c), visibleFiles(listOf(a, b, c), marks, hideReviewed = false))
        assertEquals(listOf(b, c), visibleFiles(listOf(a, b, c), marks, hideReviewed = true))
    }

    @Test
    fun `selection moves to the next row below the hidden one`() {
        val rows = listOf("a", "b", "c", "d")
        assertEquals("c", selectionAfterHiding(rows, listOf("b")) { it != "b" })
    }

    @Test
    fun `selection skips rows that are hidden too`() {
        val rows = listOf("a", "b", "c", "d")
        assertEquals("d", selectionAfterHiding(rows, listOf("b")) { it == "a" || it == "d" })
    }

    @Test
    fun `selection moves up when nothing is left below`() {
        val rows = listOf("a", "b", "c", "d")
        assertEquals("b", selectionAfterHiding(rows, listOf("c", "d")) { it == "a" || it == "b" })
    }

    @Test
    fun `nothing is selected when no row is left or the selection was not a row`() {
        val rows = listOf("a", "b")
        assertNull(selectionAfterHiding(rows, listOf("a")) { false })
        assertNull(selectionAfterHiding(rows, listOf("x")) { true })
    }
}
