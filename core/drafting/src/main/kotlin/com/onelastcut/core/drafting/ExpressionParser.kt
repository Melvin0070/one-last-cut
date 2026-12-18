package com.onelastcut.core.drafting

internal class ExpressionParser(
    source: String,
    private val reference: (String) -> Unit,
    private val fail: (String) -> Nothing,
) {
    private val tokens: List<String>
    private var index = 0

    init {
        if (source.length > 1024) fail("Expression is too long")
        val normalized = source.replace('−', '-').replace('×', '*').replace('÷', '/')
        val matches = TOKEN.findAll(normalized).map { it.value }.filterNot { it.isBlank() }.toList()
        if (matches.size > 128) fail("Expression has too many tokens")
        tokens = matches
    }

    fun expression(): Expr = parseSum().also { end() }

    fun condition(): Condition {
        val terms = buildList {
            do {
                val left = parseSum()
                val comparison = when (take()) {
                    "<" -> Comparison.LT
                    "<=" -> Comparison.LE
                    "==" -> Comparison.EQ
                    "!=" -> Comparison.NE
                    ">=" -> Comparison.GE
                    ">" -> Comparison.GT
                    else -> fail("Expected comparison operator")
                }
                add(Condition.Compare(comparison, left, parseSum()))
            } while (accept("and"))
        }
        end()
        return if (terms.size == 1) terms.single() else Condition.All(terms)
    }

    private fun parseSum(): Expr {
        var expr = product()
        while (true) {
            val operator = when {
                accept("+") -> Arithmetic.ADD
                accept("-") -> Arithmetic.SUBTRACT
                else -> return expr
            }
            expr = Expr.Binary(operator, expr, product())
        }
    }

    private fun product(): Expr {
        var expr = atom()
        while (true) {
            val operator = when {
                accept("*") -> Arithmetic.MULTIPLY
                accept("/") -> Arithmetic.DIVIDE
                else -> return expr
            }
            expr = Expr.Binary(operator, expr, atom())
        }
    }

    private fun atom(): Expr {
        val token = take()
        return when {
            token == "(" -> parseSum().also { expect(")") }
            token == "-" -> Expr.Negate(atom())
            token.first().isDigit() || token.startsWith(".") -> Expr.Number(number(token))
            IDENTIFIER.matches(token) && accept("(") -> function(token)
            IDENTIFIER.matches(token) -> Expr.Ref(token).also { reference(token) }
            else -> fail("Unexpected token '$token'")
        }
    }

    private fun function(name: String): Expr {
        if (name !in setOf("min", "max", "band")) fail("Unknown function '$name'")
        val first = parseSum()
        expect(",")
        val expr = when (name) {
            "min" -> Expr.Binary(Arithmetic.MIN, first, parseSum())
            "max" -> Expr.Binary(Arithmetic.MAX, first, parseSum())
            else -> Expr.Band(first, bandEntries())
        }
        expect(")")
        return expr
    }

    private fun bandEntries(): List<BandEntry> {
        expect("[")
        val entries = mutableListOf<BandEntry>()
        do {
            val lower = fraction()
            if (entries.lastOrNull()?.let { lower <= it.lowerBound } == true) {
                fail("Band thresholds must be strictly increasing")
            }
            expect(":")
            entries += BandEntry(lower, if (accept("none")) null else fraction())
        } while (accept(","))
        expect("]")
        return entries
    }

    private fun fraction(): Double {
        val sign = if (accept("-")) -1 else 1
        val numerator = number(take())
        val value = if (accept("/")) numerator / number(take()) else numerator
        if (!value.isFinite()) fail("Expected a finite fraction")
        return sign * value
    }

    private fun number(token: String): Double = token.toDoubleOrNull()?.takeIf { it.isFinite() }
        ?: fail("Expected a finite number")

    private fun accept(token: String): Boolean {
        if (tokens.getOrNull(index) != token) return false
        index++
        return true
    }

    private fun expect(token: String) {
        if (!accept(token)) fail("Expected '$token'")
    }

    private fun take(): String = tokens.getOrNull(index++) ?: fail("Unexpected end of expression")

    private fun end() {
        if (index != tokens.size) fail("Unexpected token '${tokens[index]}'")
    }

    companion object {
        val IDENTIFIER = Regex("[A-Za-z_][A-Za-z_0-9]*")
        private const val NUMBER = "(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"
        private val TOKEN = Regex("$NUMBER|$IDENTIFIER|<=|>=|==|!=|\\s+|[\\s\\S]")
    }
}
