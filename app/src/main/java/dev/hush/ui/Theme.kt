package dev.hush.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.hush.Category

/** Hush's own colours (violet, like the icon), not the phone's dynamic colours. */
object Brand {
    val Primary = Color(0xFF5B3DF0)
    val PrimaryLight = Color(0xFFA996FF)
    val Secondary = Color(0xFF00796B)
    val SecondaryLight = Color(0xFF4FE0D2)
    val Accent = Color(0xFFFF8A65)
    val Error = Color(0xFFFF6B6B)
    /** Text on a white button that sits on the warning card. */
    val WarnInk = Color(0xFFBF360C)

    private val dark = darkColorScheme(
        primary = PrimaryLight, secondary = SecondaryLight, tertiary = Accent, error = Error,
        background = Color(0xFF0E0B1F), onBackground = Color(0xFFECE8FA),
        surface = Color(0xFF0E0B1F), onSurface = Color(0xFFECE8FA),
        surfaceContainer = Color(0xFF1A1630), surfaceContainerHigh = Color(0xFF231E3D),
        surfaceVariant = Color(0xFF231E3D), onSurfaceVariant = Color(0xFFB9B3D3),
    )
    private val light = lightColorScheme(
        primary = Primary, secondary = Secondary, tertiary = Color(0xFFE5673F), error = Color(0xFFC62828),
        // Selected chips and the selected tab: clearly darker than the cards around them.
        secondaryContainer = Color(0xFFD5C9FB), onSecondaryContainer = Color(0xFF16132A),
        background = Color(0xFFF6F4FD), onBackground = Color(0xFF16132A),
        surface = Color(0xFFF6F4FD), onSurface = Color(0xFF16132A),
        surfaceContainer = Color(0xFFECE8FA), surfaceContainerHigh = Color(0xFFE3DEF7),
        surfaceVariant = Color(0xFFE3DEF7), onSurfaceVariant = Color(0xFF5A5574),
    )

    fun scheme(darkTheme: Boolean) = if (darkTheme) dark else light
}

/**
 * Card backgrounds; text on them is white. A linear gradient starts at the top left, where
 * the text starts, so the FIRST colour of each one must give white text at least 4.5:1.
 * Only two kinds exist: the header (one element per screen) and one per action category.
 */
object Gradients {
    val header = Brush.linearGradient(listOf(Color(0xFF3A2BC9), Color(0xFF6347EB), Color(0xFF8E3FD6)))
    val warn = Brush.linearGradient(listOf(Color(0xFFBF360C), Color(0xFF9E2A0B)))

    fun of(c: Category): Brush = Brush.linearGradient(colors(c))

    fun colors(c: Category): List<Color> = when (c) {
        Category.SILENCE -> listOf(Color(0xFF6650E0), Color(0xFF4A3AFF))
        Category.ATTENTION -> listOf(Color(0xFFBF360C), Color(0xFF9E2A0B))
        Category.DELAY -> listOf(Color(0xFF2558E5), Color(0xFF1A48B8))
        Category.CHANGE -> listOf(Color(0xFF00796B), Color(0xFF00574B))
        Category.DISMISS -> listOf(Color(0xFFC2185B), Color(0xFF8E1048))
        Category.AUTOMATION -> listOf(Color(0xFF33691E), Color(0xFF1B4D12))
        Category.COPY -> listOf(Color(0xFF006064), Color(0xFF004B4F))
        Category.SYSTEM -> listOf(Color(0xFF546E7A), Color(0xFF37474F))
    }

    /** One solid colour per category, for small marks and pills (white text passes on all). */
    fun solid(c: Category): Color = colors(c).first()
}

/** One corner scale: fields 8, chips and rows 12, cards 16, hero cards and sheets 24. */
val HushShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun HushTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Brand.scheme(isSystemInDarkTheme()), shapes = HushShapes, content = content)
}
