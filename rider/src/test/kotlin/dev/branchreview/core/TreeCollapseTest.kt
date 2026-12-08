package dev.branchreview.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TreeCollapseTest {
    @Test
    fun `a folder the user collapsed is remembered`() {
        val remembered = rememberCollapsed(emptySet(), expanded = listOf("src"), collapsed = listOf("docs"))

        assertEquals(setOf("docs"), remembered)
    }

    @Test
    fun `a folder the user expanded again is forgotten`() {
        val remembered = rememberCollapsed(setOf("docs", "src"), expanded = listOf("docs"), collapsed = listOf("src"))

        assertEquals(setOf("src"), remembered)
    }

    @Test
    fun `a folder the tree does not show now keeps its state`() {
        val remembered = rememberCollapsed(setOf("hidden"), expanded = listOf("src"), collapsed = emptyList())

        assertEquals(setOf("hidden"), remembered)
    }
}
