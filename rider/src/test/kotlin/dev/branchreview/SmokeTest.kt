package dev.branchreview

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.ResourceBundle

class SmokeTest {
    @Test
    fun bundleHasToolWindowText() {
        val text = ResourceBundle.getBundle("messages.BranchReviewBundle").getString("toolwindow.empty")
        assertTrue(text.isNotBlank())
    }
}
