package personal.limi.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import personal.limi.platform.LocalPlatformActions
import personal.limi.platform.platformDynamicColorScheme
import personal.limi.platform.rememberPlatformActions

private val darkColorScheme = darkColorScheme(primary = Color(0xFF66ffc7))

@Composable
fun LimiTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Dynamic color is used on platforms that support it (e.g. Android 12+)
  dynamicColor: Boolean = true,
  content: @Composable () -> Unit,
) {
  val platformDynamicScheme = if (dynamicColor) platformDynamicColorScheme(darkTheme) else null
  val colorScheme =
    when {
      platformDynamicScheme != null -> platformDynamicScheme
      darkTheme -> darkColorScheme
      else -> expressiveLightColorScheme()
    }
  val shapes = Shapes(largeIncreased = RoundedCornerShape(36.0.dp))
  val platformActions = rememberPlatformActions()

  CompositionLocalProvider(LocalPlatformActions provides platformActions) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = Typography,
      shapes = shapes,
      content = content,
    )
  }
}
