package dev.branchreview.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
}
