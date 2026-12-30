package de.stretch.einkaufsliste.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** Liest XML, ohne Verweisen auf andere Dateien oder Adressen zu folgen. */
internal fun xml(bytes: ByteArray): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().apply {
    setEntityResolver { _, _ -> InputSource(StringReader("")) }
    setErrorHandler(object : ErrorHandler {
        override fun warning(e: SAXParseException) = Unit
        override fun error(e: SAXParseException) = Unit
        override fun fatalError(e: SAXParseException) = throw e
    })
}.parse(bytes.inputStream()).documentElement

internal val Node.children: Sequence<Node> get() = generateSequence(firstChild) { it.nextSibling }
internal val Node.elements: Sequence<Element> get() = children.filterIsInstance<Element>()

/** Name ohne Namensraum */
internal val Element.tag: String get() = localName ?: tagName.substringAfter(':')

/** Alle Elemente darunter mit einem dieser Namen, in der Reihenfolge des Dokuments */
internal fun Element.all(vararg names: String): List<Element> = elements.flatMap { e -> (if (e.tag in names) sequenceOf(e) else emptySequence()) + e.all(*names) }.toList()
internal fun Element.first(name: String): Element? = elements.firstNotNullOfOrNull { e -> if (e.tag == name) e else e.first(name) }
