package personal.limi.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import personal.limi.theme.LimiTheme
import personal.limi.ui.screen.RuleGroupScreen

class RuleGroupActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      window.isNavigationBarContrastEnforced = false
    }
    super.onCreate(savedInstanceState)

    val sourceId = intent.getStringExtra(EXTRA_SOURCE_ID)
    if (sourceId.isNullOrBlank()) {
      finish()
      return
    }

    setContent { LimiTheme { RuleGroupScreen(sourceId = sourceId, onBack = { finish() }) } }
  }

  companion object {
    const val EXTRA_SOURCE_ID = "rule_source_id"
  }
}
