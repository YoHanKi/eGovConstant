package com.github.yohanki.egovconstant.index

import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Immutable search index over the dictionary.
 *
 * ## Why this replaced the previous implementation
 *
 * The old index was a character trie keyed on every token of every entry, including full description
 * sentences, and it had four defects that compounded:
 *
 *  - **Recall.** Only prefixes were retrievable, and `norm()` stripped underscores, so `USER_NM` was
 *    stored as the single blob `usernm`. Searching `nm` -- the single most common suffix in Korean
 *    government terminology -- reached 9 of the 972 entries that contain it. `ymd` reached 1 of 1,012.
 *  - **Ranking.** Candidates were truncated to the caller's result limit *before* being scored, so a
 *    request for the top 5 scored an arbitrary 5 in trie-walk order and called them the top 5.
 *  - **"No results" did not exist.** A per-type constant was added to every score unconditionally, so
 *    the `score > 0` filter never removed anything, and a trie miss fell back to scanning all 7,200
 *    entries. One typo returned the entire dictionary in file order.
 *  - **Cost.** Descriptions accounted for roughly two thirds of all trie nodes, and every node
 *    eagerly allocated a map and a set, for tens of megabytes per open project.
 *
 * ## Structure
 *
 * Retrieval and ranking are now separate concerns. Retrieval is recall-oriented and cheap; it unions
 * candidates from four indexes. Ranking then re-examines each candidate's own fields, so no index has
 * to record why it fired.
 *
 *  - `surfaceKeys`/`surfaceIds` -- a sorted array of every searchable surface (Korean name, English
 *    abbreviation and name, synonyms, each underscore-delimited subtoken, and the abbreviation's
 *    initials). Prefix lookup is a binary search for the range start. Replaces the trie.
 *  - `tokenPostings` -- exact subtoken lookup with document frequencies, which supplies both the
 *    `nm`/`ymd`/`cd` recall the trie lacked and the IDF used to damp very common suffixes.
 *  - `bigramPostings` -- Korean character bigrams, for substring matches like `번호` or `금액`.
 *  - `choseongKeys`/`choseongIds` -- leading-consonant surfaces, for initial-consonant search.
 */
class DictionaryIndex(entries: List<StdEntry>) {

    /**
     * A search request.
     *
     * [type], [domainGroup] and [domainCategory] are applied *before* scoring. They used to be
     * applied after the candidate set had already been truncated, which meant a filtered search could
     * report zero results while matches existed -- filtering by WORD for a query with 30 WORD matches
     * returned nothing.
     */
    data class Query(
        val text: String,
        val type: EntryType? = null,
        val domainGroup: String? = null,
        val domainCategory: String? = null,
    )

    /** A scored hit. [score] is relevance only; entry type no longer inflates it. */
    data class Ranked(val entry: StdEntry, val score: Int)

    val size: Int get() = docs.size

    // ---------------------------------------------------------------- documents

    /**
     * Per-entry precomputed forms.
     *
     * Held in a parallel array addressed by integer id. The previous index used the 21-field
     * [StdEntry] data class as a `HashMap` key, so every candidate lookup rehashed all 21 fields
     * (including two collections) -- thousands of deep hashes per keystroke.
     */
    private class Doc(
        val entry: StdEntry,
        val ko: String,
        val koChoseong: String,
        val abbr: String?,
        val abbrTokens: List<String>,
        val abbrInitials: String?,
        val en: String?,
        val enTokens: List<String>,
        val synonyms: List<String>,
        val description: String?,
    )

    private val docs: Array<Doc>

    private val surfaceKeys: Array<String>
    private val surfaceIds: IntArray

    private val choseongKeys: Array<String>
    private val choseongIds: IntArray

    private val tokenPostings: Map<String, IntArray>
    private val bigramPostings: Map<String, IntArray>

    /** Direct lookup for features that address entries by identity, such as favorites and recents. */
    private val byStableKey: Map<String, StdEntry>

    /** Subtokens of standard abbreviations, and nothing else. See [isStandardAbbreviation]. */
    private val abbreviationTokens: Set<String>

    /** Ordinary English word to the standard abbreviation for it. See [standardAbbreviationFor]. */
    private val preferredAbbreviation: Map<String, String>

