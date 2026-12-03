package dev.branchreview.core.storage

import com.google.gson.JsonParser
import dev.branchreview.core.Mark
import dev.branchreview.core.Review
import dev.branchreview.core.ReviewState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ReviewStateJsonTest {
    private val blob1 = "1".repeat(40)
    private val blob2 = "2".repeat(40)

    private val sample = ReviewState(
        lastTarget = "release/1.2",
        reviews = listOf(
            Review("feature/x", "release/1.2", setOf(Mark("src/A.cs", blob1), Mark("dir with space/ü \"q\".txt", blob2))),
            Review("bugfix/y", "release/1.1"),
        ),
    )

    @Test
    fun `round trip`() {
        assertEquals(sample, ReviewStateJson.decode(ReviewStateJson.encode(sample)))
    }

    @Test
    fun `encode output has version 1 and marks as objects`() {
        val root = JsonParser.parseString(ReviewStateJson.encode(sample)).asJsonObject
        assertEquals(1, root["version"].asInt)
        assertEquals("release/1.2", root["lastTarget"].asString)
        val review = root["reviews"].asJsonArray[0].asJsonObject
        assertEquals("feature/x", review["source"].asString)
        assertEquals("release/1.2", review["target"].asString)
        val mark = review["marks"].asJsonArray.map { it.asJsonObject }.first { it["path"].asString == "src/A.cs" }
        assertEquals(blob1, mark["blob"].asString)
    }

    @Test
    fun `encode is deterministic regardless of mark insertion order`() {
        val one = ReviewState(reviews = listOf(Review("f", "t", linkedSetOf(Mark("b", blob1), Mark("a", blob2), Mark("a", blob1)))))
        val two = ReviewState(reviews = listOf(Review("f", "t", linkedSetOf(Mark("a", blob1), Mark("a", blob2), Mark("b", blob1)))))
        assertEquals(ReviewStateJson.encode(one), ReviewStateJson.encode(two))
    }

    @Test
    fun `decode ignores unknown fields`() {
        val json = """
            {"version":1,"future":true,"lastTarget":"t","reviews":[
              {"source":"f","target":"t","note":"x","marks":[{"path":"a","blob":"$blob1","hunks":[]}]}
            ]}
        """.trimIndent()
        assertEquals(
            ReviewState("t", listOf(Review("f", "t", setOf(Mark("a", blob1))))),
            ReviewStateJson.decode(json),
        )
    }

    @Test
    fun `decode rejects a newer version`() {
        assertThrows(IllegalArgumentException::class.java) {
            ReviewStateJson.decode("""{"version":2,"reviews":[]}""")
        }
    }

    @Test
    fun `decode rejects garbage`() {
        assertThrows(IllegalArgumentException::class.java) { ReviewStateJson.decode("{not json") }
        assertThrows(IllegalArgumentException::class.java) { ReviewStateJson.decode("[]") }
        assertThrows(IllegalArgumentException::class.java) { ReviewStateJson.decode("") }
        assertThrows(IllegalArgumentException::class.java) {
            ReviewStateJson.decode("""{"version":1,"reviews":[{"source":"f"}]}""")
        }
    }

    @Test
    fun `null lastTarget round trips`() {
        val state = ReviewState(lastTarget = null, reviews = listOf(Review("f", "t")))
        assertEquals(state, ReviewStateJson.decode(ReviewStateJson.encode(state)))
    }
}
