package org.halo.fleet.sync

import java.util.NavigableMap
import java.util.TreeMap

/**
 * Records keyed by ID, each kept with the revision it was read at. A null
 * value is a tombstone: the record was deleted at that revision.
 *
 * A snapshot sets the [floor] to its revision, and any later write at or
 * below the floor is ignored, so a replayed update cannot bring back a record
 * the snapshot no longer has. A write older than a record's own revision is
 * ignored too.
 *
 * Records keep insertion order, or are sorted when given an [order].
 * Not thread-safe.
 */
class VersionedMap<V : Any>(order: Comparator<String>? = null) {

    class Record<out V>(val value: V?, val revision: String)

    private val sorted: TreeMap<String, Record<V>>? = order?.let(::TreeMap)
    private val records: MutableMap<String, Record<V>> = sorted ?: LinkedHashMap()

    var floor: String? = null
        private set

    /** Stores [value], or a tombstone for null. Returns whether it was stored. */
    fun set(id: String, value: V?, revision: String): Boolean {
        val floor = floor
        if (floor != null && compareDecimal(revision, floor) <= 0) return false
        val prior = records[id]
        if (prior != null && compareDecimal(revision, prior.revision) < 0) return false
        records[id] = Record(value, revision)
        return true
    }

    fun snapshot(values: Iterable<V>, revision: String, key: (V) -> String) {
        for (value in values) set(key(value), value, revision)
        floor = revision
    }

    /**
     * Merges a read of every record at [revision], which leaves no floor:
     * records it leaves out are deleted then, unless written since. Returns
     * whether any record's value changed.
     */
    fun page(values: Iterable<V>, revision: String, key: (V) -> String): Boolean {
        val listed = values.associateBy(key)
        var changed = false
        for ((id, record) in records.entries.toList()) {
            if (id !in listed && set(id, null, revision) && record.value != null) changed = true
        }
        for ((id, value) in listed) changed = set(id, value, revision) || changed
        return changed
    }

    /** Merge a complete read even if the stream has already advanced past it. */
    fun replace(values: Iterable<V>, revision: String, key: (V) -> String): Boolean {
        if (floor?.let { compareDecimal(revision, it) <= 0 } == true) return false
        val changed = page(values, revision, key)
        floor = revision
        return changed
    }

    operator fun get(id: String): V? = records[id]?.value

    /** Forgets a record entirely, tombstone included. */
    fun remove(id: String) {
        records.remove(id)
    }

    /** Live values, in key order or insertion order. */
    fun values(): List<V> = records.values.mapNotNull { it.value }

    /** Records with a key after [id], in order. Only for a sorted map. */
    fun after(id: String): Collection<Record<V>> = sorted().tailMap(id, false).values

    /** Records from the last key backward. Only for a sorted map. */
    fun descending(): Collection<Record<V>> = sorted().descendingMap().values

    private fun sorted(): NavigableMap<String, Record<V>> = checkNotNull(sorted) { "The map is not sorted" }
}
