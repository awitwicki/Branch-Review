package dev.branchreview.ide

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsException
import com.intellij.openapi.vfs.VirtualFile
import dev.branchreview.core.git.GitException
import dev.branchreview.core.git.GitRunner
import git4idea.commands.GitBinaryHandler
import git4idea.commands.GitCommand

/**
 * Runs read-only git commands through the IDE's Git integration (configured executable, WSL, etc.).
 *
 * The binary handler is used because the diff commands produce NUL-separated output that must
 * reach the parsers byte for byte.
 */
class IdeGitRunner(private val project: Project, private val root: VirtualFile) : GitRunner {
    override fun run(args: List<String>): String {
        val command = COMMANDS[args.first()] ?: throw GitException("Unsupported git command: ${args.first()}")
        val handler = GitBinaryHandler(project, root, command)
        handler.setSilent(true)
        handler.addParameters(args.drop(1))
        try {
            return handler.run().toString(Charsets.UTF_8)
        } catch (e: VcsException) {
            throw GitException(e.message)
        }
    }

    private companion object {
        val COMMANDS: Map<String, GitCommand> = mapOf(
            "diff" to GitCommand.DIFF,
            "merge-base" to GitCommand.MERGE_BASE,
            "rev-parse" to GitCommand.REV_PARSE,
            "for-each-ref" to GitCommand.FOR_EACH_REF,
        )
    }
}
