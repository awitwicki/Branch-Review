package dev.branchreview.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ProgressCalculatorTest {
    private fun file(
        path: String, blob: String, added: Int, deleted: Int,
        binary: Boolean = false, oldPath: String? = null, kind: ChangeKind = ChangeKind.MODIFIED,
    ) = ChangedFile(path, oldPath, kind, "old-$blob", blob, added, deleted, binary)

    @Test
    fun `percent is by changed lines not by file count`() {
        val a = file("a", "a1", 90, 0)
        val b = file("b", "b1", 5, 5)
        val progress = ProgressCalculator.calculate(listOf(a, b), setOf(a.mark))
        assertEquals(Progress(1, 2, 90, 100), progress)
        assertEquals(90, progress.percent)
    }

    @Test
    fun `binary file weighs one line`() {
        assertEquals(1, file("img.png", "x", 0, 0, binary = true).weight)
    }

    @Test
    fun `zero-line file weighs one line`() {
        val rename = file("new.txt", "r1", 0, 0, oldPath = "old.txt", kind = ChangeKind.RENAMED)
        val text = file("t.txt", "t1", 3, 0)
        assertEquals(1, rename.weight)
        val progress = ProgressCalculator.calculate(listOf(rename, text), setOf(rename.mark))
        assertEquals(1, progress.reviewedLines)
        assertEquals(4, progress.totalLines)
        assertEquals(25, progress.percent)
    }

    @Test
    fun `mark with stale blob does not count`() {
        val progress = ProgressCalculator.calculate(listOf(file("a", "b2", 1, 1)), setOf(Mark("a", "b1")))
        assertEquals(0, progress.reviewedFiles)
    }

    @Test
    fun `mark reappears when blob returns`() {
        val marks = setOf(Mark("a", "b1"))
        assertEquals(0, ProgressCalculator.calculate(listOf(file("a", "b2", 1, 1)), marks).reviewedFiles)
        assertEquals(1, ProgressCalculator.calculate(listOf(file("a", "b1", 1, 1)), marks).reviewedFiles)
    }

    @Test
    fun `renamed file with same blob is not reviewed`() {
        val renamed = file("new.txt", "b1", 0, 0, oldPath = "old.txt", kind = ChangeKind.RENAMED)
        assertFalse(renamed.isReviewed(setOf(Mark("old.txt", "b1"))))
    }

    @Test
    fun `percent floors and is 100 only when complete`() {
        val files = listOf(file("a", "1", 1, 0), file("b", "2", 1, 0), file("c", "3", 1, 0))
        assertEquals(66, ProgressCalculator.calculate(files, setOf(files[0].mark, files[1].mark)).percent)

        val big = file("big", "4", 299, 0)
        val small = file("small", "5", 1, 0)
        assertEquals(99, ProgressCalculator.calculate(listOf(big, small), setOf(big.mark)).percent)
        assertEquals(100, ProgressCalculator.calculate(listOf(big, small), setOf(big.mark, small.mark)).percent)
    }

    @Test
    fun `empty diff is zero percent`() {
        val progress = ProgressCalculator.calculate(emptyList(), emptySet())
        assertEquals(Progress(0, 0, 0, 0), progress)
        assertEquals(0, progress.percent)
    }
}