    /** ln(N), used to normalize IDF into 0..1. */
    private val logCorpus: Double

    init {
        docs = Array(entries.size) { i -> buildDoc(entries[i]) }
        logCorpus = ln((entries.size + 1).toDouble())

        val surfaces = ArrayList<Pair<String, Int>>(entries.size * 6)
        val choseongs = ArrayList<Pair<String, Int>>(entries.size * 2)
        val tokens = HashMap<String, MutableList<Int>>(entries.size)
        val bigrams = HashMap<String, MutableList<Int>>(entries.size)

        docs.forEachIndexed { id, doc ->
            fun surface(value: String?) {
                if (!value.isNullOrEmpty()) surfaces += value to id
            }
            surface(doc.ko)
            surface(doc.abbr)
            surface(doc.en)
            doc.synonyms.forEach(::surface)
            doc.abbrTokens.forEach(::surface)
            doc.enTokens.forEach(::surface)
            surface(doc.abbrInitials)

            if (doc.koChoseong.isNotEmpty()) choseongs += doc.koChoseong to id
            doc.synonyms.forEach { syn ->
                val cho = Hangul.choseongOf(syn)
                if (cho.isNotEmpty() && cho != syn) choseongs += cho to id
            }

            (doc.abbrTokens.asSequence() + doc.enTokens.asSequence()).forEach { token ->
                tokens.getOrPut(token) { ArrayList(4) }.add(id)
            }

            // Korean bigrams give substring reach without storing a suffix structure.
            addBigrams(bigrams, doc.ko, id)
            doc.synonyms.forEach { addBigrams(bigrams, it, id) }
        }

        surfaces.sortBy { it.first }
        surfaceKeys = Array(surfaces.size) { surfaces[it].first }
        surfaceIds = IntArray(surfaces.size) { surfaces[it].second }

        choseongs.sortBy { it.first }
        choseongKeys = Array(choseongs.size) { choseongs[it].first }
        choseongIds = IntArray(choseongs.size) { choseongs[it].second }

        tokenPostings = tokens.mapValues { (_, ids) -> ids.distinct().toIntArray() }
        bigramPostings = bigrams.mapValues { (_, ids) -> ids.distinct().toIntArray() }
        byStableKey = docs.associateBy({ it.entry.stableKey }, { it.entry })

        abbreviationTokens = buildAbbreviationTokens()
        preferredAbbreviation = buildPreferredAbbreviations()
    }

    private fun buildAbbreviationTokens(): Set<String> {
        val out = HashSet<String>(docs.size)
        for (doc in docs) out += doc.abbrTokens
        return out
    }

    /**
     * Maps an ordinary English word to the standard abbreviation that replaces it.
     *
     * The standard composes a term out of standard *words*, and it is the word's English abbreviation
     * that becomes the column -- and, in eGovFrame code, the field -- name. So `USER_NAME` is not a
     * standard name even though both halves are English: the standard word 명 abbreviates to `NM`.
     * The dataset carries both spellings on every `WORD` row, and nothing read them together until now.
     *
     * Three exclusions keep this from making claims it cannot support:
     *
     *  - only `WORD` rows, which are the vocabulary; a `TERM` never carries an English name at all;
     *  - only one-token spellings on both sides. `일자` is `YMD` with the English name "YEAR Month Day",
     *    which is not a word anyone types into an identifier, and pretending otherwise would rewrite
     *    names that were never wrong;
     *  - only words that are not themselves standard abbreviations, and only where the answer is
     *    unambiguous. `유형` abbreviates to `TYPE`, so `type` is already standard and must not be
     *    "corrected"; where two standard words share an English name, there is no single right answer.
     */
    private fun buildPreferredAbbreviations(): Map<String, String> {
        val candidates = HashMap<String, MutableSet<String>>(docs.size / 4)
        for (doc in docs) {
            if (doc.entry.type != EntryType.WORD) continue
            val word = doc.enTokens.singleOrNull() ?: continue
            val abbreviation = doc.abbrTokens.singleOrNull() ?: continue
            if (word == abbreviation || word in abbreviationTokens) continue
            candidates.getOrPut(word) { HashSet(2) } += abbreviation
        }
        val out = HashMap<String, String>(candidates.size)
        for ((word, abbreviations) in candidates) {
            abbreviations.singleOrNull()?.let { out[word] = it }
        }
        return out
    }

