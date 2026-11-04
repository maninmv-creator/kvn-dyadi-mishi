package app.vpn.core

/** Небольшой JSON без зависимостей. Объект — LinkedHashMap, массив — List, целые числа — Long. */
object Json {
    fun parse(text: String): Any? {
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (!p.end()) throw JsonException("Лишние данные на позиции ${p.pos}")
        return v
    }

    fun write(value: Any?, pretty: Boolean = false): String =
        StringBuilder().also { write(it, value, pretty, 0) }.toString()

    private fun write(sb: StringBuilder, v: Any?, pretty: Boolean, level: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null") else sb.append(v)
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, item) in v) {
                    if (!first) sb.append(',')
                    first = false
                    newline(sb, pretty, level + 1)
                    quote(sb, k.toString())
                    sb.append(':')
                    if (pretty) sb.append(' ')
                    write(sb, item, pretty, level + 1)
                }
                if (!first) newline(sb, pretty, level)
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    newline(sb, pretty, level + 1)
                    write(sb, item, pretty, level + 1)
                }
                if (!first) newline(sb, pretty, level)
                sb.append(']')
            }
            else -> throw JsonException("Неподдерживаемый тип ${v::class}")
        }
    }

    private fun newline(sb: StringBuilder, pretty: Boolean, level: Int) {
        if (pretty) {
            sb.append('\n')
            repeat(level) { sb.append("  ") }
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos = 0
        fun end() = pos >= s.length
        fun ws() { while (pos < s.length && s[pos] in " \t\r\n") pos++ }
        private fun fail(msg: String): Nothing = throw JsonException("$msg на позиции $pos")

        fun value(depth: Int): Any? {
            if (depth > 64) fail("Слишком большая вложенность")
            if (end()) fail("Неожиданный конец")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) num() else fail("Неожиданный символ")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) fail("Неверное значение")
            pos += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++
            ws()
            if (!end() && s[pos] == '}') { pos++; return m }
            while (true) {
                ws()
                if (end() || s[pos] != '"') fail("Ожидался ключ")
                val k = str()
                ws()
                if (end() || s[pos] != ':') fail("Ожидалось двоеточие")
                pos++
                ws()
                m[k] = value(depth + 1)
                ws()
                if (end()) fail("Неожиданный конец")
                when (s[pos++]) {
                    ',' -> Unit
                    '}' -> return m
                    else -> fail("Ожидалась запятая")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val l = ArrayList<Any?>()
            pos++
            ws()
            if (!end() && s[pos] == ']') { pos++; return l }
            while (true) {
                ws()
                l.add(value(depth + 1))
                ws()
                if (end()) fail("Неожиданный конец")
                when (s[pos++]) {
                    ',' -> Unit
                    ']' -> return l
                    else -> fail("Ожидалась запятая")
                }
            }
        }

        private fun str(): String {
            pos++
            val sb = StringBuilder()
            while (true) {
                if (end()) fail("Незакрытая строка")
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (end()) fail("Незакрытая строка")
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) fail("Неверный \\u")
                                val code = s.substring(pos, pos + 4).toIntOrNull(16) ?: fail("Неверный \\u")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> fail("Неверное экранирование")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Any {
            val start = pos
            if (s[pos] == '-') pos++
            while (!end() && (s[pos].isDigit() || s[pos] in ".eE+-")) pos++
            val t = s.substring(start, pos)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: fail("Неверное число")
        }
    }
}

class JsonException(message: String) : Exception(message)

@Suppress("UNCHECKED_CAST")
fun Any?.asObj(): Map<String, Any?> = this as? Map<String, Any?> ?: emptyMap()

@Suppress("UNCHECKED_CAST")
fun Any?.asList(): List<Any?> = this as? List<Any?> ?: emptyList()

fun Map<String, Any?>.str(key: String, default: String = ""): String = this[key] as? String ?: default
fun Map<String, Any?>.strOrNull(key: String): String? = this[key] as? String
fun Map<String, Any?>.bool(key: String, default: Boolean = false): Boolean = this[key] as? Boolean ?: default
fun Map<String, Any?>.long(key: String, default: Long = 0): Long = (this[key] as? Number)?.toLong() ?: default
fun Map<String, Any?>.int(key: String, default: Int = 0): Int = (this[key] as? Number)?.toInt() ?: default
fun Map<String, Any?>.dbl(key: String, default: Double = 0.0): Double = (this[key] as? Number)?.toDouble() ?: default
fun Map<String, Any?>.strings(key: String): List<String> = this[key].asList().filterIsInstance<String>()
