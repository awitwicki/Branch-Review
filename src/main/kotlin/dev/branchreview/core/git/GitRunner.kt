package dev.branchreview.core.git

open class GitException(message: String) : Exception(message)

class BranchNotFoundException(val branch: String) : GitException("Branch '$branch' does not exist")

class NoMergeBaseException(val source: String, val target: String) :
    GitException("Branches '$source' and '$target' have no common ancestor")

/** Runs one git command in a fixed repository and returns its standard output, untrimmed. */
fun interface GitRunner {
    @Throws(GitException::class)
    fun run(args: List<String>): String
}