    /**
     * True when [token] is a subtoken of some standard *abbreviation*.
     *
     * Distinct from [isKnownWord], which also accepts English names and is what the spell checker
     * wants: `name` is a word the dictionary knows, and underlining it as a typo would be absurd, but
     * it is not standard spelling for anything.
     */
    fun isStandardAbbreviation(token: String): Boolean = token.lowercase() in abbreviationTokens

    /** The standard abbreviation replacing an ordinary English word -- `name` to `nm` -- if there is one. */
    fun standardAbbreviationFor(word: String): String? = preferredAbbreviation[word.lowercase()]

    fun findByStableKey(key: String): StdEntry? = byStableKey[key]

    /**
     * True when [word] is a subtoken of some standard abbreviation or English name.
     *
     * Backs the spell-checker integration. The IDE splits an identifier into words before checking it, so
     * `userNm` is offered here as `user` and `nm` -- which is exactly the granularity [tokenPostings] is
     * keyed on, roughly 3,000 entries. A plain map lookup, safe to call from a highlighting pass.
     */
    fun isKnownWord(word: String): Boolean {
        if (word.length < MIN_SPELLCHECK_WORD) return false
        return tokenPostings.containsKey(word.lowercase())
    }

    /** Resolves [keys] to entries, preserving the order given and skipping ones no longer present. */
    fun resolveAll(keys: List<String>): List<StdEntry> = keys.mapNotNull(byStableKey::get)

    private fun buildDoc(e: StdEntry): Doc {
        val abbr = e.enAbbr?.let(::normalize)?.takeIf { it.isNotEmpty() }
        val en = e.enName?.let(::normalize)?.takeIf { it.isNotEmpty() }
        val abbrTokens = tokenize(e.enAbbr)
        return Doc(
            entry = e,
            ko = normalize(e.koName),
            koChoseong = Hangul.choseongOf(normalize(e.koName)),
            abbr = abbr,
            abbrTokens = abbrTokens,
            // USER_ACCOUNT_NM -> "uan", so a developer's habitual "uan" reaches it.
            abbrInitials = abbrTokens
                .takeIf { it.size >= 2 }
                ?.map { it.first() }
                ?.joinToString("")
                ?.takeIf { it.length >= 2 },
            en = en,
            enTokens = tokenize(e.enName),
            synonyms = e.synonyms.map(::normalize).filter { it.isNotEmpty() },
            description = e.description?.let(::normalize)?.takeIf { it.isNotEmpty() },
        )
    }

    private fun addBigrams(target: HashMap<String, MutableList<Int>>, text: String, id: Int) {
        if (text.length < 2) return
        for (i in 0 until text.length - 1) {
            val a = text[i]
            val b = text[i + 1]
            if (Hangul.isSyllable(a) && Hangul.isSyllable(b)) {
                target.getOrPut(text.substring(i, i + 2)) { ArrayList(4) }.add(id)
            }
        }
    }

    // ---------------------------------------------------------------- search

    /**
     * Ranks entries against [q], best first.
     *
     * @param limit maximum results. Applied only after every candidate has been scored and sorted --
     *   never to the candidate set itself.
     * @param checkCanceled invoked periodically so a stale keystroke's search can be abandoned. It is
     *   injected rather than calling `ProgressManager` directly so the index stays usable from plain
     *   unit tests.
     */
    fun search(
        q: Query,
        limit: Int = DEFAULT_LIMIT,
        checkCanceled: () -> Unit = {},
    ): List<Ranked> {
        if (limit <= 0) return emptyList()
        val ctx = QueryContext.of(q.text)

        val ids = if (ctx == null) allIds() else collectCandidates(ctx, checkCanceled)
        if (ids.isEmpty()) return emptyList()

        val scored = ArrayList<Ranked>(min(ids.size, 4096))
        for ((examined, id) in ids.withIndex()) {
            if (examined % CANCELLATION_STRIDE == 0) checkCanceled()
            val doc = docs[id]
            if (!matchesFilters(doc.entry, q)) continue
            if (ctx == null) {
                scored += Ranked(doc.entry, 0)
                continue
            }
            val score = score(doc, ctx)
            if (score > 0) scored += Ranked(doc.entry, score)
        }

        scored.sortWith(RANKING)
        return if (scored.size > limit) scored.subList(0, limit).toList() else scored
    }

