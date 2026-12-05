package dev.branchreview.core.storage

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.branchreview.core.Mark
import dev.branchreview.core.Review
import dev.branchreview.core.ReviewState

/**
 * On-disk format of [ReviewState].
 *
 * Marks are objects rather than tuples so that later versions can attach more data to a mark
 * (for example hashes of individual reviewed hunks). Unknown fields are ignored on read.
 */
object ReviewStateJson {
    const val VERSION = 1

    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    fun encode(state: ReviewState): String {
        val root = JsonObject()
        root.addProperty("version", VERSION)
        state.lastTarget?.let { root.addProperty("lastTarget", it) }
        val reviews = JsonArray()
        for (review in state.reviews) {
            val marks = JsonArray()
            for (mark in review.marks.sortedWith(compareBy({ it.path }, { it.blob }))) {
                marks.add(JsonObject().apply {
                    addProperty("path", mark.path)
                    addProperty("blob", mark.blob)
                })
            }
            reviews.add(JsonObject().apply {
                addProperty("source", review.source)
                addProperty("target", review.target)
                add("marks", marks)
            })
        }
        root.add("reviews", reviews)
        return gson.toJson(root) + "\n"
    }

    /** @throws IllegalArgumentException if the text is not a state this version can read. */
    fun decode(json: String): ReviewState {
        try {
            val root = JsonParser.parseString(json).asJsonObject
            val version = root["version"].asInt
            require(version in 1..VERSION) { "Unsupported version $version" }
            val reviews = (root["reviews"]?.asJsonArray ?: JsonArray()).map { element ->
                val review = element.asJsonObject
                val marks = (review["marks"]?.asJsonArray ?: JsonArray()).map { markElement ->
                    val mark = markElement.asJsonObject
                    Mark(mark.string("path"), mark.string("blob"))
                }
                Review(review.string("source"), review.string("target"), marks.toSet())
            }
            val lastTarget = root["lastTarget"]?.takeUnless(JsonElement::isJsonNull)?.asString
            return ReviewState(lastTarget, reviews)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: RuntimeException) {
            // Gson reports malformed or mistyped input with assorted unchecked exceptions.
            throw IllegalArgumentException("Malformed review state: ${e.message}", e)
        }
    }

    private fun JsonObject.string(name: String): String =
        requireNotNull(this[name]?.takeUnless(JsonElement::isJsonNull)) { "Missing '$name'" }.asString
}
