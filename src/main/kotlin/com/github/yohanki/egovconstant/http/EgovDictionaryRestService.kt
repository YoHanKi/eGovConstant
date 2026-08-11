package com.github.yohanki.egovconstant.http

import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.json.jsonEscape
import com.github.yohanki.egovconstant.naming.NameCompliance
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.ide.plugins.PluginManager
import com.intellij.openapi.util.io.BufferExposingByteArrayOutputStream
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.QueryStringDecoder
import org.jetbrains.ide.HttpRequestHandler.OriginCheckResult
import org.jetbrains.ide.RestService

/**
 * Exposes the dictionary over the IDE's built-in web server, so tooling outside the IDE can use it.
 *
 * This is what makes the dictionary reachable from an AI coding agent: the agent asks for the standard
 * name for a Korean concept and gets the abbreviation plus all four spellings, instead of inventing an
 * identifier. `tools/mcp/egovconstant-mcp.mjs` wraps these endpoints as an MCP server; the endpoints are
 * plain HTTP, so anything else -- a shell script, a code generator, a CI check -- can call them too.
 *
 * Endpoints, served under the built-in server's default port 63342:
 *
 *   GET /api/egovconstant/status
 *   GET /api/egovconstant/search?q=<text>&type=TERM|WORD|DOMAIN&limit=<n>
 *   GET /api/egovconstant/convert?abbr=<abbreviation>
 *
 * Read-only by design: nothing here can modify the dictionary or touch the user's project.
 */
class EgovDictionaryRestService : RestService() {

    override fun getServiceName(): String = SERVICE_NAME

    override fun isMethodSupported(method: HttpMethod): Boolean = method === HttpMethod.GET

    /**
     * The platform default is 30 a minute, which this endpoint's actual workload exhausts immediately.
     *
     * An agent naming the fields of one entity looks up one concept per field, so a fifteen-field DTO
     * spends half the allowance in a single edit and the rest of the minute receiving 429s -- with no
     * `Retry-After`, and a body the platform renders as HTML, so the agent could not tell a rate limit
     * from a crash and generally retried straight into it. Nothing here writes or costs much: it is a
     * lookup against an in-memory index.
     */
    override fun getMaxRequestsPerMinute(): Int = MAX_REQUESTS_PER_MINUTE

    override fun execute(
        urlDecoder: QueryStringDecoder,
        request: FullHttpRequest,
        context: ChannelHandlerContext,
    ): String? {
        val body = when (val path = urlDecoder.path().substringAfter("/$SERVICE_NAME", "").trim('/')) {
            "", "status" -> status()
            "search" -> search(urlDecoder)
            "convert" -> convert(urlDecoder)
            // Returning a String here would make the platform send its HTML error page, which an agent
            // receives as `<!doctype html>...` and cannot act on. Every response this service produces is
            // JSON, including the failures.
            else -> error("UNKNOWN_ENDPOINT", "No endpoint '$path'. Available: status, search, convert.")
        }

        val out = BufferExposingByteArrayOutputStream()
        out.write(body.toByteArray(Charsets.UTF_8))
        send(out, request, context)
        return null
    }

    /**
     * The one shape every failure takes.
     *
     * `ok` is present on success too, so a caller can branch on one field rather than guessing from which
     * keys happen to be there. [code] is for the caller to match on, [message] for a human reading a log.
     */
    private fun error(code: String, message: String): String =
        """{"ok":false,"error":{"code":"${jsonEscape(code)}","message":"${jsonEscape(message)}"}}"""

    /**
     * Requests carrying no `Origin` are allowed; browser requests keep the platform's confirmation flow.
     *
     * Command-line and MCP clients send no `Origin` header, whereas a browser always does. Allowing only
     * the former means a web page cannot quietly query the IDE behind the user's back, while local tooling
     * works without a confirmation dialog on every call.
     */
    override fun isOriginAllowed(request: HttpRequest): OriginCheckResult {
        val origin = request.headers().get("Origin")
        return if (origin.isNullOrEmpty()) OriginCheckResult.ALLOW else super.isOriginAllowed(request)
    }

    private fun status(): String {
        val service = DictionaryService.getInstance()
        // Blocking is correct here: this runs on a server thread, not the EDT, and a caller asking for the
        // dictionary wants an answer rather than "not ready yet".
        val index = service.indexBlocking()
        return buildString {
            append('{')
            append("\"ok\":true,")
            append("\"ready\":true,")
            append("\"entries\":").append(index.size).append(',')
            append("\"customEntries\":").append(service.userEntryCount()).append(',')
            // Lets the MCP server report a version mismatch precisely instead of assuming the plugin on
            // the other end is the one it was shipped alongside.
            append("\"pluginVersion\":\"").append(jsonEscape(pluginVersion())).append('"')
            append('}')
        }
    }

