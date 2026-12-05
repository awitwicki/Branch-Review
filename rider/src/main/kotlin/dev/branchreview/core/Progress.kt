package dev.branchreview.core

data class Progress(
    val reviewedFiles: Int,
    val totalFiles: Int,
    val reviewedLines: Int,
    val totalLines: Int,
) {
    /** Rounded down, so 100 is shown only when everything is reviewed. */
    val percent: Int
        get() = if (totalLines == 0) 0 else (reviewedLines.toLong() * 100 / totalLines).toInt()
}

object ProgressCalculator {
    fun calculate(files: List<ChangedFile>, marks: Set<Mark>): Progress {
        val reviewed = files.filter { it.isReviewed(marks) }
        return Progress(
            reviewedFiles = reviewed.size,
            totalFiles = files.size,
            reviewedLines = reviewed.sumOf { it.weight },
            totalLines = files.sumOf { it.weight },
        )
    }
}
