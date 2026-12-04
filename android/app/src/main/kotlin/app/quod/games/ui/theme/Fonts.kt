package app.quod.games.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.quod.games.R

/**
 * The bundled faces, under the SIL Open Font License (texts in assets/licenses):
 * - **Inter Display** by Rasmus Andersson: interface, clocks and Clean numerals; Inter (text cut)
 *   Medium for tiny pencil marks.
 * - **Libre Baskerville** by Pablo Impallari, a variable font: Book numerals and titles.
 */
object QuodFonts {
    val interDisplay = FontFamily(
        Font(R.font.inter_display_regular, FontWeight.Normal),
        Font(R.font.inter_display_medium, FontWeight.Medium),
        Font(R.font.inter_display_semibold, FontWeight.SemiBold),
    )

    val interText = FontFamily(Font(R.font.inter_medium, FontWeight.Medium))

    private val baskervilleCache = HashMap<Int, FontFamily>()

    /** Libre Baskerville at a weight on its `wght` axis (400 to 700). */
    fun baskerville(weight: Int): FontFamily = synchronized(baskervilleCache) {
        baskervilleCache.getOrPut(weight) {
            FontFamily(
                Font(
                    R.font.libre_baskerville,
                    weight = FontWeight(weight),
                    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
                ),
            )
        }
    }
}