    private fun search(urlDecoder: QueryStringDecoder): String {
        val params = urlDecoder.parameters()

        // An empty query used to return twenty entries in key order, every one scoring zero, presented
        // exactly like real results. There is no sensible answer to "search for nothing"; saying so beats
        // inventing a list the caller will treat as the top matches.
        val query = params["q"]?.firstOrNull()?.trim().orEmpty()
        if (query.isEmpty()) {
            return error("MISSING_QUERY", "Parameter 'q' is required and must not be blank.")
        }

        val rawType = params["type"]?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        // An unrecognized value used to resolve to null, which is also "no filter", so `type=TERMS` was
        // silently answered with words and domains as though the filter had been honoured.
        val type = if (rawType == null) null else {
            EntryType.entries.firstOrNull { it.name.equals(rawType, ignoreCase = true) }
                ?: return error(
                    "BAD_TYPE",
                    "Unknown type '$rawType'. Expected one of: " +
                        EntryType.entries.joinToString(", ") { it.name } + ".",
                )
        }

        val limit = params["limit"]?.firstOrNull()?.toIntOrNull()?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT

        val index = DictionaryService.getInstance().indexBlocking()
        val hits = index.search(DictionaryIndex.Query(text = query, type = type), limit)

        return buildString {
            append("{\"ok\":true,")
            append("\"query\":\"").append(jsonEscape(query)).append("\",")
            append("\"count\":").append(hits.size).append(',')
            // `count == limit` is ambiguous on its own -- the caller cannot tell a complete answer from a
            // truncated one, and quietly missing the entry it wanted is the expensive outcome.
            append("\"truncated\":").append(hits.size >= limit).append(',')
            append("\"results\":[")
            hits.forEachIndexed { i, hit ->
                if (i > 0) append(',')
                appendEntry(hit.entry, hit.score)
            }
            append("]}")
        }
    }

    /**
     * Converts an abbreviation to all four spellings, and says whether it is actually standard.
     *
     * The conversion itself is pure string work, which is what made this endpoint dangerous. An agent
     * could pass a name it had just invented, get back four well-formed spellings, and reasonably conclude
     * it had checked the name against the standard -- the exact mistake this plugin exists to prevent.
     *
     * Which is what the first fix for that got wrong. It looked every subtoken up with
     * [DictionaryIndex.isKnownWord], and that accepts English *names* as well as abbreviations, because
     * it exists to keep the spell checker quiet. So `USER_NAME` came back `"standard": true` -- it is
     * not; the standard word 명 is spelled `NM`. [NameCompliance] asks the question this endpoint
     * actually has, and can now answer with the standard spelling rather than only a refusal.
     */
    private fun convert(urlDecoder: QueryStringDecoder): String {
        val abbr = urlDecoder.parameters()["abbr"]?.firstOrNull()?.trim().orEmpty()
        if (abbr.isEmpty()) {
            return error("MISSING_ABBR", "Parameter 'abbr' is required and must not be blank.")
        }

        val index = DictionaryService.getInstance().indexBlocking()
        val result = NameCompliance.check(index, abbr) ?: return error(
            "NOT_AN_IDENTIFIER",
            "'$abbr' cannot become an identifier: it must be Latin letters and digits. " +
                "Search for the Korean term with /search instead.",
        )
        val variants = result.variants

        return buildString {
            append("{\"ok\":true,")
            append("\"input\":\"").append(jsonEscape(abbr)).append("\",")
            append("\"camel\":\"").append(jsonEscape(variants.camel)).append("\",")
            append("\"pascal\":\"").append(jsonEscape(variants.pascal)).append("\",")
            append("\"snake\":\"").append(jsonEscape(variants.snake)).append("\",")
            append("\"constant\":\"").append(jsonEscape(variants.constant)).append("\",")
            append("\"standard\":").append(result.isStandard)

            if (result.replacements.isNotEmpty()) {
                // Named as words rather than as "unknown": these are recognized concepts written the
                // long way, and saying so is what lets a caller fix the name instead of abandoning it.
                append(",\"spelledOutWords\":[")
                result.replacements.forEachIndexed { i, replacement ->
                    if (i > 0) append(',')
                    append("{\"word\":\"").append(jsonEscape(replacement.word)).append("\",")
                    // Not "standard": that key is a boolean one level up, and a caller reading two
                    // fields of the same name with different types will eventually read the wrong one.
                    append("\"abbreviation\":\"").append(jsonEscape(replacement.abbreviation)).append("\"}")
                }
                append(']')
            }

            result.suggestion?.let { standard ->
                append(",\"standardSpelling\":{")
                append("\"camel\":\"").append(jsonEscape(standard.camel)).append("\",")
                append("\"pascal\":\"").append(jsonEscape(standard.pascal)).append("\",")
                append("\"snake\":\"").append(jsonEscape(standard.snake)).append("\",")
                append("\"constant\":\"").append(jsonEscape(standard.constant)).append('"')
                append('}')
            }

            if (result.unknown.isNotEmpty()) {
                append(",\"unknownTokens\":[")
                result.unknown.forEachIndexed { i, token ->
                    if (i > 0) append(',')
                    append('"').append(jsonEscape(token)).append('"')
                }
                append(']')
            }

            if (!result.isStandard) {
                append(",\"warning\":\"")
                append(
                    if (result.suggestion != null) {
                        "Not standard as written. Use standardSpelling, which replaces each spelled-out " +
                            "word with the standard abbreviation."
                    } else {
                        "Not a standard abbreviation. Search the Korean concept with /search rather " +
                            "than using this name."
                    }
                )
                append('"')
            }
            append('}')
        }
    }

