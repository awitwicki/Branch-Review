package dev.branchreview.core.git

import dev.branchreview.core.ChangeKind

data class RawEntry(
    val kind: ChangeKind,
    val oldBlob: String,
    val newBlob: String,
    val oldPath: String?,
    val path: String,
)

/**
 * Parses `git diff --raw -z --no-abbrev -M`.
 *
 * Records look like `:<oldmode> <newmode> <oldsha> <newsha> <status>[score] NUL <path> NUL`,
 * with a second `<path> NUL` (old first, new second) for renames and copies.
 */
object RawDiffParser {
    fun parse(output: String): List<RawEntry> {
        val tokens = output.split('\u0000')
        val result = ArrayList<RawEntry>()
        var i = 0
        while (i < tokens.size) {
            val header = tokens[i++]
            if (!header.startsWith(":")) continue
            val fields = header.substring(1).split(' ')
            if (fields.size < 5 || i >= tokens.size) break
            val status = fields[4].firstOrNull() ?: break
            val first = tokens[i++]
            if (status == 'R' || status == 'C') {
                if (i >= tokens.size) break
                val second = tokens[i++]
                result += RawEntry(kindOf(status), fields[2], fields[3], first, second)
            } else {
                result += RawEntry(kindOf(status), fields[2], fields[3], null, first)
            }
        }
        return result
    }

    private fun kindOf(status: Char): ChangeKind = when (status) {
        'A' -> ChangeKind.ADDED
        'D' -> ChangeKind.DELETED
        'R' -> ChangeKind.RENAMED
        'C' -> ChangeKind.COPIED
        'T' -> ChangeKind.TYPE_CHANGED
        else -> ChangeKind.MODIFIED
    }
}

data class NumstatEntry(val path: String, val added: Int, val deleted: Int, val binary: Boolean)

/**
 * Parses `git diff --numstat -z -M`.
 *
 * Records look like `<added> TAB <deleted> TAB <path> NUL`; for renames and copies the path is
 * empty and followed by `<old> NUL <new> NUL`. Binary files report `-` for both counts.
 */
object NumstatParser {
    fun parse(output: String): List<NumstatEntry> {
        val tokens = output.split('\u0000')
        val result = ArrayList<NumstatEntry>()
        var i = 0
        while (i < tokens.size) {
            val parts = tokens[i++].split('\t', limit = 3)
            if (parts.size < 3) continue
            val path = if (parts[2].isEmpty()) {
                if (i + 1 >= tokens.size) break
                i++ // old path
                tokens[i++]
            } else {
                parts[2]
            }
            val binary = parts[0] == "-" || parts[1] == "-"
            result += NumstatEntry(path, parts[0].toIntOrNull() ?: 0, parts[1].toIntOrNull() ?: 0, binary)
        }
        return result
    }
}
