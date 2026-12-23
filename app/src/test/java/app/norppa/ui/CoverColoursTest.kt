package app.norppa.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.norppa.ui.theme.CoverSeed
import app.norppa.ui.theme.seedOf
import app.norppa.ui.theme.tinted
import kotlin.math.PI
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverColoursTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun `words stay readable on every colour a cover can have`() {
        for (step in 0 until 36) for (strength in listOf(0f, 0.5f, 1f)) for (dark in listOf(true, false)) {
            val seed = CoverSeed((step * 2 * PI / 36).toFloat(), strength)
            val scheme = (if (dark) darkColorScheme() else lightColorScheme()).tinted(seed, dark)
            val ground = if (dark) Color.Black else Color(0xFFFDFCFB)
            listOf(
                scheme.primary to scheme.onPrimary,
                scheme.primaryContainer to scheme.onPrimaryContainer,
                scheme.secondaryContainer to scheme.onSecondaryContainer,
                ground to scheme.primary,
            ).forEach { (under, over) -> assertTrue("$seed dark=$dark: ${contrast(under, over)}", contrast(under, over) >= 4.5f) }
        }
    }

    @Test fun `the seed is the colour that stands out, not the average`() {
        val red = 0xFFE02020.toInt()
        val grey = 0xFF808080.toInt()
        val mostlyGrey = seedOf(IntArray(100) { if (it < 25) red else grey })
        val allRed = seedOf(IntArray(100) { red })
        assertTrue(kotlin.math.abs(mostlyGrey.hue - allRed.hue) < 0.05f)
        assertTrue(allRed.strength == 1f && seedOf(IntArray(100) { grey }).strength < 0.05f)
    }
}
