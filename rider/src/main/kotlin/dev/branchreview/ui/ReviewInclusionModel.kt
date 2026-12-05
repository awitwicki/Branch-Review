package dev.branchreview.ui

import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.InclusionListener
import com.intellij.openapi.vcs.changes.InclusionModel
import com.intellij.util.EventDispatcher
import com.intellij.util.ui.ThreeStateCheckBox
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Checkbox state of the review tree, driven by the stored marks instead of an in-memory set.
 *
 * The tree asks this model whether a change is ticked and tells it when the user ticks something.
 * Only explicit user toggles ([addInclusion] / [removeInclusion]) are forwarded; the bulk
 * operations the platform may call on its own are ignored, so nothing is ever marked automatically.
 */
class ReviewInclusionModel(
    private val onToggle: (changes: Collection<Change>, marked: Boolean) -> Unit,
) : InclusionModel {
    private val dispatcher = EventDispatcher.create(InclusionListener::class.java)
    private var reviewed: Set<Any> = emptySet()
    private var known: Set<Any> = emptySet()

    /** [committed] are the changes that can be ticked, [reviewedChanges] the ones ticked now (both by identity). */
    fun reset(committed: Collection<Change>, reviewedChanges: Collection<Change>) {
        known = identitySet(committed)
        reviewed = identitySet(reviewedChanges)
        dispatcher.multicaster.inclusionChanged()
    }

    override fun getInclusion(): Set<Any> = reviewed

    override fun getInclusionState(item: Any): ThreeStateCheckBox.State =
        if (item in reviewed) ThreeStateCheckBox.State.SELECTED else ThreeStateCheckBox.State.NOT_SELECTED

    override fun isInclusionEmpty(): Boolean = reviewed.isEmpty()

    override fun addInclusion(items: Collection<Any>) = toggle(items, true)

    override fun removeInclusion(items: Collection<Any>) = toggle(items, false)

    override fun setInclusion(items: Collection<Any>) = Unit

    override fun retainInclusion(items: Collection<Any>) = Unit

    override fun clearInclusion() = Unit

    override fun addInclusionListener(listener: InclusionListener) = dispatcher.addListener(listener)

    override fun removeInclusionListener(listener: InclusionListener) = dispatcher.removeListener(listener)

    private fun toggle(items: Collection<Any>, marked: Boolean) {
        val changes = items.filter { it in known }.filterIsInstance<Change>()
        if (changes.isNotEmpty()) onToggle(changes, marked)
    }

    private fun identitySet(items: Collection<Any>): Set<Any> =
        Collections.newSetFromMap(IdentityHashMap<Any, Boolean>()).apply { addAll(items) }
}
