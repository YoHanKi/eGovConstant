package com.github.yohanki.egovconstant.http

import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.json.jsonEscape
import com.github.yohanki.egovconstant.naming.NameGenerator
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.openapi.util.io.BufferExposingByteArrayOutputStream
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.QueryStringDecoder
import org.jetbrains.ide.HttpRequestHandler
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

    override fun execute(
        urlDecoder: QueryStringDecoder,
        request: FullHttpRequest,
        context: ChannelHandlerContext,
    ): String? {
        val path = urlDecoder.path().substringAfter("/$SERVICE_NAME", "").trim('/')
        val body = when (path) {
            "", "status" -> status()
            "search" -> search(urlDecoder)
            "convert" -> convert(urlDecoder)
            else -> return "Unknown endpoint '$path'. Try status, search or convert."
        }

        val out = BufferExposingByteArrayOutputStream()
        out.write(body.toByteArray(Charsets.UTF_8))
        RestService.send(out, request, context)
        return null
    }

    /**
     * Requests carrying no `Origin` are allowed; browser requests keep the platform's confirmation flow.
     *
     * Command-line and MCP clients send no `Origin` header, whereas a browser always does. Allowing only
     * the former means a web page cannot quietly query the IDE behind the user's back, while local tooling
     * works without a confirmation dialog on every call.
     */
    override fun isOriginAllowed(request: HttpRequest): HttpRequestHandler.OriginCheckResult {
        val origin = request.headers().get("Origin")
        return if (origin.isNullOrEmpty()) {
            HttpRequestHandler.OriginCheckResult.ALLOW
        } else {
            super.isOriginAllowed(request)
        }
    }

    private fun status(): String {
        val service = DictionaryService.getInstance()
        // Blocking is correct here: this runs on a server thread, not the EDT, and a caller asking for the
        // dictionary wants an answer rather than "not ready yet".
        val index = service.indexBlocking()
        return buildString {
            append('{')
            append("\"ready\":true,")
            append("\"entries\":").append(index.size).append(',')
            append("\"customEntries\":").append(service.userEntryCount())
            append('}')
        }
    }

    private fun search(urlDecoder: QueryStringDecoder): String {
        val params = urlDecoder.parameters()
        val query = params["q"]?.firstOrNull().orEmpty()
        val type = params["type"]?.firstOrNull()
            ?.let { raw -> EntryType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
        val limit = params["limit"]?.firstOrNull()?.toIntOrNull()?.coerceIn(1, MAX_LIMIT) ?: DEFAULT_LIMIT

        val index = DictionaryService.getInstance().indexBlocking()
        val hits = index.search(DictionaryIndex.Query(text = query, type = type), limit)

        return buildString {
            append("{\"query\":\"").append(jsonEscape(query)).append("\",")
            append("\"count\":").append(hits.size).append(',')
            append("\"results\":[")
            hits.forEachIndexed { i, hit ->
                if (i > 0) append(',')
                appendEntry(hit.entry, hit.score)
            }
            append("]}")
        }
    }

    /** Converts an abbreviation to all four spellings without needing it to be in the dictionary. */
    private fun convert(urlDecoder: QueryStringDecoder): String {
        val abbr = urlDecoder.parameters()["abbr"]?.firstOrNull().orEmpty()
        val variants = NameGenerator.from(abbr)
            ?: return "{\"input\":\"${jsonEscape(abbr)}\",\"error\":\"no Latin letters to build an identifier from\"}"
        return buildString {
            append("{\"input\":\"").append(jsonEscape(abbr)).append("\",")
            append("\"camel\":\"").append(jsonEscape(variants.camel)).append("\",")
            append("\"pascal\":\"").append(jsonEscape(variants.pascal)).append("\",")
            append("\"snake\":\"").append(jsonEscape(variants.snake)).append("\",")
            append("\"constant\":\"").append(jsonEscape(variants.constant)).append("\"}")
        }
    }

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
        if (variants != null) {
            append("\"camel\":\"").append(jsonEscape(variants.camel)).append("\",")
            append("\"pascal\":\"").append(jsonEscape(variants.pascal)).append("\",")
            append("\"snake\":\"").append(jsonEscape(variants.snake)).append("\",")
            append("\"constant\":\"").append(jsonEscape(variants.constant)).append("\",")
        }
        append("\"score\":").append(score)
        append('}')
    }

    private companion object {
        private const val SERVICE_NAME = "egovconstant"
        private const val DEFAULT_LIMIT = 20
        private const val MAX_LIMIT = 200
    }
}
