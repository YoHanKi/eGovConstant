package com.github.yohanki.egovconstant.json

/**
 * Minimal, self-contained JSON reader.
 *
 * The plugin used to rely on Gson, which is not a declared dependency -- it only happened to be
 * present on the IDE classpath (`lib/util-8.jar`). That is not a plugin-facing API, so the plugin
 * would break if JetBrains ever removes or shades it. This parser keeps dictionary loading and user
 * import free of third-party libraries, and lets us produce import errors worth showing to a user
 * instead of leaking a library's internal message.
 *
 * Kept deliberately to pure-ASCII source: control characters are referenced by code point rather
 * than as literals, so the file survives any charset the build happens to run under.
 */
sealed interface JsonValue {
    data object Null : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data class Num(val value: Double) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue
}

/**
 * Thrown for malformed input. [offset] is a 0-based index into the parsed text.
 *
 * Open so a caller can distinguish a specific failure it has better words for -- see
 * [com.github.yohanki.egovconstant.data.NotAnArrayException] -- while every handler that only cares
 * that parsing failed keeps catching this one type.
 */
open class JsonParseException(message: String, val offset: Int) : Exception(message)

fun JsonValue.asArrayOrNull(): JsonValue.Arr? = this as? JsonValue.Arr

/**
 * Reads a string field, treating blanks and the literal `"-"` as absent.
 *
 * `"-"` is the "not applicable" placeholder used throughout the bundled government dataset (6,379
 * synonym entries and 3,209 allowed-value entries carry it). Treating it as a real value makes the
 * UI render "Synonyms: -" and pollutes the search index, so it is filtered here at the edge.
 */
fun JsonValue.Obj.string(name: String): String? {
    val raw = when (val v = fields[name]) {
        is JsonValue.Str -> v.value
        is JsonValue.Num -> formatNumber(v.value)
        is JsonValue.Bool -> v.value.toString()
        else -> null
    } ?: return null
    val trimmed = raw.trim()
    return if (trimmed.isEmpty() || trimmed == "-") null else trimmed
}

fun JsonValue.Obj.stringList(name: String): List<String> {
    val arr = fields[name] as? JsonValue.Arr ?: return emptyList()
    return arr.items.mapNotNull { item ->
        (item as? JsonValue.Str)?.value?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
    }
}

fun JsonValue.Obj.int(name: String): Int? = (fields[name] as? JsonValue.Num)?.value?.toInt()

fun JsonValue.Obj.long(name: String): Long? = (fields[name] as? JsonValue.Num)?.value?.toLong()

/** Renders whole doubles without a trailing `.0`, so the dataset's `10.0` reads back as `10`. */
private fun formatNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

private fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

object JsonReader {

    fun parse(text: String): JsonValue {
        val p = Parser(text)
        p.skipWhitespace()
        val value = p.readValue(0)
        p.skipWhitespace()
        if (!p.atEnd()) p.fail("Unexpected trailing content")
        return value
    }

    private const val MAX_DEPTH = 64

    private const val CODE_TAB = 0x09
    private const val CODE_LF = 0x0A
    private const val CODE_CR = 0x0D
    private const val CODE_FORM_FEED = 0x0C
    private const val CODE_BACKSPACE = 0x08
    private const val CODE_SPACE = 0x20

    /** A byte-order mark, which pasted or downloaded JSON frequently carries. */
    private const val CODE_BOM = 0xFEFF

    private class Parser(private val text: String) {
        private var i = 0

        fun atEnd(): Boolean = i >= text.length

        fun fail(message: String): Nothing = throw JsonParseException(message, i)

        fun skipWhitespace() {
            while (i < text.length && isSkippable(text[i])) i++
        }

        private fun isSkippable(c: Char): Boolean = when (c.code) {
            CODE_SPACE, CODE_TAB, CODE_LF, CODE_CR, CODE_FORM_FEED, CODE_BOM -> true
            else -> false
        }

        fun readValue(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) fail("Nesting is too deep")
            if (atEnd()) fail("Unexpected end of input")
            return when (val c = text[i]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> JsonValue.Str(readString())
                't' -> readKeyword("true", JsonValue.Bool(true))
                'f' -> readKeyword("false", JsonValue.Bool(false))
                'n' -> readKeyword("null", JsonValue.Null)
                else ->
                    if (c == '-' || c in '0'..'9') readNumber()
                    else fail("Unexpected character '$c'")
            }
        }

        private fun readKeyword(keyword: String, value: JsonValue): JsonValue {
            if (!text.startsWith(keyword, i)) fail("Expected '$keyword'")
            i += keyword.length
            return value
        }

        private fun readObject(depth: Int): JsonValue.Obj {
            i++ // consume '{'
            val fields = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[i] == '}') {
                i++
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[i] != '"') fail("Expected a field name in double quotes")
                val key = readString()
                skipWhitespace()
                if (atEnd() || text[i] != ':') fail("Expected ':' after field name \"$key\"")
                i++
                skipWhitespace()
                fields[key] = readValue(depth + 1)
                skipWhitespace()
                if (atEnd()) fail("Unexpected end of input inside an object")
                when (text[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return JsonValue.Obj(fields)
                    }
                    else -> fail("Expected ',' or '}' but found '${text[i]}'")
                }
            }
        }

        private fun readArray(depth: Int): JsonValue.Arr {
            i++ // consume '['
            val items = ArrayList<JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[i] == ']') {
                i++
                return JsonValue.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items += readValue(depth + 1)
                skipWhitespace()
                if (atEnd()) fail("Unexpected end of input inside an array")
                when (text[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return JsonValue.Arr(items)
                    }
                    else -> fail("Expected ',' or ']' but found '${text[i]}'")
                }
            }
        }

        private fun readString(): String {
            i++ // consume the opening quote
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail("Unterminated string")
                when (val c = text[i]) {
                    '"' -> {
                        i++
                        return sb.toString()
                    }
                    '\\' -> {
                        i++
                        if (atEnd()) fail("Unterminated escape sequence")
                        when (val esc = text[i]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append(CODE_BACKSPACE.toChar())
                            'f' -> sb.append(CODE_FORM_FEED.toChar())
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 >= text.length) fail("Truncated \\u escape")
                                val hex = text.substring(i + 1, i + 5)
                                // Checked digit by digit rather than with `toIntOrNull(16)`, which also
                                // accepts a leading sign: `\u+41` parsed as 65 and silently produced a
                                // character the document did not contain. JSON allows four hex digits.
                                if (!hex.all(::isHexDigit)) fail("Invalid \\u escape '$hex'")
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> fail("Invalid escape '\\$esc'")
                        }
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
        }

        private fun readNumber(): JsonValue.Num {
            val start = i
            if (!atEnd() && text[i] == '-') i++
            while (!atEnd() && text[i] in '0'..'9') i++
            if (!atEnd() && text[i] == '.') {
                i++
                while (!atEnd() && text[i] in '0'..'9') i++
            }
            if (!atEnd() && (text[i] == 'e' || text[i] == 'E')) {
                i++
                if (!atEnd() && (text[i] == '+' || text[i] == '-')) i++
                while (!atEnd() && text[i] in '0'..'9') i++
            }
            val slice = text.substring(start, i)
            val value = slice.toDoubleOrNull() ?: run {
                i = start
                fail("Invalid number '$slice'")
            }
            return JsonValue.Num(value)
        }
    }
}

/** Escapes [value] for embedding in a JSON string literal. */
fun jsonEscape(value: String): String {
    val sb = StringBuilder(value.length + 8)
    for (c in value) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
    }
    return sb.toString()
}