    /** Filters are checked before scoring, not after truncation. */
    private fun matchesFilters(e: StdEntry, q: Query): Boolean =
        (q.type == null || e.type == q.type) &&
            (q.domainGroup == null || e.domainGroup == q.domainGroup) &&
            (q.domainCategory == null || e.domainCategory == q.domainCategory)

    private fun allIds(): IntArray = IntArray(docs.size) { it }

    /**
     * Unions candidates from every applicable index.
     *
     * There is deliberately no "scan everything" fallback. A query that matches nothing now yields
     * nothing, which is the behaviour the old `score > 0` filter was written to produce but never did.
     */
    private fun collectCandidates(ctx: QueryContext, checkCanceled: () -> Unit): IntArray {
        val hits = HashSet<Int>(256)

        if (ctx.isChoseong) {
            collectPrefix(choseongKeys, choseongIds, ctx.normalized, hits)
            return hits.toIntArray()
        }

        collectPrefix(surfaceKeys, surfaceIds, ctx.normalized, hits)
        checkCanceled()

        tokenPostings[ctx.normalized]?.forEach { hits += it }

        if (ctx.bigrams.isNotEmpty()) {
            collectByBigrams(ctx, hits)
            checkCanceled()
        }

        // Mid-token substrings and near-misses are rare enough not to justify their own index, so
        // they are recovered by one bounded pass over precomputed strings -- only when the indexes
        // came up short. This is a `contains` scan, not the per-entry edit-distance scan that used to
        // run on every keystroke.
        if (hits.size < SPARSE_CANDIDATE_THRESHOLD && ctx.normalized.length >= 2) {
            scanForResidualMatches(ctx, hits, checkCanceled)
        }

        return hits.toIntArray()
    }

    private fun collectByBigrams(ctx: QueryContext, hits: MutableSet<Int>) {
        // Intersect the rarest bigrams first; a candidate must contain all of them to contain the query.
        val postings = ctx.bigrams.mapNotNull { bigramPostings[it] }
        if (postings.size != ctx.bigrams.size) return // some bigram is absent: no entry can contain it
        val smallest = postings.minByOrNull { it.size } ?: return
        val others = postings.filter { it !== smallest }.map { it.toHashSet() }
        for (id in smallest) {
            if (others.all { id in it }) hits += id
        }
    }

    private fun scanForResidualMatches(
        ctx: QueryContext,
        hits: MutableSet<Int>,
        checkCanceled: () -> Unit,
    ) {
        val key = ctx.normalized
        for (id in docs.indices) {
            if (id % CANCELLATION_STRIDE == 0) checkCanceled()
            if (id in hits) continue
            val doc = docs[id]
            if (doc.ko.contains(key) ||
                doc.abbr?.contains(key) == true ||
                doc.en?.contains(key) == true ||
                doc.synonyms.any { it.contains(key) } ||
                doc.description?.contains(key) == true ||
                isSubsequence(key, doc.abbr) ||
                isCloseEnough(key, doc.ko) ||
                isCloseEnough(key, doc.abbr)
            ) {
                hits += id
            }
        }
    }

    // ---------------------------------------------------------------- scoring

