package com.scell.moonlight.audio

import java.util.Collections
import java.util.Random

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

/**
 * Play order, round-based Fisher-Yates shuffle, and repeat modes.
 * Ported directly from Moonlight Android (PlayQueue.kt).
 */
class PlayQueue(private val random: Random = Random()) {

    private var original: List<String> = emptyList()
    private val played = LinkedHashSet<String>()
    private var pending: List<String>? = null

    var order: List<String> = emptyList()
        private set
    var index: Int = -1
        private set
    var shuffle: Boolean = false
        private set
    var repeat: RepeatMode = RepeatMode.OFF
        private set

    val current: String? get() = order.getOrNull(index)

    val displayOrder: List<String> get() = if (shuffle && original.isNotEmpty()) original else order

    fun buildFrom(ids: List<String>, currentId: String? = null) {
        original = ids.toList()
        pending = null
        if (shuffle) {
            shuffleInto(original, currentId)
        } else {
            order = original
            index = if (ids.isEmpty()) -1 else (currentId?.let { ids.indexOf(it) }?.takeIf { it >= 0 } ?: 0)
        }
    }

    fun setShuffle(enabled: Boolean, currentId: String?) {
        shuffle = enabled
        pending = null
        if (enabled) {
            shuffleInto(original, currentId)
        } else {
            if (currentId != null && currentId !in original) original = listOf(currentId) + original
            order = original
            index = when {
                order.isEmpty() -> -1
                currentId != null -> order.indexOf(currentId)
                else -> 0
            }
        }
    }

    fun startNewShuffle(ids: List<String>, before: String?): String? {
        if (ids.isEmpty()) return null
        shuffle = true
        played.clear()
        buildFrom(ids, null)
        if (order.size > 1 && order[0] == before) {
            val k = 1 + random.nextInt(order.size - 1)
            val m = order.toMutableList()
            Collections.swap(m, 0, k)
            order = m
        }
        index = 0
        return current
    }

    fun move(from: Int, to: Int): Boolean {
        if (from == to || from !in order.indices || to !in order.indices) return false
        val m = order.toMutableList()
        m.add(to, m.removeAt(from))
        index = when {
            index == from -> to
            from < index && to >= index -> index - 1
            from > index && to <= index -> index + 1
            else -> index
        }
        order = m
        if (!shuffle) original = m
        pending = null
        return true
    }

    fun cycleRepeat(): RepeatMode {
        repeat = when (repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        return repeat
    }

    fun setRepeat(mode: RepeatMode) {
        repeat = mode
    }

    data class Snapshot(
        val original: List<String>,
        val order: List<String>,
        val played: List<String>,
        val shuffle: Boolean,
        val repeat: RepeatMode,
    )

    fun snapshot() = Snapshot(original, order, played.toList(), shuffle, repeat)

    fun restore(s: Snapshot, valid: Set<String>, currentId: String?) {
        original = s.original.filter { it in valid }
        order = s.order.filter { it in valid }
        played.clear()
        played.addAll(s.played.filter { it in valid })
        shuffle = s.shuffle
        repeat = s.repeat
        pending = null
        index = if (order.isEmpty()) -1 else (currentId?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 0)
    }

    fun noteStarted(id: String) {
        if (shuffle) played.add(id)
    }

    fun advance(ignoreRepeatOne: Boolean = false): String? {
        if (repeat == RepeatMode.ONE && !ignoreRepeatOne) return current
        val next = index + 1
        if (next < order.size) {
            index = next
        } else if ((repeat == RepeatMode.ALL || repeat == RepeatMode.ONE) && order.isNotEmpty()) {
            if (pendingRound() != null) adoptPending() else index = 0
        } else {
            return null
        }
        return current
    }

    fun peekNext(): String? {
        if (repeat == RepeatMode.ONE) return null
        order.getOrNull(index + 1)?.let { return it }
        if (repeat != RepeatMode.ALL || order.isEmpty()) return null
        return pendingRound()?.firstOrNull() ?: order.first()
    }

    fun previous(): String? {
        if (index > 0) {
            index -= 1
        } else if (repeat == RepeatMode.ALL && order.isNotEmpty()) {
            index = order.size - 1
        }
        return current
    }

    fun jumpTo(id: String): String? {
        val p = pending
        if (p != null && index == order.size - 1 && id == p.firstOrNull()) {
            adoptPending()
            return current
        }
        val idx = order.indexOf(id)
        if (idx != -1) {
            if (shuffle && index >= 0 && idx > index + 1) {
                val m = order.toMutableList()
                m.removeAt(idx)
                m.add(index + 1, id)
                order = m
                index += 1
            } else {
                index = idx
            }
        }
        return current
    }

    fun seekIndex(i: Int): String? {
        if (i in order.indices) index = i
        return current
    }

    fun addNext(id: String): Boolean {
        if (current == id) return false
        val m = order.toMutableList()
        val old = m.indexOf(id)
        if (old != -1) {
            m.removeAt(old)
            if (old < index) index--
        }
        m.add((index + 1).coerceIn(0, m.size), id)
        order = m
        if (!original.contains(id)) original = original + id
        return true
    }

    fun remove(id: String): Boolean {
        val i = order.indexOf(id)
        if (i == -1 || i == index) return false
        val m = order.toMutableList()
        m.removeAt(i)
        if (i < index) index--
        order = m
        original = original - id
        return true
    }

    fun setOrder(newIds: List<String>): Boolean {
        if (newIds.size != order.size || newIds.sorted() != order.sorted()) return false
        val cur = current
        order = newIds.toList()
        index = if (cur != null) order.indexOf(cur) else index
        return true
    }

    private fun shuffled(list: List<String>): List<String> =
        list.toMutableList().also { Collections.shuffle(it, random) }

    private fun newRound(ids: List<String>, lastId: String?): List<String> {
        val round = shuffled(ids).toMutableList()
        if (round.size > 1 && round[0] == lastId) {
            Collections.swap(round, 0, 1 + random.nextInt(round.size - 1))
        }
        return round
    }

    private fun shuffleInto(ids: List<String>, currentId: String?) {
        val inSelection = ids.toHashSet()
        val done = LinkedHashSet<String>()
        played.filterTo(done) { it in inSelection }
        val cur = currentId?.takeIf { it in inSelection }
        if (cur != null) done.add(cur)
        var rest = ids.filter { it !in done }
        var head = done.toList()
        if (rest.isEmpty() && ids.isNotEmpty() && cur == null) {
            val last = head.lastOrNull()
            head = emptyList()
            rest = newRound(ids, last)
        } else {
            rest = shuffled(rest)
        }
        played.clear()
        played.addAll(head)
        order = head + rest
        index = when {
            order.isEmpty() -> -1
            cur != null -> head.indexOf(cur)
            else -> minOf(head.size, order.size - 1)
        }
        pending = null
    }

    private fun pendingRound(): List<String>? {
        if (!shuffle || order.isEmpty()) return null
        return pending ?: newRound(order, order.last()).also { pending = it }
    }

    private fun adoptPending() {
        order = pending ?: return
        index = 0
        pending = null
        played.clear()
    }
}
