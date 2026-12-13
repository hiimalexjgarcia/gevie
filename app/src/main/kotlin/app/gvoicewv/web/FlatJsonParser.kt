package app.gvoicewv.web

/**
 * Pure-Kotlin strict parser for flat JSON objects sent over JS bridges.
 *
 * Avoids `org.json.JSONObject` so unit tests run directly on the JVM without Robolectric.
 * Returns string, boolean, integer (`Long`), and `null` values; floats and balanced nested
 * objects/arrays are validated and mapped to `null`.
 */
internal object FlatJsonParser {

    private val INVALID_VALUE = Any()

    fun parseObject(input: String): Map<String, Any?>? {
        val reader = JsonReader(input)
        reader.skipWhitespace()
        if (!reader.consume('{')) return null

        val result = LinkedHashMap<String, Any?>()
        reader.skipWhitespace()
        if (reader.consume('}')) {
            reader.skipWhitespace()
            return if (reader.isAtEnd()) result else null
        }

        while (true) {
            reader.skipWhitespace()
            val key = reader.readString() ?: return null
            reader.skipWhitespace()
            if (!reader.consume(':')) return null
            reader.skipWhitespace()
            val value = reader.readValue()
            if (value === INVALID_VALUE) return null
            result[key] = value
            reader.skipWhitespace()
            when {
                reader.consume(',') -> continue
                reader.consume('}') -> break
                else -> return null
            }
        }

        reader.skipWhitespace()
        return if (reader.isAtEnd()) result else null
    }

    private class JsonReader(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) {
                pos++
            }
        }

        fun consume(expected: Char): Boolean {
            if (pos < src.length && src[pos] == expected) {
                pos++
                return true
            }
            return false
        }

        fun readString(): String? {
            if (!consume('"')) return null
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) return null
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) return null
                        sb.append(ch)
                    }
                }
            }
            return null
        }

        fun readValue(): Any? {
            if (pos >= src.length) return INVALID_VALUE
            return when (src[pos]) {
                '"' -> readString() ?: INVALID_VALUE
                't' -> if (src.startsWith("true", pos)) {
                    pos += 4
                    true
                } else {
                    INVALID_VALUE
                }
                'f' -> if (src.startsWith("false", pos)) {
                    pos += 5
                    false
                } else {
                    INVALID_VALUE
                }
                'n' -> if (src.startsWith("null", pos)) {
                    pos += 4
                    null
                } else {
                    INVALID_VALUE
                }
                '{', '[' -> if (skipBalanced()) null else INVALID_VALUE
                '-', in '0'..'9' -> readNumber()
                else -> INVALID_VALUE
            }
        }

        private fun readNumber(): Any? {
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            val intStart = pos
            while (pos < src.length && src[pos] in '0'..'9') {
                pos++
            }
            if (pos == intStart) return INVALID_VALUE

            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                val fracStart = pos
                while (pos < src.length && src[pos] in '0'..'9') {
                    pos++
                }
                if (pos == fracStart) return INVALID_VALUE
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                val expStart = pos
                while (pos < src.length && src[pos] in '0'..'9') {
                    pos++
                }
                if (pos == expStart) return INVALID_VALUE
            }

            if (isFloat) return null
            return src.substring(start, pos).toLongOrNull()
        }

        private fun skipBalanced(): Boolean {
            var depth = 0
            while (pos < src.length) {
                when (src[pos]) {
                    '"' -> if (readString() == null) return false
                    '{', '[' -> {
                        depth++
                        pos++
                    }
                    '}', ']' -> {
                        depth--
                        pos++
                        if (depth == 0) return true
                    }
                    else -> pos++
                }
            }
            return false
        }
    }
}
