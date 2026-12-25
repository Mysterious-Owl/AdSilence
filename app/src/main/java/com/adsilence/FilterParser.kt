package com.adsilence

/**
 * Extracts what DNS can enforce from uBlock/EasyList filter lists and hosts files.
 *
 * DNS only sees host names, so only rules covering an entire domain are usable. Rules for a
 * path, page element, request type or particular site are skipped. So are "third-party" and
 * "popup" rules: applied here they would also stop you from opening those sites yourself.
 */
object FilterParser {
    private val WHOLE_DOMAIN_OPTIONS = setOf("all", "doc", "document", "important")
    private val DIRECTIVE_IF = Regex("""^!#if\s+(.+)$""")
    private val DIRECTIVE_INCLUDE = Regex("""^!#include\s+(\S+)$""")
    private val TRUE_TOKENS = setOf("ext_ublock", "env_mobile")

    /** Returns the names of files referenced with `!#include`. Without [out], does only that. */
    fun parse(lines: Sequence<String>, out: Blocklist.Builder?): List<String> {
        val includes = ArrayList<String>()
        val conditions = ArrayDeque<Boolean>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("!#")) {
                DIRECTIVE_IF.find(line)?.let { conditions.addLast(evaluate(it.groupValues[1])) }
                if (line.startsWith("!#else")) conditions.removeLastOrNull()?.let { conditions.addLast(!it) }
                if (line.startsWith("!#endif")) conditions.removeLastOrNull()
                if (conditions.all { it }) {
                    DIRECTIVE_INCLUDE.find(line)?.let { includes += it.groupValues[1] }
                }
            } else if (out != null && conditions.all { it }) {
                parseRule(line, out)
            }
        }
        return includes
    }

    private fun parseRule(line: String, out: Blocklist.Builder) {
        when {
            line.startsWith("||") -> {
                val (domain, options) = splitRule(line, 2) ?: return
                val cancels = "badfilter" in options
                if (!WHOLE_DOMAIN_OPTIONS.containsAll(options - "badfilter")) return
                if (cancels) out.cancel(domain) else out.blockTree(domain)
            }
            line.startsWith("@@||") -> {
                val (domain, options) = splitRule(line, 4) ?: return
                // "cname" means: do not judge this site by what it is an alias for.
                if (WHOLE_DOMAIN_OPTIONS.containsAll(options - "cname")) out.allowTree(domain)
            }
            line.startsWith("0.0.0.0") || line.startsWith("127.0.0.1") -> {
                val fields = line.substringBefore('#').trim().split(' ', '\t').filter { it.isNotEmpty() }
                fields.drop(1).map { it.lowercase() }
                    .filter { isDomain(it) && it != "localhost.localdomain" }
                    .forEach(out::blockExact)
            }
        }
    }

    private fun splitRule(line: String, start: Int): Pair<String, List<String>>? {
        val caret = line.indexOf('^', start)
        if (caret < 0) return null
        val domain = line.substring(start, caret).lowercase()
        if (!isDomain(domain)) return null
        val rest = line.substring(caret + 1)
        if (rest.isEmpty()) return domain to emptyList()
        if (rest[0] != '$') return null
        return domain to rest.substring(1).split(',').map { it.trim() }
    }

    fun isDomain(s: String): Boolean {
        if (s.length > 253) return false
        var labelStart = 0
        var dots = 0
        var onlyDigits = true // in the current label
        for (i in 0..s.length) {
            val c = if (i < s.length) s[i] else '.'
            if (c == '.') {
                if (i - labelStart !in 1..63) return false
                if (i == s.length) break
                dots++
                labelStart = i + 1
                onlyDigits = true
            } else {
                if (c !in 'a'..'z' && c !in '0'..'9' && c != '-' && c != '_') return false
                if (c !in '0'..'9') onlyDigits = false
            }
        }
        return dots > 0 && !onlyDigits // an all-digit ending means an IP address
    }

    /** uBlock's `!#if` conditions: tokens combined with `!`, `&&` and `||`. */
    private fun evaluate(expression: String): Boolean =
        expression.replace("(", "").replace(")", "").split("||").any { any ->
            any.split("&&").all { term ->
                val t = term.trim()
                if (t.startsWith("!")) t.drop(1).trim() !in TRUE_TOKENS else t in TRUE_TOKENS
            }
        }
}