    /**
     * Relevance for one candidate, scaled to an integer.
     *
     * Two properties matter here and neither held before:
     *
     *  - **Only evidence contributes.** Nothing is added unconditionally, so an entry with no match
     *    scores 0 and is dropped. Entry type now breaks ties in [RANKING] instead of being folded
     *    into the score, where it made every candidate look like a match.
     *  - **Length is normalized.** A one-syllable query used to score `사` and `사용자권한그룹관리번호`
     *    identically on a prefix match, producing hundreds of ties resolved by file order. Coverage
     *    now favours the entry the query nearly spans.
     */
    private fun score(doc: Doc, ctx: QueryContext): Int {
        if (ctx.isChoseong) return scoreChoseong(doc, ctx)

        val fields = DoubleArray(FIELD_COUNT)
        fields[F_KO] = fieldScore(ctx, doc.ko, W_KO)
        doc.abbr?.let { fields[F_ABBR] = fieldScore(ctx, it, W_ABBR) }
        doc.en?.let { fields[F_EN] = fieldScore(ctx, it, W_EN) }
        for (syn in doc.synonyms) {
            fields[F_SYNONYM] = maxOf(fields[F_SYNONYM], fieldScore(ctx, syn, W_SYNONYM))
        }
        doc.abbrInitials?.let { fields[F_INITIALS] = fieldScore(ctx, it, W_INITIALS) }

        fields[F_TOKEN] = tokenScore(ctx, doc)

        // A camel-case subsequence ("unm" for userNm) is how developers actually type, but it is weak
        // evidence, so it only participates when nothing stronger fired on the abbreviation.
        if (fields[F_ABBR] == 0.0 && isSubsequence(ctx.normalized, doc.abbr)) {
            fields[F_ABBR] = W_ABBR * K_SUBSEQUENCE * coverage(ctx.normalized, doc.abbr!!)
        }

        var best = 0.0
        var rest = 0.0
        for (value in fields) {
            if (value > best) {
                rest += best
                best = value
            } else {
                rest += value
            }
        }

        if (best == 0.0) {
            // Last resort: tolerate a typo. Restricted to short queries against short surfaces,
            // and -- unlike before -- applied to the abbreviation too, so `USER_NN` can still find
            // `USER_NM`. The old code only ever compared against the Korean name, which meant the
            // fuzzy branch was dead for every English query the completion path produces.
            val fuzzy = maxOf(fuzzyScore(ctx, doc.ko, W_KO), fuzzyScore(ctx, doc.abbr, W_ABBR))
            if (fuzzy == 0.0) {
                // Description matches alone are not worth surfacing as a result on their own; they
                // used to be, and a definition that merely began with the query outranked real hits.
                return 0
            }
            best = fuzzy
        }

        var relevance = best + SECONDARY_FIELD_FACTOR * rest
        if (doc.description?.contains(ctx.normalized) == true) relevance += DESCRIPTION_BONUS

        return (relevance * SCORE_SCALE).roundToInt()
    }

    private fun scoreChoseong(doc: Doc, ctx: QueryContext): Int {
        val key = ctx.normalized
        val relevance = when {
            doc.koChoseong == key -> W_KO * K_EXACT
            doc.koChoseong.startsWith(key) -> W_KO * K_PREFIX * coverage(key, doc.koChoseong)
            else -> {
                val synonym = doc.synonyms.asSequence()
                    .map { Hangul.choseongOf(it) }
                    .filter { it.startsWith(key) }
                    .maxOfOrNull { W_SYNONYM * K_PREFIX * coverage(key, it) }
                synonym ?: return 0
            }
        }
        return (relevance * SCORE_SCALE).roundToInt()
    }

    private fun fieldScore(ctx: QueryContext, field: String, weight: Double): Double {
        if (field.isEmpty()) return 0.0
        val key = ctx.normalized
        val kind = when {
            field == key -> K_EXACT
            field.startsWith(key) -> K_PREFIX
            field.contains(key) -> K_CONTAINS
            else -> return 0.0
        }
        return weight * kind * coverage(key, field)
    }

    /**
     * Best subtoken match, damped by inverse document frequency.
     *
     * Without IDF, the suffixes that dominate this vocabulary drown everything: `일자` appears in
     * 1,012 entries, `여부` in 614, `번호` in 613. Matching one of them is nearly no information, and
     * treating it as a strong signal is what produced 533-way score ties.
     */
    private fun tokenScore(ctx: QueryContext, doc: Doc): Double {
        var best = 0.0
        for (token in doc.abbrTokens.asSequence() + doc.enTokens.asSequence()) {
            val kind = when {
                token == ctx.normalized -> K_TOKEN_EXACT
                token.startsWith(ctx.normalized) -> K_TOKEN_PREFIX
                else -> continue
            }
            val df = tokenPostings[token]?.size ?: 1
            val idf = (ln((docs.size + 1).toDouble() / df) / logCorpus).coerceIn(0.0, 1.0)
            val value = W_ABBR * kind * (IDF_FLOOR + (1.0 - IDF_FLOOR) * idf)
            if (value > best) best = value
        }
        return best
    }

