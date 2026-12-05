package app.puremail.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import app.puremail.data.MailRepository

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
    val ctx = LocalContext.current
    val scheme = if (Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else {
        if (dark) darkColorScheme() else lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