    /**
     * Asked by class rather than by id: `PluginManagerCore.getPlugin` is marked
     * [org.jetbrains.annotations.ApiStatus.Internal], and looking the descriptor up from a class this
     * plugin owns needs no hard-coded id to drift out of sync with the descriptor.
     */
    private fun pluginVersion(): String =
        PluginManager.getPluginByClass(javaClass)?.version ?: "unknown"

    private fun StringBuilder.appendEntry(entry: StdEntry, score: Int) {
        val variants = NameSuggestions.variantsFor(entry)
        append('{')
        append("\"type\":\"").append(entry.type.name).append("\",")
        append("\"koName\":\"").append(jsonEscape(entry.koName)).append("\",")
        entry.enAbbr?.let { append("\"enAbbr\":\"").append(jsonEscape(it)).append("\",") }
        entry.enName?.let { append("\"enName\":\"").append(jsonEscape(it)).append("\",") }
        entry.description?.let { append("\"description\":\"").append(jsonEscape(it)).append("\",") }
        entry.descriptionEn?.let { append("\"descriptionEn\":\"").append(jsonEscape(it)).append("\",") }
        entry.domainName?.let { append("\"domain\":\"").append(jsonEscape(it)).append("\",") }
        entry.dataType?.let { append("\"dataType\":\"").append(jsonEscape(it)).append("\",") }
        entry.dataLength?.let { append("\"dataLength\":\"").append(jsonEscape(it)).append("\",") }
        if (entry.synonyms.isNotEmpty()) {
            append("\"synonyms\":[")
            entry.synonyms.forEachIndexed { i, synonym ->
                if (i > 0) append(',')
                append('"').append(jsonEscape(synonym)).append('"')
            }
            append("],")
        }
        entry.dataScale?.let { append("\"dataScale\":\"").append(jsonEscape(it)).append("\",") }
        entry.unit?.let { append("\"unit\":\"").append(jsonEscape(it)).append("\",") }
        if (variants != null) {
            append("\"camel\":\"").append(jsonEscape(variants.camel)).append("\",")
            append("\"pascal\":\"").append(jsonEscape(variants.pascal)).append("\",")
            append("\"snake\":\"").append(jsonEscape(variants.snake)).append("\",")
            append("\"constant\":\"").append(jsonEscape(variants.constant)).append("\",")
        } else {
            // Stated rather than left to inference. A caller that just sees the spellings missing has to
            // guess why, and the guess that costs something is building a name out of the Korean instead.
            append("\"insertable\":false,")
            append("\"reason\":\"A domain describes a column type and has no identifier of its own. ")
            append("Use dataType/dataLength here, and /search for the term that carries the name.\",")
        }
        append("\"score\":").append(score)
        append('}')
    }

    private companion object {
        private const val SERVICE_NAME = "egovconstant"
        private const val DEFAULT_LIMIT = 20
        private const val MAX_LIMIT = 200

        /**
         * Generous because the requests are cheap and the caller is usually a loop over an entity's
         * fields. High enough not to be reached in normal work, low enough to stay a runaway guard.
         */
        private const val MAX_REQUESTS_PER_MINUTE = 600
    }
}
