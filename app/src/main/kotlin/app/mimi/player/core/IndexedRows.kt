package app.mimi.player.core

import java.util.RandomAccess

/**
 * Immutable rows with a shared id index. Updating one row copies a single 32-way path. Iterating,
 * rendering an indexed item or comparing snapshot identities does not copy the list.
 */
internal class IndexedRows<T>
private constructor(
    private val root: Node,
    private val shift: Int,
    private val positions: Map<String, Int>,
    override val size: Int,
) : AbstractList<T>(), RandomAccess {
    private class Node(val slots: Array<Any?> = arrayOfNulls(32))

    @Suppress("UNCHECKED_CAST")
    override fun get(index: Int): T {
        if (index !in 0 until size) throw IndexOutOfBoundsException(index.toString())
        var node = root
        var level = shift
        while (level > 0) {
            node = node.slots[(index ushr level) and 31] as Node
            level -= 5
        }
        return node.slots[index and 31] as T
    }

    fun row(id: String): T? = positions[id]?.let(::get)

    fun position(id: String): Int = positions[id] ?: -1

    /**
     * Null means membership/order changed. Identical subtrees are skipped even across conflated
     * updates.
     */
    @Suppress("UNCHECKED_CAST")
    fun changesFrom(old: IndexedRows<T>): List<T>? {
        if (positions !== old.positions) return null
        if (root === old.root) return emptyList()
        val changed = ArrayList<T>()
        fun visit(current: Node, previous: Node, level: Int) {
            if (current === previous) return
            for (i in current.slots.indices) {
                val value = current.slots[i] ?: break
                if (value === previous.slots[i]) continue
                if (level == 0) changed.add(value as T)
                else visit(value as Node, previous.slots[i] as Node, level - 5)
            }
        }
        visit(root, old.root, shift)
        return changed
    }

    fun replace(id: String, value: T): IndexedRows<T> {
        val index = positions[id] ?: return this
        if (get(index) === value) return this
        fun changed(node: Node, level: Int): Node {
            val slots = node.slots.copyOf()
            val slot = (index ushr level) and 31
            slots[slot] = if (level == 0) value else changed(slots[slot] as Node, level - 5)
            return Node(slots)
        }
        return IndexedRows(changed(root, shift), shift, positions, size)
    }

    companion object {
        fun <T> from(rows: List<T>, id: (T) -> String): IndexedRows<T> {
            if (rows is IndexedRows<T>) return rows
            val positions = HashMap<String, Int>(rows.size * 4 / 3 + 1)
            var nodes = ArrayList<Node>((rows.size + 31) / 32)
            rows.forEachIndexed { index, row ->
                if (index and 31 == 0) nodes.add(Node())
                nodes.last().slots[index and 31] = row
                positions.putIfAbsent(id(row), index)
            }
            var shift = 0
            while (nodes.size > 1) {
                val parents = ArrayList<Node>((nodes.size + 31) / 32)
                nodes.forEachIndexed { i, node ->
                    if (i and 31 == 0) parents.add(Node())
                    parents.last().slots[i and 31] = node
                }
                nodes = parents
                shift += 5
            }
            return IndexedRows(nodes.firstOrNull() ?: Node(), shift, positions, rows.size)
        }
    }
}
