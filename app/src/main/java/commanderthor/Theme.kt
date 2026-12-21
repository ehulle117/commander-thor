package commanderthor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * The app's colors (PLAN.md §10). Each accent has one meaning:
 * teal = you can act on it, white ring = controller focus, coral = combat, grey = status only.
 */
object Ink {
    val Ground = Color(0xFF0E1322)
    val Surface = Color(0xFF161D31)
    val Raised = Color(0xFF1E2740)
    val Line = Color(0xFF34405E)
    val Text = Color(0xFFE8ECF4)
    val Muted = Color(0xFF9AA6BF)
    val Faint = Color(0xFF7480A0)
    val Accent = Color(0xFF3AD6B9)
    val AccentDeep = Color(0xFF0F2D2C)
    val Picked = Color(0xFF9FF2E2)
    val Focus = Color.White
    val Combat = Color(0xFFFF6B5A)
    val Warn = Color(0xFFF2B84B)
}

/** Variable fonts in res/font (OFL, licenses in assets/licenses), one instance per weight we use. */
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int) = FontFamily(listOf(400, 500, 600, 700).map { w ->
    Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

/** Headings and numbers. */
val Display = variable(R.font.sora)
/** Body text and labels. */
val Body = variable(R.font.ibm_plex_sans)

private val colors = darkColorScheme(
    primary = Ink.Accent, onPrimary = Ink.Ground,
    primaryContainer = Ink.AccentDeep, onPrimaryContainer = Ink.Text,
    secondary = Ink.Accent, onSecondary = Ink.Ground,
    background = Ink.Ground, onBackground = Ink.Text,
    surface = Ink.Ground, onSurface = Ink.Text,
    surfaceVariant = Ink.Raised, onSurfaceVariant = Ink.Muted,
    surfaceContainer = Ink.Surface, surfaceContainerHigh = Ink.Raised, surfaceContainerHighest = Ink.Raised,
    outline = Ink.Line, outlineVariant = Ink.Line,
    error = Ink.Combat, onError = Ink.Ground,
)

private fun typography(): Typography {
    val t = Typography()
    fun TextStyle.display() = copy(fontFamily = Display, fontWeight = FontWeight.SemiBold)
    fun TextStyle.body() = copy(fontFamily = Body)
    return t.copy(
        displayLarge = t.displayLarge.display(), displayMedium = t.displayMedium.display(), displaySmall = t.displaySmall.display(),
        headlineLarge = t.headlineLarge.display(), headlineMedium = t.headlineMedium.display(), headlineSmall = t.headlineSmall.display(),
        titleLarge = t.titleLarge.display(), titleMedium = t.titleMedium.display(), titleSmall = t.titleSmall.display(),
        bodyLarge = t.bodyLarge.body(), bodyMedium = t.bodyMedium.body(), bodySmall = t.bodySmall.body(),
        labelLarge = t.labelLarge.body(), labelMedium = t.labelMedium.body(), labelSmall = t.labelSmall.body(),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = typography(), content = content)
