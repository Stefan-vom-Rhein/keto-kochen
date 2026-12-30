package de.stretch.einkaufsliste.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PluralTest {
    private fun of(text: String, factor: Double) = IngredientParser.parseLine(text).single().scaled(factor).toString()

    @Test fun umgerechnet() {
        val expected = listOf(
            Triple("1 Zwiebel", 2.0, "2 Zwiebeln"), Triple("2 Zwiebeln", 0.5, "1 Zwiebel"), Triple("2 Zwiebeln", 0.25, "0,5 Zwiebel"), Triple("1 kleine Zwiebel", 3.0, "3 kleine Zwiebeln"),
            Triple("4 kleine Zwiebeln", 0.25, "1 kleine Zwiebel"), Triple("1 Gemüsezwiebel", 2.0, "2 Gemüsezwiebeln"), Triple("1 Knoblauchzehe", 4.0, "4 Knoblauchzehen"),
            Triple("½ Zitrone", 2.0, "1 Zitrone"), Triple("½ Zitrone", 4.0, "2 Zitronen"), Triple("1 Ei", 2.0, "2 Eier"), Triple("2 Eier", 0.5, "1 Ei"), Triple("1 Apfel", 2.0, "2 Äpfel"),
            Triple("2 Äpfel", 0.5, "1 Apfel"), Triple("1 großer Apfel", 2.0, "2 große Äpfel"), Triple("1 große reife Avocado", 2.0, "2 große reife Avocados"), Triple("1 Hähnchenbrust", 2.0, "2 Hähnchenbrüste"),
            // Unsicher oder schon richtig
            Triple("2 große Eier", 0.5, "1 große Eier"), Triple("1 rote Paprika", 2.0, "2 rote Paprika"), Triple("3 Pilze", 2.0, "6 Pilze"), Triple("2 Dosen Mais", 0.5, "1 Dose Mais"),
            Triple("200 g Zwiebel", 2.0, "400 g Zwiebel"), Triple("1 Brei", 2.0, "2 Brei"),
        )
        for ((text, factor, result) in expected) assertEquals("$text × $factor", result, of(text, factor))
        assertEquals("rote oder gelbe Zwiebel", Plural.of("rote oder gelbe Zwiebel", 2.0))
    }

    @Test fun zusammengezaehlt() {
        fun sum(vararg lines: String) = lines.fold(emptyList<ShoppingItem>()) { list, l -> ShoppingList.add(list, IngredientParser.parseLine(l)) }.map { "${it.amountText} ${it.name}" }
        assertEquals(listOf("2 Zwiebeln"), sum("1 Zwiebel", "1 Zwiebel"))
        assertEquals(listOf("3 Äpfel"), sum("1 Apfel", "2 Äpfel"))
        assertEquals(listOf("1 Avocado"), sum("½ Avocado", "½ Avocado"))
        assertEquals(listOf("5 Eier"), sum("4 Eier", "1 Ei"))
        assertEquals(listOf("300 g Zwiebeln"), sum("100 g Zwiebeln", "200 g Zwiebel"))
    }
}
