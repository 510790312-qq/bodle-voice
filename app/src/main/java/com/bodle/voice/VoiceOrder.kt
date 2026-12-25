package com.bodle.voice

/**
 * Stable voice ordering: pinned first, newest first within each
 * group (voices are appended in creation order, so reverse index
 * = creation descending).
 *
 * Selection must NOT reorder: 1.1.18 put the selected voice
 * first in the dubbing rows and sorted the rest newest-first,
 * so the selected voice and every newer voice after it jumped
 * to the top together ("被选的音色和后面的所有音色都一起
 * 置顶"). The order now depends only on pin state and creation
 * order; selecting a voice changes nothing here.
 */
object VoiceOrder {
    fun orderedIndices(names: List<String>, pinned: Set<String>): List<Int> =
        names.indices.sortedWith(
            compareByDescending<Int> { names[it] in pinned }
                .thenByDescending { it })

    /** Same order restricted to a subset (e.g. favourites). */
    fun orderedSubset(
        names: List<String>, pinned: Set<String>, subset: List<Int>,
    ): List<Int> {
        val keep = subset.toSet()
        return orderedIndices(names, pinned).filter { it in keep }
    }
}
