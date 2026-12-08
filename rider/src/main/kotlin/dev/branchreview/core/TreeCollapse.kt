package dev.branchreview.core

/**
 * The folders of a files tree the user keeps collapsed, after looking at the tree once more.
 *
 * [expanded] and [collapsed] are the folders the tree shows now. A folder it does not show - it is
 * inside a collapsed one, or all its files are hidden - keeps the state from [previous].
 */
fun <K> rememberCollapsed(previous: Set<K>, expanded: Collection<K>, collapsed: Collection<K>): Set<K> =
    previous - expanded.toSet() + collapsed
