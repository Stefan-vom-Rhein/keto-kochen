package de.stretch.einkaufsliste.core

import java.util.concurrent.ConcurrentHashMap

private val compiled = ConcurrentHashMap<Pair<String, RegexOption?>, Regex>()

/** Wie [Regex], übersetzt jedes Muster aber nur einmal: Auf Android dauert das so lange wie ein Dutzend Suchen. Nur für feste Muster. */
internal fun rx(pattern: String, option: RegexOption? = null): Regex =
    compiled.getOrPut(pattern to option) { if (option == null) Regex(pattern) else Regex(pattern, option) }
