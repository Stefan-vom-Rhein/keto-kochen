package de.stretch.einkaufsliste.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Android übersetzt reguläre Ausdrücke mit ICU und ist strenger als die JVM, auf der die Tests laufen: Was hier durchgeht, kann die App auf dem Handy zum Absturz bringen. */
class PatternsTest {
    private val literal = Regex("""\"{3}([\s\S]*?)\"{3}""")
    private val quantifier = Regex("""\{\d+(?:,\d*)?\}""")

    /** Was ICU an [pattern] nicht annimmt */
    private fun problem(pattern: String): String? {
        var inClass = 0
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                pattern.startsWith("\\b?", i) -> return "\\b?"
                // Nach \p{L} und nach ${...} von Kotlin gehört die Klammer dazu.
                (c == '\\' && pattern.getOrNull(i + 1) in setOf('p', 'P', 'x') || c == '$') && pattern.indexOf('{', i) in i + 1..i + 2 -> i = pattern.indexOf('}', i)
                c == '\\' -> i++
                inClass > 0 -> if (c == ']') inClass-- else if (c == '[') inClass++
                c == '[' -> inClass++
                c == '{' -> i = quantifier.find(pattern, i)?.range?.takeIf { it.first == i }?.last ?: return "{ ohne \\"
                c == '}' -> return "} ohne \\"
            }
            i++
        }
        return null
    }

    @Test fun musterLaufenAuchAufAndroid() {
        val sources = listOf(File("src/main"), File("../app/src")).flatMap { it.walkTopDown() }.filter { it.extension == "kt" && "/test" !in it.invariantSeparatorsPath }
        assertTrue("${sources.size}", sources.size > 40)
        val found = sources.flatMap { f -> literal.findAll(f.readText()).mapNotNull { m -> problem(m.groupValues[1])?.let { "${f.name}: $it in ${m.groupValues[1]}" } } }
        assertEquals(emptyList<String>(), found)
    }

    @Test fun erkenntWasNichtGeht() {
        assertEquals("} ohne \\", problem("""@\{[^}]*}"""))
        assertEquals("{ ohne \\", problem("""a{b"""))
        assertEquals("\\b?", problem("""\b?mehl"""))
        for (good in listOf("""\p{L}{2,}[{}]\{x\}""", """[^\]}]\d{3}""", """a{1,3}+""")) assertNull(good, problem(good))
    }
}
