package dev.branchreview.core.storage

import dev.branchreview.core.ReviewState
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Persists [ReviewState] in one JSON file.
 *
 * The file may be shared by several IDE instances (one per linked worktree), so nothing is cached:
 * every [update] takes a lock, re-reads the file, applies the change and replaces the file atomically.
 */
class ReviewStore(private val file: Path) {

    /** Missing file: empty state. Unreadable file: it is kept as `<name>.bak` and an empty state is returned. */
    @Synchronized
    fun load(): ReviewState {
        if (!Files.isRegularFile(file)) return ReviewState()
        return try {
            ReviewStateJson.decode(Files.readString(file))
        } catch (e: IllegalArgumentException) {
            Files.copy(file, file.resolveSibling(file.fileName.toString() + ".bak"), StandardCopyOption.REPLACE_EXISTING)
            ReviewState()
        }
    }

    fun update(transform: (ReviewState) -> ReviewState): ReviewState = locked {
        val current = load()
        val updated = transform(current)
        if (updated != current) write(updated)
        updated
    }

    /**
     * Serializes read-modify-write cycles on the file: within this JVM (several projects may open
     * worktrees of one repository) and across IDE processes (through a lock file next to it).
     */
    private fun <T> locked(block: () -> T): T {
        val key = file.toAbsolutePath().normalize()
        return JVM_LOCKS.computeIfAbsent(key) { ReentrantLock() }.withLock {
            Files.createDirectories(file.parent)
            val lockFile = file.resolveSibling(file.fileName.toString() + ".lock")
            val options = setOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
            FileChannel.open(lockFile, options).use { channel ->
                channel.lock().use { block() }
            }
        }
    }

    private fun write(state: ReviewState) {
        Files.createDirectories(file.parent)
        // A freshly created, uniquely named file: a predictable temp name could be planted in the
        // repository as a symlink and would redirect the write. The move replaces a link, never follows it.
        val temp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        try {
            Files.writeString(temp, ReviewStateJson.encode(state))
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        const val FILE_NAME = "branch-review.json"

        private val JVM_LOCKS = ConcurrentHashMap<Path, ReentrantLock>()

        /** Store for the repository whose working tree root is [root], or `null` if it is not a git working tree. */
        fun forWorkTree(root: Path): ReviewStore? =
            GitDirLocator.commonDir(root)?.let { ReviewStore(it.resolve(FILE_NAME)) }
    }
}
