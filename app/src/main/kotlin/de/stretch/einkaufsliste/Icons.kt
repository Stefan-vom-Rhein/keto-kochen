package de.stretch.einkaufsliste

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Aufgeschlagenes Kochbuch */
val CookBook: ImageVector by lazy {
    ImageVector.Builder("Kochbuch", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes("M12,6 C9.8,4.6 6.6,4 2.5,4 V18.5 C6.6,18.5 9.8,19.1 12,20.5 C14.2,19.1 17.4,18.5 21.5,18.5 V4 C17.4,4 14.2,4.6 12,6 Z " +
            "M11,17.9 C9.1,17.1 7,16.7 4.5,16.6 V6.1 C7.2,6.2 9.4,6.7 11,7.6 Z M13,17.9 C14.9,17.1 17,16.7 19.5,16.6 V6.1 C16.8,6.2 14.6,6.7 13,7.6 Z"),
        PathFillType.EvenOdd, fill = SolidColor(Color.Black)).build()
}
