package personal.limi.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/** Returns the OS dynamic color scheme when supported by the current platform, or `null`. */
@Composable internal expect fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme?

/** Opaque handle to a platform-selected image asset (e.g. Android `Uri`). */
expect class PlatformImageRef

/**
 * Returns a launcher callback that opens the platform image picker and invokes [onImageSelected].
 */
@Composable
expect fun rememberPlatformImagePicker(onImageSelected: (PlatformImageRef?) -> Unit): () -> Unit
