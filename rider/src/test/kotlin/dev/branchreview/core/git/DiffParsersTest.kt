package dev.branchreview.core.git

import dev.branchreview.core.ChangeKind
import dev.branchreview.core.ZERO_BLOB
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DiffParsersTest {
    private val a = "a".repeat(40)
    private val b = "b".repeat(40)
    private val z = ZERO_BLOB
    private val nul = "\u0000"

    @Test
    fun `raw parser reads modified added deleted and renamed entries`() {
        val output = ":100644 100644 $a $b M${nul}mod.txt$nul" +
            ":000000 100644 $z $b A${nul}add.txt$nul" +
            ":100644 000000 $a $z D${nul}del.txt$nul" +
            ":100644 100644 $a $a R100${nul}old.txt${nul}new.txt$nul"
        assertEquals(
            listOf(
                RawEntry(ChangeKind.MODIFIED, a, b, null, "mod.txt"),
                RawEntry(ChangeKind.ADDED, z, b, null, "add.txt"),
                RawEntry(ChangeKind.DELETED, a, z, null, "del.txt"),
                RawEntry(ChangeKind.RENAMED, a, a, "old.txt", "new.txt"),
            ),
            RawDiffParser.parse(output),
        )
    }

    @Test
    fun `raw parser reads copy and type change`() {
        val output = ":100644 100644 $a $a C75${nul}src.txt${nul}copy.txt$nul" +
            ":100644 120000 $a $b T${nul}link$nul"
        val entries = RawDiffParser.parse(output)
        assertEquals(RawEntry(ChangeKind.COPIED, a, a, "src.txt", "copy.txt"), entries[0])
        assertEquals(RawEntry(ChangeKind.TYPE_CHANGED, a, b, null, "link"), entries[1])
    }

    @Test
    fun `raw parser keeps unusual paths unchanged`() {
        val odd = "dir with space/файл \"q\".txt"
        val tabbed = "with\ttab.txt"
        val output = ":100644 100644 $a $b M$nul$odd$nul:100644 100644 $a $b M$nul$tabbed$nul"
        assertEquals(listOf(odd, tabbed), RawDiffParser.parse(output).map { it.path })
    }

    @Test
    fun `numstat parser reads text binary and renamed entries`() {
        val output = "3\t1\ta.txt$nul" +
            "-\t-\timg.png$nul" +
            "0\t0\t${nul}old.txt${nul}new.txt$nul" +
            "7\t0\twith\ttab.txt$nul"
        assertEquals(
            listOf(
                NumstatEntry("a.txt", 3, 1, false),
                NumstatEntry("img.png", 0, 0, true),
                NumstatEntry("new.txt", 0, 0, false),
                NumstatEntry("with\ttab.txt", 7, 0, false),
            ),
            NumstatParser.parse(output),
        )
    }

    @Test
    fun `parsers return nothing for empty output`() {
        assertTrue(RawDiffParser.parse("").isEmpty())
        assertTrue(NumstatParser.parse("").isEmpty())
    }
}