    private fun fuzzyScore(ctx: QueryContext, field: String?, weight: Double): Double {
        if (field.isNullOrEmpty()) return 0.0
        val similarity = similarity(ctx.normalized, field)
        if (similarity < FUZZY_MIN_SIMILARITY) return 0.0
        return weight * K_FUZZY * similarity
    }

    /** How much of [field] the query accounts for; keeps short, on-target entries ahead of long ones. */
    private fun coverage(key: String, field: String): Double {
        if (field.isEmpty()) return 0.0
        val ratio = min(1.0, key.length.toDouble() / field.length)
        return COVERAGE_FLOOR + (1.0 - COVERAGE_FLOOR) * ratio
    }

    // ---------------------------------------------------------------- helpers

    private class QueryContext(
        val normalized: String,
        val isChoseong: Boolean,
        val bigrams: List<String>,
    ) {
        companion object {
            fun of(raw: String): QueryContext? {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return null
                val choseongQuery = Hangul.isChoseongQuery(trimmed)
                val normalized = if (choseongQuery) trimmed else normalize(trimmed)
                if (normalized.isEmpty()) return null
                return QueryContext(
                    normalized = normalized,
                    isChoseong = choseongQuery,
                    bigrams = if (choseongQuery) emptyList() else koreanBigrams(normalized),
                )
            }

            private fun koreanBigrams(text: String): List<String> {
                if (text.length < 2) return emptyList()
                val out = ArrayList<String>(text.length)
                for (i in 0 until text.length - 1) {
                    if (Hangul.isSyllable(text[i]) && Hangul.isSyllable(text[i + 1])) {
                        out += text.substring(i, i + 2)
                    }
                }
                return out
            }
        }
    }

    private fun collectPrefix(
        keys: Array<String>,
        ids: IntArray,
        prefix: String,
        into: MutableSet<Int>,
    ) {
        var i = lowerBound(keys, prefix)
        while (i < keys.size && keys[i].startsWith(prefix)) {
            into += ids[i]
            i++
        }
    }

