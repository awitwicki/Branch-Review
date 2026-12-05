package dev.branchreview.core.git

import dev.branchreview.core.BranchDiff
import dev.branchreview.core.ChangeKind
import dev.branchreview.core.ZERO_BLOB
import dev.branchreview.testutil.TempGitRepo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class BranchDiffLoaderTest {
    @TempDir
    lateinit var dir: Path
    private lateinit var repo: TempGitRepo
    private lateinit var forkPoint: String

    private val uPath = "dir with space/ü.txt"

    @BeforeEach
    fun setUp() {
        repo = TempGitRepo(dir.resolve("repo"))
        repo.write("a.txt", "one\ntwo\nthree\n")
        repo.write("b.txt", "bee\n")
        repo.write("old.txt", "same content\nline two\n")
        repo.writeBytes("bin.dat", byteArrayOf(0, 1, 2, 0, 3))
        repo.commitAll("base")
        repo.git("branch", "release/1.0")
        forkPoint = repo.git("rev-parse", "release/1.0")

        repo.git("checkout", "-q", "-b", "feature/x", "release/1.0")
        repo.write("a.txt", "one\nTWO\nthree\nfour\n")
        repo.git("rm", "-q", "b.txt")
        repo.git("mv", "old.txt", "new.txt")
        repo.write(uPath, "1\n2\n3\n")
        repo.writeBytes("bin.dat", byteArrayOf(0, 9, 9, 0, 9, 0))
        repo.commitAll("feature work")

        repo.git("checkout", "-q", "release/1.0")
        repo.write("other.txt", "from someone else\n")
        repo.commitAll("foreign change on target")
        repo.git("checkout", "-q", "main")
    }

    private fun load(): BranchDiff = BranchDiffLoader.load(repo.runner, "feature/x", "release/1.0")

    @Test
    fun `lists only branch changes since merge-base`() {
        val diff = load()
        assertEquals(listOf("a.txt", "b.txt", "bin.dat", uPath, "new.txt"), diff.files.map { it.path })
        assertEquals(forkPoint, diff.mergeBase)
        assertEquals(repo.git("rev-parse", "feature/x"), diff.head)
    }

    @Test
    fun `line counts and kinds`() {
        val files = load().files.associateBy { it.path }

        val a = files.getValue("a.txt")
        assertEquals(ChangeKind.MODIFIED, a.kind)
        assertEquals(2 to 1, a.added to a.deleted)

        val b = files.getValue("b.txt")
        assertEquals(ChangeKind.DELETED, b.kind)
        assertEquals(ZERO_BLOB, b.newBlob)

        val renamed = files.getValue("new.txt")
        assertEquals(ChangeKind.RENAMED, renamed.kind)
        assertEquals("old.txt", renamed.oldPath)
        assertEquals(1, renamed.weight)

        val bin = files.getValue("bin.dat")
        assertTrue(bin.binary)
        assertEquals(1, bin.weight)

        val u = files.getValue(uPath)
        assertEquals(ChangeKind.ADDED, u.kind)
        assertEquals(3 to 0, u.added to u.deleted)
    }

    @Test
    fun `newBlob equals git's blob id`() {
        val a = load().files.first { it.path == "a.txt" }
        assertEquals(repo.git("rev-parse", "feature/x:a.txt"), a.newBlob)
        assertEquals(repo.git("rev-parse", "$forkPoint:a.txt"), a.oldBlob)
    }

    @Test
    fun `blob returns after revert`() {
        val original = load().files.first { it.path == "a.txt" }.newBlob

        repo.git("checkout", "-q", "feature/x")
        repo.write("a.txt", "completely different\n")
        repo.commitAll("change a")
        val changed = load().files.first { it.path == "a.txt" }.newBlob
        assertTrue(changed != original)

        repo.write("a.txt", "one\nTWO\nthree\nfour\n")
        repo.commitAll("restore a")
        assertEquals(original, load().files.first { it.path == "a.txt" }.newBlob)
    }

    @Test
    fun `works without checking out the source branch`() {
        load()
        assertEquals("main", repo.git("rev-parse", "--abbrev-ref", "HEAD"))
    }

    @Test
    fun `missing target throws BranchNotFoundException`() {
        assertThrows(BranchNotFoundException::class.java) {
            BranchDiffLoader.load(repo.runner, "feature/x", "release/9.9")
        }
    }

    @Test
    fun `unrelated histories throw NoMergeBaseException`() {
        repo.git("checkout", "-q", "--orphan", "island")
        repo.write("island.txt", "alone\n")
        repo.commitAll("orphan")
        assertThrows(NoMergeBaseException::class.java) {
            BranchDiffLoader.load(repo.runner, "island", "release/1.0")
        }
    }

    @Test
    fun `branch with no changes has an empty file list`() {
        repo.git("branch", "feature/empty", "release/1.0")
        assertTrue(BranchDiffLoader.load(repo.runner, "feature/empty", "release/1.0").files.isEmpty())
    }

    @Test
    fun `localBranches lists names with slashes`() {
        assertEquals(setOf("feature/x", "release/1.0", "main"), BranchDiffLoader.localBranches(repo.runner))
    }

    @Test
    fun `localBranches reports plain names even when a tag has the same name`() {
        repo.git("branch", "v1", "main")
        repo.git("tag", "v1", "main")
        assertTrue("v1" in BranchDiffLoader.localBranches(repo.runner))
    }
}
