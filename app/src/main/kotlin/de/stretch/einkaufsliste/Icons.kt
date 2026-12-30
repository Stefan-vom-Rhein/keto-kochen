// SPDX-License-Identifier: GPL-3.0-or-later
// Diese Symbole sind am 30.12.2026 mit Claude Code aus Geraden, Kreisen und einfachen Kurven gezeichnet, ohne fremde Vorlage.
// Alle anderen in der App sind Material Icons unter der Apache-Lizenz 2.0, siehe lizenzen.txt.
package de.stretch.einkaufsliste

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Aufgeschlagenes Kochbuch mit drei Zeilen auf jeder Seite */
val CookBook: ImageVector by lazy {
    // Die rechte Seite ist die gespiegelte linke, dabei wechselt auch die Richtung der Bögen.
    fun page(right: Boolean): String {
        fun x(left: Double) = if (right) 24 - left else left
        val (out, back) = if (right) 1 to 0 else 0 to 1
        return "M${x(11.2)},6.5 A11,11 0 0,$out ${x(2.0)},5 V18.4 A11,11 0 0,$back ${x(11.2)},19.9 Z " +
            listOf(7.6, 10.9, 14.2).joinToString("") { y -> "M${x(4.0)},$y A11,11 0 0,$back ${x(9.4)},${y + .95} V${y + 2.2} A11,11 0 0,$out ${x(4.0)},${y + 1.25} Z " }
    }
    ImageVector.Builder("Kochbuch", 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(page(false) + page(true)), PathFillType.EvenOdd, fill = SolidColor(Color.Black)).build()
}

/** Teller mit Gabel und Messer */
val Plate: ImageVector by lazy {
    fun circle(radius: Double) = "M${12 - radius},12.3 a$radius,$radius 0 1,1 ${2 * radius},0 a$radius,$radius 0 1,1 ${-2 * radius},0 Z "
    ImageVector.Builder("Teller", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes("M0.8,4 H1.9 V8.6 H2.4 V4 H3.5 V8.6 H4 V4 H5.1 V9.2 C5.1,10.4 4.6,11.1 3.75,11.4 V20 H2.15 V11.4 C1.3,11.1 0.8,10.4 0.8,9.2 Z " +
            listOf(6.2, 4.9, 3.5, 2.4).joinToString("", transform = ::circle) + "M19.6,4 C21.8,4 23,7 23,10.4 V13.4 H21.2 V20 H19.6 Z"),
        PathFillType.EvenOdd, fill = SolidColor(Color.Black)).build()
}
