package com.github.yohanki.egovconstant.index

import com.github.yohanki.egovconstant.completion.CompletionSearchStrategy
import com.github.yohanki.egovconstant.data.BundledDictionary
import com.github.yohanki.egovconstant.naming.NameStyle
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the cost of the paths that run while the user types.
 *
 * Completion runs on every keystroke, so a regression here is felt immediately. The pre-2.0 index made
 * this measurable in the worst way: a trie miss fell back to scanning all 7,200 entries with an unbounded
 * edit-distance computation, which cost roughly 10ms per keystroke, and the trie itself allocated a map
 * and a set per node for tens of megabytes per open project.
 *
 * Thresholds are deliberately loose - they are there to catch an order-of-magnitude regression on a CI
 * runner, not to assert a specific machine's speed. The measured numbers are printed either way.
 */
class DictionaryIndexPerformanceTest {

    private val entries by lazy { BundledDictionary.load() }

    private fun median(values: List<Long>): Long = values.sorted()[values.size / 2]

    private fun timeNanos(repeats: Int, block: () -> Unit): List<Long> =
        (0 until repeats).map {
            val start = System.nanoTime()
            block()
            System.nanoTime() - start
        }

    @Test
    fun `index builds in reasonable time`() {
        // Warm up so the measurement is not dominated by class loading.
        DictionaryIndex(entries)

        val samples = timeNanos(3) { DictionaryIndex(entries) }
        val ms = median(samples) / 1_000_000
        println("[perf] index build over ${entries.size} entries: ${ms}ms")
        assertTrue("index build took ${ms}ms", ms < 5_000)
    }

    /**
     * The queries a user actually produces while typing, including the ones that used to be worst.
     *
     * `zzzz` is the miss that previously returned the entire dictionary, and `usernn` is the near-miss
     * that triggers edit distance.
     */
    @Test
    fun `typical searches stay fast`() {
        val index = DictionaryIndex(entries)
        val queries = listOf(
            "u", "us", "use", "user", "userN", "userNm",
            "n", "nm", "ymd", "cd",
            "사", "사용", "사용자", "사용자명",
            "ㅅㅇㅈ",
            "zzzz", "usernn", "hsN",
        )

        var worstQuery = ""
        var worstMs = 0L
        for (query in queries) {
            timeNanos(2) { index.search(DictionaryIndex.Query(query), 40) }
            val ms = median(timeNanos(5) { index.search(DictionaryIndex.Query(query), 40) }) / 1_000_000
            println("[perf] search '$query': ${ms}ms")
            if (ms > worstMs) {
                worstMs = ms
                worstQuery = query
            }
        }
        println("[perf] worst query '$worstQuery': ${worstMs}ms")
        assertTrue("'$worstQuery' took ${worstMs}ms", worstMs < 250)
    }

    /**
     * Typing a whole identifier, measured as the sum of every intermediate keystroke.
     *
     * This is the number that matters: it is what the user pays to type one name. Completion runs the
     * two-pass strategy, so it is measured through that rather than through the index alone.
     */
    @Test
    fun `typing an identifier costs little in total`() {
        val index = DictionaryIndex(entries)
        val typed = "userAccountNm"
        val prefixes = (1..typed.length).map { typed.take(it) }

        // Warm up.
        prefixes.forEach { CompletionSearchStrategy.suggest(index, it, NameStyle.CAMEL, 20) }

        val start = System.nanoTime()
        prefixes.forEach { CompletionSearchStrategy.suggest(index, it, NameStyle.CAMEL, 20) }
        val totalMs = (System.nanoTime() - start) / 1_000_000

        println("[perf] typing '$typed' (${prefixes.size} keystrokes) via completion: ${totalMs}ms total")
        assertTrue("typing '$typed' cost ${totalMs}ms", totalMs < 1_500)
    }

    /**
     * A rough memory figure for one index.
     *
     * Application-level now, so this is paid once per IDE rather than once per open project.
     */
    @Test
    fun `index memory stays modest`() {
        val runtime = Runtime.getRuntime()

        fun used(): Long {
            repeat(4) { System.gc(); Thread.sleep(50) }
            return runtime.totalMemory() - runtime.freeMemory()
        }

        val before = used()
        val index = DictionaryIndex(entries)
        val after = used()
        val mb = (after - before) / (1024.0 * 1024.0)

        println("[perf] index retained: %.1fMB for %d entries".format(mb, index.size))
        // Very loose: GC timing makes this noisy, and it exists to catch a return to tens of megabytes.
        assertTrue("index appears to retain %.1fMB".format(mb), mb < 120)
    }
}
