package dev.hush.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import dev.hush.Category

/** Hush's own colours (violet, like the icon), not the phone's dynamic colours. */
object Brand {
    val Primary = Color(0xFF6C4DFF)
    val PrimaryLight = Color(0xFFA996FF)
    val Secondary = Color(0xFF00A99A)
    val SecondaryLight = Color(0xFF4FE0D2)
    val Accent = Color(0xFFFF8A65)
    val Error = Color(0xFFFF6B6B)

    private val dark = darkColorScheme(
        primary = PrimaryLight, secondary = SecondaryLight, tertiary = Accent, error = Error,
        background = Color(0xFF0E0B1F), onBackground = Color(0xFFECE8FA),
        surface = Color(0xFF0E0B1F), onSurface = Color(0xFFECE8FA),
        surfaceContainer = Color(0xFF1A1630), surfaceContainerHigh = Color(0xFF231E3D),
        surfaceVariant = Color(0xFF231E3D), onSurfaceVariant = Color(0xFFB9B3D3),
    )
    private val light = lightColorScheme(
        primary = Primary, secondary = Secondary, tertiary = Color(0xFFE5673F), error = Color(0xFFD32F2F),
        background = Color(0xFFF6F4FD), onBackground = Color(0xFF16132A),
        surface = Color(0xFFF6F4FD), onSurface = Color(0xFF16132A),
        surfaceContainer = Color(0xFFECE8FA), surfaceContainerHigh = Color(0xFFE3DEF7),
        surfaceVariant = Color(0xFFE3DEF7), onSurfaceVariant = Color(0xFF5A5574),
    )

    fun scheme(darkTheme: Boolean) = if (darkTheme) dark else light
}

/** Card and header backgrounds; text on them is white. */
object Gradients {
    val header = Brush.linearGradient(listOf(Color(0xFF3A2BC9), Color(0xFF6C4DFF), Color(0xFFB15CFF)))
    val good = Brush.linearGradient(listOf(Color(0xFF00C98F), Color(0xFF00897B)))
    val warn = Brush.linearGradient(listOf(Color(0xFFFFB547), Color(0xFFE6662E)))
    val bad = Brush.linearGradient(listOf(Color(0xFFFF6B6B), Color(0xFFC2185B)))
    val history = Brush.linearGradient(listOf(Color(0xFF1E88E5), Color(0xFF6C4DFF)))
    val settings = Brush.linearGradient(listOf(Color(0xFF00A99A), Color(0xFF3A2BC9)))

    fun of(c: Category): Brush = Brush.linearGradient(colors(c))

    fun colors(c: Category): List<Color> = when (c) {
        Category.SILENCE -> listOf(Color(0xFF8B6CFF), Color(0xFF4A3AFF))
        Category.ATTENTION -> listOf(Color(0xFFFFB547), Color(0xFFFF6B4A))
        Category.DELAY -> listOf(Color(0xFF3FA9FF), Color(0xFF2962FF))
        Category.CHANGE -> listOf(Color(0xFF00C9A7), Color(0xFF00897B))
        Category.DISMISS -> listOf(Color(0xFFFF6B8B), Color(0xFFC2185B))
        Category.AUTOMATION -> listOf(Color(0xFF9CCC65), Color(0xFF388E3C))
        Category.COPY -> listOf(Color(0xFF26C6DA), Color(0xFF00838F))
        Category.SYSTEM -> listOf(Color(0xFF90A4AE), Color(0xFF455A64))
    }

    /** One solid colour per category, for small marks. */
    fun solid(c: Category): Color = colors(c).last()
}

@Composable
fun HushTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Brand.scheme(isSystemInDarkTheme()), content = content)
}
