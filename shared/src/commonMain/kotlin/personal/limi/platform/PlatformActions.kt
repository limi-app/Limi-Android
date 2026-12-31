package personal.limi.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import personal.limi.data.model.LimiHistoryEntity

/**
 * Platform-specific OS capabilities and host navigation bridge consumed by shared Compose screens
 * and ViewModels.
 */
interface LimiPlatformActions {
  val appVersion: String

  fun openUrl(url: String)

  suspend fun copyText(text: String)

  fun shareText(text: String)

  suspend fun scanQrCodeFromCamera(): List<String>

  suspend fun scanQrCodeFromImage(image: PlatformImageRef): List<String>

  fun openSharePanel(initialText: String? = null, image: PlatformImageRef? = null)

  fun openHistoryDetail(history: LimiHistoryEntity)

  fun openRuleGroups(sourceId: String)

  fun openOssLicenseMenu()

  fun openOssLicenseDetail(uniqueId: String)
}

/** Default no-op implementation used in Compose Previews and host tests. */
object NoOpPlatformActions : LimiPlatformActions {
  override val appVersion: String = "Unknown"

  override fun openUrl(url: String) = Unit

  override suspend fun copyText(text: String) = Unit

  override fun shareText(text: String) = Unit

  override suspend fun scanQrCodeFromCamera(): List<String> = emptyList()

  override suspend fun scanQrCodeFromImage(image: PlatformImageRef): List<String> = emptyList()

  override fun openSharePanel(initialText: String?, image: PlatformImageRef?) = Unit

  override fun openHistoryDetail(history: LimiHistoryEntity) = Unit

  override fun openRuleGroups(sourceId: String) = Unit

  override fun openOssLicenseMenu() = Unit

  override fun openOssLicenseDetail(uniqueId: String) = Unit
}

val LocalPlatformActions: ProvidableCompositionLocal<LimiPlatformActions> = compositionLocalOf {
  NoOpPlatformActions
}

/** Creates and remembers the active platform's [LimiPlatformActions] implementation. */
@Composable expect fun rememberPlatformActions(): LimiPlatformActions
