package dev.branchreview.core.storage

import dev.branchreview.core.Mark
import dev.branchreview.core.Review
import dev.branchreview.core.ReviewState
import dev.branchreview.core.withMarks
import dev.branchreview.core.withReview
import dev.branchreview.testutil.TempGitRepo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ReviewStoreTest {
    @TempDir
    lateinit var dir: Path

    private val file: Path get() = dir.resolve(ReviewStore.FILE_NAME)

    @Test
    fun `load on missing file is empty state`() {
        assertEquals(ReviewState(), ReviewStore(file).load())
        assertFalse(Files.exists(file))
    }

    @Test
    fun `update persists and a new store instance reads it back`() {
        val mark = Mark("a.txt", "1".repeat(40))
        val returned = ReviewStore(file).update {
            it.withReview("f", "t").withMarks("f", "t", listOf(mark), emptyList())
        }
        val expected = ReviewState("t", listOf(Review("f", "t", setOf(mark))))
        assertEquals(expected, returned)
        assertEquals(expected, ReviewStore(file).load())
    }

    @Test
    fun `update re-reads the file before transforming`() {
        val first = ReviewStore(file)
        val second = ReviewStore(file)
        first.load()
        second.load()
        first.update { it.withReview("one", "t") }
        second.update { it.withReview("two", "t") }
        assertEquals(listOf("one", "two"), ReviewStore(file).load().reviews.map { it.source })
    }

    @Test
    fun `corrupt file is backed up and replaced by empty state`() {
        Files.writeString(file, "{not json")
        val store = ReviewStore(file)

        assertEquals(ReviewState(), store.load())
        assertEquals("{not json", Files.readString(dir.resolve(ReviewStore.FILE_NAME + ".bak")))

        store.update { it.withReview("f", "t") }
        assertEquals(listOf(Review("f", "t")), ReviewStore(file).load().reviews)
    }

    @Test
    fun `no temp file is left behind after update`() {
        ReviewStore(file).update { it.withReview("f", "t") }
        Files.list(dir).use { files ->
            assertEquals(
                listOf(ReviewStore.FILE_NAME, ReviewStore.FILE_NAME + ".lock"),
                files.map { it.fileName.toString() }.sorted().toList(),
            )
        }
    }

    @Test
    fun `update does not write through a planted temp symlink`() {
        val victim = dir.resolve("victim.txt")
        Files.writeString(victim, "precious")
        Files.createSymbolicLink(dir.resolve(ReviewStore.FILE_NAME + ".tmp"), victim)

        ReviewStore(file).update { it.withReview("f", "t") }

        assertEquals("precious", Files.readString(victim))
        assertEquals(listOf(Review("f", "t")), ReviewStore(file).load().reviews)
    }

    @Test
    fun `update replaces a planted symlink instead of writing through it`() {
        val victim = dir.resolve("victim.txt")
        Files.writeString(victim, "precious")
        Files.createSymbolicLink(file, victim)

        ReviewStore(file).update { it.withReview("f", "t") }

        assertEquals("precious", Files.readString(victim))
        assertFalse(Files.isSymbolicLink(file))
    }

    @Test
    fun `forWorkTree places the file in the common dir of a linked worktree`() {
        val repo = TempGitRepo(dir.resolve("repo"))
        repo.write("a.txt", "a\n")
        repo.commitAll("init")
        val worktree = dir.resolve("wt")
        repo.git("worktree", "add", "-q", worktree.toString(), "-b", "wt-branch")

        ReviewStore.forWorkTree(worktree)!!.update { it.withReview("wt-branch", "main") }

        assertTrue(Files.exists(repo.root.resolve(".git").resolve(ReviewStore.FILE_NAME)))
        assertEquals(listOf(Review("wt-branch", "main")), ReviewStore.forWorkTree(repo.root)!!.load().reviews)
        assertEquals("", repo.git("status", "--porcelain"))
    }

    @Test
    fun `forWorkTree is null outside a repository`() {
        assertEquals(null, ReviewStore.forWorkTree(Files.createDirectories(dir.resolve("plain"))))
    }

    @Test
    fun `concurrent updates through separate store instances are not lost`() {
        val perThread = 40
        val threads = (0 until 4).map { t ->
            Thread {
                val store = ReviewStore(file)
                repeat(perThread) { i -> store.update { it.withReview("branch-$t-$i", "t") } }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(4 * perThread, ReviewStore(file).load().reviews.size)
    }
}
