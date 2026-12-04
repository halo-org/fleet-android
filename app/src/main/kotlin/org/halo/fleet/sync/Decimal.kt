package org.halo.fleet.sync

/**
 * Compares non-negative decimal strings as numbers, such as IDs, cursors,
 * revisions and versions, which can exceed 64 bits.
 *
 * Fleet writes them without leading zeros, so after skipping any zeros the
 * longer string is the larger number and strings of equal length compare
 * digit by digit. Nothing is allocated. An empty string counts as zero, as it
 * does for JavaScript's `BigInt`.
 */
fun compareDecimal(a: String, b: String): Int = compareDecimal(a, 0, a.length, b, 0, b.length)

/** Compares the decimal in [a] from [aStart] until [aEnd] with the one in [b] from [bStart] until [bEnd]. */
fun compareDecimal(a: String, aStart: Int, aEnd: Int, b: String, bStart: Int, bEnd: Int): Int {
    var i = aStart
    while (i < aEnd && a[i] == '0') i++
    var j = bStart
    while (j < bEnd && b[j] == '0') j++
    val length = aEnd - i
    if (length != bEnd - j) return if (length < bEnd - j) -1 else 1
    for (k in 0 until length) {
        val difference = a[i + k] - b[j + k]
        if (difference != 0) return if (difference < 0) -1 else 1
    }
    return 0
}

/** Orders decimal strings by [compareDecimal]. */
val DecimalOrder: Comparator<String> = Comparator(::compareDecimal)

/** The smallest of the decimal strings, such as the revision a subscription resumes after. */
fun minimumDecimal(values: Iterable<String>): String = values.reduce { a, b -> if (compareDecimal(a, b) <= 0) a else b }
