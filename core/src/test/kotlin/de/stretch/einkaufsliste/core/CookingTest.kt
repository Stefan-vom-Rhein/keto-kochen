package de.stretch.einkaufsliste.core

import kotlin.test.Test
import kotlin.test.assertEquals

class CookingTest {
    @Test fun ohneUeberschriftUndAufzaehlung() {
        val r = RecipeParser.parse("Avocadocreme", "Avocadocreme \nZutaten \n1 große Avocado (Aldi) \n200ml Frischkäse Natur Alpenmark (Aldi) \nca 2EL Zitrone \n" +
            "Salz \nPfeffer \n1EL Milch \nAvocado Pürieren und mit Frischkäse vermengen. \nMit Salz, Pfeffer, Zitrone abschmecken. \n" +
            "Für die richtige Konsistenz etwas Milch hinzugeben. \n")
        assertEquals(listOf("1 große Avocado", "200 ml Frischkäse Natur Alpenmark", "2 EL Zitrone", "Salz", "Pfeffer", "1 EL Milch"), r.ingredients.map { it.toString() })
        assertEquals(listOf("Avocado Pürieren und mit Frischkäse vermengen.", "Mit Salz, Pfeffer, Zitrone abschmecken.",
            "Für die richtige Konsistenz etwas Milch hinzugeben."), RecipeParser.steps(r.text))
        assertEquals(ShoppingList.key("Avocado"), ShoppingList.key("große Avocado"))
    }

    @Test fun einzelneSchrittnummern() {
        val r = RecipeParser.parse("Muffins", "Spinat Muffins\nZutaten:\n● 150g Mehl (Typ 550)\n● 2 Eier\n● 150gr Blattspinat (klein gehackt, frisch nicht TK!)\n" +
            "Zum Würzen:\n● Worcester Sauce\n● Salz\n1\nDen Ofen auf 150° C Grad Umluft vorheizen. Zu Beginn alles schneiden klein hacken und\nbereit stellen.\n" +
            "2\nDen Spinat klein schneiden und unter den Teig\nheben.\n3\nDie Muffins für ca. 25 Minuten gold-braun backen.\n")
        assertEquals(listOf("150 g Mehl", "2 Eier", "150 g Blattspinat", "Worcester Sauce", "Salz"), r.ingredients.map { it.toString() })
        assertEquals(null, r.servings)
        val steps = RecipeParser.steps(r.text)
        assertEquals(listOf("Den Ofen auf 150° C Grad Umluft vorheizen. Zu Beginn alles schneiden klein hacken und bereit stellen.",
            "Den Spinat klein schneiden und unter den Teig heben.", "Die Muffins für ca. 25 Minuten gold-braun backen."), steps)
        assertEquals(listOf("Blattspinat"), Cooking.mentioned(steps[1], r.ingredients).map { it.name })
        assertEquals(listOf(Cooking.Timer("25 Min.", 1500)), Cooking.timers(steps[2]))
    }

    /** Größe und Packung sagen nichts über die Zutat, und wer genau genannt ist, geht vor. */
    @Test fun genannteZutaten() {
        val all = listOf("400 g Rinderhackfleisch", "4 kleine Zwiebeln", "3 kleine Dosen Tomatenmark", "1 Dose stückige Tomaten", "2 Paprika", "10 Rawit-Chilis").flatMap { IngredientParser.parseLine(it) }
        fun named(step: String) = Cooking.mentioned(step, all).map { it.name }
        assertEquals(listOf("Rinderhackfleisch"), named("Hackfleisch anbraten, damit kleine Klumpen bleiben."))
        assertEquals(listOf("kleine Zwiebeln", "kleine Dosen Tomatenmark"), named("Zwiebeln und Tomatenmark anrösten."))
        assertEquals(listOf("stückige Tomaten"), named("Mit den Tomaten ablöschen."))
        assertEquals(listOf("Paprika", "Rawit-Chilis"), named("Paprika in Stücke schneiden, Chilis entkernen."))
        assertEquals(emptyList(), named("In einer kleinen Dose einfrieren."))
    }

    @Test fun weitereFormen() {
        assertEquals(listOf("Backen.", "Essen."), RecipeParser.steps("# X\n\n## Zutaten\n- 1 Ei\n\n## Zubereitung\n\n1. Backen.\n2. Essen."))
        assertEquals(listOf("Alles ca. 10 Min. kochen.", "Dann servieren."), RecipeParser.steps("Zutaten:\n- 1 Ei\n\nZubereitung:\nAlles ca. 10 Min. kochen. Dann servieren."))
        assertEquals(emptyList(), RecipeParser.steps("Zutaten:\n- 1 Ei"))
        assertEquals(listOf(600, 5400, 30), Cooking.timers("10-15 Minuten, dann 1,5 Std. und 30 Sekunden").map { it.seconds })
        assertEquals(emptyList(), Cooking.mentioned("Nüsse auch untermengen", listOf(Ingredient("Knoblauch"))))
        assertEquals("50 ml Öl", IngredientParser.parseLine("● 50ml Öl (mild); vorzugsweise Sonnenblumenöl").single().toString())
        assertEquals(emptyList(), Cooking.timers("200 g Mehl bei 180 Grad"))
        assertEquals(null, RecipeParser.servings("für 25 Minuten"))
        assertEquals(4, RecipeParser.servings("Zutaten für 4"))
    }
}
