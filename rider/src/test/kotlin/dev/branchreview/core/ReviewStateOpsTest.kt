package dev.branchreview.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReviewStateOpsTest {
    @Test
    fun `withReview adds review and remembers target`() {
        val state = ReviewState().withReview("feature/x", "release/1.2")
        assertEquals(listOf(Review("feature/x", "release/1.2")), state.reviews)
        assertEquals("release/1.2", state.lastTarget)
    }

    @Test
    fun `withReview twice does not duplicate and keeps marks`() {
        val mark = Mark("a", "b1")
        val state = ReviewState()
            .withReview("f", "t")
            .withMarks("f", "t", add = listOf(mark), remove = emptyList())
            .withReview("f", "t")
        assertEquals(listOf(Review("f", "t", setOf(mark))), state.reviews)
    }

    @Test
    fun `same source with another target is a separate review`() {
        val state = ReviewState().withReview("f", "t1").withReview("f", "t2")
        assertEquals(2, state.reviews.size)
        assertEquals("t2", state.lastTarget)
    }

    @Test
    fun `withMarks adds and removes only the given marks`() {
        val state = ReviewState(reviews = listOf(Review("f", "t", setOf(Mark("a", "b1"), Mark("a", "b2")))))
            .withMarks("f", "t", add = listOf(Mark("c", "b3")), remove = listOf(Mark("a", "b2")))
        assertEquals(setOf(Mark("a", "b1"), Mark("c", "b3")), state.find("f", "t")!!.marks)
    }

    @Test
    fun `withMarks on unknown review is a no-op`() {
        val state = ReviewState().withReview("f", "t")
        assertEquals(state, state.withMarks("other", "t", add = listOf(Mark("a", "b")), remove = emptyList()))
    }

    @Test
    fun `withoutReview keeps lastTarget`() {
        val state = ReviewState().withReview("f", "t").withoutReview("f", "t")
        assertNull(state.find("f", "t"))
        assertEquals("t", state.lastTarget)
    }

    @Test
    fun `pruned drops reviews whose source branch is gone and keeps those whose target is gone`() {
        val state = ReviewState().withReview("alive", "gone-target").withReview("gone", "main")
        val pruned = state.pruned(setOf("alive", "main"))
        assertEquals(listOf(Review("alive", "gone-target")), pruned.reviews)
    }

    @Test
    fun `pruned with empty branch set changes nothing`() {
        val state = ReviewState().withReview("f", "t")
        assertEquals(state, state.pruned(emptySet()))
    }
}
