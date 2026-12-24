package sg.com.tertiarycourses.lahlahvideo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Colours from src/styles/tokens.css in the desktop app, light and dark. */
class Brand(val back: Color, val panel: Color, val ink: Color, val muted: Color, val line: Color, val video: Color, val text: Color, val sticker: Color, val audio: Color, val emberInk: Color)

val Ember = Color(0xFFE8743B)
val OnEmber = Color(0xFF1A1A1E)
private val Light = Brand(Color(0xFFF1F1F3), Color.White, Color(0xFF1A1A1E), Color(0xFF66666F), Color(0x1F14141E), Color(0xFFCDDFFA), Color(0xFFE3D7FB), Color(0xFFFCE4C3), Color(0xFFCDEEDD), Color(0xFFAD4B1A))
private val Dark = Brand(Color(0xFF141417), Color(0xFF1F1F24), Color(0xFFF2F2F5), Color(0xFFA5A5B0), Color(0x24FFFFFF), Color(0xFF2C456E), Color(0xFF4A3A75), Color(0xFF6B4A1F), Color(0xFF23573F), Color(0xFFF3A27A))
val LocalBrand = staticCompositionLocalOf { Light }

@Composable
fun LahLahTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val b = if (dark) Dark else Light
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = Ember, onPrimary = OnEmber, secondary = b.emberInk, background = b.back, onBackground = b.ink, surface = b.panel, onSurface = b.ink, onSurfaceVariant = b.muted,
        surfaceVariant = b.back, surfaceContainerLow = b.panel, surfaceContainer = b.panel, surfaceContainerHigh = b.panel, surfaceContainerHighest = b.back,
        primaryContainer = Ember, onPrimaryContainer = OnEmber, secondaryContainer = Ember, onSecondaryContainer = OnEmber, outline = b.muted, outlineVariant = b.line,
    )
    CompositionLocalProvider(LocalBrand provides b, LocalContentColor provides scheme.onBackground) { MaterialTheme(colorScheme = scheme, content = content) }
}
