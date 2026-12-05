package app.puremail.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import app.puremail.data.MailRepository

/** Farben aus dem PUREMAIL-Logo */
object Brand {
    val Blue = Color(0xFF1F80CC)      // Umrandung
    val BlueText = Color(0xFF4381E5)  // Schriftzug
    val Light = Color(0xFF9EC8FF)     // Flächen
}

private val LightScheme = lightColorScheme(
    primary = Brand.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8FF),
    onPrimaryContainer = Color(0xFF0B3A63),
    secondary = Brand.BlueText,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EEFF),
    onSecondaryContainer = Color(0xFF14325C),
    background = Color(0xFFFBFCFF),
    surface = Color(0xFFFBFCFF),
    surfaceVariant = Color(0xFFE6EDF7),
    onSurfaceVariant = Color(0xFF47546A),
    outlineVariant = Color(0xFFD3DCEA)
)

private val DarkScheme = darkColorScheme(
    primary = Brand.Light,
    onPrimary = Color(0xFF0B3A63),
    primaryContainer = Color(0xFF17558C),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFFB4D2FF),
    onSecondary = Color(0xFF14325C),
    secondaryContainer = Color(0xFF233A5C),
    onSecondaryContainer = Color(0xFFD6E8FF),
    background = Color(0xFF0E1116),
    surface = Color(0xFF0E1116),
    surfaceVariant = Color(0xFF283140),
    onSurfaceVariant = Color(0xFFB8C3D6),
    outlineVariant = Color(0xFF333D4D)
)

/** true, wenn PUREMAIL dunkel dargestellt wird (Einstellung oder Systemvorgabe). */
@Composable
fun isAppDark(repo: MailRepository): Boolean {
    val mode = repo.prefs.themeMode.flow.collectAsState().value
    val system = isSystemInDarkTheme()
    return when (mode) {
        "dark" -> true
        "light" -> false
        else -> system
    }
}

@Composable
fun PureMailTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
}
