package personal.limi.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.core.content.pm.PackageInfoCompat
import personal.limi.data.model.LimiHistoryEntity
import personal.limi.ui.HistoryDetailActivity
import personal.limi.ui.OSSLicenseActivity
import personal.limi.ui.OSSLicenseMenuActivity
import personal.limi.ui.RuleGroupActivity
import personal.limi.ui.share_panel.SharePanelActivity
import personal.limi.utils.openUrl as androidOpenUrl
import personal.limi.utils.scanQRCodeFromImageUri
import personal.limi.utils.startPlayBarcodeScanner
import personal.limi.utils.textCopyThenPost
import personal.limi.utils.textShare

private class AndroidPlatformActions(private val context: Context) : LimiPlatformActions {
  override val appVersion: String by lazy {
    runCatching {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionName = packageInfo.versionName
        val versionCode = PackageInfoCompat.getLongVersionCode(packageInfo)
        "v$versionName ($versionCode)"
      }
      .getOrDefault("Unknown")
  }

  override fun openUrl(url: String) {
    context.androidOpenUrl(url)
  }

  override suspend fun copyText(text: String) {
    context.textCopyThenPost(text)
  }

  override fun shareText(text: String) {
    context.textShare(text)
  }

  override suspend fun scanQrCodeFromCamera(): List<String> = startPlayBarcodeScanner(context)

  override suspend fun scanQrCodeFromImage(image: PlatformImageRef): List<String> =
    scanQRCodeFromImageUri(context, image.uri)

  override fun openSharePanel(initialText: String?, image: PlatformImageRef?) {
    val intent =
      Intent(context, SharePanelActivity::class.java).apply {
        when {
          image != null -> {
            action = Intent.ACTION_SEND
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, image.uri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          initialText != null -> {
            putExtra(Intent.EXTRA_TEXT, initialText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
          else -> {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        }
      }
    context.startActivity(intent)
  }

  override fun openHistoryDetail(history: LimiHistoryEntity) {
    val intent =
      Intent(context, HistoryDetailActivity::class.java).apply {
        putExtra("history_id", history.id)
        putExtra("history_origin_url", history.originUrl)
        putExtra("history_processed_url", history.processedUrl)
        putExtra("history_datetime", history.datetime)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    context.startActivity(intent)
  }

  override fun openRuleGroups(sourceId: String) {
    val intent =
      Intent(context, RuleGroupActivity::class.java).apply {
        putExtra(RuleGroupActivity.EXTRA_SOURCE_ID, sourceId)
        if (context !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    context.startActivity(intent)
  }

  override fun openOssLicenseMenu() {
    val intent =
      Intent(context, OSSLicenseMenuActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    context.startActivity(intent)
  }

  override fun openOssLicenseDetail(uniqueId: String) {
    val intent =
      Intent(context, OSSLicenseActivity::class.java).apply {
        putExtra("library", uniqueId)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    context.startActivity(intent)
  }
}

@Composable
actual fun rememberPlatformActions(): LimiPlatformActions {
  if (LocalInspectionMode.current) return NoOpPlatformActions
  val context = LocalContext.current
  return remember(context) { AndroidPlatformActions(context) }
}
