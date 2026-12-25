package sg.com.tertiarycourses.lahlahvideo.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toDrawable

/**
 * Light is LahLah Ember, the look the LahLah phone apps share: warm paper, dark ink, white cards and one ember accent.
 * The clip colours, and everything in dark, come from src/styles/tokens.css in the desktop app.
 */
class Brand(val back: Color, val panel: Color, val ink: Color, val muted: Color, val line: Color, val video: Color, val text: Color, val sticker: Color, val audio: Color, val emberInk: Color)

val Ember = Color(0xFFE8743B)
val OnEmber = Color(0xFF1C1B19)
private val Light = Brand(Color(0xFFF3F1EB), Color.White, Color(0xFF1C1B19), Color(0xFF6B6961), Color(0xFFE4E0D6), Color(0xFFCDDFFA), Color(0xFFE3D7FB), Color(0xFFFCE4C3), Color(0xFFCDEEDD), Color(0xFFB24A18))
private val Dark = Brand(Color(0xFF141417), Color(0xFF1F1F24), Color(0xFFF2F2F5), Color(0xFFA5A5B0), Color(0x24FFFFFF), Color(0xFF2C456E), Color(0xFF4A3A75), Color(0xFF6B4A1F), Color(0xFF23573F), Color(0xFFF3A27A))
val LocalBrand = staticCompositionLocalOf { Light }

/** The theme chosen in Settings. Light unless the user picks another. */
enum class Appearance(val title: String) {
    LIGHT("Light"), DARK("Dark"), SYSTEM("System");

    fun isDark(system: Boolean) = this == DARK || this == SYSTEM && system

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: LIGHT }
}

@Composable
fun LahLahTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = appearance.isDark(isSystemInDarkTheme())
    val b = if (dark) Dark else Light
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Ember, onPrimary = OnEmber, secondary = b.emberInk, background = b.back, onBackground = b.ink, surface = b.panel, onSurface = b.ink, onSurfaceVariant = b.muted,
        surfaceVariant = b.back, surfaceContainerLow = b.panel, surfaceContainer = b.panel, surfaceContainerHigh = b.panel, surfaceContainerHighest = b.back,
        primaryContainer = Ember, onPrimaryContainer = OnEmber, secondaryContainer = Ember, onSecondaryContainer = OnEmber, outline = b.muted, outlineVariant = b.line,
    )
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(dark) {
        val clear = android.graphics.Color.TRANSPARENT
        val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        activity?.enableEdgeToEdge(bars, bars)
        activity?.window?.setBackgroundDrawable(b.back.toArgb().toDrawable())
    }
    CompositionLocalProvider(LocalBrand provides b, LocalContentColor provides scheme.onBackground) { MaterialTheme(colorScheme = scheme, content = content) }
}
