// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/**
 * Android numbers equal names in XML preorder, including groups inside collapsed ancestors.
 * Desktop stores children before their parent. Use the archive's existing row map in both directions.
 */
internal class RevpGroupNames(rows: List<RasterLayer>, hostByRow: IntArray) {
    private data class Group(val host: Int, val name: String, val numbered: String)

    private val groups = buildList {
        val seen = mutableMapOf<String, Int>()
        for ((row, layer) in rows.withIndex()) {
            if (!layer.node.group) continue
            val name = layer.name
            val ordinal = seen[name] ?: 0
            seen[name] = ordinal + 1
            add(Group(hostByRow[row], name, "$name@$ordinal"))
        }
    }

    /** PaintViewModelSession matches both aliases literally. A bare name selects every occurrence. */
    fun decode(keys: Set<String>): Set<Int> = buildSet {
        for (group in groups) {
            if (group.name in keys || group.numbered in keys) add(group.host)
        }
    }

    fun recognizes(keys: Set<String>): Boolean {
        val unknown = keys.toMutableSet()
        for (group in groups) {
            unknown.remove(group.name)
            unknown.remove(group.numbered)
        }
        return unknown.isEmpty()
    }

    fun encode(collapsed: Set<Int>): List<String> {
        val expandedAliases = buildSet {
            for (group in groups) {
                if (group.host in collapsed) continue
                add(group.name)
                add(group.numbered)
            }
        }
        val counts = groups.groupingBy { it.name }.eachCount()
        return buildSet<String> {
            for (group in groups) {
                if (group.host !in collapsed) continue
                // Prefer @0 for a repeated name. A literal "Ink@1" can also match the second
                // "Ink". If neither alias is safe, leave this group open to protect the other one.
                when {
                    counts[group.name] == 1 && group.name !in expandedAliases -> add(group.name)
                    group.numbered !in expandedAliases -> add(group.numbered)
                    group.name !in expandedAliases -> add(group.name)
                }
            }
        }.toList()
    }
}
