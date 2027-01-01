package cn.enclavekb.enclave.logic

/** 测试用的小 JSON 解析（:logic 不引第三方库）：对象 → Map，数组 → List，数字 → Double，null → null。 */
object MiniJson {
    fun parse(text: String): Any? = Parser(text).run { value().also { skip() } }

    private class Parser(val s: String) {
        var i = 0
        fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            skip()
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                'n' -> { i += 4; null }
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                else -> if (c == '-' || c.isDigit()) num() else error("bad json at $i")
            }
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; skip()
            if (s[i] == '}') { i++; return m }
            while (true) {
                skip(); val k = str(); skip(); i++ // :
                m[k] = value(); skip()
                if (s[i++] == '}') return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; skip()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); skip()
                if (s[i++] == ']') return l
            }
        }
        fun str(): String {
            val b = StringBuilder()
            i++
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> b.append('\n'); 't' -> b.append('\t'); 'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> b.append(s[i])
                    }
                } else b.append(s[i])
                i++
            }
            i++
            return b.toString()
        }
        fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }
    }
}