    private fun lowerBound(keys: Array<String>, prefix: String): Int {
        var lo = 0
        var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid] < prefix) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun isSubsequence(key: String, field: String?): Boolean {
        if (field.isNullOrEmpty() || key.isEmpty() || key.length > field.length) return false
        var k = 0
        for (c in field) {
            if (c == key[k] && ++k == key.length) return true
        }
        return false
    }

    private fun isCloseEnough(key: String, field: String?): Boolean {
        if (field.isNullOrEmpty()) return false
        return similarity(key, field) >= FUZZY_MIN_SIMILARITY
    }

    /**
     * Normalized edit similarity in 0..1.
     *
     * Length-filtered before any table is built, and the table itself is a single row. The previous
     * version ran an unbounded distance computation against every entry in the dictionary on a trie
     * miss, which is what made mistyping cost about 10ms per keystroke.
     */
    private fun similarity(a: String, b: String): Double {
        val longer = maxOf(a.length, b.length)
        if (longer == 0) return 1.0
        val budget = maxOf(1, longer / 4)
        if (kotlin.math.abs(a.length - b.length) > budget) return 0.0
        val distance = editDistance(a, b, budget)
        if (distance > budget) return 0.0
        return 1.0 - distance.toDouble() / longer
    }

    private fun editDistance(a: String, b: String, budget: Int): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            var rowBest = curr[0]
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                if (curr[j] < rowBest) rowBest = curr[j]
            }
            // Every remaining path can only grow, so bail as soon as the whole row exceeds the budget.
            if (rowBest > budget) return budget + 1
            val swap = prev
            prev = curr
            curr = swap
        }
        return prev[n]
    }

    companion object {
        const val DEFAULT_LIMIT = 200

        /** Ties are broken deterministically instead of by dictionary file order. */
        private val RANKING: Comparator<Ranked> = compareByDescending<Ranked> { it.score }
            .thenByDescending { typeWeight(it.entry.type) }
            // An entry that cannot produce an identifier (every DOMAIN row) is less actionable.
            .thenByDescending { if (it.entry.identifierBase() != null) 1 else 0 }
            .thenBy { it.entry.koName.length }
            .thenBy { it.entry.stableKey }

        private fun typeWeight(type: EntryType): Int = when (type) {
            EntryType.TERM -> 3
            EntryType.WORD -> 2
            EntryType.DOMAIN -> 1
        }

        private const val SCORE_SCALE = 10_000.0

        // Match kinds, strongest first.
        private const val K_EXACT = 1.00
        private const val K_PREFIX = 0.62
        private const val K_TOKEN_EXACT = 0.58
        private const val K_TOKEN_PREFIX = 0.45
        private const val K_CONTAINS = 0.30
        private const val K_SUBSEQUENCE = 0.22

        /**
         * Ranked above [K_SUBSEQUENCE] on purpose, and calibrated against live data.
         *
         * A near-exact string is much stronger evidence than a scattered subsequence: searching `user_nn`
         * should surface `USER_NM`, one character away, ahead of `USER_ENG_NM`, which only matches because
         * its letters happen to appear in order. At 0.18 it did not -- the typo scored 1,380 against the
         * subsequence match's 1,720. Multiplied by a similarity of at least [FUZZY_MIN_SIMILARITY], this
         * keeps genuine near-misses above subsequence hits without reaching prefix territory.
         */
        private const val K_FUZZY = 0.34

        // Field weights.
        private const val W_KO = 1.00
        private const val W_ABBR = 0.92
        private const val W_EN = 0.72
        private const val W_SYNONYM = 0.68
        private const val W_INITIALS = 0.55

        private const val F_KO = 0
        private const val F_ABBR = 1
        private const val F_EN = 2
        private const val F_SYNONYM = 3
        private const val F_INITIALS = 4
        private const val F_TOKEN = 5
        private const val FIELD_COUNT = 6

        /** Additional fields corroborate a match but must not let three weak hits beat one exact hit. */
        private const val SECONDARY_FIELD_FACTOR = 0.15
        private const val DESCRIPTION_BONUS = 0.02
        private const val COVERAGE_FLOOR = 0.55
        private const val IDF_FLOOR = 0.35
        private const val FUZZY_MIN_SIMILARITY = 0.75

        private const val SPARSE_CANDIDATE_THRESHOLD = 24
        private const val CANCELLATION_STRIDE = 512

        /**
         * Below this length a token is not treated as a real word for spell-checking.
         *
         * The abbreviation vocabulary contains single letters, and accepting those would suppress genuine
         * typos across the whole project for no benefit.
         */
        private const val MIN_SPELLCHECK_WORD = 2

        /**
         * A character [normalize] drops.
         *
         * Public so the result renderer can highlight the matched span the same way the index matched
         * it, rather than re-deciding what counts as a separator and disagreeing.
         */
        fun isSeparator(c: Char): Boolean = when (c) {
            ' ', '_', '-', '.', '/' -> true
            else -> false
        }

        /** Lowercases and drops separators so `USER_ID`, `user id` and `userid` unify. */
        fun normalize(s: String): String {
            val sb = StringBuilder(s.length)
            for (c in s) {
                if (!isSeparator(c)) sb.append(c.lowercaseChar())
            }
            return sb.toString()
        }

        /**
         * Splits an identifier into lowercase subtokens on separators and camel-case boundaries.
         *
         * This is the piece the trie was missing. `USER_NM` yields `user` and `nm`, which is what
         * makes the suffix vocabulary of Korean administrative terminology searchable at all.
         */
        fun tokenize(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            val out = ArrayList<String>(4)
            val sb = StringBuilder()

            fun flush() {
                if (sb.isNotEmpty()) {
                    out += sb.toString().lowercase()
                    sb.clear()
                }
            }

            for ((i, c) in raw.withIndex()) {
                when {
                    !c.isLetterOrDigit() -> flush()
                    c.isUpperCase() && i > 0 && raw[i - 1].isLowerCase() -> {
                        flush()
                        sb.append(c)
                    }
                    else -> sb.append(c)
                }
            }
            flush()
            return out.filter { it.isNotEmpty() }.distinct()
        }
    }
}
